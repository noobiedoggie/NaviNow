package app.navinow

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.*
import android.view.WindowManager.LayoutParams
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.*
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.navinow.ui.OverlayScreen
import kotlinx.coroutines.*
import kotlin.math.hypot

/**
 * Navi over other apps. Everything visible lives in one window that ignores touches, so it never gets in the way
 * and animates without relayouts. A small invisible window sits on the square: drag it to move Navi, tap it to stop,
 * hold it and let go to turn the microphone off or on.
 */
class Overlay(private val service: AccessibilityService, vault: Vault, private val onTap: () -> Unit, private val onMic: () -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val scope = MainScope()
    private val density = service.resources.displayMetrics.density
    private val dock = wm.maximumWindowMetrics.run {
        Dock(density, windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top, vault, IntSize(bounds.width(), bounds.height()))
    }
    private var owner: Owner? = null
    private var view: ComposeView? = null
    private var handle: Handle? = null
    private var leaving: Job? = null
    private var open = false

    private class Owner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
        fun up() { saved.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
        fun down() { registry.currentState = Lifecycle.State.DESTROYED }
    }

    fun show() {
        leaving?.cancel(); leaving = null
        if (view != null) return
        val o = Owner().also { it.up() }
        val v = ComposeView(service).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setContent { OverlayScreen(dock) }
        }
        wm.addView(v, params(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_KEEP_SCREEN_ON))
        val h = Handle()
        wm.addView(h, spot())
        owner = o; view = v; handle = h
        dock.moved = ::place
    }

    fun hide() {
        if (view == null || leaving != null) return
        // Leave the square the time to shrink away.
        leaving = scope.launch {
            delay(420)
            view?.let { runCatching { wm.removeViewImmediate(it) } }
            handle?.let { runCatching { wm.removeViewImmediate(it) } }
            dock.moved = {}
            owner?.down()
            view = null; handle = null; owner = null; leaving = null
            Navi.behind.value = null
        }
    }

    /** Runs a gesture of the agent, letting it through when it lands on what lies under the square. */
    suspend fun under(area: Rect, act: suspend () -> Boolean): Boolean {
        val at = dock.at; val r = dock.side / 2 + 4 * density
        if (handle == null || !Rect((at.x - r).toInt(), (at.y - r).toInt(), (at.x + r).toInt(), (at.y + r).toInt()).intersects(area.left, area.top, area.right + 1, area.bottom + 1)) return act()
        withContext(Dispatchers.Main) { open = true; place() }
        delay(64) // the input system learns about it on the next frames
        try { return act() } finally { withContext(NonCancellable + Dispatchers.Main) { open = false; place() } }
    }

    private fun place() { handle?.let { runCatching { wm.updateViewLayout(it, spot()) } } }

    private fun spot(): LayoutParams {
        val s = (dock.side + 8 * density).toInt()
        return params(s, s, if (open) LayoutParams.FLAG_NOT_TOUCHABLE else 0).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (dock.at.x - s / 2).toInt(); y = (dock.at.y - s / 2).toInt()
        }
    }

    /** Catches the finger. The window itself only moves once the finger has left. */
    private inner class Handle : View(service) {
        private val slop = ViewConfiguration.get(service).scaledTouchSlop
        private var tracker: VelocityTracker? = null
        private var start = Offset.Zero
        private var grip = Offset.Zero
        private var dragging = false
        /** Held long enough: letting go acts on the microphone. */
        private var armed = false
        private val hold = Runnable { armed = true; dock.squeeze = 2; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { onTap() }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            // Near the edge of the screen, the finger moves Navi instead of going back.
            systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t))
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val p = Offset(e.rawX, e.rawY)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    start = p; grip = dock.at - p; dragging = false; armed = false; tracker = VelocityTracker.obtain()
                    dock.squeeze = 1; postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    // A finger that waits trembles: once armed, only a clear move drags.
                    if (!dragging && hypot(p.x - start.x, p.y - start.y) > slop * (if (armed) 3 else 1)) { release(); dragging = true; performHapticFeedback(HapticFeedbackConstants.GESTURE_START); grip = dock.at - p }
                    if (dragging) dock.drag(p + grip)
                }
                MotionEvent.ACTION_UP -> {
                    val mic = armed; release()
                    if (mic) onMic() else if (!dragging) performClick() else tracker?.let { it.computeCurrentVelocity(1000); dock.drop(Offset(it.xVelocity, it.yVelocity)) }
                    performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                }
                MotionEvent.ACTION_CANCEL -> { release(); if (dragging) dock.drop(Offset.Zero) }
            }
            // Speeds are measured on the screen, not in the window.
            tracker?.let { t -> MotionEvent.obtain(e).run { setLocation(e.rawX, e.rawY); t.addMovement(this); recycle() } }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { tracker?.recycle(); tracker = null; dragging = false }
            return true
        }

        private fun release() { removeCallbacks(hold); armed = false; dock.squeeze = 0 }
    }

    private fun params(w: Int, h: Int, flags: Int) = LayoutParams(
        w, h, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_HARDWARE_ACCELERATED or flags,
        PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        title = "Navi"
    }
}
