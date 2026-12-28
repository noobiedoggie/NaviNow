package app.navinow.core

import kotlin.math.abs
import kotlin.math.max

/** Chess rules and a small player, so that a whole game runs on the phone: no waiting, no misread square. */
class Chess(fen: String = START) {
    // 0x88 board: square = rank * 16 + file. White pieces are positive.
    private val b = IntArray(128)
    var white = true; private set
    private var castle = 0          // 1 K, 2 Q, 4 k, 8 q
    private var ep = -1
    private val undo = IntArray(4 * 1024)
    private var ply = 0
    private val seen = HashMap<String, Int>()
    private var quiet = 0

    init {
        val f = fen.trim().split(Regex("\\s+"))
        var r = 7; var c = 0
        for (ch in f[0]) when {
            ch == '/' -> { r--; c = 0 }
            ch.isDigit() -> c += ch.digitToInt()
            else -> { val p = "PNBRQK".indexOf(ch.uppercaseChar()) + 1; require(p > 0 && r >= 0 && c < 8) { "bad FEN" }; b[r * 16 + c] = if (ch.isUpperCase()) p else -p; c++ }
        }
        require(b.count { it == K } == 1 && b.count { it == -K } == 1) { "bad FEN" }
        white = f.getOrElse(1) { "w" } != "b"
        f.getOrElse(2) { "-" }.forEach { castle = castle or when (it) { 'K' -> 1; 'Q' -> 2; 'k' -> 4; 'q' -> 8; else -> 0 } }
        f.getOrElse(3) { "-" }.let { if (it.length == 2) ep = square(it) }
        seen[key()] = 1
    }

    /** Which squares hold a piece, from a8 to h1. */
    fun occupied() = BooleanArray(64) { b[(7 - it / 8) * 16 + it % 8] != 0 }

    fun colours() = IntArray(64) { b[(7 - it / 8) * 16 + it % 8].let { p -> if (p > 0) 1 else if (p < 0) -1 else 0 } }

    /** [occupied], as it would be after this move. */
    fun after(m: Int): BooleanArray { make(m); return occupied().also { unmake(m) } }

    fun fen(): String = key().replace('_', ' ') + " 0 1"

    private fun key() = buildString {
        for (r in 7 downTo 0) {
            var gap = 0
            for (c in 0..7) { val p = b[r * 16 + c]; if (p == 0) gap++ else { if (gap > 0) append(gap); gap = 0; append("PNBRQK"[abs(p) - 1].let { if (p < 0) it.lowercaseChar() else it }) } }
            if (gap > 0) append(gap)
            if (r > 0) append('/')
        }
        append(if (white) "_w_" else "_b_")
        append(listOf('K', 'Q', 'k', 'q').filterIndexed { i, _ -> castle shr i and 1 == 1 }.joinToString("").ifEmpty { "-" })
        append('_').append(if (ep < 0) "-" else name(ep))
    }

    fun legal(): List<Int> { val out = IntArray(256); return out.take(moves(out, false)).filter { m -> make(m); val ok = !attacked(king(!white), white); unmake(m); ok } }

    /** Plays a move for good. */
    fun play(m: Int) {
        quiet = if (abs(b[orig(m)]) == P || b[dest(m)] != 0) 0 else quiet + 1
        make(m); ply = 0
        seen.merge(key(), 1, Int::plus)
    }

    fun check() = attacked(king(white), !white)

    /** Null while the game goes on. */
    fun result(): String? = when {
        legal().isEmpty() -> if (check()) (if (white) "black" else "white") + " wins by checkmate" else "draw by stalemate"
        seen[key()]!! >= 3 -> "draw by repetition"
        quiet >= 100 -> "draw by the fifty-move rule"
        b.count { it != 0 } == 2 -> "draw, only kings are left"
        else -> null
    }

    // ---- Rules

    private fun king(w: Boolean): Int { val k = if (w) K else -K; for (s in 0..127) if (s and 0x88 == 0 && b[s] == k) return s; return 0 }

    private fun attacked(s: Int, byWhite: Boolean): Boolean {
        val g = if (byWhite) 1 else -1
        for (d in if (byWhite) WP else BP) { val t = s - d; if (t and 0x88 == 0 && b[t] == P * g) return true }
        for (d in KNIGHT) { val t = s + d; if (t and 0x88 == 0 && b[t] == N * g) return true }
        for ((i, d) in ROYAL.withIndex()) {
            var t = s + d; var n = 1
            while (t and 0x88 == 0) {
                val p = b[t]
                if (p != 0) { val q = p * g; if (q == Q || q == (if (i < 4) R else B) || n == 1 && q == K) return true; break }
                t += d; n++
            }
        }
        return false
    }

