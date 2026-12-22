package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.os.Bundle
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.WebEngineBackend
import com.example.core.webengine.WebEngineSession
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.model.PendingCredentialSaveRequest
import com.example.feature.passwords.model.VaultLockState
import com.example.feature.passwords.model.WebFormType
import com.example.feature.passwords.provider.CredentialCoordinator
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.repository.LocalVaultRepository
import com.example.feature.passwords.ui.SaveOrUpdateCredentialDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BrowserPasswordManagerFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: OrbitDatabase
    private lateinit var repo: LocalVaultRepository
    private lateinit var credentialCoordinator: CredentialCoordinator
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
        credentialCoordinator = CredentialCoordinator(repo, ProtonPassIntegration(context))
        browserCoordinator = BrowserPasswordCoordinator(repo, credentialCoordinator)
        waitUntilCondition { repo.lockState.value != VaultLockState.LOADING }
    }

    @After
    fun tearDown() {
        runBlocking { repo.closeAndJoin() }
        shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    @Test
    fun newLogin_updateChangedPassword_secondAccount_andAutofill() = runBlocking {
        repo.createVault("VaultMaster!99".toCharArray()).getOrThrow()

        // 1. New login submission -> Save prompt
        browserCoordinator.onCredentialFormSubmitted(
            tabId = "tab-1",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            username = "alice@orbit.dev",
            password = "InitialPassword#1"
        )
        browserCoordinator.onPageNavigated("tab-1", "https://github.com/dashboard")
        shadowOf(Looper.getMainLooper()).idle()

        val savePrompt = browserCoordinator.pendingSavePrompt.value
        assertNotNull(savePrompt)
        assertNull(savePrompt!!.existingCredentialId)
        assertEquals("alice@orbit.dev", savePrompt.username)

        browserCoordinator.confirmSave("GitHub", saveAsNew = false)
        waitUntilCondition { repo.unlockedCredentials.value.size == 1 }
        val savedId = repo.unlockedCredentials.value.first().id

        // Preserve notes/favorite on an existing entry when updated via browser
        repo.saveOrUpdateCredential(
            existingId = savedId,
            title = "GitHub Work",
            websiteUrl = "https://github.com/login",
            username = "alice@orbit.dev",
            password = "InitialPassword#1",
            notes = "Keep this note",
            folderId = null,
            isFavorite = true
        ).getOrThrow()
        waitUntilCondition { repo.unlockedCredentials.value.first().isFavorite }

        // 2. Identical login submission does NOT prompt again
        browserCoordinator.onCredentialFormSubmitted(
            tabId = "tab-1",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            username = "ALICE@ORBIT.DEV",
            password = "InitialPassword#1"
        )
        browserCoordinator.onPageNavigated("tab-1", "https://github.com/")
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(browserCoordinator.pendingSavePrompt.value)

        // 3. Two-step login with new password updates existing credential and records history
        browserCoordinator.onUsernameEntered("tab-1", "https://github.com/session", "alice@orbit.dev")
        browserCoordinator.onCredentialFormSubmitted(
            tabId = "tab-1",
            pageUrl = "https://github.com/password",
            formType = WebFormType.PASSWORD_CHANGE,
            username = "",
            password = "UpdatedPassword#2"
        )
        browserCoordinator.onPageNavigated("tab-1", "https://github.com/settings")
        shadowOf(Looper.getMainLooper()).idle()

        val updatePrompt = browserCoordinator.pendingSavePrompt.value
        assertNotNull(updatePrompt)
        assertEquals(savedId, updatePrompt!!.existingCredentialId)
        assertEquals("alice@orbit.dev", updatePrompt.username)

        browserCoordinator.confirmSave("GitHub Work", saveAsNew = false)
        waitUntilCondition {
            repo.unlockedCredentials.value.firstOrNull { it.id == savedId }?.password == "UpdatedPassword#2"
        }

        val updatedCred = repo.unlockedCredentials.value.first { it.id == savedId }
        assertEquals("Keep this note", updatedCred.notes)
        assertTrue(updatedCred.isFavorite)
        val history = repo.getPasswordHistory(savedId)
        assertEquals(1, history.size)
        assertEquals("InitialPassword#1", history.first().password)

        // 4. Second distinct username on same site creates a separate entry
        browserCoordinator.onCredentialFormSubmitted(
            tabId = "tab-1",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            username = "bob@orbit.dev",
            password = "BobPassword#3"
        )
        browserCoordinator.onPageNavigated("tab-1", "https://github.com/home")
        shadowOf(Looper.getMainLooper()).idle()

        val secondPrompt = browserCoordinator.pendingSavePrompt.value
        assertNotNull(secondPrompt)
        assertNull(secondPrompt!!.existingCredentialId)

        browserCoordinator.confirmSave("GitHub Personal", saveAsNew = false)
        waitUntilCondition { repo.unlockedCredentials.value.size == 2 }

        // 5. Autofill focus shows both accounts, AND even when Vault UI is locked, browser autofill still works seamlessly!
        browserCoordinator.onLoginFieldFocused(
            tabId = "tab-1",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            hasUsernameField = true,
            hasPasswordField = true
        )
        waitUntilCondition { browserCoordinator.autofillPrompt.value?.matches?.size == 2 }

        repo.lock()
        waitUntilCondition { repo.lockState.value == VaultLockState.LOCKED }
        browserCoordinator.dismissAutofillPrompt()
        // Dismiss suppresses re-popping on the same tab/domain so manual typing is never blocked.
        browserCoordinator.onLoginFieldFocused(
            tabId = "tab-1",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            hasUsernameField = true,
            hasPasswordField = true
        )
        delay(80)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(browserCoordinator.autofillPrompt.value)

        // Resetting tab state / visiting again allows locked-vault silent autofill.
        browserCoordinator.clearTabState("tab-1")
        browserCoordinator.onLoginFieldFocused(
            tabId = "tab-1",
            pageUrl = "https://github.com/login",
            formType = WebFormType.LOGIN,
            hasUsernameField = true,
            hasPasswordField = true
        )
        waitUntilCondition { browserCoordinator.autofillPrompt.value?.matches?.size == 2 }
        assertTrue(browserCoordinator.autofillPrompt.value?.vaultLockedWithMatches == false)
        assertEquals(VaultLockState.LOCKED, repo.lockState.value)
    }

    @Test
    fun lockedAndUninitializedSubmissions_saveAndUpdateDirectlyWithoutAuthWhileKeepingVaultLocked() = runBlocking {
        // 1. Uninitialized vault silently initializes + saves directly from browser while keeping Vault UI locked
        assertEquals(VaultLockState.UNINITIALIZED, repo.lockState.value)

        browserCoordinator.onCredentialFormSubmitted(
            tabId = "tab-2",
            pageUrl = "https://gitlab.com/users/sign_in",
            formType = WebFormType.LOGIN,
            username = "dev@gitlab.org",
            password = "FirstPass#11"
        )
        browserCoordinator.onPageNavigated("tab-2", "https://gitlab.com/")
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(browserCoordinator.pendingSavePrompt.value)

        // Confirm Save directly WITHOUT Master Password or Biometric prompt
        browserCoordinator.confirmSave("GitLab", saveAsNew = false)
        waitUntilCondition { repo.findAutofillMatchesForBrowser("https://gitlab.com/users/sign_in").size == 1 }
        assertEquals(VaultLockState.LOCKED, repo.lockState.value)

        // 2. Submit changed password while Vault UI is still LOCKED -> updates existing entry cleanly
        browserCoordinator.onCredentialFormSubmitted(
            tabId = "tab-2",
            pageUrl = "https://gitlab.com/users/sign_in",
            formType = WebFormType.LOGIN,
            username = "dev@gitlab.org",
            password = "RotatedPass#22"
        )
        browserCoordinator.onPageNavigated("tab-2", "https://gitlab.com/projects")
        waitUntilCondition { browserCoordinator.pendingSavePrompt.value != null }
        val updatePrompt = browserCoordinator.pendingSavePrompt.value
        assertNotNull(updatePrompt)
        assertNotNull("Must detect existing locked entry as an Update", updatePrompt!!.existingCredentialId)

        browserCoordinator.confirmSave("GitLab", saveAsNew = false)
        waitUntilCondition {
            repo.findAutofillMatchesForBrowser("https://gitlab.com/users/sign_in")
                .firstOrNull()?.credential?.password == "RotatedPass#22"
        }
        assertEquals(VaultLockState.LOCKED, repo.lockState.value)

        // Unlock vault explicitly to verify history was recorded properly
        repo.unlockAutoVaultIfNoDeviceLock().getOrThrow()
        assertEquals(1, repo.unlockedCredentials.value.size)
        val history = repo.getPasswordHistory(repo.unlockedCredentials.value.first().id)
        assertEquals(1, history.size)
        assertEquals("FirstPass#11", history.first().password)
    }

    @Test
    fun saveOrUpdateDialog_uninitialized_editsAndSavesWithoutMasterPasswordPrompt() {
        var capturedTitle = ""
        var capturedUser = ""
        var capturedPass = ""

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                SaveOrUpdateCredentialDialog(
                    request = PendingCredentialSaveRequest(
                        tabId = "tab-ui",
                        pageUrl = "https://news.ycombinator.com/login",
                        domain = "news.ycombinator.com",
                        username = "",
                        password = "HnPassword#1",
                        formType = WebFormType.LOGIN,
                        existingCredentialId = null,
                        existingTitle = null
                    ),
                    lockState = VaultLockState.UNINITIALIZED,
                    localVaultRepository = repo,
                    onConfirmSave = { _, _ -> },
                    onConfirmSaveEdited = { title, user, pass, _ ->
                        capturedTitle = title
                        capturedUser = user
                        capturedPass = pass
                        browserCoordinator.confirmSave(
                            title = title,
                            saveAsNew = false,
                            editedUsername = user,
                            editedPassword = pass
                        )
                    },
                    onNeverForSite = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Save Password?").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("save_credential_master_input").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("save_credential_username_input").performTextInput("pg_reader")
        composeRule.onNodeWithTag("save_credential_title_input").performTextClearance()
        composeRule.onNodeWithTag("save_credential_title_input").performTextInput("Hacker News")
        composeRule.onNodeWithTag("save_credential_confirm_button").assertIsEnabled().performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            capturedUser == "pg_reader"
        }

        assertEquals("Hacker News", capturedTitle)
        assertEquals("pg_reader", capturedUser)
        assertEquals("HnPassword#1", capturedPass)
    }

    @Test
    fun incognitoGuards_neverPersistUsernamesVaultCredentialsOrSessionStorage() = runBlocking {
        repo.createVault("VaultMaster!99".toCharArray()).getOrThrow()
        repo.saveOrUpdateCredential(
            existingId = null,
            title = "Example",
            websiteUrl = "https://example.com/login",
            username = "saved@example.com",
            password = "SavedPass#1",
            notes = "",
            folderId = null,
            isFavorite = false
        ).getOrThrow()
        waitUntilCondition { repo.unlockedCredentials.value.size == 1 }

        data class RecordedFill(val url: String, val user: String, val pass: String, val isIncognito: Boolean)
        val fillCalls = mutableListOf<RecordedFill>()
        val fakeSession = object : WebEngineSession {
            override val backend = WebEngineBackend.MOZILLA_GECKOVIEW
            override val currentUrl = "https://example.com/login"
            override val currentTitle = "Login"
            override fun loadUrl(url: String) = Unit
            override fun reload() = Unit
            override fun stopLoading() = Unit
            override fun goBack() = Unit
            override fun goForward() = Unit
            override fun findAllAsync(query: String) = Unit
            override fun findNext(forward: Boolean) = Unit
            override fun clearMatches() = Unit
            override fun evaluateScript(script: String, onResult: ((String?) -> Unit)?) = Unit
            override fun clearHttpCache() = Unit
            override fun pauseSession() = Unit
            override fun resumeSession() = Unit
            override fun saveSessionState(outState: Bundle): Boolean = false
            override fun restoreSessionState(inState: Bundle): Boolean = false
            override fun fillCredentials(
                expectedPageUrl: String,
                username: String,
                password: String,
                isIncognito: Boolean
            ) {
                fillCalls += RecordedFill(expectedPageUrl, username, password, isIncognito)
            }
            override fun destroySession() = Unit
        }

        // 1. Focus in Incognito tab sets isIncognito=true and allows read-only autofill without pending sessionStorage write
        browserCoordinator.onLoginFieldFocused(
            tabId = "incog-tab",
            pageUrl = "https://example.com/login",
            formType = WebFormType.LOGIN,
            hasUsernameField = true,
            hasPasswordField = true,
            isIncognito = true
        )
        waitUntilCondition { browserCoordinator.autofillPrompt.value != null }
        val prompt = requireNotNull(browserCoordinator.autofillPrompt.value)
        assertTrue(prompt.isIncognito)
        assertEquals(1, prompt.matches.size)

        browserCoordinator.fillSelectedCredential(fakeSession, prompt.matches.first().credential)
        assertTrue(fillCalls.any { it.isIncognito && it.user == "saved@example.com" })

        // 2. quickAddAndFillFromAutofill from Incognito must NOT persist to Room Vault
        browserCoordinator.onLoginFieldFocused(
            tabId = "incog-tab",
            pageUrl = "https://example.com/signup",
            formType = WebFormType.REGISTRATION,
            hasUsernameField = true,
            hasPasswordField = true,
            isIncognito = true
        )
        waitUntilCondition { browserCoordinator.autofillPrompt.value != null }
        browserCoordinator.quickAddAndFillFromAutofill(
            session = fakeSession,
            title = "Incognito Account",
            username = "secret_incog@example.com",
            password = "IncogPassword#9"
        )
        shadowOf(Looper.getMainLooper()).idle()
        delay(100)
        assertEquals(1, repo.unlockedCredentials.value.size)

        // 3. Username entry and form submission from Incognito must never emit a save prompt
        browserCoordinator.onUsernameEntered("incog-tab", "https://example.com/login", "secret_incog@example.com")
        browserCoordinator.onCredentialFormSubmitted(
            tabId = "incog-tab",
            pageUrl = "https://example.com/login",
            formType = WebFormType.LOGIN,
            username = "",
            password = "IncogPassword#9"
        )
        browserCoordinator.onPageNavigated("incog-tab", "https://example.com/home")
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(browserCoordinator.pendingSavePrompt.value)
    }

    private suspend fun waitUntilCondition(
        timeoutMs: Long = 5_000,
        condition: suspend () -> Boolean
    ) {
        val start = System.currentTimeMillis()
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() - start > timeoutMs) {
                throw AssertionError("Timed out waiting for condition")
            }
            delay(25)
        }
    }
}
