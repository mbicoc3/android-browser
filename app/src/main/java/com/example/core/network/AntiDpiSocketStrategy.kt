package com.example.core.network

import java.io.OutputStream
import java.net.URI

/**
 * Pure Kotlin Anti-DPI TCP segmentation utilities (100% free & zero VPN).
 *
 * Splits the very first outgoing packet of a connection so ISP deep-packet-inspection
 * (DPI) middleboxes cannot read an intact TLS SNI hostname or plaintext HTTP `Host:`
 * header in a single TCP segment, while delivering 100% unmodified bytes end-to-end
 * to the origin server.
 */
object AntiDpiSocketStrategy {

    private const val TLS_CONTENT_TYPE_HANDSHAKE = 0x16
    private const val TLS_HANDSHAKE_CLIENT_HELLO = 0x01
    private const val TLS_EXT_SERVER_NAME = 0x0000

    fun isTlsClientHello(data: ByteArray, length: Int = data.size): Boolean {
        if (length < 6 || length > data.size) return false
        return (data[0].toInt() and 0xFF) == TLS_CONTENT_TYPE_HANDSHAKE &&
            (data[5].toInt() and 0xFF) == TLS_HANDSHAKE_CLIENT_HELLO
    }

    /**
     * Parses a TLS ClientHello packet to locate the byte range `[start..endInclusive]`
     * of the ASCII `host_name` inside the `server_name` (SNI) extension.
     */
    fun findTlsSniSpan(data: ByteArray, length: Int = data.size): IntRange? {
        if (!isTlsClientHello(data, length)) return null
        // 5-byte TLS record header + 4-byte handshake header + 2-byte client_version + 32-byte random = 43
        var pos = 43
        if (pos >= length) return null

        val sessionIdLen = data[pos].toInt() and 0xFF
        pos += 1 + sessionIdLen
        if (pos + 2 > length) return null

        val cipherSuitesLen = readUInt16(data, pos)
        pos += 2 + cipherSuitesLen
        if (pos >= length) return null

        val compressionLen = data[pos].toInt() and 0xFF
        pos += 1 + compressionLen
        if (pos + 2 > length) return null

        val extensionsTotalLen = readUInt16(data, pos)
        pos += 2
        val extensionsEnd = minOf(length, pos + extensionsTotalLen)

        while (pos + 4 <= extensionsEnd) {
            val extType = readUInt16(data, pos)
            val extLen = readUInt16(data, pos + 2)
            pos += 4
            if (pos + extLen > extensionsEnd) break

            if (extType == TLS_EXT_SERVER_NAME && extLen >= 5) {
                val listLen = readUInt16(data, pos)
                var sniPos = pos + 2
                val sniEnd = minOf(pos + extLen, sniPos + listLen)
                while (sniPos + 3 <= sniEnd) {
                    val nameType = data[sniPos].toInt() and 0xFF
                    val nameLen = readUInt16(data, sniPos + 1)
                    sniPos += 3
                    if (sniPos + nameLen > sniEnd) break
                    if (nameType == 0 && nameLen >= 2) {
                        return sniPos until (sniPos + nameLen)
                    }
                    sniPos += nameLen
                }
            }
            pos += extLen
        }
        return null
    }

    /**
     * Computes sorted exclusive end offsets for splitting a TLS ClientHello:
     * 1. Offset `2` breaks the 5-byte TLS record header signature (`0x16 0x03 ...`).
     * 2. Midpoint of the parsed SNI hostname splits the domain name across TCP segments.
     */
    fun computeClientHelloSplitOffsets(data: ByteArray, length: Int = data.size): IntArray {
        val safeLength = length.coerceAtMost(data.size)
        if (!isTlsClientHello(data, safeLength) || safeLength < 16) {
            return intArrayOf(safeLength)
        }

        val cuts = ArrayList<Int>(3)
        cuts += 2
        val sniSpan = findTlsSniSpan(data, safeLength)
        val splitPoint = if (sniSpan != null && sniSpan.last >= sniSpan.first) {
            sniSpan.first + ((sniSpan.last - sniSpan.first + 1) / 2)
        } else {
            minOf(safeLength - 1, 24)
        }
        if (splitPoint > 2 && splitPoint < safeLength) {
            cuts += splitPoint
        }
        if (cuts.last() < safeLength) {
            cuts += safeLength
        }
        return cuts.toIntArray()
    }

