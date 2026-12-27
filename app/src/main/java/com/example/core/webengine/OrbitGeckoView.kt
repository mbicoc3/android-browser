package com.example.core.webengine

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.SparseArray
import android.view.MotionEvent
import android.view.View
import android.view.ViewStructure
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import androidx.core.view.WindowInsetsCompat
import org.mozilla.geckoview.Autofill
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController

/**
 * [GeckoView] subclass with explicit Android System Autofill policy synchronization,
 * Incognito commit/structure blocking, and safe manual/post-dismiss autofill triggering.
 */
class OrbitGeckoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GeckoView(context, attrs) {

    private var platformAutofillDelegate: Autofill.Delegate? = null
    private var currentPolicy: OrbitAutofillPolicy = OrbitAutofillPolicy()
    private var hasSyncedPolicy: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingFocusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null
    private var pendingFocusTimeout: Runnable? = null

    private val scratchRect = Rect()
    private val scratchLocation = IntArray(2)

    private var lastWindowVisibility: Int = View.GONE
    private var lastSurfaceRefreshAtMs: Long = 0L

    var onSystemAutofillApplied: (() -> Unit)? = null
    var onAutofillFocusStateChanged: ((Boolean) -> Unit)? = null
    var onTouchInputDetail: ((PanZoomController.InputResultDetail) -> Unit)? = null
    var shouldQueryTouchDetail: ((MotionEvent) -> Boolean)? = null
    var onWindowBecameVisible: (() -> Unit)? = null
    var onWindowHidden: (() -> Unit)? = null

