package com.example.core.webengine

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.core.common.UrlUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

enum class SitePermissionType(
    val id: String,
    val label: String,
    val description: String,
    val defaultPolicy: SitePermissionDecision
) {
    LOCATION(
        id = "location",
        label = "Location",
        description = "Access approximate or precise GPS location",
        defaultPolicy = SitePermissionDecision.ASK
    ),
    CAMERA(
        id = "camera",
        label = "Camera",
        description = "Capture video or photos with your device camera",
        defaultPolicy = SitePermissionDecision.ASK
    ),
    MICROPHONE(
        id = "microphone",
        label = "Microphone",
        description = "Record audio with your device microphone",
        defaultPolicy = SitePermissionDecision.ASK
    ),
    NOTIFICATIONS(
        id = "notifications",
        label = "Notifications",
        description = "Show desktop-style alerts from this website",
        defaultPolicy = SitePermissionDecision.ASK
    ),
    PROTECTED_MEDIA(
        id = "protected_media",
        label = "Protected Media (DRM)",
        description = "Play DRM-protected audio and video content",
        defaultPolicy = SitePermissionDecision.ALLOW
    ),
    AUTOPLAY(
        id = "autoplay",
        label = "Autoplay Audio",
        description = "Allow videos and audio to play automatically with sound",
        defaultPolicy = SitePermissionDecision.ALLOW
    ),
    PERSISTENT_STORAGE(
        id = "persistent_storage",
        label = "Persistent Storage",
        description = "Keep offline site data without automatic eviction",
        defaultPolicy = SitePermissionDecision.ALLOW
    );

    fun requiredAndroidPermissions(): List<String> = when (this) {
        LOCATION -> listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        CAMERA -> listOf(Manifest.permission.CAMERA)
        MICROPHONE -> listOf(Manifest.permission.RECORD_AUDIO)
        NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyList()
        }
        PROTECTED_MEDIA, AUTOPLAY, PERSISTENT_STORAGE -> emptyList()
    }

    companion object {
        fun fromId(id: String?): SitePermissionType? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

enum class SitePermissionDecision(val id: String, val label: String) {
    ASK("ask", "Ask"),
    ALLOW("allow", "Allow"),
    BLOCK("block", "Block");

    companion object {
        fun fromId(id: String?): SitePermissionDecision? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

data class SitePermissionsSnapshot(
    val globalDefaults: Map<SitePermissionType, SitePermissionDecision> =
        SitePermissionType.entries.associateWith { it.defaultPolicy },
    val siteOverrides: Map<String, Map<SitePermissionType, SitePermissionDecision>> = emptyMap(),
    val privateSessionOverrides: Map<String, Map<SitePermissionType, SitePermissionDecision>> = emptyMap()
) {
    fun effectiveDefault(type: SitePermissionType): SitePermissionDecision =
        globalDefaults[type] ?: type.defaultPolicy

    fun explicitOverride(
        origin: String,
        type: SitePermissionType,
        isIncognito: Boolean = false
    ): SitePermissionDecision? {
        val normalized = UrlUtils.normalizeOrigin(origin) ?: return null
        if (isIncognito) {
            privateSessionOverrides[normalized]?.get(type)?.let { return it }
        }
        return siteOverrides[normalized]?.get(type)
    }

    fun resolveDecision(
        origin: String,
        type: SitePermissionType,
        isIncognito: Boolean = false
    ): SitePermissionDecision {
        val normalized = UrlUtils.normalizeOrigin(origin)
        if (normalized != null) {
            if (isIncognito) {
                privateSessionOverrides[normalized]?.get(type)?.let { return it }
            }
            siteOverrides[normalized]?.get(type)?.let { return it }
        }
        // In private tabs, never silently grant sensitive persistent/DRM permissions.
        if (isIncognito &&
            (type == SitePermissionType.PROTECTED_MEDIA || type == SitePermissionType.PERSISTENT_STORAGE)
        ) {
            return SitePermissionDecision.BLOCK
        }
        return effectiveDefault(type)
    }

    fun overridesForOrigin(origin: String): Map<SitePermissionType, SitePermissionDecision> {
        val normalized = UrlUtils.normalizeOrigin(origin) ?: return emptyMap()
        return siteOverrides[normalized].orEmpty()
    }
}

/**
 * Persistent (DataStore) per-site and global default permission manager with strict
 * incognito isolation (private tab decisions remain strictly in memory).
 */
class SitePermissionsStore internal constructor(
    private val dataStore: DataStore<Preferences>?,
    private val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val lock = Any()
    private val _state = MutableStateFlow(SitePermissionsSnapshot())
    val state: StateFlow<SitePermissionsSnapshot> = _state.asStateFlow()

    init {
        dataStore?.let { ds ->
            ioScope.launch {
                ds.data.collect { prefs ->
                    val parsedDefaults = parseDefaultsJson(prefs[KEY_DEFAULTS_JSON])
                    val parsedSites = parseSiteOverridesJson(prefs[KEY_SITES_JSON])
                    synchronized(lock) {
                        _state.value = _state.value.copy(
                            globalDefaults = parsedDefaults,
                            siteOverrides = parsedSites
                        )
                    }
                }
            }
        }
    }

    fun resolveDecision(
        urlOrOrigin: String?,
        type: SitePermissionType,
        isIncognito: Boolean
    ): SitePermissionDecision =
        _state.value.resolveDecision(urlOrOrigin.orEmpty(), type, isIncognito)

    fun setGlobalDefault(type: SitePermissionType, decision: SitePermissionDecision) {
        synchronized(lock) {
            val updated = _state.value.globalDefaults.toMutableMap()
            updated[type] = decision
            _state.value = _state.value.copy(globalDefaults = updated)
        }
        persistDefaults()
    }

    fun setSiteDecision(
        urlOrOrigin: String,
        type: SitePermissionType,
        decision: SitePermissionDecision?,
        isIncognito: Boolean = false
    ) {
        val normalized = UrlUtils.normalizeOrigin(urlOrOrigin) ?: return
        if (isIncognito) {
            synchronized(lock) {
                val nextPrivate = _state.value.privateSessionOverrides.toMutableMap()
                val originMap = nextPrivate[normalized]?.toMutableMap() ?: mutableMapOf()
                if (decision == null) originMap.remove(type) else originMap[type] = decision
                if (originMap.isEmpty()) nextPrivate.remove(normalized) else nextPrivate[normalized] = originMap
                _state.value = _state.value.copy(privateSessionOverrides = nextPrivate)
            }
            return
        }
        synchronized(lock) {
            val updated = _state.value.siteOverrides.toMutableMap()
            val originMap = updated[normalized]?.toMutableMap() ?: mutableMapOf()
            if (decision == null) originMap.remove(type) else originMap[type] = decision
            if (originMap.isEmpty()) updated.remove(normalized) else updated[normalized] = originMap
            _state.value = _state.value.copy(siteOverrides = updated)
        }
        persistSites()
    }

    fun resetSitePermissions(urlOrOrigin: String) {
        val normalized = UrlUtils.normalizeOrigin(urlOrOrigin) ?: return
        synchronized(lock) {
            val updated = _state.value.siteOverrides.toMutableMap()
            updated.remove(normalized)
            val nextPrivate = _state.value.privateSessionOverrides.toMutableMap()
            nextPrivate.remove(normalized)
            _state.value = _state.value.copy(
                siteOverrides = updated,
                privateSessionOverrides = nextPrivate
            )
        }
        persistSites()
    }

    fun resetAllSiteOverrides() {
        synchronized(lock) {
            _state.value = _state.value.copy(
                siteOverrides = emptyMap(),
                privateSessionOverrides = emptyMap()
            )
        }
        persistSites()
    }

    fun clearPrivateSessionOverrides() {
        synchronized(lock) {
            _state.value = _state.value.copy(privateSessionOverrides = emptyMap())
        }
    }

    private fun persistDefaults() {
        val ds = dataStore ?: return
        ioScope.launch {
            ds.edit { prefs ->
                val encoded = synchronized(lock) {
                    encodeDefaultsJson(_state.value.globalDefaults)
                }
                prefs[KEY_DEFAULTS_JSON] = encoded
            }
        }
    }

    private fun persistSites() {
        val ds = dataStore ?: return
        ioScope.launch {
            ds.edit { prefs ->
                val encoded = synchronized(lock) {
                    encodeSiteOverridesJson(_state.value.siteOverrides)
                }
                prefs[KEY_SITES_JSON] = encoded
            }
        }
    }

    companion object {
        private const val DATASTORE_FILE_NAME = "orbit_site_permissions"
        private val KEY_DEFAULTS_JSON = stringPreferencesKey("defaults_json")
        private val KEY_SITES_JSON = stringPreferencesKey("sites_json")
        private val storeInstances = ConcurrentHashMap<String, DataStore<Preferences>>()

        @Volatile
        private var instance: SitePermissionsStore? = null

        fun getInstance(context: Context): SitePermissionsStore {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: run {
                    val appContext = context.applicationContext
                    val file = appContext.preferencesDataStoreFile(DATASTORE_FILE_NAME)
                    val key = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
                    val ds = storeInstances.computeIfAbsent(key) {
                        PreferenceDataStoreFactory.create(produceFile = { file })
                    }
                    SitePermissionsStore(ds).also { instance = it }
                }
            }
        }

        internal fun encodeDefaultsJson(defaults: Map<SitePermissionType, SitePermissionDecision>): String {
            val json = JSONObject()
            defaults.forEach { (type, decision) -> json.put(type.id, decision.id) }
            return json.toString()
        }

        internal fun parseDefaultsJson(raw: String?): Map<SitePermissionType, SitePermissionDecision> {
            val result = SitePermissionType.entries.associateWith { it.defaultPolicy }.toMutableMap()
            if (raw.isNullOrBlank()) return result
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return result
            SitePermissionType.entries.forEach { type ->
                SitePermissionDecision.fromId(json.optString(type.id))?.let { result[type] = it }
            }
            return result
        }

        internal fun encodeSiteOverridesJson(
            sites: Map<String, Map<SitePermissionType, SitePermissionDecision>>
        ): String {
            val root = JSONObject()
            sites.forEach { (origin, entries) ->
                if (entries.isNotEmpty()) {
                    val child = JSONObject()
                    entries.forEach { (type, decision) -> child.put(type.id, decision.id) }
                    root.put(origin, child)
                }
            }
            return root.toString()
        }

        internal fun parseSiteOverridesJson(
            raw: String?
        ): Map<String, Map<SitePermissionType, SitePermissionDecision>> {
            if (raw.isNullOrBlank()) return emptyMap()
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
            val result = linkedMapOf<String, Map<SitePermissionType, SitePermissionDecision>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val origin = keys.next()
                val normalized = UrlUtils.normalizeOrigin(origin) ?: continue
                val child = root.optJSONObject(origin) ?: continue
                val map = mutableMapOf<SitePermissionType, SitePermissionDecision>()
                SitePermissionType.entries.forEach { type ->
                    if (child.has(type.id)) {
                        SitePermissionDecision.fromId(child.optString(type.id))?.let { map[type] = it }
                    }
                }
                if (map.isNotEmpty()) {
                    result[normalized] = map
                }
            }
            return result
        }
    }
}
