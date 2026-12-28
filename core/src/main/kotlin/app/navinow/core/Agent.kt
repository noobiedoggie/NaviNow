package app.navinow.core

import kotlinx.coroutines.delay
import kotlin.math.abs

data class Outcome(val success: Boolean, val summary: String)

interface AgentListener {
    /** Short label for the action about to run, and the point it targets (pixels) if any. */
    suspend fun onAction(label: String, x: Int?, y: Int?) {}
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
    private var lastReply = emptySet<Int>()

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
        val move = if (c.name == "chess_move") " ${c.str("from")}${c.str("to")}" else ""
        return "$target${if (extra.isEmpty()) "" else " $extra"}$move"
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
                listener.onAction(label, null, null)
                val l = node?.left ?: 0; val r = node?.right ?: s.width
                val t = node?.top ?: 0; val b = node?.bottom ?: s.height
                val cx = (l + r) / 2; val cy = (t + b) / 2
                val dx = (r - l) * 32 / 100; val dy = (b - t) * 28 / 100
                ok(when (c.str("direction")) {
                    "up" -> device.drag(cx, cy - dy, cx, cy + dy, 260)
                    "left" -> device.drag(cx - dx, cy, cx + dx, cy, 260)
                    "right" -> device.drag(cx + dx, cy, cx - dx, cy, 260)
                    else -> device.drag(cx, cy + dy, cx, cy - dy, 260)
                })
            }
            "drag" -> {
                val p = listOf("x1", "y1", "x2", "y2").map { c.int(it) ?: return "missing $it" }
                val (x1, x2) = listOf(p[0], p[2]).map { it.coerceIn(0, 1000) * (s.width - 1) / 1000 }
                val (y1, y2) = listOf(p[1], p[3]).map { it.coerceIn(0, 1000) * (s.height - 1) / 1000 }
                listener.onAction(label, x1, y1)
                ok(device.drag(x1, y1, x2, y2, 420))
            }
            "press" -> { listener.onAction(label, null, null); ok(device.press(c.str("key") ?: "back")) }
            "open_app" -> { listener.onAction(label, null, null); device.openApp(c.str("name") ?: "")?.let { OK } ?: "app not installed" }
            "open_url" -> { listener.onAction(label, null, null); ok(device.openUrl(c.str("url") ?: "")) }
            "wait" -> { listener.onAction(label, null, null); delay((c.int("seconds") ?: 1).coerceIn(1, 5) * 1000L); OK }
            "chess_move" -> chess(c, s, label)
            else -> "unknown action"
        }
    }

    private suspend fun chess(c: Call, s: Screen, label: String): String {
        val px = s.pixels ?: return "board not visible"
        val board = BoardFinder.find(px) ?: return "no chessboard found on screen"
        val k = s.width.toFloat() / px.width
        val white = c.str("bottom") != "black"
        val (ax, ay) = c.str("from")?.let { board.square(it, white) } ?: return "bad square"
        val (bx, by) = c.str("to")?.let { board.square(it, white) } ?: return "bad square"
        fun Int.up() = (this * k).toInt()
        listener.onAction(label.ifBlank { "${c.str("from")} → ${c.str("to")}" }, ax.up(), ay.up())
        if (!device.tap(ax.up(), ay.up())) return "failed"
        delay(140)
        listener.onAction("", bx.up(), by.up())
        if (!device.tap(bx.up(), by.up())) return "failed"

        // Wait for our move to land, then for the opponent's: it shows as a change on other squares.
        delay(350)
        val before = sample(px, board)
        val own = own(c.str("from")!!.trim().lowercase(), c.str("to")!!.trim().lowercase(), white)
        var prev = before
        var mine: IntArray? = null
        var quiet = 0
        for (i in 0 until 16) {
            val cur = device.observe().pixels?.let { sample(it, board) } ?: break
            quiet = if (changed(prev, cur).isEmpty()) quiet + 1 else 0
            prev = cur
            val all = changed(before, cur)
            if (all.isEmpty()) { if (quiet >= 3) return "the board did not change, the move was refused" }
            else if (quiet >= 1) {
                val settled = mine ?: cur.also { mine = it }
                val reply = (all - own - lastReply).ifEmpty { changed(settled, cur) }
                if (reply.isNotEmpty()) { lastReply = reply; return "$OK, the opponent has replied, it is your turn" }
            }
            delay(200)
        }
        return "$OK, the opponent has not replied yet"
    }

    /** Squares (0 is top left) that our own move may touch, castling and en passant included. */
    private fun own(from: String, to: String, white: Boolean): Set<Int> {
        fun at(f: Char, r: Char) = ((r - '1').let { if (white) 7 - it else it }) * 8 + (f - 'a').let { if (white) it else 7 - it }
        val out = hashSetOf(at(from[0], from[1]), at(to[0], to[1]), at(to[0], from[1]))
        if (from in listOf("e1", "e8") && from[1] == to[1] && to[0] in "cg") for (f in if (to[0] == 'g') "efgh" else "abcde") out += at(f, from[1])
        return out
    }

    private fun sample(p: Pixels, b: Board): IntArray = IntArray(64 * 9) { i ->
        val sq = i / 9; val s = i % 9
        val x = (b.left + (sq % 8 + .3f + .2f * (s % 3)) * b.cell).toInt().coerceIn(0, p.width - 1)
        val y = (b.top + (sq / 8 + .3f + .2f * (s / 3)) * b.cell).toInt().coerceIn(0, p.height - 1)
        p.argb[y * p.width + x]
    }

    /** Squares whose centre no longer looks the same. */
    private fun changed(a: IntArray, b: IntArray): Set<Int> = (0 until 64).filterTo(HashSet()) { sq ->
        (sq * 9 until sq * 9 + 9).count { i ->
            abs((a[i] shr 16 and 255) - (b[i] shr 16 and 255)) + abs((a[i] shr 8 and 255) - (b[i] shr 8 and 255)) + abs((a[i] and 255) - (b[i] and 255)) > 60
        } >= 2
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
