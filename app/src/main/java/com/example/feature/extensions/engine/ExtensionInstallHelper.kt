package com.example.feature.extensions.engine

import android.net.Uri
import org.mozilla.geckoview.WebExtension
import java.io.File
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
     * Verifies a staged local `.xpi` file is a valid ZIP archive containing `manifest.json`
     * before handing it off to GeckoView.
     */
    fun validateXpiArchive(file: File): Result<Unit> {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            return Result.failure(IllegalArgumentException("Selected .xpi file is empty or unreadable"))
        }
        return runCatching {
            ZipFile(file).use { zip ->
                val manifestEntry = zip.getEntry("manifest.json")
                    ?: error("Not a valid Firefox extension: manifest.json is missing")
                check(manifestEntry.size <= MAX_MANIFEST_BYTES) {
                    "Extension manifest.json is unexpectedly large"
                }
            }
        }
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

    private const val MAX_MANIFEST_BYTES = 5L * 1024L * 1024L
}
