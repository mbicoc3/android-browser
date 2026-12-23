package com.example.core.webengine

import android.content.Context
import com.example.core.common.OrbitShareHelper
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession

/**
 * Builds GeckoView [GeckoSession.PromptDelegate] instances mapping JS alerts/confirms/prompts,
 * file pickers, HTML <select> choices, date/time/color pickers, HTTP auth, repost/unload,
 * and popup confirmation prompts to Orbit's UI layer.
 */
internal object GeckoPromptDelegateFactory {

    fun build(
        tabId: String,
        urlProvider: () -> String,
        appContextProvider: () -> Context?,
        chromeHandlersProvider: () -> EngineChromeUiHandlers?
    ): GeckoSession.PromptDelegate = object : GeckoSession.PromptDelegate {

        override fun onAlertPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.AlertPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onJsDialog ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineJsDialogRequest.Alert(
                    tabId = tabId,
                    url = urlProvider(),
                    message = prompt.message.orEmpty(),
                    onConfirm = { result.complete(prompt.dismiss()) },
                    onCancel = { result.complete(prompt.dismiss()) }
                )
            )
            return result
        }

        override fun onButtonPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.ButtonPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onJsDialog ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineJsDialogRequest.Confirm(
                    tabId = tabId,
                    url = urlProvider(),
                    message = prompt.message.orEmpty(),
                    onConfirm = {
                        result.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE))
                    },
                    onCancel = {
                        result.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE))
                    }
                )
            )
            return result
        }

        override fun onTextPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.TextPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onJsDialog ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineJsDialogRequest.Prompt(
                    tabId = tabId,
                    url = urlProvider(),
                    message = prompt.message.orEmpty(),
                    defaultValue = prompt.defaultValue.orEmpty(),
                    onConfirm = { text -> result.complete(prompt.confirm(text)) },
                    onCancel = { result.complete(prompt.dismiss()) }
                )
            )
            return result
        }

        override fun onFilePrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.FilePrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onShowFileChooser ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            val completed = java.util.concurrent.atomic.AtomicBoolean(false)
            val finishDismiss: () -> Unit = {
                if (completed.compareAndSet(false, true)) {
                    result.complete(prompt.dismiss())
                }
            }
            val allowMultiple = prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE
            val isDirectory = prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.FOLDER
            val mimeTypes = if (isDirectory) emptyList() else prompt.mimeTypes?.toList().orEmpty()
            val captureMode = if (isDirectory) {
                EngineFileCaptureMode.NONE
            } else {
                when (prompt.capture) {
                    GeckoSession.PromptDelegate.FilePrompt.Capture.USER -> EngineFileCaptureMode.USER
                    GeckoSession.PromptDelegate.FilePrompt.Capture.ENVIRONMENT -> EngineFileCaptureMode.ENVIRONMENT
                    GeckoSession.PromptDelegate.FilePrompt.Capture.ANY -> EngineFileCaptureMode.ANY
                    else -> EngineFileCaptureMode.NONE
                }
            }
            val handled = runCatching {
                handler(
                    EngineFileChooserRequest(
                        allowMultiple = allowMultiple,
                        acceptTypes = mimeTypes,
                        captureEnabled = captureMode != EngineFileCaptureMode.NONE,
                        captureMode = captureMode,
                        isDirectory = isDirectory,
                        onResult = { uris ->
                            if (uris.isNullOrEmpty()) {
                                finishDismiss()
                            } else {
                                val ctx = appContextProvider()
                                if (ctx == null) {
                                    finishDismiss()
                                } else if (isDirectory) {
                                    if (completed.compareAndSet(false, true)) {
                                        val response = runCatching {
                                            prompt.confirm(ctx, arrayOf(uris.first()))
                                        }.getOrElse { prompt.dismiss() }
                                        result.complete(response)
                                    }
                                } else {
                                    GeckoFilePromptStaging.stageAsync(ctx, uris) { stagedUris ->
                                        if (completed.compareAndSet(false, true)) {
                                            val response = runCatching {
                                                prompt.confirm(ctx, stagedUris)
                                            }.getOrElse { prompt.dismiss() }
                                            result.complete(response)
                                        }
                                    }
                                }
                            }
                        }
                    )
                )
            }.getOrDefault(false)
            if (!handled) finishDismiss()
            return result
        }

        override fun onChoicePrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.ChoicePrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onWebPrompt ?: return null
            val items = flattenChoiceOptions(prompt.choices.orEmpty())
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineWebPromptRequest.Choice(
                    tabId = tabId,
                    url = urlProvider(),
                    title = prompt.message ?: prompt.title.orEmpty(),
                    isMultiple = prompt.type == GeckoSession.PromptDelegate.ChoicePrompt.Type.MULTIPLE,
                    items = items,
                    onConfirm = { ids ->
                        if (prompt.type == GeckoSession.PromptDelegate.ChoicePrompt.Type.MULTIPLE) {
                            result.complete(prompt.confirm(ids.toTypedArray()))
                        } else {
                            val picked = ids.firstOrNull()
                            if (picked != null) result.complete(prompt.confirm(picked))
                            else result.complete(prompt.dismiss())
                        }
                    },
                    onCancel = { result.complete(prompt.dismiss()) }
                )
            )
            return result
        }

        override fun onDateTimePrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.DateTimePrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onWebPrompt ?: return null
            val mode = when (prompt.type) {
                GeckoSession.PromptDelegate.DateTimePrompt.Type.TIME -> EngineDateTimeMode.TIME
                GeckoSession.PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL -> EngineDateTimeMode.DATETIME_LOCAL
                GeckoSession.PromptDelegate.DateTimePrompt.Type.MONTH -> EngineDateTimeMode.MONTH
                GeckoSession.PromptDelegate.DateTimePrompt.Type.WEEK -> EngineDateTimeMode.WEEK
                else -> EngineDateTimeMode.DATE
            }
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineWebPromptRequest.DateTime(
                    tabId = tabId,
                    url = urlProvider(),
                    title = prompt.title.orEmpty(),
                    mode = mode,
                    defaultValue = prompt.defaultValue.orEmpty(),
                    minValue = prompt.minValue.orEmpty(),
                    maxValue = prompt.maxValue.orEmpty(),
                    onConfirm = { value -> result.complete(prompt.confirm(value)) },
                    onCancel = { result.complete(prompt.dismiss()) }
                )
            )
            return result
        }

        override fun onColorPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.ColorPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onWebPrompt ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineWebPromptRequest.Color(
                    tabId = tabId,
                    url = urlProvider(),
                    title = prompt.title.orEmpty(),
                    defaultValue = prompt.defaultValue ?: "#2563EB",
                    predefinedValues = prompt.predefinedValues?.toList().orEmpty(),
                    onConfirm = { colorHex -> result.complete(prompt.confirm(colorHex)) },
                    onCancel = { result.complete(prompt.dismiss()) }
                )
            )
            return result
        }

        override fun onAuthPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.AuthPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onWebPrompt ?: return null
            val opts = prompt.authOptions
            val flags = opts?.flags ?: 0
            val onlyPassword = (flags and GeckoSession.PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0
            val previousFailed = (flags and GeckoSession.PromptDelegate.AuthPrompt.AuthOptions.Flags.PREVIOUS_FAILED) != 0
            val isProxy = (flags and GeckoSession.PromptDelegate.AuthPrompt.AuthOptions.Flags.PROXY) != 0
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineWebPromptRequest.Auth(
                    tabId = tabId,
                    url = opts?.uri?.takeIf { it.isNotBlank() } ?: urlProvider(),
                    message = prompt.message ?: prompt.title.orEmpty(),
                    defaultUsername = opts?.username.orEmpty(),
                    onlyPassword = onlyPassword,
                    previousFailed = previousFailed,
                    isProxy = isProxy,
                    onConfirm = { username, password ->
                        val response = if (onlyPassword || username == null) {
                            prompt.confirm(password)
                        } else {
                            prompt.confirm(username, password)
                        }
                        result.complete(response)
                    },
                    onCancel = { result.complete(prompt.dismiss()) }
                )
            )
            return result
        }

        override fun onRepostConfirmPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.RepostConfirmPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onWebPrompt ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineWebPromptRequest.ConfirmAction(
                    tabId = tabId,
                    url = urlProvider(),
                    kind = EngineConfirmActionKind.REPOST,
                    onConfirm = { result.complete(prompt.confirm(AllowOrDeny.ALLOW)) },
                    onCancel = { result.complete(prompt.confirm(AllowOrDeny.DENY)) }
                )
            )
            return result
        }

        override fun onBeforeUnloadPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.BeforeUnloadPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onWebPrompt ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineWebPromptRequest.ConfirmAction(
                    tabId = tabId,
                    url = urlProvider(),
                    kind = EngineConfirmActionKind.BEFORE_UNLOAD,
                    onConfirm = { result.complete(prompt.confirm(AllowOrDeny.ALLOW)) },
                    onCancel = { result.complete(prompt.confirm(AllowOrDeny.DENY)) }
                )
            )
            return result
        }

        override fun onPopupPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.PopupPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onWebPrompt ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineWebPromptRequest.ConfirmAction(
                    tabId = tabId,
                    url = urlProvider(),
                    kind = EngineConfirmActionKind.POPUP,
                    targetUrl = prompt.targetUri.orEmpty(),
                    onConfirm = { result.complete(prompt.confirm(AllowOrDeny.ALLOW)) },
                    onCancel = { result.complete(prompt.confirm(AllowOrDeny.DENY)) }
                )
            )
            return result
        }

        override fun onFolderUploadPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.FolderUploadPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onWebPrompt ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineWebPromptRequest.ConfirmAction(
                    tabId = tabId,
                    url = urlProvider(),
                    kind = EngineConfirmActionKind.FOLDER_UPLOAD,
                    targetUrl = prompt.directoryName.orEmpty(),
                    onConfirm = { result.complete(prompt.confirm(AllowOrDeny.ALLOW)) },
                    onCancel = { result.complete(prompt.confirm(AllowOrDeny.DENY)) }
                )
            )
            return result
        }

        override fun onRedirectPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.RedirectPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val handler = chromeHandlersProvider()?.onWebPrompt ?: return null
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            handler(
                EngineWebPromptRequest.ConfirmAction(
                    tabId = tabId,
                    url = urlProvider(),
                    kind = EngineConfirmActionKind.REDIRECT,
                    targetUrl = prompt.targetUri.orEmpty(),
                    onConfirm = { result.complete(prompt.confirm(AllowOrDeny.ALLOW)) },
                    onCancel = { result.complete(prompt.confirm(AllowOrDeny.DENY)) }
                )
            )
            return result
        }

        override fun onSharePrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.SharePrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
            val ctx = appContextProvider() ?: return GeckoResult.fromValue(
                prompt.confirm(GeckoSession.PromptDelegate.SharePrompt.Result.FAILURE)
            )
            val payload = buildWebShareText(
                title = prompt.title,
                text = prompt.text,
                uri = prompt.uri
            )
            if (payload.isBlank()) {
                return GeckoResult.fromValue(
                    prompt.confirm(GeckoSession.PromptDelegate.SharePrompt.Result.ABORT)
                )
            }
            val shared = runCatching {
                OrbitShareHelper.shareWithChooser(ctx, prompt.title, payload)
                true
            }.getOrDefault(false)
            return GeckoResult.fromValue(
                prompt.confirm(
                    if (shared) GeckoSession.PromptDelegate.SharePrompt.Result.SUCCESS
                    else GeckoSession.PromptDelegate.SharePrompt.Result.FAILURE
                )
            )
        }
    }

    internal fun buildWebShareText(title: String?, text: String?, uri: String?): String {
        val cleanText = text?.trim().orEmpty()
        val cleanUri = uri?.trim().orEmpty()
        return when {
            cleanText.isNotBlank() && cleanUri.isNotBlank() ->
                if (cleanText.contains(cleanUri)) cleanText else "$cleanText\n$cleanUri"
            cleanUri.isNotBlank() -> cleanUri
            cleanText.isNotBlank() -> cleanText
            else -> title?.trim().orEmpty()
        }
    }

    internal fun flattenChoiceOptions(
        choices: Array<out GeckoSession.PromptDelegate.ChoicePrompt.Choice>,
        indented: Boolean = false
    ): List<EngineChoiceOption> = buildList {
        for (choice in choices) {
            val children = choice.items
            if (children != null && children.isNotEmpty()) {
                add(
                    EngineChoiceOption(
                        id = choice.id,
                        label = choice.label,
                        disabled = true,
                        isGroupHeader = true,
                        isIndented = indented
                    )
                )
                addAll(flattenChoiceOptions(children, indented = true))
            } else {
                add(
                    EngineChoiceOption(
                        id = choice.id,
                        label = choice.label,
                        selected = choice.selected,
                        disabled = choice.disabled,
                        separator = choice.separator,
                        isGroupHeader = false,
                        isIndented = indented
                    )
                )
            }
        }
    }
}
