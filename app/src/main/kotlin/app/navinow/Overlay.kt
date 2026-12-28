package app.navinow

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.*
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.navinow.ui.OverlayScreen
import kotlinx.coroutines.*

/**
 * Navi over other apps. Everything visible lives in one window that ignores touches, so it never gets in the way
 * and animates without relayouts. A tiny invisible second window sits on the capsule to catch the tap that stops Navi.
 */
class Overlay(private val service: AccessibilityService, private val onTap: () -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val scope = MainScope()
    private var owner: Owner? = null
    private var view: ComposeView? = null
    private var button: View? = null
    private var leaving: Job? = null
    private var follow: Job? = null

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
            setContent { OverlayScreen() }
        }
        wm.addView(v, params(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_KEEP_SCREEN_ON))
        val d = service.resources.displayMetrics.density
        val b = View(service).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { onTap() }
        }
        val bar = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
        fun place(phase: Phase) = params(((if (phase == Phase.ACTING) 150 else 200) * d).toInt(), ((if (phase == Phase.ACTING) 34 else 60) * d).toInt(), 0).apply {
            gravity = Gravity.TOP or if (phase == Phase.ACTING) Gravity.START else Gravity.CENTER_HORIZONTAL
            y = if (phase == Phase.ACTING) 0 else bar + (8 * d).toInt()
        }
        wm.addView(b, place(Navi.phase.value))
        follow = scope.launch { Navi.phase.collect { p -> runCatching { wm.updateViewLayout(b, place(p)) } } }
        owner = o; view = v; button = b
    }

    fun hide() {
        if (view == null || leaving != null) return
        // Leave the capsule the time to fold away.
        leaving = scope.launch {
            delay(420)
            view?.let { runCatching { wm.removeViewImmediate(it) } }
            button?.let { runCatching { wm.removeViewImmediate(it) } }
            follow?.cancel()
            owner?.down()
            view = null; button = null; owner = null; leaving = null
            Navi.behind.value = null
        }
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
