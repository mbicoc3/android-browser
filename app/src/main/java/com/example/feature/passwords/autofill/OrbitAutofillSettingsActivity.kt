package com.example.feature.passwords.autofill

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.example.MainActivity
import com.example.core.navigation.BrowserRoutes

/**
 * Trampoline activity referenced by `android:settingsActivity` in `orbit_autofill_service.xml`.
 * Routes Android System Autofill settings gear clicks directly to Orbit's Password Manager.
 */
class OrbitAutofillSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_NAVIGATE_ROUTE, BrowserRoutes.PASSWORDS)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(launchIntent)
        finish()
    }
}
