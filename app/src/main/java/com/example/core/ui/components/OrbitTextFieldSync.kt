package com.example.core.ui.components

import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

/**
 * Holds a Compose [TextFieldState] synchronized with external ViewModel state without
 * overwriting active IME composing regions (e.g., Bangla/Banglish phonetic, Indic, CJK,
 * or autocorrect buffers) when async StateFlow emissions arrive out of step with keystrokes.
 */
class SynchronizedTextFieldHandle internal constructor(
    val state: TextFieldState,
    val inputTransformation: InputTransformation,
    private val onClearInternal: () -> Unit
) {
    fun clear() {
        onClearInternal()
    }
}

@Composable
fun rememberSynchronizedTextFieldState(
    externalText: String,
    isFocused: Boolean,
    onTextChange: (String) -> Unit,
    cursorEndRequestId: Int = 0,
    selectAllOnFocusGain: Boolean = false,
    syncKey: Any? = Unit
): SynchronizedTextFieldHandle {
    val textFieldState = remember(syncKey) { TextFieldState(initialText = externalText) }
    val unackedLocalTexts = remember(syncKey) { ArrayDeque<String>() }
    var suppressProgrammaticText by remember(syncKey) { mutableStateOf<String?>(null) }
    var lastDispatchedText by remember(syncKey) { mutableStateOf(externalText) }
    var previousExternalText by remember(syncKey) { mutableStateOf(externalText) }
    var wasFocused by remember(syncKey) { mutableStateOf(isFocused) }
    var lastHandledCursorEndId by remember(syncKey) { mutableStateOf(cursorEndRequestId) }
    var deferredExternalText by remember(syncKey) { mutableStateOf<String?>(null) }

    val hasActiveComposition = textFieldState.composition != null
    val currentOnTextChange by rememberUpdatedState(onTextChange)

    val enqueueLocalText: (String) -> Unit = remember(syncKey) {
        { text ->
            if (unackedLocalTexts.lastOrNull() != text) {
                if (unackedLocalTexts.size >= MAX_UNACKED_LOCAL_TEXTS) {
                    unackedLocalTexts.removeFirst()
                }
                unackedLocalTexts.addLast(text)
            }
        }
    }

    val syncInputTransformation = remember(syncKey, textFieldState) {
        InputTransformation {
            val currentText = asCharSequence().toString()
            if (currentText != lastDispatchedText) {
                deferredExternalText = null
                lastDispatchedText = currentText
                enqueueLocalText(currentText)
                currentOnTextChange(currentText)
            }
        }
    }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .distinctUntilChanged()
            .collect { currentText ->
                val suppressed = suppressProgrammaticText
                if (suppressed != null && currentText == suppressed) {
                    suppressProgrammaticText = null
                    lastDispatchedText = currentText
                    return@collect
                }
                if (currentText == lastDispatchedText) {
                    return@collect
                }
                suppressProgrammaticText = null
                deferredExternalText = null
                lastDispatchedText = currentText
                enqueueLocalText(currentText)
                currentOnTextChange(currentText)
            }
    }

    LaunchedEffect(isFocused, externalText, cursorEndRequestId, selectAllOnFocusGain, hasActiveComposition) {
        val forceCursorEnd = cursorEndRequestId != lastHandledCursorEndId
        val externalTextChanged = externalText != previousExternalText
        previousExternalText = externalText
        val fieldText = textFieldState.text.toString()

        if (forceCursorEnd) {
            lastHandledCursorEndId = cursorEndRequestId
            deferredExternalText = null
            unackedLocalTexts.clear()
            if (fieldText != externalText) {
                suppressProgrammaticText = externalText
            }
            lastDispatchedText = externalText
            textFieldState.edit {
                if (toString() != externalText) {
                    replace(0, length, externalText)
                }
                selection = TextRange(length)
            }
        } else if (fieldText == externalText) {
            deferredExternalText = null
            unackedLocalTexts.clear()
            if (selectAllOnFocusGain && isFocused && !wasFocused && !hasActiveComposition && fieldText.isNotEmpty()) {
                textFieldState.edit {
                    selection = TextRange(0, length)
                }
            }
        } else if (!externalTextChanged && unackedLocalTexts.isNotEmpty()) {
            // Focus/flag changed while local IME typing is already ahead of unchanged externalText.
        } else {
            val echoIndex = unackedLocalTexts.indexOf(externalText)
            if (echoIndex >= 0) {
                deferredExternalText = null
                repeat(echoIndex + 1) { unackedLocalTexts.removeFirst() }
            } else if (hasActiveComposition) {
                // Never clobber an active phonetic/Probhat/Indic IME composing region mid-word.
                deferredExternalText = externalText
            } else if (externalTextChanged || deferredExternalText == externalText) {
                deferredExternalText = null
                unackedLocalTexts.clear()
                suppressProgrammaticText = externalText
                lastDispatchedText = externalText
                textFieldState.edit {
                    replace(0, length, externalText)
                    selection = if (selectAllOnFocusGain && isFocused && !wasFocused && length > 0) {
                        TextRange(0, length)
                    } else {
                        TextRange(length)
                    }
                }
            }
        }
        wasFocused = isFocused
    }

    val clearAction = remember(syncKey, textFieldState) {
        {
            deferredExternalText = null
            if (textFieldState.text.isNotEmpty()) {
                enqueueLocalText("")
                suppressProgrammaticText = ""
                lastDispatchedText = ""
                textFieldState.edit {
                    replace(0, length, "")
                    selection = TextRange.Zero
                }
            } else {
                lastDispatchedText = ""
            }
            currentOnTextChange("")
        }
    }

    return remember(textFieldState, syncInputTransformation, clearAction) {
        SynchronizedTextFieldHandle(
            state = textFieldState,
            inputTransformation = syncInputTransformation,
            onClearInternal = clearAction
        )
    }
}

private const val MAX_UNACKED_LOCAL_TEXTS = 128

fun KeyboardActions.toKeyboardActionHandler(imeAction: ImeAction): KeyboardActionHandler? {
    val callback = when (imeAction) {
        ImeAction.Done -> onDone
        ImeAction.Go -> onGo
        ImeAction.Next -> onNext
        ImeAction.Previous -> onPrevious
        ImeAction.Search -> onSearch
        ImeAction.Send -> onSend
        else -> onDone ?: onGo ?: onSearch ?: onSend ?: onNext ?: onPrevious
    } ?: return null

    return KeyboardActionHandler { performDefaultAction ->
        val scope = object : KeyboardActionScope {
            override fun defaultKeyboardAction(imeAction: ImeAction) {
                performDefaultAction()
            }
        }
        callback.invoke(scope)
    }
}