    /** Moves that respect how pieces go; the caller rejects those leaving the king in check. */
    private fun moves(out: IntArray, onlyCaptures: Boolean): Int {
        var n = 0
        val g = if (white) 1 else -1
        for (s in 0..127) {
            if (s and 0x88 != 0) continue
            val p = b[s] * g
            if (p <= 0) continue
            when (p) {
                P -> {
                    val last = if (white) 7 else 0
                    fun add(t: Int, special: Int = 0) { if (t shr 4 == last) { out[n++] = s or (t shl 7) or (Q shl 14); if (!onlyCaptures) for (k in intArrayOf(N, R, B)) out[n++] = s or (t shl 7) or (k shl 14) } else out[n++] = s or (t shl 7) or special }
                    val one = s + 16 * g
                    if (one and 0x88 == 0 && b[one] == 0) {
                        if (!onlyCaptures || one shr 4 == last) add(one)
                        val two = one + 16 * g
                        if (!onlyCaptures && s shr 4 == (if (white) 1 else 6) && b[two] == 0) add(two, DOUBLE)
                    }
                    for (d in if (white) WP else BP) { val t = s + d; if (t and 0x88 == 0) { if (b[t] * g < 0) add(t) else if (t == ep && b[t] == 0) add(t, EP) } }
                }
                N, K -> {
                    for (d in if (p == N) KNIGHT else ROYAL) { val t = s + d; if (t and 0x88 == 0 && (b[t] * g < 0 || b[t] == 0 && !onlyCaptures)) out[n++] = s or (t shl 7) }
                    if (p == K && !onlyCaptures) {
                        val home = if (white) 4 else 116; val c = if (white) castle else castle shr 2
                        if (s == home && c and 3 != 0 && !attacked(s, !white)) {
                            if (c and 1 != 0 && b[s + 1] == 0 && b[s + 2] == 0 && b[s + 3] == R * g && !attacked(s + 1, !white)) out[n++] = s or (s + 2 shl 7) or CASTLE
                            if (c and 2 != 0 && b[s - 1] == 0 && b[s - 2] == 0 && b[s - 3] == 0 && b[s - 4] == R * g && !attacked(s - 1, !white)) out[n++] = s or (s - 2 shl 7) or CASTLE
                        }
                    }
                }
                else -> for (i in (if (p == B) 4 else 0)..(if (p == R) 3 else 7)) {
                    val d = ROYAL[i]; var t = s + d
                    while (t and 0x88 == 0) {
                        val q = b[t] * g
                        if (q > 0) break
                        if (q < 0) { out[n++] = s or (t shl 7); break }
                        if (!onlyCaptures) out[n++] = s or (t shl 7)
                        t += d
                    }
                }
            }
        }
        return n
    }

    private fun make(m: Int) {
        val f = orig(m); val t = dest(m); val p = b[f]
        undo[ply++] = b[t]; undo[ply++] = castle; undo[ply++] = ep; undo[ply++] = p
        b[t] = if (promo(m) != 0) promo(m) * (if (p > 0) 1 else -1) else p
        b[f] = 0
        ep = -1
        if (m and DOUBLE != 0) { val mid = (f + t) / 2; if (listOf(t - 1, t + 1).any { it and 0x88 == 0 && b[it] == -p }) ep = mid }
        if (m and EP != 0) b[t + (if (p > 0) -16 else 16)] = 0
        if (m and CASTLE != 0) { if (t > f) { b[t - 1] = b[t + 1]; b[t + 1] = 0 } else { b[t + 1] = b[t - 2]; b[t - 2] = 0 } }
        castle = castle and KEEP[f] and KEEP[t]
        white = !white
    }

    private fun unmake(m: Int) {
        white = !white
        val f = orig(m); val t = dest(m); val p = undo[--ply]
        ep = undo[--ply]; castle = undo[--ply]
        b[f] = p; b[t] = undo[--ply]
        if (m and EP != 0) b[t + (if (p > 0) -16 else 16)] = if (p > 0) -P else P
        if (m and CASTLE != 0) { if (t > f) { b[t + 1] = b[t - 1]; b[t - 1] = 0 } else { b[t - 2] = b[t + 1]; b[t + 1] = 0 } }
    }

    fun perft(depth: Int): Long = legal().let { l -> if (depth == 1) l.size.toLong() else l.sumOf { make(it); val n = perft(depth - 1); unmake(it); n } }

