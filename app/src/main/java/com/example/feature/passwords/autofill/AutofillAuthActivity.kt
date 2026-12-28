package com.example.feature.passwords.autofill

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.OrbitApplication
import com.example.R
import com.example.core.datastore.BrowserPreferences
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.passwords.model.Credential
import kotlinx.coroutines.launch

/**
 * Hardware-secured authentication, credential picker, and locked-save confirmation Activity
 * launched by Android's Autofill framework when the vault is locked or manual selection is chosen.
 */
@RequiresApi(Build.VERSION_CODES.O)
class AutofillAuthActivity : FragmentActivity() {

    private var sessionToken: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        // Prevent OS screenshots / recent-apps snapshots of unlocked credentials
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }

        sessionToken = intent.getStringExtra(OrbitAutofillPayloadBuilder.EXTRA_SESSION_TOKEN)
        val session = AutofillTransientSessionStore.peek(sessionToken)
        if (session == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        val container = (applicationContext as OrbitApplication).container
        val vaultRepo = container.localVaultRepository
        val biometricHelper = container.vaultBiometricHelper

        setContent {
            val prefs by container.preferencesDataStore.preferencesFlow
                .collectAsStateWithLifecycle(initialValue = BrowserPreferences())
            val lockState by vaultRepo.lockState.collectAsStateWithLifecycle()
            val settings by vaultRepo.securitySettings.collectAsStateWithLifecycle()
            val credentials by vaultRepo.unlockedCredentials.collectAsStateWithLifecycle()

            OrbitBrowserTheme(themeMode = prefs.themeMode) {
                AutofillAuthContent(
                    session = session,
                    lockState = lockState,
                    biometricEnabled = settings.biometricEnabled,
                    allowHttpAutofill = settings.allowHttpAutofill,
                    credentials = credentials,
                    onMasterUnlock = { password ->
                        vaultRepo.unlockWithMasterPassword(password)
                    },
                    onBiometricPrompt = { onError ->
                        val useDeviceGate = biometricHelper.hasDeviceGateKey()
                        val cipher = if (useDeviceGate) null else vaultRepo.prepareBiometricUnlockCipher()
                        if (cipher == null && !useDeviceGate) {
                            onError(getString(R.string.autofill_auth_use_master))
                        } else {
                            biometricHelper.authenticate(
                                activity = this,
                                title = getString(R.string.autofill_auth_biometric_title),
                                subtitle = session.displayLabel,
                                negativeButtonText = getString(R.string.autofill_auth_use_master),
                                cipher = cipher,
                                onSuccess = { unlocked ->
                                    lifecycleScope.launch {
                                        val res = if (unlocked != null) {
                                            vaultRepo.unlockWithBiometricCipher(unlocked)
                                        } else {
                                            vaultRepo.unlockWithDeviceGate()
                                        }
                                        res.exceptionOrNull()?.message?.let(onError)
                                    }
                                },
                                onError = onError
                            )
                        }
                    },
                    onAllowHttp = {
                        vaultRepo.updateSecurityPolicies(allowHttpAutofill = true)
                    },
                    onSelectCredential = { credential ->
                        deliverCredentialAndFinish(session, credential)
                    },
                    onConfirmSave = { title, username, password ->
                        val pending = session.pendingSave
                            ?: return@AutofillAuthContent Result.failure(IllegalStateException("Missing save payload"))
                        val res = if (vaultRepo.lockState.value == com.example.feature.passwords.model.VaultLockState.UNLOCKED) {
                            vaultRepo.saveOrUpdateCredential(
                                existingId = null,
                                title = title,
                                websiteUrl = pending.websiteUrl,
                                username = username,
                                password = password,
                                notes = null,
                                folderId = null,
                                isFavorite = false
                            )
                        } else {
                            vaultRepo.saveOrUpdateCredentialFromBrowser(
                                existingId = null,
                                title = title,
                                websiteUrl = pending.websiteUrl,
                                username = username,
                                password = password,
                                saveAsNew = false
                            )
                        }
                        if (res.isSuccess) {
                            AutofillTransientSessionStore.remove(session.token)
                            setResult(RESULT_OK)
                            finish()
                        }
                        res
                    },
                    onNeverSave = { url ->
                        vaultRepo.addNeverSaveDomain(url)
                        AutofillTransientSessionStore.remove(session.token)
                        setResult(RESULT_CANCELED)
                        finish()
                    },
                    onCancel = {
                        AutofillTransientSessionStore.remove(session.token)
                        setResult(RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }

    private fun deliverCredentialAndFinish(session: AutofillAuthSession, credential: Credential) {
        val dataset = OrbitAutofillPayloadBuilder.buildCredentialDataset(
            context = this,
            credential = credential,
            usernameId = session.usernameId,
            passwordIds = session.passwordIds,
            fallbackLabel = session.displayLabel
        )
        AutofillTransientSessionStore.remove(session.token)
        if (dataset == null) {
            setResult(RESULT_CANCELED)
        } else {
            val reply = Intent().apply {
                putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset)
            }
            setResult(RESULT_OK, reply)
        }
        finish()
    }

    override fun onDestroy() {
        if (isFinishing) {
            AutofillTransientSessionStore.remove(sessionToken)
        }
        super.onDestroy()
    }
}
