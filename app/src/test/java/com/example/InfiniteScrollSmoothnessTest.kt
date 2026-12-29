package com.example

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.network.FaviconExtractor
import com.example.core.network.NetworkClientFactory
import com.example.core.webengine.OrbitGeckoContainer
import com.example.core.webengine.OrbitGeckoScrollController
import com.example.feature.bookmarks.repository.BookmarkRepository
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.BrowserUiState
import com.example.feature.browser.repository.BrowserRepository
import com.example.feature.browser.viewmodel.BrowserWebCallbackHandler
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.history.repository.HistoryRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class InfiniteScrollSmoothnessTest {

    private fun openInMemoryDb(context: Context): OrbitDatabase {
        val inlineExecutor = Executor { runnable -> runnable.run() }
        return Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(inlineExecutor)
            .setTransactionExecutor(inlineExecutor)
            .build()
    }

    @Test
    fun scrollController_capsTouchDetailMoveQueriesAndClearsOnAxisLockOrTermination() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        val controller = OrbitGeckoScrollController(context).apply {
            scrollToHideEnabled = true
        }

        // Before down, no move detail query should run
        assertFalse(controller.needsTouchDetailCheck())

        // On down, allow at most 1 unresolved ACTION_MOVE query
        controller.onDown(rawY = 400f, currentScrollY = 100)
        assertTrue(controller.needsTouchDetailCheck())
        assertFalse(controller.needsTouchDetailCheck())
        assertFalse(controller.needsTouchDetailCheck())

        // New gesture resets allowance, vertical axis lock disables further detail queries
        controller.onDown(rawY = 400f, currentScrollY = 100)
        controller.onMove(rawY = 400f - (touchSlop + 12f), totalDx = 0f, totalDy = -(touchSlop + 12f), scrollY = 100)
        assertFalse(controller.needsTouchDetailCheck())

        // Multi-touch clears detail query allowance
        controller.onDown(rawY = 400f, currentScrollY = 100)
        controller.onPointerDown()
        assertFalse(controller.needsTouchDetailCheck())

        // Gesture finish clears detail query allowance
        controller.onDown(rawY = 400f, currentScrollY = 100)
        val now = SystemClock.uptimeMillis()
        val up = MotionEvent.obtain(now, now + 16L, MotionEvent.ACTION_UP, 100f, 380f, 0)
        controller.onFinishGesture(up, scrollY = 100, velocityY = 0f, isCancelled = false)
        up.recycle()
        assertFalse(controller.needsTouchDetailCheck())

        // Pull handoff and resetAll also disable detail queries
        controller.onDown(rawY = 400f, currentScrollY = 0)
        controller.onPullHandoff(rawY = 400f)
        assertFalse(controller.needsTouchDetailCheck())

        controller.onDown(rawY = 400f, currentScrollY = 0)
        controller.resetAll()
        assertFalse(controller.needsTouchDetailCheck())
    }

    @Test
    fun dynamicClipping_dispatchesEndpointsImmediatelyAndThrottlesMicroSteps() {
        val maxToolbar = 180
        val minStep = 48

        // First call always dispatches
        assertTrue(
            OrbitGeckoContainer.shouldDispatchDynamicClipping(
                requestedClippingPx = -10,
                appliedClippingPx = Int.MIN_VALUE,
                maxToolbarHeightPx = maxToolbar,
                minStepPx = minStep
            )
        )
        // Identical value skipped
        assertFalse(
            OrbitGeckoContainer.shouldDispatchDynamicClipping(
                requestedClippingPx = -48,
                appliedClippingPx = -48,
                maxToolbarHeightPx = maxToolbar,
                minStepPx = minStep
            )
        )
        // Tiny mid-scroll deltas suppressed
        assertFalse(
            OrbitGeckoContainer.shouldDispatchDynamicClipping(
                requestedClippingPx = -12,
                appliedClippingPx = 0,
                maxToolbarHeightPx = maxToolbar,
                minStepPx = minStep
            )
        )
        assertFalse(
            OrbitGeckoContainer.shouldDispatchDynamicClipping(
                requestedClippingPx = -70,
                appliedClippingPx = -48,
                maxToolbarHeightPx = maxToolbar,
                minStepPx = minStep
            )
        )
        // Step >= minStepPx dispatches
        assertTrue(
            OrbitGeckoContainer.shouldDispatchDynamicClipping(
                requestedClippingPx = -48,
                appliedClippingPx = 0,
                maxToolbarHeightPx = maxToolbar,
                minStepPx = minStep
            )
        )
        // Settled endpoints always dispatch immediately regardless of small delta
        assertTrue(
            OrbitGeckoContainer.shouldDispatchDynamicClipping(
                requestedClippingPx = 0,
                appliedClippingPx = -4,
                maxToolbarHeightPx = maxToolbar,
                minStepPx = minStep
            )
        )
        assertTrue(
            OrbitGeckoContainer.shouldDispatchDynamicClipping(
                requestedClippingPx = -maxToolbar,
                appliedClippingPx = -(maxToolbar - 4),
                maxToolbarHeightPx = maxToolbar,
                minStepPx = minStep
            )
        )
    }

    @Test
    fun callbackHandler_coalescesRapidTrackerBlocksIntoSingleStateUpdate() = runBlocking {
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
            val state = MutableStateFlow(
                BrowserUiState(
                    tabs = listOf(
                        BrowserTabModel(
                            id = "pin-tab",
                            title = "Pinterest",
                            url = "https://www.pinterest.com/",
                            blockedTrackersCount = 0
                        )
                    ),
                    activeTabId = "pin-tab"
                )
            )
            var emissions = 0
            val collectorJob = launch {
                state.collect { emissions++ }
            }
            val handler = BrowserWebCallbackHandler(
                scope = this,
                uiState = state,
                repository = repo,
                persistTabById = {}
            )

            // Wait for initial StateFlow emission
            delay(20L)
            val baselineEmissions = emissions

            // Burst of tracker blocks mimicking infinite-scroll pin feed
            repeat(5) { handler.onTrackerBlocked("pin-tab") }
            handler.onTrackerBlockedBatch("pin-tab", 7)

            // Before flush window, state should not thrash
            assertEquals(0, state.value.tabs.first().blockedTrackersCount)

            // After flush window, all 12 blocks land in a single emission
            delay(BrowserWebCallbackHandler.TRACKER_BLOCK_FLUSH_DELAY_MS + 100L)
            assertEquals(12, state.value.tabs.first().blockedTrackersCount)
            assertEquals(baselineEmissions + 1, emissions)

            // Pending counts are discarded when a new page starts
            handler.onTrackerBlockedBatch("pin-tab", 4)
            handler.onPageStarted("pin-tab", "https://www.pinterest.com/ideas/")
            delay(BrowserWebCallbackHandler.TRACKER_BLOCK_FLUSH_DELAY_MS + 80L)
            assertEquals(0, state.value.tabs.first().blockedTrackersCount)

            collectorJob.cancel()
        } finally {
            db.close()
        }
    }

    @Test
    fun scrollController_defersPullDuringTouchDetailGraceWindow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        val controller = OrbitGeckoScrollController(context).apply {
            scrollToHideEnabled = true
        }

        controller.onDown(rawY = 300f, currentScrollY = 0, eventTimeMs = 1_000L)
        // Inside 65ms grace with moderate downward drag -> defer pull so inner scrollers can answer
        assertTrue(controller.shouldDeferPullForTouchDetail(eventTimeMs = 1_020L, totalDy = touchSlop * 2.5f, touchSlopPx = touchSlop))
        // After 65ms grace elapsed -> allow pull
        assertFalse(controller.shouldDeferPullForTouchDetail(eventTimeMs = 1_065L, totalDy = touchSlop * 2.5f, touchSlopPx = touchSlop))
        // Very strong deliberate yank overrides grace immediately
        assertFalse(controller.shouldDeferPullForTouchDetail(eventTimeMs = 1_010L, totalDy = touchSlop * 4.5f, touchSlopPx = touchSlop))
        // Clearing pending state via axis lock or pull handoff stops deferring
        controller.onPullHandoff(rawY = 340f)
        assertFalse(controller.shouldDeferPullForTouchDetail(eventTimeMs = 1_010L, totalDy = touchSlop * 2.5f, touchSlopPx = touchSlop))
    }
}
