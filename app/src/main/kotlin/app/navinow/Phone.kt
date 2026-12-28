package app.navinow

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import app.navinow.core.Device
import app.navinow.core.Names
import app.navinow.core.Node
import app.navinow.core.Pixels
import app.navinow.core.Screen
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.math.abs

private const val PLAY = "com.android.vending"

/** The real phone, driven through the accessibility service. */
class Phone(private val service: AccessibilityService) : Device {
    @Volatile var lastEvent = 0L
    private var handles = HashMap<Int, AccessibilityNodeInfo>()
    private var lastShot = 0L

    // ---- Seeing

    override suspend fun observe(): Screen = coroutineScope {
        val shot = async(Dispatchers.Default) { capture()?.let(::shrink) }
        val size = screen()
        var (app, nodes) = withContext(Dispatchers.Default) { read(size) }
        // A window that has just opened may still be empty.
        for (n in 1..3) if (nodes.isEmpty()) { delay(250); withContext(Dispatchers.Default) { read(size) }.let { app = it.first; nodes = it.second } }
        val bmp = shot.await()
        val jpeg = bmp?.let { b -> ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 62, it) }.toByteArray() }
        Screen(app, size.width(), size.height(), nodes, jpeg, bmp?.let(::pixels))
    }

    override suspend fun look(): Pixels? = withContext(Dispatchers.Default) { capture()?.let(::shrink)?.let(::pixels) }

    private fun pixels(b: Bitmap) = Pixels(b.width, b.height, IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }, screen().width().toFloat() / b.width)

    private fun shrink(b: Bitmap): Bitmap {
        val w = 720
        val s = Bitmap.createScaledBitmap(b, w, b.height * w / b.width, true)
        if (s !== b) b.recycle()
        return s
    }

    /** What the agent looks at: the app alone when Android can give it, so that Navi's own square never hides a thing. */
    suspend fun capture(): Bitmap? {
        if (Build.VERSION.SDK_INT >= 34) front()?.let { w ->
            val size = screen()
            shoot { run, back -> service.takeScreenshotOfWindow(w, run, back) }
                ?.takeIf { abs(it.width * size.height() - it.height * size.width()) < it.width * size.height() / 50 }?.let { return it }
        }
        return display()
    }

    /** The whole screen, or null when the app forbids it. */
    suspend fun display(): Bitmap? = shoot { run, back -> service.takeScreenshot(Display.DEFAULT_DISPLAY, run, back) }

    private suspend fun shoot(take: (Executor, AccessibilityService.TakeScreenshotCallback) -> Unit): Bitmap? {
        repeat(3) {
            // Android refuses captures closer than a third of a second.
            val rest = lastShot + 340 - System.currentTimeMillis()
            if (rest > 0) delay(rest)
            lastShot = System.currentTimeMillis()
            val r = withTimeoutOrNull(2000) {
                suspendCancellableCoroutine<Any?> { c ->
                    take(Dispatchers.Default.asExecutor(), object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(s: AccessibilityService.ScreenshotResult) {
                            val bmp = s.hardwareBuffer.use { hb -> Bitmap.wrapHardwareBuffer(hb, s.colorSpace)?.let { hw -> hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() } } }
                            if (c.isActive) c.resume(bmp)
                        }
                        override fun onFailure(code: Int) { if (c.isActive) c.resume(code) }
                    })
                }
            }
            when (r) {
                is Bitmap -> return r
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> delay(200)
                else -> { Log.w(Ear.TAG, "capture failed: $r"); return null }
            }
        }
        return null
    }

    private fun screen(): Rect = service.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds

    /** The app filling the screen, unless a dialog or the notification shade covers it. */
    private fun front(): Int? {
        val size = screen(); val r = Rect()
        val top = service.windows.sortedByDescending { it.layer }.firstOrNull { w ->
            w.getBoundsInScreen(r)
            w.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && w.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                (w.type != AccessibilityWindowInfo.TYPE_SYSTEM || r.height() > size.height() / 3)
        } ?: return null
        return top.id.takeIf { top.type == AccessibilityWindowInfo.TYPE_APPLICATION && r == size }
    }

    private fun read(size: Rect): Pair<String, List<Node>> {
        val out = ArrayList<Node>()
        val map = HashMap<Int, AccessibilityNodeInfo>()
        var app = ""
        val r = Rect()
        val windows = service.windows.filter { w ->
            w.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && w.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD && run {
                // System bars are noise, the notification shade is not.
                w.getBoundsInScreen(r); w.type != AccessibilityWindowInfo.TYPE_SYSTEM || r.height() > size.height() / 3
            }
        }.sortedByDescending { it.layer }
        for (w in windows) {
            val root = w.root ?: continue
            if (w.isActive || app.isEmpty()) app = root.packageName?.toString() ?: app
            walk(root, size, out, map, 0)
            w.getBoundsInScreen(r)
            // Whatever lies under a full-screen window cannot be touched.
            if (r.width() >= size.width() * 9 / 10 && r.height() >= size.height() * 8 / 10) break
        }
        if (windows.isEmpty()) service.rootInActiveWindow?.let { app = it.packageName?.toString().orEmpty(); walk(it, size, out, map, 0) }
        handles = map
        return app to out
    }

    private fun walk(n: AccessibilityNodeInfo, size: Rect, out: MutableList<Node>, map: MutableMap<Int, AccessibilityNodeInfo>, depth: Int) {
        if (depth > 60 || out.size >= 220 || !n.isVisibleToUser) return
        val b = Rect(); n.getBoundsInScreen(b)
        val seen = b.intersect(size) && b.width() > 4 && b.height() > 4
        val actionable = n.isClickable || n.isEditable || n.isCheckable || n.isLongClickable
        var absorbed = false
        if (seen) {
            var text = own(n)
            if (actionable && text.isEmpty()) { text = inner(n, 0).take(90); absorbed = text.isNotEmpty() }
            else if (actionable) absorbed = !n.isEditable && n.childCount in 1..2
            if (text.isEmpty() && actionable) text = n.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ') ?: ""
            if (actionable || n.isScrollable || text.isNotEmpty()) {
                val id = out.size + 1
                map[id] = n
                out += Node(id, role(n), text, b.left, b.top, b.right, b.bottom, n.isEditable, n.isScrollable, if (n.isCheckable) n.isChecked else null)
            }
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            if (absorbed && !hasAction(c, 0)) continue
            walk(c, size, out, map, depth + 1)
        }
    }

    private fun own(n: AccessibilityNodeInfo): String {
        if (n.isPassword) return if (n.text.isNullOrEmpty()) "password (empty)" else "password (filled)"
        return listOf(n.text, n.contentDescription, if (n.isEditable) n.hintText else null)
            .firstOrNull { !it.isNullOrBlank() }?.toString()?.trim().orEmpty()
    }

    private fun inner(n: AccessibilityNodeInfo, depth: Int): String {
        if (depth > 5) return ""
        val parts = ArrayList<String>()
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val t = own(c).ifEmpty { inner(c, depth + 1) }
            if (t.isNotEmpty()) parts += t
            if (parts.size >= 4) break
        }
        return parts.joinToString(" · ")
    }

    private fun hasAction(n: AccessibilityNodeInfo, depth: Int): Boolean {
        if (n.isClickable || n.isEditable || n.isCheckable || n.isScrollable) return true
        if (depth > 5) return false
        for (i in 0 until n.childCount) if (n.getChild(i)?.let { hasAction(it, depth + 1) } == true) return true
        return false
    }

    private fun role(n: AccessibilityNodeInfo): String {
        val c = n.className?.toString()?.substringAfterLast('.').orEmpty()
        return when {
            n.isEditable -> "field"
            n.isCheckable -> "switch"
            "Button" in c -> "button"
            "Image" in c -> if (n.isClickable) "button" else "image"
            n.isClickable -> "item"
            n.isScrollable -> "list"
            else -> "text"
        }
    }

    // ---- Acting

    override suspend fun tap(x: Int, y: Int) = gesture(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 55)
    override suspend fun longPress(x: Int, y: Int) = gesture(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 650)
    override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) =
        gesture(Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }, ms)

    /** Wraps each gesture so that Navi's own square never stands in its way. */
    @Volatile var around: (suspend (Rect, suspend () -> Boolean) -> Boolean)? = null

    private suspend fun gesture(path: Path, ms: Long): Boolean {
        val area = RectF().also { path.computeBounds(it, true) }.let { Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) }
        return around?.invoke(area) { send(path, ms) } ?: send(path, ms)
    }

    private suspend fun send(path: Path, ms: Long): Boolean {
        lastEvent = System.currentTimeMillis()
        return withTimeoutOrNull(ms + 2000) {
            suspendCancellableCoroutine { c ->
                val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
                val sent = service.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(d: GestureDescription?) { if (c.isActive) c.resume(true) }
                    override fun onCancelled(d: GestureDescription?) { if (c.isActive) c.resume(false) }
                }, null)
                if (!sent && c.isActive) c.resume(false)
            }
        } ?: false
    }

    override suspend fun type(text: String, submit: Boolean, target: Node?): Boolean {
        val field = focused() ?: target?.let { handles[it.id] }?.takeIf { it.isEditable }?.also { it.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        val connection = if (Build.VERSION.SDK_INT >= 33) service.inputMethod?.currentInputConnection else null
        var ok = field?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }) ?: false
        if (!ok && Build.VERSION.SDK_INT >= 33 && connection != null) { connection.commitText(text, 1, null); ok = true }
        if (!ok && field != null) {
            service.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
            ok = field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        if (ok && submit) { delay(120); enter() }
        return ok
    }

    private fun focused(): AccessibilityNodeInfo? = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    private fun enter(): Boolean {
        if (focused()?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true) return true
        if (Build.VERSION.SDK_INT >= 33) service.inputMethod?.currentInputConnection?.let {
            it.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            it.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            return true
        }
        return false
    }

    override suspend fun press(key: String): Boolean = when (key) {
        "enter" -> enter()
        "home" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        "recents" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        "notifications" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
        "quick_settings" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
        "lock" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        "screenshot" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
        else -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    override suspend fun openApp(name: String): String? {
        val pm = service.packageManager
        val wanted = plain(name)
        if (wanted.isEmpty()) return null
        val app = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it to plain(it.loadLabel(pm).toString()) }
            .mapNotNull { (r, l) -> score(l, wanted, r)?.let { r to it } }
            .maxByOrNull { it.second }?.first ?: return null
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(app.activityInfo.packageName, app.activityInfo.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        coming = app.activityInfo.packageName
        return if (go(launch)) app.loadLabel(pm).toString() else null
    }

    override suspend fun openStore(query: String): Boolean {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?c=apps&q=" + Uri.encode(query))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        coming = PLAY
        if (go(Intent(i).setPackage(PLAY))) return true
        coming = null
        return go(i)
    }

    override suspend fun apps(): List<String> = withContext(Dispatchers.Default) {
        val pm = service.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != service.packageName }.map { it.loadLabel(pm).toString().trim() }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }
    }

    private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).lowercase().filter { it.isLetterOrDigit() }

    private fun score(label: String, wanted: String, r: ResolveInfo): Int? = when {
        label.isEmpty() -> null
        label == wanted -> 100
        label.startsWith(wanted) || wanted.startsWith(label) && label.length > 2 -> 80 - kotlin.math.abs(label.length - wanted.length)
        wanted.length > 2 && wanted in label -> 60 - (label.length - wanted.length)
        wanted.length > 3 && wanted in r.activityInfo.packageName.lowercase() -> 20
        // A name heard is often one letter away from the one written.
        wanted.length > 4 && Names.far(label, wanted) <= wanted.length / 5 -> 10
        else -> null
    }

    override suspend fun openUrl(url: String): Boolean {
        val full = if ("://" in url) url else "https://$url"
        val uri = Uri.parse(full)
        if (uri.scheme != "https" && uri.scheme != "http") return false
        val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        coming = service.packageManager.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.takeIf { it != "android" }
        return go(view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) ||
            go(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, full).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun go(i: Intent): Boolean = runCatching { lastEvent = System.currentTimeMillis(); service.startActivity(i) }.onFailure { Log.w(Ear.TAG, "launch: ${it.message}") }.isSuccess

    /** The app being launched. Its first screen can take a while to show up. */
    @Volatile private var coming: String? = null

    override suspend fun settle(maxMs: Long) {
        coming?.let { app -> withTimeoutOrNull(5000) { while (service.rootInActiveWindow?.packageName != app) delay(60) }; coming = null }
        val start = System.currentTimeMillis()
        delay(160)
        while (System.currentTimeMillis() - start < maxMs) {
            val quiet = System.currentTimeMillis() - lastEvent
            if (quiet >= 240) return
            delay(240 - quiet + 10)
        }
    }
}
