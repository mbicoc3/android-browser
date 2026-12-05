package com.example.feature.passwords.autofill

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import androidx.annotation.RequiresApi
import com.example.OrbitApplication
import com.example.R
import com.example.feature.passwords.crypto.BrowserVaultKeyStore
import com.example.feature.passwords.model.VaultLockState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Android System [AutofillService] (API 26+) bridging external apps and supported browsers
 * to Orbit's encrypted Local Password Vault without exposing plaintext secrets when locked.
 */
@RequiresApi(Build.VERSION_CODES.O)
class OrbitAutofillService : AutofillService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.IO)

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null) {
            callback.onSuccess(null)
            return
        }

        val job = serviceScope.launch {
            try {
                val parsed = AssistStructureParser.parseStructure(structure, packageName)
                if (parsed == null || cancellationSignal.isCanceled) {
                    deliverFill(callback, cancellationSignal, null)
                    return@launch
                }

                val vaultRepo = (applicationContext as OrbitApplication).container.localVaultRepository
                val lookup = vaultRepo.resolveSystemAutofillState(parsed.lookupUrls)
                if (cancellationSignal.isCanceled) return@launch

                val response = OrbitAutofillPayloadBuilder.buildFillResponse(
                    context = this@OrbitAutofillService,
                    form = parsed,
                    lookup = lookup
                )
                deliverFill(callback, cancellationSignal, response)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                deliverFill(callback, cancellationSignal, null)
            }
        }

        cancellationSignal.setOnCancelListener {
            job.cancel()
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val structures = request.fillContexts.mapNotNull { it.structure }
        if (structures.isEmpty()) {
            callback.onSuccess()
            return
        }

        serviceScope.launch {
            try {
                val parsed = AssistStructureParser.parseForSave(structures, packageName)
                val password = parsed?.passwordValue
                if (parsed == null || password.isNullOrEmpty()) {
                    callback.onSuccess()
                    return@launch
                }

                val vaultRepo = (applicationContext as OrbitApplication).container.localVaultRepository
                val lookup = vaultRepo.resolveSystemAutofillState(parsed.lookupUrls)
                if (lookup.isNeverSave) {
                    callback.onSuccess()
                    return@launch
                }

                val requireAuth = BrowserVaultKeyStore.isRequireAuthForBrowserAutofill(applicationContext)
                val canSaveNow = (lookup.lockState == VaultLockState.UNLOCKED && !requireAuth) ||
                    lookup.canSilentlySaveOnSubmit

                if (canSaveNow) {
                    val saveRes = vaultRepo.saveOrUpdateCredentialFromBrowser(
                        existingId = null,
                        title = parsed.displayLabel,
                        websiteUrl = parsed.primarySaveUrl,
                        username = parsed.usernameValue,
                        password = password,
                        saveAsNew = false
                    )
                    if (saveRes.isSuccess) {
                        callback.onSuccess()
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        dispatchSaveAuthActivity(parsed, password, callback)
                    } else {
                        callback.onFailure(getString(R.string.autofill_save_error))
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    dispatchSaveAuthActivity(parsed, password, callback)
                } else {
                    callback.onFailure(getString(R.string.autofill_unlock_to_save))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                callback.onFailure(getString(R.string.autofill_save_error))
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun dispatchSaveAuthActivity(
        parsed: ParsedAutofillForm,
        password: String,
        callback: SaveCallback
    ) {
        val token = AutofillTransientSessionStore.createSaveSession(
            form = parsed,
            username = parsed.usernameValue.orEmpty(),
            password = password
        )
        val intent = Intent(this, AutofillAuthActivity::class.java).apply {
            putExtra(OrbitAutofillPayloadBuilder.EXTRA_SESSION_TOKEN, token)
        }
        val pi = PendingIntent.getActivity(
            this,
            SAVE_REQUEST_CODE_BASE + (token.hashCode() and 0x7FFF),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        callback.onSuccess(pi.intentSender)
    }

    private fun deliverFill(
        callback: FillCallback,
        cancellationSignal: CancellationSignal,
        response: FillResponse?
    ) {
        if (!cancellationSignal.isCanceled) {
            runCatching { callback.onSuccess(response) }
        }
    }

    override fun onDestroy() {
        serviceJob.cancel()
        super.onDestroy()
    }

    companion object {
        private const val SAVE_REQUEST_CODE_BASE = 82_000
    }
}
