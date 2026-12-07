package com.example

import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.Parcel
import android.service.autofill.Dataset
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.passwords.autofill.AssistStructureParser
import com.example.feature.passwords.autofill.AutofillAuthMode
import com.example.feature.passwords.autofill.AutofillTransientSessionStore
import com.example.feature.passwords.autofill.OrbitAutofillPayloadBuilder
import com.example.feature.passwords.autofill.OrbitAutofillService
import com.example.feature.passwords.autofill.SystemAutofillHelper
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.domain.DomainMatchQuality
import com.example.feature.passwords.domain.DomainMatcher
import com.example.feature.passwords.model.Credential
import com.example.feature.passwords.model.VaultLockState
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.repository.LocalVaultRepository
import com.example.feature.passwords.ui.VaultSettingsTab
import com.example.feature.passwords.viewmodel.PasswordsViewModel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStore
import java.security.KeyStoreSpi
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGenerator
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SystemAutofillServiceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: OrbitDatabase
    private lateinit var repo: LocalVaultRepository

    @Before
    fun setUp() {
        runBlocking {
            AutofillTransientSessionStore.clearAll()
            context = ApplicationProvider.getApplicationContext()
            db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            repo = LocalVaultRepository(
                appContext = context,
                dao = db.passwordVaultDao(),
                biometricHelper = VaultBiometricKeystoreHelper()
            )
            repo.awaitInitializedLockState()
        }
    }

    @After
    fun tearDown() {
        AutofillTransientSessionStore.clearAll()
        runBlocking { repo.closeAndJoin() }
        shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    @Test
    fun domainMatcher_androidAppSchemeIsStrictlyIsolatedFromWebOrigins() {
        val discordApp = DomainMatcher.nativeAppOrigin("com.discord")
        assertEquals("androidapp://com.discord", discordApp)
        assertTrue(DomainMatcher.isNativeAppOrigin(discordApp))

        assertEquals(
            DomainMatchQuality.EXACT_ORIGIN,
            DomainMatcher.match(discordApp, "androidapp://com.discord")
        )
        assertEquals(
            DomainMatchQuality.NONE,
            DomainMatcher.match(discordApp, "https://discord.com")
        )
        assertEquals(
            DomainMatchQuality.NONE,
            DomainMatcher.match(discordApp, "https://com.discord")
        )
        assertEquals(
            DomainMatchQuality.NONE,
            DomainMatcher.match("https://com.discord", discordApp)
        )
    }

    @Test
    fun assistStructureParser_handlesTrustedBrowserUntrustedAppSelfExclusionAndSearchBars() {
        val selfRoot = loginRootNode(
            webDomain = "github.com",
            usernameHints = listOf(View.AUTOFILL_HINT_USERNAME),
            passwordHints = listOf(View.AUTOFILL_HINT_PASSWORD)
        )
        assertNull(
            AssistStructureParser.parseNodeSources(
                packageName = context.packageName,
                rootNodes = listOf(selfRoot),
                selfPackageName = context.packageName
            )
        )

        val parsedChrome = AssistStructureParser.parseNodeSources(
            packageName = "com.android.chrome",
            rootNodes = listOf(selfRoot),
            selfPackageName = context.packageName
        )
        assertNotNull(parsedChrome)
        assertTrue(parsedChrome!!.isTrustedBrowser)
        assertEquals("https://github.com", parsedChrome.webOriginUrl)
        assertEquals(listOf("https://github.com"), parsedChrome.lookupUrls)

        // Spoofed webDomain inside an untrusted native app MUST be ignored
        val parsedSpoofed = AssistStructureParser.parseNodeSources(
            packageName = "com.evil.phish",
            rootNodes = listOf(selfRoot),
            selfPackageName = context.packageName
        )
        assertNotNull(parsedSpoofed)
        assertFalse(parsedSpoofed!!.isTrustedBrowser)
        assertNull(parsedSpoofed.webOriginUrl)
        assertEquals(listOf("androidapp://com.evil.phish"), parsedSpoofed.lookupUrls)

        // Isolated search box without password field is ignored
        val searchNode = AssistStructureParser.AutofillNodeSource(
            autofillId = fakeAutofillId(500),
            idEntry = "search_query",
            hint = "Search articles",
            className = "android.widget.EditText"
        )
        assertNull(
            AssistStructureParser.parseNodeSources(
                packageName = "com.example.reader",
                rootNodes = listOf(searchNode),
                selfPackageName = context.packageName
            )
        )
    }

    @Test
    fun assistStructureParser_parseForSaveMergesSplitLoginSteps() {
        val step1 = AssistStructureParser.AutofillNodeSource(
            autofillId = fakeAutofillId(201),
            autofillHints = listOf(View.AUTOFILL_HINT_EMAIL_ADDRESS),
            idEntry = "login_user",
            hint = "Email",
            webDomain = "proton.me",
            webScheme = "https",
            className = "android.widget.EditText",
            textValue = "alice@proton.me"
        )
        val step2 = AssistStructureParser.AutofillNodeSource(
            autofillId = fakeAutofillId(202),
            autofillHints = listOf(View.AUTOFILL_HINT_PASSWORD),
            idEntry = "login_pass",
            hint = "Password",
            webDomain = "proton.me",
            webScheme = "https",
            className = "android.widget.EditText",
            isFocused = true,
            textValue = "SuperSecret#99"
        )
        val merged = AssistStructureParser.parseNodeSourcesForSave(
            entries = listOf(
                "com.android.chrome" to listOf(step1),
                "com.android.chrome" to listOf(step2)
            ),
            selfPackageName = context.packageName
        )
        assertNotNull(merged)
        assertEquals("alice@proton.me", merged!!.usernameValue)
        assertEquals("SuperSecret#99", merged.passwordValue)
        assertEquals("https://proton.me", merged.primarySaveUrl)
    }

    @Test
    fun resolveSystemAutofillState_neverLeaksPlaintextWhenLockedAndRespectsHttpAndNeverSave() {
        runBlocking {
            val emptyLookup = repo.resolveSystemAutofillState(listOf("https://github.com"))
        assertEquals(VaultLockState.UNINITIALIZED, emptyLookup.lockState)

        repo.createVault("MasterPass!123".toCharArray()).getOrThrow()
        repo.saveOrUpdateCredential(
            existingId = null,
            title = "GitHub",
            websiteUrl = "https://github.com/login",
            username = "dev@orbit.dev",
            password = "SecretGitHubPassword!",
            notes = null,
            folderId = null,
            isFavorite = false
        ).getOrThrow()

        // Locked -> ZERO plaintext decrypted, metadata count accurately reflects 1 candidate
        repo.lock()
        val lockedLookup = repo.resolveSystemAutofillState(listOf("https://github.com/login"))
        assertEquals(VaultLockState.LOCKED, lockedLookup.lockState)
        assertTrue(lockedLookup.requiresAuthConfirmation)
        assertEquals(1, lockedLookup.lockedCandidateCount)
        assertTrue(lockedLookup.unlockedMatches.isEmpty())

        // Unlocked + auth required off -> returns real match + blocks insecure http
        repo.unlockWithMasterPassword("MasterPass!123".toCharArray()).getOrThrow()
        val unlockedHttps = repo.resolveSystemAutofillState(listOf("https://github.com/login"))
        assertEquals(1, unlockedHttps.unlockedMatches.size)
        assertEquals("SecretGitHubPassword!", unlockedHttps.unlockedMatches.first().credential.password)

        val blockedHttp = repo.resolveSystemAutofillState(listOf("http://github.com/login"))
        assertTrue(blockedHttp.unlockedMatches.isEmpty())
        assertTrue(blockedHttp.hasBlockedHttpMatches)

        // Strict auth setting gates even when unlocked
        repo.setRequireAuthForBrowserAutofill(true)
        val gatedLookup = repo.resolveSystemAutofillState(listOf("https://github.com/login"))
        assertTrue(gatedLookup.requiresAuthConfirmation)
        assertTrue(gatedLookup.unlockedMatches.isEmpty())
        assertEquals(1, gatedLookup.lockedCandidateCount)
        repo.setRequireAuthForBrowserAutofill(false)

        // Never-save + FillResponse build check
        repo.addNeverSaveDomain("https://github.com")
        val chromeForm = AssistStructureParser.parseNodeSources(
            packageName = "com.android.chrome",
            rootNodes = listOf(
                loginRootNode(
                    webDomain = "github.com",
                    usernameHints = listOf(View.AUTOFILL_HINT_USERNAME),
                    passwordHints = listOf(View.AUTOFILL_HINT_PASSWORD)
                )
            ),
            selfPackageName = context.packageName
        )!!
        val neverLookup = repo.resolveSystemAutofillState(chromeForm.lookupUrls)
        assertTrue(neverLookup.isNeverSave)
            val built = OrbitAutofillPayloadBuilder.buildFillResponse(context, chromeForm, neverLookup)
            assertNotNull(built)
        }
    }

    @Test
    fun payloadBuilder_transientSessionStore_andServiceLifecycle_workCleanly() {
        runBlocking {
            val chromeForm = AssistStructureParser.parseNodeSources(
            packageName = "com.android.chrome",
            rootNodes = listOf(
                loginRootNode(
                    webDomain = "example.com",
                    usernameHints = listOf(View.AUTOFILL_HINT_USERNAME),
                    passwordHints = listOf(View.AUTOFILL_HINT_PASSWORD)
                )
            ),
            selfPackageName = context.packageName
        )!!

        val token = AutofillTransientSessionStore.createFillSession(
            form = chromeForm,
            mode = AutofillAuthMode.UNLOCK_AND_FILL
        )
        assertNotNull(AutofillTransientSessionStore.peek(token))
        AutofillTransientSessionStore.remove(token)
        assertNull(AutofillTransientSessionStore.peek(token))

        val cred = Credential(
            id = "c1",
            title = "Example",
            username = "alice@example.com",
            password = "Password#1",
            websiteUrl = "https://example.com",
            notes = null,
            folderId = null,
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 2L
        )
        val dataset: Dataset? = OrbitAutofillPayloadBuilder.buildCredentialDataset(
            context = context,
            credential = cred,
            usernameId = chromeForm.usernameId,
            passwordIds = chromeForm.passwordIds,
            fallbackLabel = chromeForm.displayLabel
        )
        assertNotNull(dataset)

            // Verify OrbitAutofillService lifecycle boots cleanly
            val serviceController = Robolectric.buildService(OrbitAutofillService::class.java).create()
            assertNotNull(serviceController.get())
            serviceController.destroy()
        }
    }

    @Test
    fun vaultSettingsTab_rendersSystemAutofillCardAndHelperStatus() {
        val status = SystemAutofillHelper.getStatus(context)
        assertNotNull(status)
        val intent = SystemAutofillHelper.buildRequestSetAutofillIntent(context)
        assertNotNull(intent)

        val vm = PasswordsViewModel(
            appContext = context,
            localVaultRepository = repo,
            protonPassIntegration = ProtonPassIntegration(context),
            okHttpClient = OkHttpClient()
        )

        composeRule.setContent {
            val state = vm.uiState.collectAsState().value
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                VaultSettingsTab(
                    uiState = state,
                    viewModel = vm,
                    biometricHelper = VaultBiometricKeystoreHelper()
                )
            }
        }
        composeRule.waitForIdle()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && status.isSupported) {
            composeRule.onNodeWithTag("vault_system_autofill_button").assertIsDisplayed()
        }
    }

    @Test
    fun uninitializedVault_attachesSaveInfoForExternalAppsAndCanInitializeOnSave() {
        runBlocking {
            val form = AssistStructureParser.parseNodeSources(
                packageName = "com.discord",
                rootNodes = listOf(
                    loginRootNode(
                        webDomain = null,
                        usernameHints = listOf(View.AUTOFILL_HINT_USERNAME),
                        passwordHints = listOf(View.AUTOFILL_HINT_PASSWORD)
                    )
                ),
                selfPackageName = context.packageName
            )!!

            val uninitLookup = repo.resolveSystemAutofillState(form.lookupUrls)
            assertEquals(VaultLockState.UNINITIALIZED, uninitLookup.lockState)
            assertTrue(uninitLookup.canSilentlySaveOnSubmit)

            // Must attach SaveInfo (non-null FillResponse) even before vault initialization,
            // while omitting autofill suggestion datasets and respecting never-save.
            val fillResponse = OrbitAutofillPayloadBuilder.buildFillResponse(context, form, uninitLookup)
            assertNotNull(fillResponse)
            assertNull(
                OrbitAutofillPayloadBuilder.buildFillResponse(
                    context = context,
                    form = form,
                    lookup = uninitLookup.copy(isNeverSave = true)
                )
            )
            assertNull(
                OrbitAutofillPayloadBuilder.buildFillResponse(
                    context = context,
                    form = form.copy(passwordIds = emptyList(), primaryPasswordId = null),
                    lookup = uninitLookup
                )
            )
        }
    }

    @Test
    fun biometricKeystoreHelper_doesNotDeleteExistingKeysUntilWrapSucceeds() {
        val entries = linkedMapOf<String, KeyStore.Entry>()
        val spi = object : KeyStoreSpi() {
            override fun engineGetKey(alias: String?, password: CharArray?): Key? =
                (entries[alias] as? KeyStore.SecretKeyEntry)?.secretKey
            override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
            override fun engineGetCertificate(alias: String?): Certificate? = null
            override fun engineGetCreationDate(alias: String?): Date? = null
            override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) {
                if (alias != null && key is javax.crypto.SecretKey) {
                    entries[alias] = KeyStore.SecretKeyEntry(key)
                }
            }
            override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
            override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
            override fun engineDeleteEntry(alias: String?) {
                entries.remove(alias)
            }
            override fun engineAliases(): Enumeration<String> = Collections.enumeration(entries.keys)
            override fun engineContainsAlias(alias: String?): Boolean = entries.containsKey(alias)
            override fun engineSize(): Int = entries.size
            override fun engineIsKeyEntry(alias: String?): Boolean = entries.containsKey(alias)
            override fun engineIsCertificateEntry(alias: String?): Boolean = false
            override fun engineGetCertificateAlias(cert: Certificate?): String? = null
            override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
            override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
            override fun engineGetEntry(alias: String?, protParam: KeyStore.ProtectionParameter?): KeyStore.Entry? =
                entries[alias]
            override fun engineSetEntry(alias: String?, entry: KeyStore.Entry?, protParam: KeyStore.ProtectionParameter?) {
                if (alias != null && entry != null) entries[alias] = entry
            }
        }
        val ks = object : KeyStore(spi, null, "TestKeyStore") {}.apply { load(null, null) }
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        val bioAlias = "test_bio_alias"
        val deviceAlias = "test_device_alias"
        ks.setEntry(bioAlias, KeyStore.SecretKeyEntry(SecretKeySpec(keyGen.generateKey().encoded, "AES")), null)
        ks.setEntry(deviceAlias, KeyStore.SecretKeyEntry(SecretKeySpec(keyGen.generateKey().encoded, "AES")), null)

        val helper = VaultBiometricKeystoreHelper(
            keyAlias = bioAlias,
            deviceGateAlias = deviceAlias,
            keyStoreOverride = ks
        )
        val cipher = helper.prepareEncryptCipher()
        assertNotNull(cipher)
        // User has not completed biometric prompt yet -> device gate key MUST remain intact
        assertTrue(ks.containsAlias(deviceAlias))

        // Only after wrapping with the authenticated cipher succeeds should device gate alias be deleted
        val dek = ByteArray(32) { it.toByte() }
        val bioWrapped = helper.wrapDekWithCipher(dek, cipher!!)
        assertTrue(bioWrapped.encryptedKey.isNotEmpty())
        assertFalse(ks.containsAlias(deviceAlias))

        // Failed wrapDekWithDeviceGate (no AndroidKeyStore & no device key entry) must NOT wipe bioAlias
        ks.setEntry(bioAlias, KeyStore.SecretKeyEntry(SecretKeySpec(keyGen.generateKey().encoded, "AES")), null)
        assertNull(helper.wrapDekWithDeviceGate(dek))
        assertTrue(ks.containsAlias(bioAlias))

        // Successful wrapDekWithDeviceGate removes bioAlias only after wrap completes
        ks.setEntry(deviceAlias, KeyStore.SecretKeyEntry(SecretKeySpec(keyGen.generateKey().encoded, "AES")), null)
        assertNotNull(helper.wrapDekWithDeviceGate(dek))
        assertFalse(ks.containsAlias(bioAlias))
        assertTrue(ks.containsAlias(deviceAlias))
    }

    @Test
    fun autofillSessionStore_generatesCollisionFreeRequestCodes() {
        val codes = (1..256).map { idx ->
            AutofillTransientSessionStore.allocateRequestCode("synthetic-token-$idx")
        }
        assertEquals(256, codes.toSet().size)
        assertTrue(codes.all { it >= 100_000 })

        // Verify same session token reuses its assigned monotonic requestCode
        val form = AssistStructureParser.parseNodeSources(
            packageName = "com.android.chrome",
            rootNodes = listOf(
                loginRootNode(
                    webDomain = "example.org",
                    usernameHints = listOf(View.AUTOFILL_HINT_USERNAME),
                    passwordHints = listOf(View.AUTOFILL_HINT_PASSWORD)
                )
            ),
            selfPackageName = context.packageName
        )!!
        val t1 = AutofillTransientSessionStore.createFillSession(form, AutofillAuthMode.UNLOCK_AND_FILL)
        val t2 = AutofillTransientSessionStore.createSaveSession(form, "user", "pass")
        val c1 = AutofillTransientSessionStore.allocateRequestCode(t1)
        val c2 = AutofillTransientSessionStore.allocateRequestCode(t2)
        assertNotEquals(c1, c2)
        assertEquals(c1, AutofillTransientSessionStore.allocateRequestCode(t1))
    }

    private fun fakeAutofillId(seed: Int): AutofillId {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeInt(seed)
            parcel.setDataPosition(0)
            AutofillId.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    private fun loginRootNode(
        webDomain: String?,
        usernameHints: List<String>,
        passwordHints: List<String>,
        usernameText: String? = null,
        passwordText: String? = null
    ): AssistStructureParser.AutofillNodeSource {
        val userNode = AssistStructureParser.AutofillNodeSource(
            autofillId = fakeAutofillId(101),
            autofillType = View.AUTOFILL_TYPE_TEXT,
            autofillHints = usernameHints,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            webDomain = webDomain,
            webScheme = "https",
            textValue = usernameText
        )
        val passNode = AssistStructureParser.AutofillNodeSource(
            autofillId = fakeAutofillId(102),
            autofillType = View.AUTOFILL_TYPE_TEXT,
            autofillHints = passwordHints,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            webDomain = webDomain,
            webScheme = "https",
            isFocused = true,
            textValue = passwordText
        )
        return AssistStructureParser.AutofillNodeSource(
            autofillId = null,
            children = listOf(userNode, passNode)
        )
    }
}
