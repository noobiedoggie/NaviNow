package app.navinow.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Plays a game of chess on a board found on screen. The opponent's moves are read by watching which squares hold a
 * piece: only one legal move explains the change. No model looks at the board, so nothing is misread and nothing waits.
 */
internal class Match(private val device: Device, private val listener: AgentListener) {
    private var chess: Chess? = null
    private var board: Board? = null
    private var zoom = 1f
    private var whiteBelow = true
    /** Texture above which a square holds a piece. Measured on each new board. */
    private var line = 0f

    private class Look(val luma: Array<FloatArray>) {
        val texture = FloatArray(64) { i -> val m = luma[i].average().toFloat(); sqrt(luma[i].map { (it - m) * (it - m) }.average()).toFloat() }
        /** How bright the piece on a square is, leaving the square itself out. */
        fun shade(i: Int): Float { val l = luma[i]; val back = l.sorted()[l.size / 2].let { mid -> if (abs(l[0] - mid) < 12) mid else l[0] }; return l.filter { abs(it - back) > 24 }.let { if (it.isEmpty()) back else it.average().toFloat() } }
    }

    suspend fun play(fen: String?): String {
        val first = device.look() ?: return "board not visible"
        val spot = BoardFinder.find(first) ?: return "no chessboard found on screen"
        board = spot
        zoom = first.zoom
        val look = look(first, spot)
        val going = chess?.takeIf { fen == null && it.result() == null && (seen(look).contentEquals(it.occupied()) || reply(it, look, null) != null) }
        if (going == null) begin(look, fen)?.let { return it }
        while (true) {
            val c = chess!!
            c.result()?.let { return over(it) }
            if (c.white == whiteBelow) {
                val said = listener.corrections()
                if (said.isNotEmpty()) return "ok, paused: the user said \"${said.joinToString(" ")}\". Call play_chess again to resume"
                move(c)?.let { return it }
            } else follow(c)?.let { return it }
        }
    }

    private fun over(r: String): String {
        val won = r.startsWith(if (whiteBelow) "white" else "black")
        return "ok, game over: ${if (r.startsWith("draw")) r else if (won) "you won by checkmate" else "you lost by checkmate"}"
    }

    // ---- Reading the board

    private fun look(p: Pixels, b: Board) = Look(Array(64) { i ->
        FloatArray(SAMPLES * SAMPLES) { k ->
            val x = (b.left + (i % 8 + .22f + .56f * (k % SAMPLES) / (SAMPLES - 1)) * b.cell).toInt().coerceIn(0, p.width - 1)
            val y = (b.top + (i / 8 + .22f + .56f * (k / SAMPLES) / (SAMPLES - 1)) * b.cell).toInt().coerceIn(0, p.height - 1)
            val c = p.argb[y * p.width + x]
            ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 151 + (c and 255) * 28) / 256f
        }
    })

    /** Screen square to board square, a8 first. */
    private fun turn(i: Int) = if (whiteBelow) i else 63 - i

    private fun seen(l: Look) = BooleanArray(64) { l.texture[turn(it)] > line }

    private fun begin(l: Look, fen: String?): String? {
        chess = null
        val start = try { Chess(fen ?: Chess.START) } catch (_: Exception) { return "invalid FEN" }
        val pieces = start.occupied().count { it }
        val sorted = l.texture.sortedDescending()
        if (sorted[pieces - 1] < sorted[pieces] * 1.5f + 3) return UNKNOWN
        line = (sorted[pieces - 1] + sorted[pieces]) / 2
        // The side with the brighter pieces is White.
        val want = start.occupied(); val colours = start.colours()
        val bright = listOf(true, false).associateWith { below ->
            whiteBelow = below
            fun mean(g: Int) = (0 until 64).filter { want[it] && colours[it] == g }.map { l.shade(turn(it)) }.average()
            mean(1) - mean(-1)
        }
        for (below in listOf(true, false).sortedByDescending { bright[it] }) {
            whiteBelow = below
            if (seen(l).contentEquals(want)) { chess = start; return null }
            // Playing Black, the opponent may have started already.
            if (fen == null && !below) reply(start, l, null)?.let { start.play(it); chess = start; return null }
        }
        return UNKNOWN
    }

    /** The only legal move that leads from [c] to what is on screen. Between two captures, the square that changed most. */
    private fun reply(c: Chess, l: Look, before: Look?): Int? {
        val now = seen(l)
        val fit = c.legal().filter { c.after(it).contentEquals(now) }
        fun change(m: Int): Float { val i = turn(Chess.cell(Chess.dest(m))); return if (before == null) 0f else l.luma[i].indices.map { abs(l.luma[i][it] - before.luma[i][it]) }.average().toFloat() }
        return fit.maxWithOrNull(compareBy<Int> { change(it) }.thenBy { Chess.promo(it) })
    }

    // ---- Playing

    private var last: Look? = null

    /** Plays our move and waits until it shows. Returns what went wrong, or null. */
    private suspend fun move(c: Chess): String? {
        val m = withContext(Dispatchers.Default) { c.best(THINK) }
        val old = c.fen(); val was = c.occupied()
        val name = "${Chess.name(Chess.orig(m))} → ${Chess.name(Chess.dest(m))}"
        val b = board!!
        for (attempt in 0..1) {
            val (ax, ay) = centre(b, Chess.orig(m)); val (bx, by) = centre(b, Chess.dest(m))
            listener.onAction(name, ax, ay)
            if (attempt == 0) {
                if (!device.tap(ax, ay)) return "failed"
                delay(110)
                listener.onAction("", bx, by)
                if (!device.tap(bx, by)) return "failed"
            } else device.drag(ax, ay, bx, by, 380)
            // The queen is offered on the arrival square.
            if (Chess.promo(m) != 0) { delay(500); device.tap(bx, by) }
            if (attempt == 0) c.play(m)
            val limit = System.currentTimeMillis() + 2600
            while (System.currentTimeMillis() < limit) {
                val l = device.look()?.let { look(it, b) } ?: return LOST
                val now = seen(l)
                if (now.contentEquals(c.occupied())) { last = l; return null }
                if (!now.contentEquals(was) && reply(c, l, last) != null) return null
            }
        }
        chess = Chess(old)
        return "the site refused the move $name"
    }

    /** Waits for the opponent. */
    private suspend fun follow(c: Chess): String? {
        val start = System.currentTimeMillis()
        var blind = 0L
        var guess = 0
        while (System.currentTimeMillis() - start < 90_000) {
            val px = device.look() ?: return LOST
            val l = look(px, board!!)
            val now = seen(l)
            if (now.contentEquals(c.occupied())) { last = l; blind = 0; guess = 0; continue }
            val m = reply(c, l, last)
            if (m != null) {
                // Twice the same: the piece has arrived.
                if (m == guess) { c.play(m); last = l; return null }
                guess = m; blind = 0
                continue
            }
            guess = 0
            if (blind == 0L) blind = System.currentTimeMillis()
            val lost = System.currentTimeMillis() - blind
            if (lost > 2500) BoardFinder.find(px)?.let { board = it }
            if (lost > 7000) return LOST
        }
        return "the opponent has not moved for a while"
    }

    private fun centre(b: Board, s: Int): Pair<Int, Int> {
        val (x, y) = b.square(Chess.name(s), whiteBelow)!!
        return (x * zoom).toInt() to (y * zoom).toInt()
    }

    private companion object {
        const val SAMPLES = 9
        const val THINK = 450L
        const val LOST = "lost sight of the board: something covers it, or the game has ended"
        const val UNKNOWN = "the pieces are not where a new game has them. Give the FEN of the position"
    }
}
