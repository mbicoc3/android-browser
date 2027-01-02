package com.example.feature.downloads.engine

import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Handles `.meta.json` chunk checkpoint persistence, `Content-Range` parsing,
 * and safe custom HTTP header application for [ChunkedDownloadEngine].
 */
internal object DownloadChunkMetadataStore {

    data class ParsedContentRange(
        val start: Long,
        val end: Long,
        val total: Long?
    )

    fun loadOrCreateChunks(
        metaFile: File,
        stagingFile: File,
        url: String,
        totalBytes: Long,
        eTag: String?,
        requestedChunks: Int
    ): List<ChunkRange> {
        if (metaFile.exists() && stagingFile.exists() && stagingFile.length() == totalBytes) {
            val restored = runCatching {
                val root = JSONObject(metaFile.readText())
                if (root.optString("url") != url || root.optLong("totalBytes") != totalBytes) {
                    return@runCatching null
                }
                val savedETag = root.optString("eTag")
                if (!eTag.isNullOrBlank() && savedETag.isNotBlank() && savedETag != eTag) {
                    return@runCatching null
                }
                val arr = root.getJSONArray("chunks")
                val loaded = (0 until arr.length()).map { idx ->
                    val obj = arr.getJSONObject(idx)
                    val start = obj.getLong("start")
                    val end = obj.getLong("end")
                    val len = (end - start + 1L).coerceAtLeast(0L)
                    ChunkRange(
                        index = obj.getInt("index"),
                        startByte = start,
                        endByte = end,
                        downloadedBytes = obj.getLong("written").coerceIn(0L, len)
                    )
                }
                val isValid = loaded.isNotEmpty() &&
                    loaded.first().startByte == 0L &&
                    loaded.last().endByte == totalBytes - 1L &&
                    loaded.indices.all { idx ->
                        val c = loaded[idx]
                        c.index == idx &&
                            c.startByte <= c.endByte &&
                            (idx == loaded.lastIndex || c.endByte + 1L == loaded[idx + 1].startByte)
                    }
                if (isValid) loaded else null
            }.getOrNull()
            if (!restored.isNullOrEmpty()) return restored
        }
        return ChunkedDownloadEngine.planChunks(totalBytes, requestedChunks)
    }

    fun saveMetadata(
        metaFile: File,
        url: String,
        totalBytes: Long,
        eTag: String?,
        chunks: List<ChunkRange>
    ) {
        runCatching {
            val arr = JSONArray()
            chunks.forEach { c ->
                arr.put(
                    JSONObject().apply {
                        put("index", c.index)
                        put("start", c.startByte)
                        put("end", c.endByte)
                        put("written", c.downloadedBytes)
                    }
                )
            }
            val root = JSONObject().apply {
                put("url", url)
                put("totalBytes", totalBytes)
                put("eTag", eTag.orEmpty())
                put("chunks", arr)
            }
            metaFile.writeText(root.toString())
        }
    }

    fun parseContentRangeHeader(header: String): ParsedContentRange? {
        val trimmed = header.trim()
        if (!trimmed.startsWith("bytes ", ignoreCase = true)) return null
        val rangeAndTotal = trimmed.substring(6).trim()
        val slashIndex = rangeAndTotal.indexOf('/')
        if (slashIndex <= 0) return null
        val rangePart = rangeAndTotal.substring(0, slashIndex).trim()
        val totalPart = rangeAndTotal.substring(slashIndex + 1).trim()
        val dashIndex = rangePart.indexOf('-')
        if (dashIndex <= 0) return null
        val start = rangePart.substring(0, dashIndex).toLongOrNull() ?: return null
        val end = rangePart.substring(dashIndex + 1).toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        val total = if (totalPart == "*") null else totalPart.toLongOrNull() ?: return null
        return ParsedContentRange(start = start, end = end, total = total)
    }

    fun Request.Builder.applyCustomHeaders(headers: Map<String, String>): Request.Builder {
        headers.forEach { (name, value) ->
            val trimmedValue = value.trim()
            if (name.isNotBlank() && trimmedValue.isNotEmpty()) {
                runCatching { header(name, trimmedValue) }
            }
        }
        return this
    }
}