    // ---- Player

    private var deadline = 0L
    private var nodes = 0
    private val history = IntArray(128 * 128)
    private object TimeUp : Exception() { private fun readResolve(): Any = TimeUp; override fun fillInStackTrace() = this }

    /** The best move found within [ms] milliseconds. */
    fun best(ms: Long): Int {
        var root = legal().sortedByDescending(::hint)
        if (root.size == 1) return root[0]
        deadline = System.nanoTime() + ms * 1_000_000; nodes = 0; history.fill(0)
        var best = root[0]
        val base = ply; val board = b.copyOf(); val c = castle; val e = ep; val w = white
        try {
            for (depth in 1..24) {
                var alpha = -INF
                var pick = root[0]
                for (m in root) {
                    make(m)
                    // Winning, never drift into a repetition.
                    val v = if (seen.getOrDefault(key(), 0) >= 1) minOf(-20, -search(depth - 1, -INF, -alpha, 1)) else -search(depth - 1, -INF, -alpha, 1)
                    unmake(m)
                    if (v > alpha) { alpha = v; pick = m }
                }
                best = pick
                root = listOf(pick) + (root - pick)
                if (abs(alpha) > MATE - 100) break
            }
        } catch (_: TimeUp) { ply = base; board.copyInto(b); castle = c; ep = e; white = w }
        return best
    }

    private fun hint(m: Int): Int { val v = abs(b[dest(m)]); return (if (v != 0) 100_000 + VALUE[v] * 10 - VALUE[abs(b[orig(m)])] / 10 else history[orig(m) * 128 + dest(m)].coerceAtMost(90_000)) + promo(m) * 20_000 }

    private fun search(depth: Int, lower: Int, beta: Int, far: Int): Int {
        if (nodes++ and 1023 == 0 && System.nanoTime() > deadline) throw TimeUp
        val check = attacked(king(white), !white)
        val d = if (check && far < 20) depth + 1 else depth
        val calm = d <= 0
        var alpha = lower
        if (calm) { val still = eval(); if (still >= beta) return still; if (still > alpha) alpha = still }
        val list = IntArray(256); val n = moves(list, calm)
        val score = IntArray(n) { hint(list[it]) }
        var any = false; var best = if (calm) alpha else -INF
        for (i in 0 until n) {
            var k = i; for (j in i + 1 until n) if (score[j] > score[k]) k = j
            val m = list[k]; list[k] = list[i]; score[k] = score[i]
            make(m)
            if (attacked(king(!white), white)) { unmake(m); continue }
            any = true
            val v = if (calm || i == 0 || d < 3) -search(d - 1, -beta, -alpha, far + 1)
                else (-search(d - 2, -alpha - 1, -alpha, far + 1)).let { if (it > alpha) -search(d - 1, -beta, -alpha, far + 1) else it }
            unmake(m)
            if (v > best) best = v
            if (v > alpha) alpha = v
            if (alpha >= beta) { if (b[dest(m)] == 0) history[orig(m) * 128 + dest(m)] += depth * depth; break }
        }
        if (!any && !calm) return if (check) far - MATE else 0
        return best
    }

    private fun eval(): Int {
        var s = 0; var heavy = 0; var wk = 0; var bk = 0; var wm = 0; var bm = 0
        for (q in 0..127) { if (q and 0x88 == 0) { val p = abs(b[q]); if (p in N..Q) heavy += VALUE[p] } }
        val late = heavy < 2600
        for (q in 0..127) {
            if (q and 0x88 != 0) continue
            val p = b[q]
            if (p == 0) continue
            val a = abs(p); val r = q shr 4; val c = q and 7
            val v = VALUE[a] + TABLE[if (a == K && late) 6 else a - 1][(if (p > 0) 7 - r else r) * 8 + c]
            if (p > 0) { s += v; if (a == K) wk = q else wm += VALUE[a] } else { s -= v; if (a == K) bk = q else bm += VALUE[a] }
        }
        // Won endings: drive the lone king to the edge and come closer.
        if (late && abs(wm - bm) > 300) {
            val lone = if (wm > bm) bk else wk
            val edge = max(abs(2 * (lone shr 4) - 7), abs(2 * (lone and 7) - 7))
            val near = 14 - abs((wk shr 4) - (bk shr 4)) - abs((wk and 7) - (bk and 7))
            s += (edge * 8 + near * 5) * if (wm > bm) 1 else -1
        }
        return if (white) s + 10 else -s + 10
    }

