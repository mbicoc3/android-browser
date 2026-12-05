package com.example.feature.passwords.autofill

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager

data class SystemAutofillStatus(
    val isSupported: Boolean,
    val isOrbitEnabled: Boolean
)

/**
 * Helper for querying Android System Autofill status for Orbit and opening OS selection settings.
 */
object SystemAutofillHelper {

    fun getStatus(context: Context): SystemAutofillStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return SystemAutofillStatus(isSupported = false, isOrbitEnabled = false)
        }
        val afm = runCatching { context.getSystemService(AutofillManager::class.java) }.getOrNull()
        val supported = runCatching { afm?.isAutofillSupported == true }.getOrDefault(false)
        val enabled = runCatching { afm?.hasEnabledAutofillServices() == true }.getOrDefault(false)
        return SystemAutofillStatus(isSupported = supported, isOrbitEnabled = enabled)
    }

    fun buildRequestSetAutofillIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
