package app.navinow.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A chessboard located on screen, in pixels. */
data class Board(val left: Float, val top: Float, val cell: Float) {
    /** Centre of a square such as "e4". [whiteAtBottom] is the side shown at the bottom of the screen. */
    fun square(name: String, whiteAtBottom: Boolean): Pair<Int, Int>? {
        val s = name.trim().lowercase()
        if (s.length != 2 || s[0] !in 'a'..'h' || s[1] !in '1'..'8') return null
        var col = s[0] - 'a'
        var row = '8' - s[1]
        if (!whiteAtBottom) { col = 7 - col; row = 7 - row }
        return (left + (col + .5f) * cell).toInt() to (top + (row + .5f) * cell).toInt()
    }
}

/**
 * Finds an 8x8 checkered board in a screenshot. Vision models are often one square off on dense grids;
 * measuring the grid ourselves makes every move land on the intended square.
 */
object BoardFinder {
    private const val W = 240

    fun find(p: Pixels): Board? {
        val scale = p.width.toFloat() / W
        val h = (p.height / scale).toInt()
        val luma = IntArray(W * h)
        for (y in 0 until h) for (x in 0 until W) {
            val c = p.argb[min(p.height - 1, (y * scale).toInt()) * p.width + min(p.width - 1, (x * scale).toInt())]
            luma[y * W + x] = ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 151 + (c and 255) * 28) shr 8
        }

        val cells = IntArray(64)
        val sorted = IntArray(32)
        var best = 0
        var sx = 0.0; var sy = 0.0; var sc = 0.0; var n = 0

        var cell = W * .55f / 8
        while (cell <= W / 8f + .01f) {
            val size = (cell * 8).toInt()
            val maxX = W - size
            for (oy in 0..(h - size)) for (ox in 0..max(0, maxX)) {
                // Fast rejection: a light top-left square next to three alternating neighbours.
                val a = cellLuma(luma, h, ox, oy, cell, 0, 0)
                val b = cellLuma(luma, h, ox, oy, cell, 1, 0)
                if (a - b < 18) continue
                if (a - cellLuma(luma, h, ox, oy, cell, 0, 1) < 12) continue
                if (cellLuma(luma, h, ox, oy, cell, 7, 7) - cellLuma(luma, h, ox, oy, cell, 6, 7) < 12) continue

                for (r in 0 until 8) for (c in 0 until 8) cells[r * 8 + c] = cellLuma(luma, h, ox, oy, cell, c, r)
                val light = median(cells, sorted, 0)
                val dark = median(cells, sorted, 1)
                val contrast = light - dark
                if (contrast < 18) continue
                val tol = max(8, contrast * 2 / 5)
                var good = 0
                for (i in 0 until 64) {
                    val ref = if ((i / 8 + i % 8) % 2 == 0) light else dark
                    if (abs(cells[i] - ref) <= tol) good++
                }
                if (good < 50) continue
                // The board edge must be a real edge, so a slightly shifted grid does not score as well.
                if (good > best) { best = good; sx = 0.0; sy = 0.0; sc = 0.0; n = 0 }
                if (good == best) { sx += ox; sy += oy; sc += cell; n++ }
            }
            cell += .25f
        }
        if (n == 0) return null
        // Every offset that fits equally well surrounds the true one: take the middle.
        val c = (sc / n).toFloat()
        return Board((sx / n).toFloat() * scale, (sy / n).toFloat() * scale, c * scale)
    }

    /** Median-ish luma of the four corners of a square, where pieces rarely reach. */
    private fun cellLuma(l: IntArray, h: Int, ox: Int, oy: Int, cell: Float, c: Int, r: Int): Int {
        val x0 = (ox + (c + .13f) * cell).toInt().coerceIn(0, W - 1)
        val x1 = (ox + (c + .87f) * cell).toInt().coerceIn(0, W - 1)
        val y0 = (oy + (r + .13f) * cell).toInt().coerceIn(0, h - 1)
        val y1 = (oy + (r + .87f) * cell).toInt().coerceIn(0, h - 1)
        val a = l[y0 * W + x0]; val b = l[y0 * W + x1]; val d = l[y1 * W + x0]; val e = l[y1 * W + x1]
        return (a + b + d + e - max(max(a, b), max(d, e)) - min(min(a, b), min(d, e))) / 2
    }

    private fun median(cells: IntArray, buf: IntArray, parity: Int): Int {
        var k = 0
        for (i in 0 until 64) if ((i / 8 + i % 8) % 2 == parity) buf[k++] = cells[i]
        buf.sort()
        return buf[16]
    }
}