    companion object {
        const val START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        private const val P = 1; private const val N = 2; private const val B = 3; private const val R = 4; private const val Q = 5; private const val K = 6
        private const val DOUBLE = 1 shl 17; private const val EP = 1 shl 18; private const val CASTLE = 1 shl 19
        private const val INF = 1_000_000; private const val MATE = 100_000
        fun orig(m: Int) = m and 127
        fun dest(m: Int) = m shr 7 and 127
        fun promo(m: Int) = m shr 14 and 7
        fun name(s: Int) = "${'a' + (s and 7)}${'1' + (s shr 4)}"
        fun square(n: String) = (n[1] - '1') * 16 + (n[0] - 'a')
        /** Index from a8 (0) to h1 (63). */
        fun cell(s: Int) = (7 - (s shr 4)) * 8 + (s and 7)
        private val WP = intArrayOf(15, 17); private val BP = intArrayOf(-15, -17)
        private val KNIGHT = intArrayOf(33, 31, 18, 14, -33, -31, -18, -14)
        private val ROYAL = intArrayOf(16, -16, 1, -1, 17, 15, -17, -15)
        private val VALUE = intArrayOf(0, 100, 320, 330, 500, 900, 0)
        private val KEEP = IntArray(128) { 15 }.also { it[0] = 13; it[7] = 14; it[4] = 12; it[112] = 7; it[119] = 11; it[116] = 3 }
        private fun t(s: String) = s.trim().split(Regex("[\\s,]+")).map { it.toInt() }.toIntArray()
        // Tomasz Michniewski's simplified evaluation, seen from White, a8 first.
        private val TABLE = arrayOf(
            t("0 0 0 0 0 0 0 0 50 50 50 50 50 50 50 50 10 10 20 30 30 20 10 10 5 5 10 25 25 10 5 5 0 0 0 20 20 0 0 0 5 -5 -10 0 0 -10 -5 5 5 10 10 -20 -20 10 10 5 0 0 0 0 0 0 0 0"),
            t("-50 -40 -30 -30 -30 -30 -40 -50 -40 -20 0 0 0 0 -20 -40 -30 0 10 15 15 10 0 -30 -30 5 15 20 20 15 5 -30 -30 0 15 20 20 15 0 -30 -30 5 10 15 15 10 5 -30 -40 -20 0 5 5 0 -20 -40 -50 -40 -30 -30 -30 -30 -40 -50"),
            t("-20 -10 -10 -10 -10 -10 -10 -20 -10 0 0 0 0 0 0 -10 -10 0 5 10 10 5 0 -10 -10 5 5 10 10 5 5 -10 -10 0 10 10 10 10 0 -10 -10 10 10 10 10 10 10 -10 -10 5 0 0 0 0 5 -10 -20 -10 -10 -10 -10 -10 -10 -20"),
            t("0 0 0 0 0 0 0 0 5 10 10 10 10 10 10 5 -5 0 0 0 0 0 0 -5 -5 0 0 0 0 0 0 -5 -5 0 0 0 0 0 0 -5 -5 0 0 0 0 0 0 -5 -5 0 0 0 0 0 0 -5 0 0 0 5 5 0 0 0"),
            t("-20 -10 -10 -5 -5 -10 -10 -20 -10 0 0 0 0 0 0 -10 -10 0 5 5 5 5 0 -10 -5 0 5 5 5 5 0 -5 0 0 5 5 5 5 0 -5 -10 5 5 5 5 5 0 -10 -10 0 5 0 0 0 0 -10 -20 -10 -10 -5 -5 -10 -10 -20"),
            t("-30 -40 -40 -50 -50 -40 -40 -30 -30 -40 -40 -50 -50 -40 -40 -30 -30 -40 -40 -50 -50 -40 -40 -30 -30 -40 -40 -50 -50 -40 -40 -30 -20 -30 -30 -40 -40 -30 -30 -20 -10 -20 -20 -20 -20 -20 -20 -10 20 20 0 0 0 0 20 20 20 30 10 0 0 10 30 20"),
            t("-50 -40 -30 -20 -20 -30 -40 -50 -30 -20 -10 0 0 -10 -20 -30 -30 -10 20 30 30 20 -10 -30 -30 -10 30 40 40 30 -10 -30 -30 -10 30 40 40 30 -10 -30 -30 -10 20 30 30 20 -10 -30 -30 -30 0 0 0 0 -30 -30 -50 -30 -30 -30 -30 -30 -30 -50"),
        )
    }
}