    fun writeClientHelloWithSplit(
        output: OutputStream,
        data: ByteArray,
        length: Int = data.size,
        delayBetweenSegmentsMs: Long = 1L
    ) {
        val offsets = computeClientHelloSplitOffsets(data, length)
        writeSegmented(output, data, offsets, delayBetweenSegmentsMs)
    }

    /**
     * Fragments a single complete TLS `ClientHello` record (`0x16`) into two valid TLSPlaintext
     * records cutting strictly inside the parsed SNI `host_name` when present.
     *
     * Compliant TLS servers reassemble multiple `0x16` handshake records seamlessly, while
     * stateful/stateless ISP DPI middleboxes that inspect only the first TLS record or single
     * TCP segment cannot extract the full SNI domain name.
     */
    fun fragmentTlsClientHelloRecord(data: ByteArray, length: Int = data.size): Pair<ByteArray, ByteArray>? {
        val safeLength = length.coerceAtMost(data.size)
        if (!isTlsClientHello(data, safeLength) || safeLength < 43) return null
        val declaredPayloadLen = readUInt16(data, 3)
        if (declaredPayloadLen <= 2 || 5 + declaredPayloadLen != safeLength) {
            return null
        }

        val sniSpan = findTlsSniSpan(data, safeLength)
        val rawSplit = if (sniSpan != null && sniSpan.last >= sniSpan.first) {
            sniSpan.first + ((sniSpan.last - sniSpan.first + 1) / 2)
        } else {
            minOf(safeLength - 1, 24)
        }
        val splitOffset = rawSplit.coerceIn(6, safeLength - 1)
        val part1Len = splitOffset - 5
        val part2Len = safeLength - splitOffset
        if (part1Len < 1 || part2Len < 1) return null

        val record1 = ByteArray(5 + part1Len)
        record1[0] = data[0]
        record1[1] = data[1]
        record1[2] = data[2]
        record1[3] = ((part1Len ushr 8) and 0xFF).toByte()
        record1[4] = (part1Len and 0xFF).toByte()
        System.arraycopy(data, 5, record1, 5, part1Len)

        val record2 = ByteArray(5 + part2Len)
        record2[0] = data[0]
        record2[1] = data[1]
        record2[2] = data[2]
        record2[3] = ((part2Len ushr 8) and 0xFF).toByte()
        record2[4] = (part2Len and 0xFF).toByte()
        System.arraycopy(data, splitOffset, record2, 5, part2Len)

        return record1 to record2
    }

    /**
     * Combines TLS record fragmentation (two `0x16` records split across SNI) with delayed
     * TCP chunk writes (`0x16 <ver>` header split + inter-record delay) and falls back to
     * pure TCP segmentation when [data] is only a partial TLS record.
     */
    fun writeClientHelloWithDpiBypass(
        output: OutputStream,
        data: ByteArray,
        length: Int = data.size,
        delayBetweenSegmentsMs: Long = 4L
    ) {
        val safeLength = length.coerceAtMost(data.size)
        val fragmented = fragmentTlsClientHelloRecord(data, safeLength)
        if (fragmented == null) {
            writeClientHelloWithSplit(output, data, safeLength, delayBetweenSegmentsMs)
            return
        }
        val (record1, record2) = fragmented
        val rec1FirstEnd = minOf(2, record1.size)
        output.write(record1, 0, rec1FirstEnd)
        output.flush()
        sleepQuietly(delayBetweenSegmentsMs)

        if (rec1FirstEnd < record1.size) {
            output.write(record1, rec1FirstEnd, record1.size - rec1FirstEnd)
            output.flush()
            sleepQuietly(delayBetweenSegmentsMs)
        }

        output.write(record2, 0, record2.size)
        output.flush()
    }

