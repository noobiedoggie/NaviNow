package app.navinow.core

import kotlinx.coroutines.delay

data class Outcome(val success: Boolean, val summary: String)

interface AgentListener {
    /** Short label for the action about to run, and the point it targets (pixels) if any. */
    suspend fun onAction(label: String, x: Int?, y: Int?) {}
    /** The finger, now where the last action was announced, drags to a point. */
    fun onDrag(x: Int, y: Int, ms: Int) {}
    suspend fun ask(question: String): String
    /** Corrections spoken by the user since the last step. */
    fun corrections(): List<String> = emptyList()
}

/**
 * The screen agent: look, decide, act, repeat. Every step is a fresh request holding the goal, a short log
 * and the current screen, so it stays fast on long tasks and any model can take over at any step.
 */
class Agent(
    private val device: Device,
    private val brain: Brain,
    private val listener: AgentListener,
    private val maxSteps: Int = 250,
) {
    private val log = ArrayList<String>()
    private val notes = LinkedHashSet<String>()
    private val match = Match(device, listener)

    suspend fun run(goal: String): Outcome {
        var misses = 0
        var still = 0
        var lastPrint = 0
        for (step in 1..maxSteps) {
            listener.corrections().forEach { log += "User said: \"$it\"" }
            val screen = device.observe()
            val print = screen.fingerprint()
            still = if (print == lastPrint) still + 1 else 0
            lastPrint = print

            val calls = try {
                brain.decide(Ask(Prompts.agent, prompt(goal, screen, still), screen.jpeg, Tools.agent)).also { misses = 0 }
            } catch (e: BrainError) {
                if (++misses >= 3 || e.code in listOf(400, 401, 403)) return Outcome(false, friendly(e))
                delay(1500L * misses)
                continue
            }

            for ((i, c) in calls.withIndex()) {
                c.str("note")?.let { notes += it }
                when (c.name) {
                    "done" -> return Outcome(c.bool("success") ?: true, c.str("summary") ?: "")
                    "ask_user" -> {
                        val q = c.str("question") ?: continue
                        log += "Asked \"$q\" → user answered \"${listener.ask(q)}\""
                        break
                    }
                }
                val result = act(c, screen)
                log += "${c.name}${brief(c, screen)} → $result"
                if (!result.startsWith(OK)) break
                device.settle(if (i == calls.lastIndex) 2500 else 700)
            }
        }
        return Outcome(false, "J'ai dû m'arrêter, c'était trop long.")
    }

    internal fun prompt(goal: String, s: Screen, still: Int) = buildString {
        append("Goal: ").append(goal).append('\n')
        if (notes.isNotEmpty()) append("Notes: ").append(notes.toList().takeLast(12).joinToString("; ")).append('\n')
        if (log.isNotEmpty()) {
            append("Done so far:\n")
            if (log.size > 14) append("(").append(log.size - 14).append(" earlier steps)\n")
            log.takeLast(14).forEach { append("- ").append(it).append('\n') }
        }
        if (still >= 2) append("Warning: the screen has not changed for ").append(still).append(" steps. Do something different.\n")
        append("Current app: ").append(s.app).append('\n')
        append("Elements:\n").append(s.describe())
        if (s.jpeg == null) append("(No screenshot: this app blocks captures. Rely on the list.)\n")
    }

    private fun brief(c: Call, s: Screen): String {
        val target = s.node(c.int("id"))?.text?.take(40)?.takeIf { it.isNotBlank() }?.let { " \"$it\"" }
            ?: c.int("x")?.let { " @$it,${c.int("y")}" } ?: ""
        val extra = listOf("text", "direction", "key", "name", "url", "seconds").mapNotNull { c.str(it) }.joinToString(" ") { "\"${it.take(80)}\"" }
        return "$target${if (extra.isEmpty()) "" else " $extra"}"
    }

    private suspend fun act(c: Call, s: Screen): String {
        val label = c.str("label") ?: ""
        val node = s.node(c.int("id"))
        val x = node?.cx ?: c.int("x")?.let { it.coerceIn(0, 1000) * (s.width - 1) / 1000 }
        val y = node?.cy ?: c.int("y")?.let { it.coerceIn(0, 1000) * (s.height - 1) / 1000 }
        suspend fun ok(b: Boolean) = if (b) OK else "failed"
        return when (c.name) {
            "tap", "long_press" -> {
                if (x == null || y == null) return "unknown target"
                listener.onAction(label, x, y)
                ok(if (c.name == "tap") device.tap(x, y) else device.longPress(x, y))
            }
            "type_text" -> {
                listener.onAction(label, x, y)
                if (x != null && y != null) { device.tap(x, y); device.settle(600) }
                ok(device.type(c.args["text"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: "", c.bool("submit") ?: false, node))
            }
            "scroll" -> {
                val l = node?.left ?: 0; val r = node?.right ?: s.width
                val t = node?.top ?: 0; val b = node?.bottom ?: s.height
                val cx = (l + r) / 2; val cy = (t + b) / 2
                val dx = (r - l) * 32 / 100; val dy = (b - t) * 28 / 100
                drag(label, when (c.str("direction")) {
                    "up" -> listOf(cx, cy - dy, cx, cy + dy)
                    "left" -> listOf(cx - dx, cy, cx + dx, cy)
                    "right" -> listOf(cx + dx, cy, cx - dx, cy)
                    else -> listOf(cx, cy + dy, cx, cy - dy)
                }, 260)
            }
            "drag" -> {
                val p = listOf("x1", "y1", "x2", "y2").map { c.int(it) ?: return "missing $it" }
                val (x1, x2) = listOf(p[0], p[2]).map { it.coerceIn(0, 1000) * (s.width - 1) / 1000 }
                val (y1, y2) = listOf(p[1], p[3]).map { it.coerceIn(0, 1000) * (s.height - 1) / 1000 }
                drag(label, listOf(x1, y1, x2, y2), 420)
            }
            "press" -> { listener.onAction(label, null, null); ok(device.press(c.str("key") ?: "back")) }
            "open_app" -> { listener.onAction(label, null, null); device.openApp(c.str("name") ?: "")?.let { OK } ?: "app not installed" }
            "open_url" -> { listener.onAction(label, null, null); ok(device.openUrl(c.str("url") ?: "")) }
            "wait" -> { listener.onAction(label, null, null); delay((c.int("seconds") ?: 1).coerceIn(1, 5) * 1000L); OK }
            "play_chess" -> match.play(c.str("fen"))
            else -> "unknown action"
        }
    }

    private suspend fun drag(label: String, p: List<Int>, ms: Int): String {
        listener.onAction(label, p[0], p[1])
        listener.onDrag(p[2], p[3], ms)
        return if (device.drag(p[0], p[1], p[2], p[3], ms.toLong())) OK else "failed"
    }

    companion object {
        const val OK = "ok"
        fun friendly(e: BrainError) = when (e.code) {
            429 -> "Le quota gratuit de ta clé est épuisé pour le moment."
            400, 401, 403 -> "Ta clé API est refusée par Google."
            503, 408 -> "Les serveurs de Google sont saturés, réessaie dans un instant."
            else -> "Je n'arrive pas à joindre le réseau."
        }
    }
}
