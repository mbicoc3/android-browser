package com.example.feature.passwords.autofill

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager

data class SystemAutofillStatus(
    val isSupported: Boolean,
    val isOrbitEnabled: Boolean,
    val isSystemAutofillEnabled: Boolean = false,
    val isExternalProviderActive: Boolean = false,
    val servicePackageName: String? = null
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
        val orbitEnabled = runCatching { afm?.hasEnabledAutofillServices() == true }.getOrDefault(false)
        val systemEnabled = runCatching { afm?.isEnabled == true }.getOrDefault(false)
        val servicePkg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { afm?.autofillServiceComponentName?.packageName }.getOrNull()
        } else {
            null
        }
        val externalActive = supported && systemEnabled && !orbitEnabled
        return SystemAutofillStatus(
            isSupported = supported,
            isOrbitEnabled = orbitEnabled,
            isSystemAutofillEnabled = systemEnabled,
            isExternalProviderActive = externalActive,
            servicePackageName = servicePkg
        )
    }

    private const val GOOGLE_AUTOFILL_PACKAGE = "com.google.android.gms"

    fun isExternalProviderActive(context: Context): Boolean =
        getStatus(context).isExternalProviderActive

    fun isGooglePasswordManagerActive(status: SystemAutofillStatus): Boolean =
        status.isExternalProviderActive && status.servicePackageName == GOOGLE_AUTOFILL_PACKAGE

    fun resolveProviderLabel(context: Context, status: SystemAutofillStatus): String? {
        if (status.isOrbitEnabled) return "Orbit Password Autofill"
        val pkg = status.servicePackageName?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun buildRequestSetAutofillIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply {
                data = Uri.parse("package:${context.packageName}")
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        } else {
            Intent(Settings.ACTION_SETTINGS).apply {
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }
    }

    fun openSystemAutofillSettings(context: Context): Boolean {
        return runCatching {
            context.startActivity(buildRequestSetAutofillIntent(context))
            true
        }.getOrDefault(false)
    }
}
