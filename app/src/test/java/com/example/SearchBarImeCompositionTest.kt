package com.example

import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.components.SynchronizedTextFieldHandle
import com.example.core.ui.components.rememberSynchronizedTextFieldState
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.ui.BrowserOmniboxBar
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.FindInPageBar
import com.example.feature.browser.ui.FloatingStartSearchPill
import com.example.feature.browser.ui.MiniBrowserTopBar
import com.example.feature.browser.ui.OmniboxMultiPurposeCallbacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SearchBarImeCompositionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun startSearchPill_usesMultilingualTextKeyboardAndPreservesLaggingBanglaInput() {
        var parentQuery by mutableStateOf("")
        var isFocused by mutableStateOf(false)
        var cursorEndId by mutableIntStateOf(0)
        val receivedChanges = mutableListOf<String>()
        var submittedQuery: String? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                val focusRequester = remember { FocusRequester() }
                FloatingStartSearchPill(
                    query = parentQuery,
                    isFocused = isFocused,
                    cursorEndRequestId = cursorEndId,
                    isIncognito = false,
                    isDarkTheme = true,
                    searchEngine = SearchEngine.GOOGLE,
                    focusRequester = focusRequester,
                    onTextChange = { receivedChanges.add(it) },
                    onFocusChange = { isFocused = it },
                    onSubmit = { submittedQuery = it },
                    onEngineIconClick = {},
                    onPasteAndGo = {}
                )
            }
        }

        composeRule.onNodeWithTag("start_page_search_input").performClick()
        composeRule.waitForIdle()

        val editorInfo = EditorInfo()
        val inputConnection = findActiveInputConnection(composeRule.activity.window.decorView, editorInfo)
        assertNotNull("Expected active InputConnection on focused start search bar", inputConnection)
        val variation = editorInfo.inputType and InputType.TYPE_MASK_VARIATION
        assertNotEquals(
            "Search bar must not use TYPE_TEXT_VARIATION_URI which breaks Bangla/Banglish IMEs",
            InputType.TYPE_TEXT_VARIATION_URI,
            variation
        )

        val ic = requireNotNull(inputConnection)
        // Simulate Banglish -> Bangla phonetic composing sequence with slow pauses & lagging parent echoes
        composeRule.runOnUiThread {
            ic.setComposingText("b", 1)
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            ic.setComposingText("ব", 1)
            // Parent lags behind by emitting "b" while IME is already at "ব"
            parentQuery = "b"
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            ic.setComposingText("বাং", 1)
        }
        composeRule.waitForIdle()

        // Stale echo from parent ("ব") arrives mid-composition
        composeRule.runOnUiThread {
            parentQuery = "ব"
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            ic.commitText("বাংলা খবর", 1)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("start_page_search_input")
            .assertTextEquals("বাংলা খবর")

        // Submitting via IME Go submits the live Bangla text even if parentQuery lagged
        composeRule.onNodeWithTag("start_page_search_input").performImeAction()
        composeRule.waitForIdle()
        assertEquals("বাংলা খবর", submittedQuery)

        // Tapping Clear empties the field
        composeRule.onNodeWithTag("start_search_clear_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("start_page_search_input").assertTextEquals("")
        assertEquals("", receivedChanges.last())
    }

    @Test
    fun synchronizedTextFieldState_preservesBackspaceAndRetypeDuringStaleEchoesAndFocusSwitch() {
        var externalText by mutableStateOf("")
        var isFocused by mutableStateOf(false)
        var cursorEndId by mutableIntStateOf(0)
        lateinit var handle: SynchronizedTextFieldHandle

        composeRule.setContent {
            val focusRequester = remember { FocusRequester() }
            handle = rememberSynchronizedTextFieldState(
                externalText = externalText,
                isFocused = isFocused,
                onTextChange = {},
                cursorEndRequestId = cursorEndId,
                selectAllOnFocusGain = true
            )
            BasicTextField(
                state = handle.state,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Go
                ),
                modifier = Modifier
                    .focusRequester(focusRequester)
                    .testTag("sync_test_field")
            )
        }

        // User types "ক", clears locally "", then types "বাংলা" before StateFlow echoes ""
        composeRule.onNodeWithTag("sync_test_field").performClick()
        composeRule.runOnUiThread {
            handle.state.edit {
                replace(0, length, "ক")
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            handle.state.edit {
                replace(0, length, "")
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            handle.state.edit {
                replace(0, length, "বাংলা")
            }
            // Focus flag flips while externalText is still unchanged ""
            isFocused = true
        }
        composeRule.waitForIdle()
        assertEquals("বাংলা", handle.state.text.toString())

        // Stale echoes arrive in order ("ক", then "")
        composeRule.runOnUiThread { externalText = "ক" }
        composeRule.waitForIdle()
        assertEquals("বাংলা", handle.state.text.toString())

        composeRule.runOnUiThread { externalText = "" }
        composeRule.waitForIdle()
        assertEquals("বাংলা", handle.state.text.toString())

        // External suggestion selection ("বাংলাদেশ") updates text and cursorEndId
        composeRule.runOnUiThread {
            externalText = "বাংলাদেশ"
            cursorEndId += 1
        }
        composeRule.waitForIdle()
        assertEquals("বাংলাদেশ", handle.state.text.toString())
    }

    @Test
    fun browserOmniboxBar_preservesBanglaTypingAgainstAsyncStateAndSubmitsLiveQuery() {
        var omniboxText by mutableStateOf("https://example.com/search")
        var isFocused by mutableStateOf(false)
        var submitted: String? = null
        val tab = BrowserTabModel(
            id = "tab-ime",
            title = "Example",
            url = "https://example.com/search"
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                val focusRequester = remember { FocusRequester() }
                BrowserOmniboxBar(
                    activeTab = tab,
                    omniboxText = omniboxText,
                    isOmniboxFocused = isFocused,
                    isQuickPanelOpen = false,
                    isBookmarked = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    activeSearchEngine = SearchEngine.GOOGLE,
                    suggestions = emptyList(),
                    localMatches = emptyList(),
                    focusRequester = focusRequester,
                    onTextChange = {},
                    onFocusChange = { focused ->
                        isFocused = focused
                        if (focused) {
                            omniboxText = tab.url
                        }
                    },
                    onToggleQuickPanel = {},
                    onSubmit = {},
                    onSubmitInput = { submitted = it },
                    onReloadOrStop = {},
                    multiPurposeCallbacks = emptyMultiPurpose(),
                    pageMenuCallbacks = emptyPageMenu(),
                    applyStatusBarPadding = false
                )
            }
        }

        composeRule.onNodeWithTag("omnibox_input").performClick()
        composeRule.waitForIdle()

        val editorInfo = EditorInfo()
        val ic = requireNotNull(findActiveInputConnection(composeRule.activity.window.decorView, editorInfo))
        assertNotEquals(
            InputType.TYPE_TEXT_VARIATION_URI,
            editorInfo.inputType and InputType.TYPE_MASK_VARIATION
        )

        composeRule.runOnUiThread {
            ic.setComposingText("ami ", 1)
            ic.commitText("আমি বাংলায় গান গাই", 1)
        }
        composeRule.waitForIdle()

        val textValue = composeRule.onNodeWithTag("omnibox_input")
            .fetchSemanticsNode()
            .config[SemanticsProperties.EditableText]
            .text
        assertEquals("আমি বাংলায় গান গাই", textValue)

        composeRule.onNodeWithTag("omnibox_go_button").performClick()
        composeRule.waitForIdle()
        assertEquals("আমি বাংলায় গান গাই", submitted)
    }

    @Test
    fun findInPageBar_preservesBanglaTypingWithDelayedParentState() {
        var query by mutableStateOf("")

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                FindInPageBar(
                    query = query,
                    matchIndex = 0,
                    totalMatches = 0,
                    onQueryChange = {},
                    onPrevious = {},
                    onNext = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("find_in_page_input").performClick()
        composeRule.onNodeWithTag("find_in_page_input").performTextInput("বা")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("find_in_page_input").performTextInput("ংলা")
        composeRule.waitForIdle()

        // Delayed parent emission for earlier partial text "বা" must not split or revert live text
        composeRule.runOnUiThread { query = "বা" }
        composeRule.waitForIdle()

        val editableText = composeRule.onNodeWithTag("find_in_page_input")
            .fetchSemanticsNode()
            .config[SemanticsProperties.EditableText]
            .text
        assertEquals("বাংলা", editableText)
    }

    @Test
    fun synchronizedTextFieldState_defersUnrelatedOverwriteDuringActiveProbhatAndPhoneticComposition() {
        var externalText by mutableStateOf("old")
        var isFocused by mutableStateOf(true)
        lateinit var handle: SynchronizedTextFieldHandle

        composeRule.setContent {
            val focusRequester = remember { FocusRequester() }
            handle = rememberSynchronizedTextFieldState(
                externalText = externalText,
                isFocused = isFocused,
                onTextChange = {}
            )
            BasicTextField(
                state = handle.state,
                inputTransformation = handle.inputTransformation,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search
                ),
                modifier = Modifier
                    .focusRequester(focusRequester)
                    .testTag("probhat_field")
            )
        }

        composeRule.onNodeWithTag("probhat_field").performClick()
        composeRule.waitForIdle()

        val editorInfo = EditorInfo()
        val ic = requireNotNull(findActiveInputConnection(composeRule.activity.window.decorView, editorInfo))

        // Simulate Probhat conjunct composition: ক + ্ + ষ -> ক্ষ (still composing!)
        composeRule.runOnUiThread {
            ic.setComposingText("ক", 1)
            ic.setComposingText("ক্", 1)
            ic.setComposingText("ক্ষ", 1)
            // Unrelated external update arrives while IME composing region is active
            externalText = "stale_unrelated_update"
        }
        composeRule.waitForIdle()
        assertEquals("oldক্ষ", handle.state.text.toString())

        // Rapid 45-step phonetic typing burst via real InputConnection must not overflow echo queue
        val steps = (1..45).map { idx -> "বাংলা$idx" }
        composeRule.runOnUiThread {
            handle.clear()
            steps.forEach { step ->
                ic.setComposingText(step, 1)
            }
            ic.finishComposingText()
            // Very early stale echo from step 1 arrives late after commit
            externalText = steps.first()
        }
        composeRule.waitForIdle()
        assertEquals(steps.last(), handle.state.text.toString())
    }

    @Test
    fun miniBrowserOmnibox_preservesBanglaTypingDuringBackgroundUrlChange() {
        var miniState by mutableStateOf(
            MiniBrowserUiState(
                isSheetVisible = true,
                hasActiveSession = true,
                activeMiniTabId = "mini-1",
                url = "https://example.com/start",
                title = "Example"
            )
        )
        var submitted: String? = null

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                val focusRequester = remember { FocusRequester() }
                MiniBrowserTopBar(
                    miniState = miniState,
                    searchEngine = SearchEngine.GOOGLE,
                    omniboxFocusRequester = focusRequester,
                    onSubmitOmnibox = { submitted = it },
                    onReloadOrStop = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("mini_browser_omnibox_input").performClick()
        composeRule.waitForIdle()

        val editorInfo = EditorInfo()
        val ic = requireNotNull(findActiveInputConnection(composeRule.activity.window.decorView, editorInfo))
        assertNotEquals(
            InputType.TYPE_TEXT_VARIATION_URI,
            editorInfo.inputType and InputType.TYPE_MASK_VARIATION
        )

        composeRule.runOnUiThread {
            ic.setComposingText("probhat ", 1)
            ic.commitText("ঢাকা আবহাওয়া", 1)
            // Background redirect updates miniState.url while user is typing
            miniState = miniState.copy(url = "https://example.com/redirected")
        }
        composeRule.waitForIdle()

        val editableText = composeRule.onNodeWithTag("mini_browser_omnibox_input")
            .fetchSemanticsNode()
            .config[SemanticsProperties.EditableText]
            .text
        assertEquals("ঢাকা আবহাওয়া", editableText)

        composeRule.onNodeWithTag("mini_browser_omnibox_input").performImeAction()
        composeRule.waitForIdle()
        assertEquals("ঢাকা আবহাওয়া", submitted)
    }

    @Test
    fun urlUtils_supportsBanglaSearchQueriesAndBanglaIdnDomains() {
        val searchUrl = UrlUtils.resolveInputToUrl("আজকের খবর বাংলাদেশ", SearchEngine.GOOGLE)
        assertTrue(searchUrl.startsWith("https://www.google.com/search?q="))
        assertFalse(searchUrl.contains(" "))

        val idnUrl = UrlUtils.resolveInputToUrl("বাংলাদেশ.বাংলা", SearchEngine.GOOGLE)
        assertTrue("Expected Punycode .বাংলা host URL, got: $idnUrl", idnUrl.startsWith("https://xn--"))
        assertTrue(idnUrl.contains("xn--54b7fta0cc"))

        val explicitIdnUrl = UrlUtils.resolveInputToUrl("https://তথ্য.বাংলা/হোম", SearchEngine.GOOGLE)
        assertTrue(explicitIdnUrl.startsWith("https://xn--"))
        assertTrue(explicitIdnUrl.endsWith("/হোম"))

        assertFalse(UrlUtils.looksLikeDirectUrl("১.৫"))
        assertFalse(UrlUtils.looksLikeDirectUrl("আজকের.খবর"))
        val plainDottedSearch = UrlUtils.resolveInputToUrl("আজকের.খবর", SearchEngine.DUCKDUCKGO)
        assertTrue(plainDottedSearch.startsWith("https://duckduckgo.com/?q="))
    }

    private fun findActiveInputConnection(view: View, outAttrs: EditorInfo): InputConnection? {
        view.findFocus()?.let { focused ->
            focused.onCreateInputConnection(outAttrs)?.let { return it }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findActiveInputConnection(view.getChildAt(i), outAttrs)?.let { return it }
            }
        }
        return view.onCreateInputConnection(outAttrs)
    }

    private fun emptyMultiPurpose() = OmniboxMultiPurposeCallbacks(
        onPasteAndGo = {},
        onCopyCurrentUrl = {},
        onDownloadCurrentUrl = {},
        onShareCurrentUrl = {},
        onInspectSiteData = {},
        onFindInPage = {},
        onToggleDesktopMode = {},
        onPinToHome = {},
        onOpenInPrivateTab = {},
        onSearchWithEngine = { _, _ -> },
        onLocalMatchClick = {},
        onSuggestionClick = {},
        onFillOmniboxText = {},
        onCopyText = {},
        onExecuteSlashCommand = {}
    )

    private fun emptyPageMenu() = BrowserPageMenuCallbacks(
        onToggleBookmark = {},
        onShare = {},
        onQuickShare = {},
        onToggleDesktopMode = {},
        onAddToSpeedDial = {},
        onFindInPage = {},
        onSaveOffline = {},
        onOpenSiteData = {}
    )
}
