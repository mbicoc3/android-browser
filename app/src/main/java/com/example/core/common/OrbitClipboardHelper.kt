package com.example.core.common

import android.content.ClipDescription
import android.content.Context
import android.content.ClipboardManager as AndroidClipboardManager
import androidx.compose.ui.platform.ClipboardManager as ComposeClipboardManager

/**
 * Clipboard helper that inspects MIME availability without reading clip contents during
 * composition so Android 12+ does not show repeated "pasted from your clipboard" banners.
 */
object OrbitClipboardHelper {

    fun hasClipboardText(
        context: Context,
        composeClipboard: ComposeClipboardManager? = null
    ): Boolean {
        val systemClipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? AndroidClipboardManager
        if (systemClipboard != null) {
            if (systemClipboard.hasPrimaryClip()) {
                val description = systemClipboard.primaryClipDescription
                if (description != null && (
                        description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
                            description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) ||
                            description.hasMimeType("text/*")
                        )
                ) {
                    return true
                }
            }
        }
        return composeClipboard?.hasText() == true
    }

    fun readClipboardText(
        context: Context,
        composeClipboard: ComposeClipboardManager? = null
    ): String {
        val fromCompose = composeClipboard?.getText()?.text?.trim().orEmpty()
        if (fromCompose.isNotEmpty()) return fromCompose
        val systemClipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? AndroidClipboardManager
        val primaryClip = systemClipboard?.primaryClip ?: return ""
        if (primaryClip.itemCount <= 0) return ""
        return primaryClip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
    }
}