    data class RewrittenHttpRequest(
        val host: String,
        val port: Int,
        val headerBytes: ByteArray
    )

    /**
     * Converts an HTTP proxy request (`GET http://example.com/a HTTP/1.1`) into an origin
     * HTTP request (`GET /a HTTP/1.1`), stripping hop-by-hop `Proxy-*` headers.
     */
    fun rewriteProxyHttpRequest(rawHeaderText: String): RewrittenHttpRequest? {
        val lines = rawHeaderText.split("\r\n")
        val requestLine = lines.firstOrNull()?.trim().orEmpty()
        if (requestLine.isEmpty()) return null
        val parts = requestLine.split(' ', limit = 3)
        if (parts.size < 3) return null

        val method = parts[0].uppercase()
        val rawTarget = parts[1]
        val version = parts[2]

        val parsedTarget = extractHttpTarget(rawTarget)
        var targetHost = parsedTarget?.first.orEmpty()
        var targetPort = parsedTarget?.second ?: 80
        val relativeTarget = parsedTarget?.third ?: when {
            rawTarget.startsWith("/") -> rawTarget
            else -> "/$rawTarget"
        }

        val filteredHeaders = ArrayList<String>(lines.size)
        var hasUpgradeHeader = false
        var upgradeConnectionLine: String? = null
        var headerHostLineValue: String? = null

        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isBlank()) continue
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue
            val name = line.substring(0, colonIdx).trim()
            val value = line.substring(colonIdx + 1).trim()
            when {
                name.equals("Proxy-Connection", ignoreCase = true) -> Unit
                name.equals("Proxy-Authorization", ignoreCase = true) -> Unit
                name.equals("Upgrade", ignoreCase = true) -> {
                    hasUpgradeHeader = true
                    filteredHeaders += line
                }
                name.equals("Connection", ignoreCase = true) -> {
                    upgradeConnectionLine = line
                }
                name.equals("Host", ignoreCase = true) -> {
                    headerHostLineValue = value
                    filteredHeaders += line
                }
                else -> filteredHeaders += line
            }
        }

        if (targetHost.isBlank() && !headerHostLineValue.isNullOrBlank()) {
            val parsedHostPort = parseHostAndPort(headerHostLineValue, defaultPort = 80)
            if (parsedHostPort != null) {
                targetHost = parsedHostPort.first
                targetPort = parsedHostPort.second
            }
        }
        if (targetHost.isBlank()) return null

        if (headerHostLineValue == null) {
            val hostHeader = if (targetPort == 80) targetHost else "$targetHost:$targetPort"
            filteredHeaders.add(0, "Host: $hostHeader")
        }
        if (hasUpgradeHeader && !upgradeConnectionLine.isNullOrBlank()) {
            filteredHeaders += upgradeConnectionLine
        } else {
            filteredHeaders += "Connection: close"
        }

        val rebuilt = buildString {
            append(method).append(' ').append(relativeTarget).append(' ').append(version).append("\r\n")
            filteredHeaders.forEach { append(it).append("\r\n") }
            append("\r\n")
        }
        return RewrittenHttpRequest(
            host = targetHost,
            port = targetPort,
            headerBytes = rebuilt.toByteArray(Charsets.ISO_8859_1)
        )
    }

    private fun extractHttpTarget(rawTarget: String): Triple<String, Int, String>? {
        val parsedUri = runCatching { URI(rawTarget) }.getOrNull()
        if (parsedUri != null && !parsedUri.scheme.isNullOrBlank()) {
            val host = parsedUri.host?.trim().orEmpty()
            val port = parsedUri.port.takeIf { it > 0 } ?: 80
            val path = parsedUri.rawPath.orEmpty().ifEmpty { "/" }
            val query = parsedUri.rawQuery?.let { "?$it" }.orEmpty()
            return Triple(host, port, "$path$query")
        }
        val schemeSep = rawTarget.indexOf("://")
        if (schemeSep <= 0) return null
        val rest = rawTarget.substring(schemeSep + 3)
        val pathStart = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (pathStart >= 0) rest.substring(0, pathStart) else rest
        val rawPathAndQuery = if (pathStart >= 0) rest.substring(pathStart) else "/"
        val cleanRelative = rawPathAndQuery.substringBefore('#').let {
            if (it.startsWith("/")) it else "/$it"
        }
        val hostPort = parseHostAndPort(authority.substringAfterLast('@'), defaultPort = 80) ?: return null
        return Triple(hostPort.first, hostPort.second, cleanRelative)
    }

    fun writeHttpHeaderWithSplit(
        output: OutputStream,
        headerBytes: ByteArray,
        splitHostHeader: Boolean,
        delayBetweenSegmentsMs: Long = 4L
    ) {
        if (!splitHostHeader || headerBytes.size < 16) {
            output.write(headerBytes)
            output.flush()
            return
        }

        val text = String(headerBytes, Charsets.ISO_8859_1)
        val hostIdx = text.indexOf("\r\nHost:", ignoreCase = true)
        val offsets = if (hostIdx >= 0) {
            val valueStart = (hostIdx + "\r\nHost:".length).coerceIn(2, headerBytes.size - 2)
            val lineEnd = text.indexOf("\r\n", valueStart).takeIf { it > valueStart } ?: headerBytes.size
            val hostMid = (valueStart + ((lineEnd - valueStart) / 2)).coerceIn(valueStart + 1, headerBytes.size - 1)
            if (hostMid > valueStart && hostMid < headerBytes.size) {
                intArrayOf(valueStart, hostMid, headerBytes.size)
            } else {
                intArrayOf(valueStart, headerBytes.size)
            }
        } else {
            val mid = minOf(headerBytes.size / 2, 16)
            intArrayOf(mid, headerBytes.size)
        }
        writeSegmented(output, headerBytes, offsets, delayBetweenSegmentsMs)
    }

    internal fun parseHostAndPort(authority: String, defaultPort: Int): Pair<String, Int>? {
        val trimmed = authority.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("[")) {
            val endBracket = trimmed.indexOf(']')
            if (endBracket <= 1) return null
            val host = trimmed.substring(1, endBracket)
            val portPart = trimmed.substring(endBracket + 1)
            val port = if (portPart.startsWith(":")) {
                portPart.substring(1).toIntOrNull() ?: return null
            } else {
                defaultPort
            }
            host to port
        } else {
            val lastColon = trimmed.lastIndexOf(':')
            if (lastColon > 0) {
                val host = trimmed.substring(0, lastColon).trim()
                val port = trimmed.substring(lastColon + 1).trim().toIntOrNull() ?: return null
                host to port
            } else {
                trimmed to defaultPort
            }
        }
    }

    private fun writeSegmented(
        output: OutputStream,
        data: ByteArray,
        endOffsets: IntArray,
        delayMs: Long
    ) {
        var cursor = 0
        for (i in endOffsets.indices) {
            val end = endOffsets[i].coerceIn(cursor, data.size)
            val chunkLen = end - cursor
            if (chunkLen > 0) {
                output.write(data, cursor, chunkLen)
                output.flush()
                cursor = end
                if (delayMs > 0L && i < endOffsets.lastIndex) {
                    sleepQuietly(delayMs)
                }
            }
        }
    }

    private fun sleepQuietly(delayMs: Long) {
        if (delayMs <= 0L) return
        try {
            Thread.sleep(delayMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun readUInt16(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
    }
}
