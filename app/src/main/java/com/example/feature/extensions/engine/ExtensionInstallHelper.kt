package com.example.feature.extensions.engine

import android.net.Uri
import org.mozilla.geckoview.WebExtension
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Pure JVM + Android validation and error-formatting helpers for Firefox Add-ons Store (AMO)
 * and custom local/remote `.xpi` extension installation.
 */
internal object ExtensionInstallHelper {

    const val AMO_ANDROID_HOME_URL = "https://addons.mozilla.org/android/"
    const val AMO_DESKTOP_HOME_URL = "https://addons.mozilla.org/en-US/firefox/extensions/"

    fun normalizeInstallUrl(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter an extension .xpi URL"))
        }
        val scheme = runCatching { Uri.parse(trimmed).scheme?.lowercase() }.getOrNull().orEmpty()
        if (scheme != "https" && scheme != "http" && scheme != "file") {
            return Result.failure(IllegalArgumentException("Extension URL must start with https:// or http://"))
        }
        return Result.success(trimmed)
    }

    /**
     * Verifies a staged local `.xpi` file is a valid, bounded ZIP archive containing
     * `manifest.json` before handing it off to GeckoView.
     */
    fun validateXpiArchive(
        file: File,
        maxEntries: Int = MAX_ARCHIVE_ENTRIES,
        maxManifestBytes: Long = MAX_MANIFEST_BYTES,
        maxTotalUncompressedBytes: Long = MAX_TOTAL_UNCOMPRESSED_BYTES
    ): Result<Unit> {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            return Result.failure(IllegalArgumentException("Selected .xpi file is empty or unreadable"))
        }
        return runCatching {
            require(maxEntries > 0 && maxManifestBytes >= 0L && maxTotalUncompressedBytes >= 0L) {
                "Invalid archive validation limits"
            }
            ZipFile(file).use { zip ->
                val manifestEntry = zip.getEntry("manifest.json")
                    ?.takeIf { !it.isDirectory }
                    ?: error("Not a valid Firefox extension: manifest.json is missing")
                if (manifestEntry.size > maxManifestBytes) {
                    error("Extension manifest.json is unexpectedly large")
                }
                val manifestBytes = zip.getInputStream(manifestEntry).use { input ->
                    countStreamBytesBounded(
                        input = input,
                        limitBytes = maxManifestBytes,
                        errorMessage = "Extension manifest.json is unexpectedly large"
                    )
                }
                check(manifestBytes <= maxTotalUncompressedBytes) {
                    "Extension archive exceeds maximum uncompressed size"
                }

                var entryCount = 0
                var totalUncompressedBytes = manifestBytes
                var skippedCheckedManifest = false
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    entryCount++
                    check(entryCount <= maxEntries) {
                        "Extension archive contains too many entries"
                    }
                    if (!skippedCheckedManifest && entry.name == manifestEntry.name && !entry.isDirectory) {
                        skippedCheckedManifest = true
                        continue
                    }
                    if (entry.isDirectory) continue

                    val remainingBudget = maxTotalUncompressedBytes - totalUncompressedBytes
                    val declaredSize = entry.size
                    val entryBytes = if (declaredSize < 0L) {
                        zip.getInputStream(entry).use { input ->
                            countStreamBytesBounded(
                                input = input,
                                limitBytes = remainingBudget,
                                errorMessage = "Extension archive exceeds maximum uncompressed size"
                            )
                        }
                    } else {
                        check(declaredSize <= remainingBudget) {
                            "Extension archive exceeds maximum uncompressed size"
                        }
                        declaredSize
                    }
                    totalUncompressedBytes += entryBytes
                }
            }
        }
    }

    internal fun countStreamBytesBounded(
        input: InputStream,
        limitBytes: Long,
        errorMessage: String
    ): Long {
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            check(read.toLong() <= limitBytes - total) { errorMessage }
            total += read.toLong()
        }
        return total
    }

    fun formatInstallError(error: Throwable?): String {
        val installException = error as? WebExtension.InstallException
        if (installException != null) {
            return formatInstallCode(installException.code)
        }
        val msg = error?.message?.trim()?.takeIf { it.isNotBlank() }
        return if (msg != null) "Install failed: $msg" else "Extension install cancelled or failed"
    }

    internal fun formatInstallCode(code: Int): String = when (code) {
        WebExtension.InstallException.ErrorCodes.ERROR_USER_CANCELED ->
            "Extension install cancelled"
        WebExtension.InstallException.ErrorCodes.ERROR_NETWORK_FAILURE ->
            "Network error while downloading extension"
        WebExtension.InstallException.ErrorCodes.ERROR_CORRUPT_FILE ->
            "Corrupt or invalid .xpi extension package"
        WebExtension.InstallException.ErrorCodes.ERROR_INCOMPATIBLE ->
            "This extension is incompatible with this GeckoView version"
        WebExtension.InstallException.ErrorCodes.ERROR_SIGNEDSTATE_REQUIRED ->
            "Extension must be signed by Mozilla (self-sign free on addons.mozilla.org)"
        WebExtension.InstallException.ErrorCodes.ERROR_UNEXPECTED_ADDON_TYPE ->
            "Only browser WebExtensions (.xpi) are supported"
        WebExtension.InstallException.ErrorCodes.ERROR_POSTPONED ->
            "Extension update is postponed until restart"
        WebExtension.InstallException.ErrorCodes.ERROR_SOFT_BLOCKED ->
            "Extension is restricted by Mozilla safety list"
        WebExtension.InstallException.ErrorCodes.ERROR_BLOCKLISTED ->
            "Extension is blocked by Mozilla for security reasons"
        else ->
            "Extension install failed (code $code)"
    }

    internal const val MAX_ARCHIVE_ENTRIES = 10_000
    internal const val MAX_MANIFEST_BYTES = 5L * 1024L * 1024L
    internal const val MAX_TOTAL_UNCOMPRESSED_BYTES = 200L * 1024L * 1024L
}