    /**
     * Rebuilds GeckoView's underlying SurfaceView/TextureView via GeckoView's official API
     * without reloading DOM/JS state. Throttled to prevent rapid visibility flicker loops.
     */
    fun refreshSurfaceIfAttached(minIntervalMs: Long = 250L) {
        if (!isAttachedToWindow || windowVisibility != View.VISIBLE || session == null) return
        val now = android.os.SystemClock.uptimeMillis()
        if (lastSurfaceRefreshAtMs > 0L && (now - lastSurfaceRefreshAtMs) < minIntervalMs) return
        lastSurfaceRefreshAtMs = now
        runCatching { requestNewSurface() }
        requestLayout()
        postInvalidateOnAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        val previous = lastWindowVisibility
        lastWindowVisibility = visibility
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE && previous != View.VISIBLE) {
            onWindowBecameVisible?.invoke()
        } else if (visibility != View.VISIBLE && previous == View.VISIBLE) {
            onWindowHidden?.invoke()
        }
    }

    /**
     * When true, top/bottom system bar insets already consumed by Compose chrome are stripped
     * before reaching GeckoView so `env(safe-area-inset-top/bottom)` is never double-padded
     * while horizontal cutout insets (`left`/`right`) continue to flow through.
     */
    var suppressConsumedTopBottomInsets: Boolean = false

    /**
     * When true, IME bottom insets already applied by Compose layout padding are stripped so
     * `100dvh`, `position: fixed; bottom: 0`, and `interactive-widget` pages do not shrink twice.
     */
    var suppressConsumedImeInset: Boolean = false

    override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (!suppressConsumedTopBottomInsets && !suppressConsumedImeInset) {
            return super.dispatchApplyWindowInsets(insets)
        }
        val compat = WindowInsetsCompat.toWindowInsetsCompat(insets, this)
        val sanitized = OrbitViewportMetrics.stripConsumedWindowInsets(
            insets = compat,
            suppressTop = suppressConsumedTopBottomInsets,
            suppressBottom = suppressConsumedTopBottomInsets,
            suppressIme = suppressConsumedImeInset
        )
        val sanitizedPlatform = sanitized.toWindowInsets() ?: return super.dispatchApplyWindowInsets(insets)
        return super.dispatchApplyWindowInsets(sanitizedPlatform)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val listener = onTouchInputDetail
        val action = event.actionMasked
        if (listener == null || session == null ||
            action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
        ) {
            return super.onTouchEvent(event)
        }
        if (action == MotionEvent.ACTION_DOWN && !isFocused) {
            requestFocus()
        }
        val shouldQuery = shouldQueryTouchDetail?.invoke(event) ?: (action == MotionEvent.ACTION_DOWN)
        if (!shouldQuery) {
            return super.onTouchEvent(event)
        }
        return runCatching {
            onTouchEventForDetailResult(event).accept(
                { detail ->
                    if (detail != null) {
                        listener(detail)
                    }
                },
                { _ -> }
            )
            true
        }.getOrElse {
            super.onTouchEvent(event)
        }
    }

    private val wrappedAutofillDelegate = OrbitGeckoAutofillDelegate(
        delegateProvider = { platformAutofillDelegate },
        policyProvider = { currentPolicy },
        onFocusChanged = { focused -> onAutofillFocusStateChanged?.invoke(focused) }
    )

    internal val activePolicyForTesting: OrbitAutofillPolicy
        get() = currentPolicy

    override fun setSession(session: GeckoSession) {
        super.setSession(session)
        ensureWrappedDelegate(session)
        applyPolicyFlags()
    }

    override fun releaseSession(): GeckoSession? {
        val current = session
        if (current != null && runCatching { current.autofillDelegate }.getOrNull() === wrappedAutofillDelegate) {
            runCatching { current.autofillDelegate = null }
        }
        platformAutofillDelegate = null
        return super.releaseSession()
    }

    override fun setAutofillEnabled(enabled: Boolean) {
        super.setAutofillEnabled(enabled)
        if (enabled) {
            ensureWrappedDelegate(session)
        }
    }

    fun syncAutofillPolicy(
        enabled: Boolean,
        isIncognito: Boolean,
        allowInPrivate: Boolean,
        url: String?
    ) {
        val wasAllowed = currentPolicy.allowed
        val next = OrbitAutofillPolicy.forSession(
            enabled = enabled,
            isIncognito = isIncognito,
            allowInPrivate = allowInPrivate,
            url = url
        )
        val changed = !hasSyncedPolicy || next != currentPolicy
        hasSyncedPolicy = true
        if (changed) {
            currentPolicy = next
        }
        val activeSession = session
        val delegateAttached = activeSession == null || activeSession.autofillDelegate === wrappedAutofillDelegate
        if (changed || !delegateAttached) {
            applyPolicyFlags(becameAllowed = !wasAllowed && next.allowed)
        }
    }

    override fun onProvideAutofillVirtualStructure(structure: ViewStructure, flags: Int) {
        if (!currentPolicy.allowed) return
        runCatching { super.onProvideAutofillVirtualStructure(structure, flags) }
    }

    override fun isVisibleToUserForAutofill(virtualId: Int): Boolean {
        if (!currentPolicy.allowed) return false
        return runCatching { super.isVisibleToUserForAutofill(virtualId) }.getOrDefault(true)
    }

    override fun autofill(values: SparseArray<AutofillValue>) {
        if (!currentPolicy.allowed) return
        var hasTextValues = false
        for (i in 0 until values.size()) {
            val value = values.valueAt(i)
            if (value != null && value.isText && !value.textValue.isNullOrEmpty()) {
                hasTextValues = true
                break
            }
        }
        runCatching { super.autofill(values) }
        if (hasTextValues) {
            onSystemAutofillApplied?.invoke()
        }
    }

    fun requestSystemAutofill(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (!currentPolicy.allowed || !isAttachedToWindow) return false
        val afm = runCatching { context.getSystemService(AutofillManager::class.java) }.getOrNull()
            ?: return false
        if (!runCatching { afm.isEnabled }.getOrDefault(false)) return false

        val activeSession = session ?: return false
        val afSession = runCatching { activeSession.autofillSession }.getOrNull() ?: return false
        val target = resolveAutofillTarget(afSession) ?: return false
        val (virtualId, bounds) = target
        if (!isFocused) {
            requestFocus()
        }
        return runCatching {
            afm.notifyViewEntered(this, virtualId, bounds)
            afm.requestAutofill(this, virtualId, bounds)
            true
        }.getOrDefault(false)
    }

    fun requestSystemAutofillWhenFocused(
        timeoutMs: Long = 1_500L,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        clearPendingFocusRequest()
        if (!currentPolicy.allowed || !isAttachedToWindow) {
            onResult?.invoke(false)
            return
        }
        if (hasWindowFocus()) {
            post {
                val ok = requestSystemAutofill()
                onResult?.invoke(ok)
            }
            return
        }
        val observer = viewTreeObserver
        if (!observer.isAlive) {
            onResult?.invoke(false)
            return
        }
        lateinit var focusListener: ViewTreeObserver.OnWindowFocusChangeListener
        val timeoutRunnable = Runnable {
            clearPendingFocusRequest()
            val ok = if (hasWindowFocus()) requestSystemAutofill() else false
            onResult?.invoke(ok)
        }
        focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (!hasFocus) return@OnWindowFocusChangeListener
            clearPendingFocusRequest()
            post {
                val ok = requestSystemAutofill()
                onResult?.invoke(ok)
            }
        }
        pendingFocusListener = focusListener
        pendingFocusTimeout = timeoutRunnable
        observer.addOnWindowFocusChangeListener(focusListener)
        mainHandler.postDelayed(timeoutRunnable, timeoutMs.coerceAtLeast(250L))
    }

    override fun onDetachedFromWindow() {
        clearPendingFocusRequest()
        super.onDetachedFromWindow()
    }

    private fun ensureWrappedDelegate(targetSession: GeckoSession?) {
        val activeSession = targetSession ?: return
        val existing = runCatching { activeSession.autofillDelegate }.getOrNull()
        if (existing != null && existing !is OrbitGeckoAutofillDelegate) {
            platformAutofillDelegate = existing
        }
        if (existing !== wrappedAutofillDelegate) {
            runCatching { activeSession.autofillDelegate = wrappedAutofillDelegate }
        }
    }

    private fun applyPolicyFlags(becameAllowed: Boolean = false) {
        val allowed = currentPolicy.allowed
        if (autofillEnabled != allowed) {
            super.setAutofillEnabled(allowed)
        }
        ensureWrappedDelegate(session)
        val desiredImportance = if (allowed) {
            View.IMPORTANT_FOR_AUTOFILL_YES
        } else {
            View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        if (importantForAutofill != desiredImportance) {
            importantForAutofill = desiredImportance
        }
        if (becameAllowed && isAttachedToWindow && hasWindowFocus()) {
            renotifyFocusedNodeForAutofill()
        }
    }

    private fun renotifyFocusedNodeForAutofill() {
        val activeSession = session ?: return
        val afSession = runCatching { activeSession.autofillSession }.getOrNull() ?: return
        val focusedNode = afSession.focused ?: return
        val focusedData = afSession.focusedData ?: return
        val delegate = platformAutofillDelegate ?: return
        onAutofillFocusStateChanged?.invoke(true)
        runCatching { delegate.onNodeFocus(activeSession, focusedNode, focusedData) }
    }

    private fun resolveAutofillTarget(afSession: Autofill.Session): Pair<Int, Rect>? {
        val focusedNode = afSession.focused
        val focusedData = afSession.focusedData
        if (focusedNode != null && focusedData != null) {
            return focusedData.id to resolveNodeBounds(afSession, focusedNode)
        }
        val root = afSession.root
        val queue = ArrayDeque<Autofill.Node>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_AUTOFILL_SCAN_NODES) {
            val node = queue.removeFirst()
            visited++
            val data = afSession.dataFor(node)
            if (node != root && node.enabled && node.focusable &&
                (node.inputType != 0 || node.hint != Autofill.Hint.NONE)
            ) {
                return data.id to resolveNodeBounds(afSession, node)
            }
            node.children.forEach { child -> queue.add(child) }
        }
        return null
    }

    private fun resolveNodeBounds(afSession: Autofill.Session, node: Autofill.Node): Rect {
        scratchRect.set(node.screenRect)
        if (!scratchRect.isEmpty) {
            return Rect(scratchRect)
        }
        val defaultDims = afSession.defaultDimensions
        if (!defaultDims.isEmpty) {
            return Rect(defaultDims)
        }
        getLocationOnScreen(scratchLocation)
        val left = scratchLocation[0]
        val top = scratchLocation[1]
        return Rect(left, top, left + width.coerceAtLeast(1), top + (height / 4).coerceAtLeast(1))
    }

    private fun clearPendingFocusRequest() {
        pendingFocusTimeout?.let { mainHandler.removeCallbacks(it) }
        pendingFocusTimeout = null
        val listener = pendingFocusListener
        pendingFocusListener = null
        if (listener != null && viewTreeObserver.isAlive) {
            runCatching { viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
        }
    }

    private companion object {
        private const val MAX_AUTOFILL_SCAN_NODES = 64
    }
}
