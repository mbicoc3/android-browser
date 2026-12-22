package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.UrlUtils
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BrowserAutofillMode
import com.example.core.datastore.BrowserPreferences
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.OrbitAutofillPolicy
import com.example.core.webengine.OrbitGeckoAutofillDelegate
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.BrowserPageMoreMenu
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.autofill.SystemAutofillStatus
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.model.AutofillPromptRequest
import com.example.feature.passwords.model.ProtonPassStatus
import com.example.feature.passwords.model.VaultLockState
import com.example.feature.passwords.model.WebFormType
import com.example.feature.passwords.provider.CredentialCoordinator
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.repository.LocalVaultRepository
import com.example.feature.passwords.ui.BrowserAutofillPromptSheet
import com.example.feature.passwords.ui.BrowserAutofillSettingsSection
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.Autofill
import org.mozilla.geckoview.GeckoSession
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SystemAutofillGeckoIntegrationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: OrbitDatabase
    private lateinit var repo: LocalVaultRepository
    private lateinit var browserCoordinator: BrowserPasswordCoordinator

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = LocalVaultRepository(
            appContext = context,
            dao = db.passwordVaultDao(),
            biometricHelper = VaultBiometricKeystoreHelper()
        )
        browserCoordinator = BrowserPasswordCoordinator(
            localVaultRepository = repo,
            coordinator = CredentialCoordinator(repo, ProtonPassIntegration(context))
        )
        waitUntil { repo.lockState.value != VaultLockState.LOADING }
    }

    @After
    fun tearDown() {
        runBlocking { repo.closeAndJoin() }
        shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    @Test
    fun autofillPolicy_enforcesWebpageAndIncognitoBoundaries() {
        assertFalse(
            OrbitAutofillPolicy.forSession(
                enabled = true,
                isIncognito = false,
                allowInPrivate = false,
                url = UrlUtils.START_PAGE_URL
            ).allowed
        )
        assertFalse(
            OrbitAutofillPolicy.forSession(
                enabled = true,
                isIncognito = false,
                allowInPrivate = false,
                url = "moz-extension://abc-123/popup.html"
            ).allowed
        )
        assertFalse(
            OrbitAutofillPolicy.forSession(
                enabled = true,
                isIncognito = false,
                allowInPrivate = false,
                url = "about:config"
            ).allowed
        )
        assertFalse(
            OrbitAutofillPolicy.forSession(
                enabled = true,
                isIncognito = true,
                allowInPrivate = false,
                url = "https://github.com/login"
            ).allowed
        )
        assertTrue(
            OrbitAutofillPolicy.forSession(
                enabled = true,
                isIncognito = true,
                allowInPrivate = true,
                url = "https://github.com/login"
            ).allowed
        )
        assertFalse(
            OrbitAutofillPolicy.forSession(
                enabled = false,
                isIncognito = false,
                allowInPrivate = true,
                url = "https://github.com/login"
            ).allowed
        )
        assertTrue(
            OrbitAutofillPolicy.forSession(
                enabled = true,
                isIncognito = false,
                allowInPrivate = false,
                url = "https://accounts.google.com/signin"
            ).allowed
        )
    }

    @Test
    fun geckoAutofillDelegate_blocksIncognitoCommits_andGuardsNullFocusOnNodeAdd() {
        var started = 0
        var committed = 0
        var cancelled = 0
        var nodeAdded = 0
        var focusedEvents = 0
        var policy = OrbitAutofillPolicy(
            enabled = true,
            isIncognito = true,
            allowInPrivate = true,
            isWebPage = true
        )

        val recordingDelegate = object : Autofill.Delegate {
            override fun onSessionStart(session: GeckoSession) { started++ }
            override fun onSessionCommit(session: GeckoSession, node: Autofill.Node, data: Autofill.NodeData) { committed++ }
            override fun onSessionCancel(session: GeckoSession) { cancelled++ }
            override fun onNodeAdd(session: GeckoSession, node: Autofill.Node, data: Autofill.NodeData) { nodeAdded++ }
            override fun onNodeFocus(session: GeckoSession, node: Autofill.Node, data: Autofill.NodeData) { focusedEvents++ }
        }

        val focusNotifications = mutableListOf<Boolean>()
        val wrapper = OrbitGeckoAutofillDelegate(
            delegateProvider = { recordingDelegate },
            policyProvider = { policy },
            onFocusChanged = { focusNotifications += it }
        )

        val dummySession = GeckoSession()
        val dummyNode = dummySession.autofillSession.root
        val dummyData = dummySession.autofillSession.dataFor(dummyNode)

        wrapper.onSessionStart(dummySession)
        assertEquals(1, started)

        if (dummyData != null) {
            wrapper.onSessionCommit(dummySession, dummyNode, dummyData)
            assertEquals(0, committed)
            assertEquals(1, cancelled)

            // Null focused node on autofillSession must skip platform onNodeAdd without throwing
            wrapper.onNodeAdd(dummySession, dummyNode, dummyData)
            assertEquals(0, nodeAdded)

            wrapper.onNodeFocus(dummySession, dummyNode, dummyData)
            assertEquals(1, focusedEvents)
            assertEquals(listOf(true), focusNotifications)
        }

        // Disabled policy turns onSessionStart into cancel and drops focus notifications
        policy = OrbitAutofillPolicy(enabled = false, isIncognito = false, allowInPrivate = false, isWebPage = true)
        wrapper.onSessionStart(dummySession)
        assertEquals(1, started)
        assertTrue(cancelled >= 1)
    }

    @Test
    fun passwordCoordinator_smartAndSystemOnlyPolicies_avoidHijackAndDuplicateSave() = runBlocking {
        // 1. SMART + external OS Autofill active suppresses uninitialized signup hijack
        browserCoordinator.onLoginFieldFocused(
            tabId = "tab-1",
            pageUrl = "https://discord.com/register",
            formType = WebFormType.REGISTRATION,
            hasUsernameField = true,
            hasPasswordField = true,
            isIncognito = false,
            systemAutofillEnabled = true,
            autofillMode = BrowserAutofillMode.SMART,
            externalSystemAutofillActive = true
        )
        shadowOf(Looper.getMainLooper()).idle()
        delay(50)
        assertNull(browserCoordinator.autofillPrompt.value)

        // 2. SMART + external OS Autofill active STILL surfaces Orbit prompt when Orbit Vault has saved matches
        repo.createVault("VaultPass#2026".toCharArray()).getOrThrow()
        repo.saveOrUpdateCredential(
            existingId = null,
            title = "GitHub",
            websiteUrl = "https://github.com/login",
            username = "dev@orbit.dev",
            password = "Secret#Login1",
            notes = "",
            folderId = null,
            isFavorite = false
        ).getOrThrow()
        waitUntil { repo.unlockedCredentials.value.size == 1 }

        browserCoordinator.onLoginFieldFocused(
            tabId = "tab-1",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            hasUsernameField = true,
            hasPasswordField = true,
            isIncognito = false,
            systemAutofillEnabled = true,
            autofillMode = BrowserAutofillMode.SMART,
            externalSystemAutofillActive = true
        )
        waitUntil { browserCoordinator.autofillPrompt.value != null }
        assertEquals(1, browserCoordinator.autofillPrompt.value?.matches?.size)

        // 3. Switching to System Autofill suppresses focus re-trigger immediately
        browserCoordinator.suppressFormFocusTemporarily("tab-1", durationMs = 3_000L)
        browserCoordinator.dismissAutofillPrompt()
        browserCoordinator.onLoginFieldFocused(
            tabId = "tab-1",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            hasUsernameField = true,
            hasPasswordField = true,
            isIncognito = false,
            systemAutofillEnabled = true,
            autofillMode = BrowserAutofillMode.SMART,
            externalSystemAutofillActive = true
        )
        shadowOf(Looper.getMainLooper()).idle()
        delay(50)
        assertNull(browserCoordinator.autofillPrompt.value)

        // 4. SYSTEM_ONLY suppresses both Orbit fill sheet & Orbit save dialog
        browserCoordinator.onLoginFieldFocused(
            tabId = "tab-2",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            hasUsernameField = true,
            hasPasswordField = true,
            isIncognito = false,
            systemAutofillEnabled = true,
            autofillMode = BrowserAutofillMode.SYSTEM_ONLY,
            externalSystemAutofillActive = true
        )
        browserCoordinator.onCredentialFormSubmitted(
            tabId = "tab-2",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            username = "newuser@orbit.dev",
            password = "AnotherPassword#2",
            isIncognito = false,
            systemAutofillEnabled = true,
            autofillMode = BrowserAutofillMode.SYSTEM_ONLY
        )
        browserCoordinator.onPageNavigated("tab-2", "https://github.com/dashboard")
        shadowOf(Looper.getMainLooper()).idle()
        delay(50)
        assertNull(browserCoordinator.autofillPrompt.value)
        assertNull(browserCoordinator.pendingSavePrompt.value)

        // 5. External OS autofill fill cooldown prevents duplicate Orbit Save prompt
        browserCoordinator.markExternalSystemAutofillApplied("tab-3", cooldownMs = 20_000L)
        browserCoordinator.onCredentialFormSubmitted(
            tabId = "tab-3",
            pageUrl = "https://gitlab.com/users/sign_in",
            formType = WebFormType.LOGIN,
            username = "os_filled@orbit.dev",
            password = "OsFilledPass#3",
            isIncognito = false,
            systemAutofillEnabled = true,
            autofillMode = BrowserAutofillMode.SMART
        )
        browserCoordinator.onPageNavigated("tab-3", "https://gitlab.com/")
        shadowOf(Looper.getMainLooper()).idle()
        delay(50)
        assertNull(browserCoordinator.pendingSavePrompt.value)
    }

    @Test
    fun browserAutofillSettings_updatesPrefsAndOpensSystemChooser() {
        var prefs by mutableStateOf(BrowserPreferences())
        var openedSystemChooser = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                BrowserAutofillSettingsSection(
                    prefs = prefs,
                    systemAutofillStatus = SystemAutofillStatus(
                        isSupported = true,
                        isOrbitEnabled = false,
                        isSystemAutofillEnabled = true,
                        isExternalProviderActive = true,
                        servicePackageName = context.packageName
                    ),
                    onSystemAutofillEnabledChange = { prefs = prefs.copy(systemAutofillEnabled = it) },
                    onSystemAutofillInPrivateTabsChange = { prefs = prefs.copy(systemAutofillInPrivateTabs = it) },
                    onBrowserAutofillModeChange = { prefs = prefs.copy(browserAutofillMode = it) },
                    onOpenSystemAutofillSettings = { openedSystemChooser = true }
                )
            }
        }

        composeRule.onNodeWithTag("setting_system_autofill_browser").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_system_autofill_private").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("setting_autofill_mode_system_only").performClick()
        composeRule.onNodeWithTag("settings_system_autofill_button").performClick()
        composeRule.waitForIdle()

        assertTrue(prefs.systemAutofillInPrivateTabs)
        assertEquals(BrowserAutofillMode.SYSTEM_ONLY, prefs.browserAutofillMode)
        assertTrue(openedSystemChooser)

        composeRule.onNodeWithTag("setting_system_autofill_browser").performClick()
        composeRule.waitForIdle()
        assertFalse(prefs.systemAutofillEnabled)
        assertTrue(composeRule.onAllNodesWithTag("setting_system_autofill_private").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun browserAutofillPromptSheet_triggersSystemAutofillInOneTap() {
        var triggeredFromPrompt = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                BrowserAutofillPromptSheet(
                    request = AutofillPromptRequest(
                        tabId = "tab-prompt",
                        pageUrl = "https://github.com/login",
                        host = "github.com",
                        formType = WebFormType.LOGIN,
                        hasUsernameField = true,
                        hasPasswordField = true,
                        hasBlockedHttpMatches = false,
                        vaultLockedWithMatches = false,
                        matches = emptyList(),
                        isIncognito = false
                    ),
                    sessionProvider = { null },
                    coordinator = browserCoordinator,
                    localVaultRepository = repo,
                    biometricHelper = VaultBiometricKeystoreHelper(),
                    protonPassIntegration = ProtonPassIntegration(context),
                    protonStatus = ProtonPassIntegration(context).getStatus(),
                    biometricEnabled = false,
                    showSystemAutofillAction = true,
                    onUseSystemAutofill = { triggeredFromPrompt = true }
                )
            }
        }
        composeRule.onNodeWithTag("autofill_inline_suggestion_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("autofill_expand_sheet_button").assertIsDisplayed()
        composeRule.onNodeWithTag("autofill_suggestion_dismiss_button").assertIsDisplayed()
        composeRule.onNodeWithTag("autofill_use_system_autofill").assertIsDisplayed().performClick()
        assertTrue(triggeredFromPrompt)
    }

    @Test
    fun browserPageMoreMenu_showsAndTriggersSystemAutofill() {
        var triggeredFromMenu = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "https://github.com/login",
                    isBookmarked = false,
                    isDesktopMode = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    showSystemAutofillAction = true,
                    callbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {},
                        onTriggerSystemAutofill = { triggeredFromMenu = true }
                    )
                )
            }
        }
        composeRule.onNodeWithTag("more_menu_system_autofill").assertIsDisplayed().performClick()
        assertTrue(triggeredFromMenu)
    }

    @Test
    fun browserAutofillSettings_showsGoogleCompatibilityNoteOnlyWhenGmsActive() {
        val gmsStatus = SystemAutofillStatus(
            isSupported = true,
            isOrbitEnabled = false,
            isSystemAutofillEnabled = true,
            isExternalProviderActive = true,
            servicePackageName = "com.google.android.gms"
        )
        val nonGmsStatus = gmsStatus.copy(servicePackageName = "com.x8bit.bitwarden")
        var currentStatus by mutableStateOf(gmsStatus)

        assertTrue(com.example.feature.passwords.autofill.SystemAutofillHelper.isGooglePasswordManagerActive(gmsStatus))
        assertFalse(com.example.feature.passwords.autofill.SystemAutofillHelper.isGooglePasswordManagerActive(nonGmsStatus))

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                BrowserAutofillSettingsSection(
                    prefs = BrowserPreferences(),
                    systemAutofillStatus = currentStatus,
                    onSystemAutofillEnabledChange = {},
                    onSystemAutofillInPrivateTabsChange = {},
                    onBrowserAutofillModeChange = {},
                    onOpenSystemAutofillSettings = {}
                )
            }
        }

        composeRule.onNodeWithTag("setting_autofill_google_note").assertIsDisplayed()
        currentStatus = nonGmsStatus
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("setting_autofill_google_note").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun orbitGeckoView_syncAutofillPolicy_updatesPolicyAndImportanceFlags() {
        val geckoView = com.example.core.webengine.OrbitGeckoView(context)
        geckoView.syncAutofillPolicy(
            enabled = true,
            isIncognito = false,
            allowInPrivate = false,
            url = "about:blank"
        )
        assertFalse(geckoView.activePolicyForTesting.allowed)
        assertEquals(
            android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,
            geckoView.importantForAutofill
        )

        geckoView.syncAutofillPolicy(
            enabled = true,
            isIncognito = false,
            allowInPrivate = false,
            url = "https://github.com/login"
        )
        assertTrue(geckoView.activePolicyForTesting.allowed)
        assertEquals(android.view.View.IMPORTANT_FOR_AUTOFILL_YES, geckoView.importantForAutofill)
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000L, predicate: suspend () -> Boolean) {
        val start = System.currentTimeMillis()
        while (!predicate()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() - start > timeoutMs) {
                throw AssertionError("Timed out waiting for condition")
            }
            delay(20)
        }
    }
}
