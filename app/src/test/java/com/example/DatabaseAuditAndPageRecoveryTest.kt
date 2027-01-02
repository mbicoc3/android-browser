package com.example

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import com.example.core.database.OrbitDatabase
import com.example.core.database.entity.BrowserTabEntity
import com.example.core.database.entity.SiteRecordEntity
import com.example.core.database.entity.TabGroupEntity
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.network.FaviconExtractor
import com.example.core.network.NetworkClientFactory
import com.example.core.webengine.GeckoSessionRuntimeSupport
import com.example.feature.bookmarks.repository.BookmarkRepository
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.history.repository.HistoryRepository
import com.example.feature.sandbox.model.SandboxPresets
import com.example.feature.sandbox.repository.SandboxRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DatabaseAuditAndPageRecoveryTest {

    private fun openInMemoryDb(context: Context): OrbitDatabase {
        val inlineExecutor = Executor { runnable -> runnable.run() }
        return Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(inlineExecutor)
            .setTransactionExecutor(inlineExecutor)
            .build()
    }

    @Test
    fun resolveNextLoadingState_ignoresTransientZeroWhileLoading() {
        assertEquals(true to 6, GeckoSessionRuntimeSupport.resolveNextLoadingState(true, 0, 0))
        assertEquals(true to 42, GeckoSessionRuntimeSupport.resolveNextLoadingState(true, 42, 0))
        assertEquals(true to 65, GeckoSessionRuntimeSupport.resolveNextLoadingState(true, 42, 65))
        assertEquals(false to 100, GeckoSessionRuntimeSupport.resolveNextLoadingState(true, 80, 100))
        assertEquals(false to 0, GeckoSessionRuntimeSupport.resolveNextLoadingState(false, 0, 0))
        assertEquals(true to 18, GeckoSessionRuntimeSupport.resolveNextLoadingState(false, 0, 18))
    }

    @Test
    fun shouldIgnoreFragmentOnlyPageStart_ignoresSettledHashChangesOnly() {
        assertTrue(
            GeckoSessionRuntimeSupport.shouldIgnoreFragmentOnlyPageStart(
                previousUrl = "https://aistudio.google.com/prompts/new_chat",
                nextUrl = "https://aistudio.google.com/prompts/new_chat#section-2",
                isErrorPage = false,
                lastLoadFailed = false,
                isCurrentlyLoading = false
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldIgnoreFragmentOnlyPageStart(
                previousUrl = "https://aistudio.google.com/prompts/new_chat",
                nextUrl = "https://aistudio.google.com/prompts/new_chat",
                isErrorPage = false,
                lastLoadFailed = false,
                isCurrentlyLoading = false
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldIgnoreFragmentOnlyPageStart(
                previousUrl = "https://aistudio.google.com/prompts/new_chat",
                nextUrl = "https://aistudio.google.com/prompts/other#top",
                isErrorPage = false,
                lastLoadFailed = false,
                isCurrentlyLoading = false
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldIgnoreFragmentOnlyPageStart(
                previousUrl = "https://aistudio.google.com/prompts/new_chat",
                nextUrl = "https://aistudio.google.com/prompts/new_chat#section-2",
                isErrorPage = false,
                lastLoadFailed = false,
                isCurrentlyLoading = true
            )
        )
    }

    @Test
    fun resolveEffectiveImeBottomPx_filtersPhantomOemInsetsAndStaleTarget() {
        // Phantom 52dp HyperOS bottom bar chin must never hide bottom chrome
        assertEquals(
            0,
            com.example.core.webengine.OrbitViewportMetrics.resolveEffectiveImeBottomPx(
                rawImePx = 0,
                rawImeTargetPx = 140,
                navBottomPx = 48,
                minKeyboardPx = 220,
                navMarginPx = 44,
                isTargetStale = false
            )
        )
        assertEquals(
            0,
            com.example.core.webengine.OrbitViewportMetrics.resolveEffectiveImeBottomPx(
                rawImePx = 140,
                rawImeTargetPx = 140,
                navBottomPx = 48,
                minKeyboardPx = 220,
                navMarginPx = 44,
                isTargetStale = false
            )
        )
        // Real keyboard opening uses target immediately for zero lag
        assertEquals(
            840,
            com.example.core.webengine.OrbitViewportMetrics.resolveEffectiveImeBottomPx(
                rawImePx = 120,
                rawImeTargetPx = 840,
                navBottomPx = 48,
                minKeyboardPx = 220,
                navMarginPx = 44,
                isTargetStale = false
            )
        )
        // Stuck full-height imeAnimationTarget with zero live IME recovers cleanly when marked stale
        assertEquals(
            0,
            com.example.core.webengine.OrbitViewportMetrics.resolveEffectiveImeBottomPx(
                rawImePx = 0,
                rawImeTargetPx = 840,
                navBottomPx = 48,
                minKeyboardPx = 220,
                navMarginPx = 44,
                isTargetStale = true
            )
        )
        // API 26-29 / non-animated live IME fallback works when target is 0
        assertEquals(
            780,
            com.example.core.webengine.OrbitViewportMetrics.resolveEffectiveImeBottomPx(
                rawImePx = 780,
                rawImeTargetPx = 0,
                navBottomPx = 48,
                minKeyboardPx = 220,
                navMarginPx = 44,
                isTargetStale = false
            )
        )
    }

    @Test
    fun resolveLiveImeBottomPx_tracksLiveInsetAndFiltersPhantomOemChin() {
        val metrics = com.example.core.webengine.OrbitViewportMetrics
        // Frame 0 and phantom 52dp OEM chin remain 0 so bottom chrome/resume pill don't jump
        assertEquals(0, metrics.resolveLiveImeBottomPx(rawImePx = 0, navBottomPx = 48, minKeyboardPx = 220, navMarginPx = 44))
        assertEquals(0, metrics.resolveLiveImeBottomPx(rawImePx = 140, navBottomPx = 48, minKeyboardPx = 220, navMarginPx = 44))
        // Negative/invalid inset clamps safely to 0
        assertEquals(0, metrics.resolveLiveImeBottomPx(rawImePx = -12, navBottomPx = 48, minKeyboardPx = 220, navMarginPx = 44))
        // Live IME animation tracks smoothly once past the threshold (no instant jump to final target)
        assertEquals(260, metrics.resolveLiveImeBottomPx(rawImePx = 260, navBottomPx = 48, minKeyboardPx = 220, navMarginPx = 44))
        assertEquals(540, metrics.resolveLiveImeBottomPx(rawImePx = 540, navBottomPx = 48, minKeyboardPx = 220, navMarginPx = 44))
        assertEquals(840, metrics.resolveLiveImeBottomPx(rawImePx = 840, navBottomPx = 48, minKeyboardPx = 220, navMarginPx = 44))
        // Tall navigation bar raises threshold accordingly
        assertEquals(0, metrics.resolveLiveImeBottomPx(rawImePx = 240, navBottomPx = 220, minKeyboardPx = 220, navMarginPx = 44))
        assertEquals(280, metrics.resolveLiveImeBottomPx(rawImePx = 280, navBottomPx = 220, minKeyboardPx = 220, navMarginPx = 44))
    }

    @Test
    fun browserWebCallbackHandler_stalledLoadWatchdogClearsStuckSpinner() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openInMemoryDb(context)
        try {
            val okHttp = NetworkClientFactory.createOkHttpClient()
            val moshi = NetworkClientFactory.createMoshi()
            val prefs = BrowserPreferencesDataStore(context)
            val repo = BrowserRepository(
                appContext = context,
                tabDao = db.browserTabDao(),
                speedDialDao = db.speedDialDao(),
                siteRecordDao = db.siteRecordDao(),
                bookmarkRepository = BookmarkRepository(db.bookmarkDao()),
                historyRepository = HistoryRepository(db.historyDao()),
                downloadRepository = DownloadRepository(
                    appContext = context,
                    downloadDao = db.downloadDao(),
                    workManager = WorkManager.getInstance(context),
                    preferencesDataStore = prefs
                ),
                preferencesDataStore = prefs,
                suggestionApi = NetworkClientFactory.createSearchSuggestionApi(okHttp, moshi),
                faviconExtractor = FaviconExtractor(okHttp),
                tabGroupDao = db.tabGroupDao(),
                runInTransaction = { block -> db.withTransaction { block() } }
            )
            val state = kotlinx.coroutines.flow.MutableStateFlow(
                com.example.feature.browser.model.BrowserUiState(
                    tabs = listOf(
                        com.example.feature.browser.model.BrowserTabModel(
                            id = "stuck-tab",
                            title = "AI Studio",
                            url = "https://aistudio.google.com/",
                            isLoading = true,
                            progress = 8
                        )
                    ),
                    activeTabId = "stuck-tab"
                )
            )
            val handler = com.example.feature.browser.viewmodel.BrowserWebCallbackHandler(
                scope = this,
                uiState = state,
                repository = repo,
                persistTabById = {}
            )
            handler.armLoadingWatchdog("stuck-tab", timeoutMs = 40L)
            kotlinx.coroutines.delay(120L)
            val updated = state.value.tabs.first()
            assertFalse("Expected stalled loading flag to clear automatically", updated.isLoading)
            assertEquals(100, updated.progress)
        } finally {
            db.close()
        }
    }

    @Test
    fun shouldRefreshSurfaceOnForeground_triggersOnlyWhenAttachedAndStale() {
        assertTrue(
            GeckoSessionRuntimeSupport.shouldRefreshSurfaceOnForeground(
                isAppForeground = true,
                isViewAttached = true,
                hasCompositedSinceAttach = false,
                needsDisplayRebind = false
            )
        )
        assertTrue(
            GeckoSessionRuntimeSupport.shouldRefreshSurfaceOnForeground(
                isAppForeground = true,
                isViewAttached = true,
                hasCompositedSinceAttach = true,
                needsDisplayRebind = true
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldRefreshSurfaceOnForeground(
                isAppForeground = false,
                isViewAttached = true,
                hasCompositedSinceAttach = false,
                needsDisplayRebind = true
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldRefreshSurfaceOnForeground(
                isAppForeground = true,
                isViewAttached = false,
                hasCompositedSinceAttach = false,
                needsDisplayRebind = true
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldRefreshSurfaceOnForeground(
                isAppForeground = true,
                isViewAttached = true,
                hasCompositedSinceAttach = true,
                needsDisplayRebind = false
            )
        )
    }

    @Test
    fun deleteTabGroup_atomicallyUngroupsMemberTabsAndDeletesGroup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openInMemoryDb(context)
        try {
            val okHttp = NetworkClientFactory.createOkHttpClient()
            val moshi = NetworkClientFactory.createMoshi()
            val prefs = BrowserPreferencesDataStore(context)
            val repo = BrowserRepository(
                appContext = context,
                tabDao = db.browserTabDao(),
                speedDialDao = db.speedDialDao(),
                siteRecordDao = db.siteRecordDao(),
                bookmarkRepository = BookmarkRepository(db.bookmarkDao()),
                historyRepository = HistoryRepository(db.historyDao()),
                downloadRepository = DownloadRepository(
                    appContext = context,
                    downloadDao = db.downloadDao(),
                    workManager = WorkManager.getInstance(context),
                    preferencesDataStore = prefs
                ),
                preferencesDataStore = prefs,
                suggestionApi = NetworkClientFactory.createSearchSuggestionApi(okHttp, moshi),
                faviconExtractor = FaviconExtractor(okHttp),
                tabGroupDao = db.tabGroupDao(),
                runInTransaction = { block -> db.withTransaction { block() } }
            )

            db.tabGroupDao().upsertGroup(
                TabGroupEntity(id = "grp-1", title = "Work", colorHex = 0xFF3366FFL, position = 0)
            )
            db.browserTabDao().upsertAll(
                listOf(
                    BrowserTabEntity(id = "t1", title = "A", url = "https://a.example", groupId = "grp-1", position = 0),
                    BrowserTabEntity(id = "t2", title = "B", url = "https://b.example", groupId = "grp-1", position = 1),
                    BrowserTabEntity(id = "t3", title = "C", url = "https://c.example", groupId = "grp-2", position = 2)
                )
            )

            repo.deleteTabGroup("grp-1")

            assertTrue(db.tabGroupDao().getAllSnapshot().none { it.id == "grp-1" })
            val tabs = db.browserTabDao().getStandardTabsSnapshot().associateBy { it.id }
            assertEquals(3, tabs.size)
            assertNull(tabs["t1"]?.groupId)
            assertNull(tabs["t2"]?.groupId)
            assertEquals("grp-2", tabs["t3"]?.groupId)
        } finally {
            db.close()
        }
    }

    @Test
    fun deleteSandbox_atomicallyDeletesSandboxAndItsTabsOnly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openInMemoryDb(context)
        try {
            val repo = SandboxRepository(
                appContext = context,
                sandboxDao = db.sandboxDao(),
                browserTabDao = db.browserTabDao(),
                runInTransaction = { block -> db.withTransaction { block() } }
            )
            val sandbox = repo.createSandbox(
                name = "Test Box",
                rawSiteUrl = "https://example.com",
                colorHex = SandboxPresets.colors.first().colorHex,
                iconKey = "work",
                keepLongTerm = true
            )
            db.browserTabDao().upsertAll(
                listOf(
                    BrowserTabEntity(id = "sb-tab", title = "SB", url = "https://example.com", sandboxId = sandbox.id, position = 0),
                    BrowserTabEntity(id = "norm-tab", title = "Normal", url = "https://news.example", sandboxId = null, position = 1)
                )
            )

            repo.deleteSandbox(sandbox.id)

            assertNull(db.sandboxDao().getById(sandbox.id))
            val remaining = db.browserTabDao().getStandardTabsSnapshot()
            assertEquals(listOf("norm-tab"), remaining.map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun siteRecordDao_upsertAllInsertsAndUpdatesBatchedRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = openInMemoryDb(context)
        try {
            val dao = db.siteRecordDao()
            dao.upsertAll(
                listOf(
                    SiteRecordEntity(origin = "https://one.test", host = "one.test", title = "One", cookieCount = 2),
                    SiteRecordEntity(origin = "https://two.test", host = "two.test", title = "Two", localStorageCount = 3)
                )
            )
            dao.upsertAll(
                listOf(
                    SiteRecordEntity(origin = "https://one.test", host = "one.test", title = "One Updated", cookieCount = 9),
                    SiteRecordEntity(origin = "https://three.test", host = "three.test", title = "Three", indexedDbCount = 1)
                )
            )

            val one = dao.getByOrigin("https://one.test")
            val two = dao.getByOrigin("https://two.test")
            val three = dao.getByOrigin("https://three.test")
            assertNotNull(one)
            assertEquals("One Updated", one!!.title)
            assertEquals(9, one.cookieCount)
            assertEquals(3, two?.localStorageCount)
            assertEquals(1, three?.indexedDbCount)
        } finally {
            db.close()
        }
    }
}
