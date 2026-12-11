package com.example.feature.sitedata.engine

import com.example.feature.sitedata.model.CacheStorageEntry
import com.example.feature.sitedata.model.CookieEntry
import com.example.feature.sitedata.model.IndexedDbEntry
import com.example.feature.sitedata.model.ServiceWorkerEntry
import com.example.feature.sitedata.model.StorageKeyValueEntry
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi

data class LiveJsProbeSnapshot(
    val ok: Boolean = false,
    val localStorageEntries: List<StorageKeyValueEntry> = emptyList(),
    val localStorageCount: Int = 0,
    val localStorageBytes: Long = 0L,
    val sessionStorageEntries: List<StorageKeyValueEntry> = emptyList(),
    val sessionStorageCount: Int = 0,
    val sessionStorageBytes: Long = 0L,
    val indexedDbs: List<IndexedDbEntry> = emptyList(),
    val cacheBuckets: List<CacheStorageEntry> = emptyList(),
    val serviceWorkers: List<ServiceWorkerEntry> = emptyList(),
    val cookies: List<CookieEntry> = emptyList(),
    val estimatedUsageBytes: Long = 0L,
    val estimatedQuotaBytes: Long = 0L
)

@JsonClass(generateAdapter = true)
internal data class JsProbePayloadDto(
    val ok: Boolean = false,
    val local: JsStorageBucketDto? = null,
    val session: JsStorageBucketDto? = null,
    val indexedDb: List<JsIndexedDbDto> = emptyList(),
    val caches: List<JsCacheDto> = emptyList(),
    val serviceWorkers: List<JsServiceWorkerDto> = emptyList(),
    val cookies: List<JsCookieDto> = emptyList(),
    val estUsage: Long = 0L,
    val estQuota: Long = 0L
)

@JsonClass(generateAdapter = true)
internal data class JsStorageBucketDto(
    val count: Int = 0,
    val totalBytes: Long = 0L,
    val items: List<JsKvItemDto> = emptyList()
)

@JsonClass(generateAdapter = true)
internal data class JsKvItemDto(
    val k: String = "",
    val v: String = "",
    val b: Long = 0L
)

@JsonClass(generateAdapter = true)
internal data class JsIndexedDbDto(
    val name: String = "unnamed",
    val version: Int = 0
)

@JsonClass(generateAdapter = true)
internal data class JsCacheDto(
    val name: String = "default",
    val count: Int = 0
)

@JsonClass(generateAdapter = true)
internal data class JsServiceWorkerDto(
    val scope: String = "",
    val scriptUrl: String = ""
)

@JsonClass(generateAdapter = true)
internal data class JsCookieDto(
    val name: String = "",
    val valuePreview: String = "",
    val domain: String = "",
    val path: String = "/",
    val secure: Boolean = false
)

/**
 * Parses site storage inspection payloads delivered from GeckoView via
 * Orbit's Companion WebExtension (`content.js`).
 */
object OrbitSiteDataBridge {

    private val moshi: Moshi by lazy { Moshi.Builder().build() }
    private val payloadAdapter by lazy { moshi.adapter(JsProbePayloadDto::class.java) }

    fun parseInspectPayload(jsonStr: String): LiveJsProbeSnapshot {
        return runCatching {
            val dto = payloadAdapter.fromJson(jsonStr) ?: return LiveJsProbeSnapshot()
            LiveJsProbeSnapshot(
                ok = dto.ok,
                localStorageEntries = dto.local?.items.orEmpty().map {
                    StorageKeyValueEntry(key = it.k, valuePreview = it.v, sizeBytes = it.b)
                },
                localStorageCount = dto.local?.count ?: 0,
                localStorageBytes = dto.local?.totalBytes ?: 0L,
                sessionStorageEntries = dto.session?.items.orEmpty().map {
                    StorageKeyValueEntry(key = it.k, valuePreview = it.v, sizeBytes = it.b)
                },
                sessionStorageCount = dto.session?.count ?: 0,
                sessionStorageBytes = dto.session?.totalBytes ?: 0L,
                indexedDbs = dto.indexedDb.map {
                    IndexedDbEntry(name = it.name, version = it.version)
                },
                cacheBuckets = dto.caches.map {
                    CacheStorageEntry(name = it.name, itemCount = it.count)
                },
                serviceWorkers = dto.serviceWorkers.map {
                    ServiceWorkerEntry(scope = it.scope, scriptUrl = it.scriptUrl)
                },
                cookies = dto.cookies.mapNotNull {
                    it.name.trim().takeIf { name -> name.isNotEmpty() }?.let { cleanName ->
                        CookieEntry(
                            name = cleanName,
                            valuePreview = it.valuePreview,
                            domain = it.domain,
                            path = it.path.ifBlank { "/" },
                            isSecure = it.secure,
                            isHttpOnly = false
                        )
                    }
                },
                estimatedUsageBytes = dto.estUsage,
                estimatedQuotaBytes = dto.estQuota
            )
        }.getOrDefault(LiveJsProbeSnapshot())
    }
}
