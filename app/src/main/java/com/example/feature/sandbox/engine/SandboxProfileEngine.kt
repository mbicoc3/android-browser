package com.example.feature.sandbox.engine

import android.content.Context
import com.example.core.webengine.GeckoRuntimeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Engine bridge over Mozilla GeckoView's isolated session contexts (`GeckoSessionSettings.contextId`).
 * Each named sandbox maps to a persistent Gecko storage partition (cookies, localStorage,
 * sessionStorage, IndexedDB, cache, and service workers) isolated from regular and Incognito tabs.
 */
object SandboxProfileEngine {

    fun isMultiProfileSupported(): Boolean = true

    fun ensureProfileReady(profileName: String): Boolean = profileName.isNotBlank()

    suspend fun clearProfileBrowsingData(context: Context, profileName: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (profileName.isBlank()) return@withContext false
            runCatching {
                val controller = GeckoRuntimeManager.storageControllerOrNull()
                    ?: return@withContext true
                controller.clearDataForSessionContext(profileName)
                true
            }.getOrDefault(false)
        }

    suspend fun deleteEngineProfile(context: Context, profileName: String): Boolean =
        clearProfileBrowsingData(context, profileName)
}
