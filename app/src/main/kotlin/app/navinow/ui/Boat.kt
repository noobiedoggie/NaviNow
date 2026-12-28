package app.navinow.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import app.navinow.core.Water
import kotlin.math.atan
import kotlin.math.sin

object Ink {
    val Navy = Color(0xFF0B1F5C)
    val Soft = Color(0xFF5E7BA8)
    val Sky = Color(0xFF46B4F7)
    val Pale = Color(0xFFD9EFFF)
    val Ice = Color(0xFFF3FAFF)
    val Blue = Color(0xFF557FF0)
    val Cyan = Color(0xFFA4EBFF)
}

/** The logo on a 108 grid: a glass square, half full of water, and a sailing boat floating in it. */
class Boat {
    private val main = PathParser().parsePathString("M55.5 24 C67.5 33 75.6 46 77.4 61.2 C70 58.6 62.8 58 55.5 59 Z").toPath()
    private val jib = PathParser().parsePathString("M51 33.5 C43.6 41.5 37 51.4 33.2 62.2 C39 60 45 59.2 51 59.6 Z").toPath()
    private val hull = PathParser().parsePathString("M26.5 65.4 C44 63.6 63 62.6 83.5 62.2 C81 72.6 73.6 79 63.6 79 L44.5 79 C35.6 79 29 74 26.5 65.4 Z").toPath()
    private val outer = squircle(0f, 26f)
    private val inner = squircle(RIM, 22.6f)
    private val back = Path()
    private val front = Path()
    private val line = Path()

    private val sky = Brush.linearGradient(0f to Color(0xFFE9F8FF), .5f to Color(0xFFB4E6FF), 1f to Color(0xFF6CC8FA), start = Offset(26f, 0f), end = Offset(84f, 84f))
    private val sun = Brush.radialGradient(0f to Color.White, .45f to Color.White.copy(.45f), 1f to Color.White.copy(0f), center = Offset(24f, 16f), radius = 60f)
    private val far = Brush.verticalGradient(0f to Color(0xFF9BE4FF), 1f to Color(0xFF4DB9F8), startY = 58f, endY = 92f)
    private val near = Brush.verticalGradient(0f to Color(0xFF6FD6FD), .4f to Color(0xFF34A9F4), 1f to Color(0xFF4A74EC), startY = 64f, endY = 108f)
    private val deep = Brush.linearGradient(listOf(Color(0xFF2B51C8), Color(0xFF06104A)), Offset(32f, 28f), Offset(78f, 80f))
    private val cloth = Brush.linearGradient(listOf(Color.White, Color(0xFFEAF6FF)), Offset(36f, 34f), Offset(52f, 62f))
    private val shine = Brush.horizontalGradient(0f to Color.White.copy(.15f), .3f to Color.White, .7f to Color.White.copy(.9f), 1f to Color.White.copy(.15f), startX = 0f, endX = 108f)

    private val film = Paint()
    private var faded = 0f

    /** Draws the square filling the current size. [clear] lets what is behind show through the sky, [grey] turns it black and white (0 to 1). */
    fun DrawScope.paint(water: Water, t: Float, clear: Float = 0f, grey: Float = 0f) {
        if (grey < .01f) return colours(water, t, clear)
        if (grey != faded) { faded = grey; film.colorFilter = ColorFilter.colorMatrix(monochrome(grey)) }
        drawIntoCanvas {
            it.saveLayer(size.toRect(), film)
            colours(water, t, clear)
            it.restore()
        }
    }

    /** Colours fade, and light and dark part: grey alone would look dull, not switched off. */
    private fun monochrome(k: Float) = ColorMatrix().apply {
        setToSaturation(1f - k)
        val c = 1f + .42f * k; val o = -107f * k
        for (r in 0..2) { for (i in 0..2) this[r, i] *= c; this[r, 4] = o }
    }

    private fun DrawScope.colours(water: Water, t: Float, clear: Float) {
        val k = size.minDimension / 108f
        withTransform({ scale(k, k, Offset.Zero) }) {
            drawPath(outer, Color.White, .94f - .22f * clear)
            clipPath(inner) {
                scene(water, t, clear)
                drawPath(inner, Color(0xFF2F8FE8), .28f, Stroke(1.6f))
            }
        }
    }

    /** What the square holds, drawn past its borders. The launcher icon stacks the two halves as layers. */
    fun DrawScope.scene(water: Water, t: Float, clear: Float = 0f, behind: Boolean = true, ahead: Boolean = true) {
        if (behind) {
            drawRect(sky, Offset(-60f, -60f), Size(228f, 228f), 1f - .62f * clear)
            drawRect(sun, Offset(-60f, -60f), Size(228f, 228f), 1f - .4f * clear)
            surface(back, water, t, 65.5f, .75f, 1.9f); drawPath(back, far, .8f)
        }
        if (!ahead) return
        val x = water.x
        val dip = swell(x, t)
        val slope = (swell(x + .15f, t) - swell(x - .15f, t)) / .3f
        val lean = Math.toDegrees((water.lean - atan(slope) * .9f).toDouble()).toFloat() - 3f + 1.3f * sin(t * .9f)
        withTransform({ translate(x * 108f, -(water.y + dip) * 92f); rotate(lean, Offset(54f, 68f)) }) {
            drawPath(main, deep); drawPath(jib, cloth); drawPath(hull, deep)
        }
        surface(front, water, t, 71.5f, 1f, 0f, line)
        drawPath(front, near, .84f)
        drawPath(line, shine, .95f, Stroke(1.7f, cap = StrokeCap.Round))
    }

    private fun surface(p: Path, w: Water, t: Float, y: Float, gain: Float, shift: Float, top: Path? = null) {
        p.rewind(); top?.rewind()
        p.moveTo(-60f, 170f)
        for (i in 0..36) {
            val u = i / 36f - .5f
            val yy = y - (w.at(u) * gain + swell(u, t + shift)) * 108f
            if (i == 0) p.lineTo(-60f, yy)
            p.lineTo(u * 108f + 54f, yy)
            if (i == 36) p.lineTo(170f, yy)
            if (i == 0) top?.moveTo(-60f, yy) else top?.lineTo(if (i == 36) 170f else u * 108f + 54f, yy)
        }
        p.lineTo(170f, 170f)
        p.close()
    }

    /** The gentle movement of water nobody touches. */
    private fun swell(u: Float, t: Float) = .017f * sin(u * 8f + t * 1.35f) + .008f * sin(u * 14f - t * 1.05f)

    companion object {
        const val RIM = 4.4f

        /** A square with continuous corners, inset by [i]. */
        fun squircle(i: Float, r: Float, side: Float = 108f) = Path().apply {
            val a = i; val b = side - i
            // Each corner: distances along the two edges, in radii.
            val e = 1.52866f * r; val c1 = 1.08849f * r; val c2 = .86841f * r; val x3 = .63149f * r; val y3 = .07491f * r; val c4 = .37282f * r; val c5 = .16906f * r; val m = .66993f * r; val n = .0655f * r
            moveTo(a + e, a)
            lineTo(b - e, a)
            cubicTo(b - c1, a, b - c2, a, b - m, a + n); lineTo(b - x3, a + y3)
            cubicTo(b - c4, a + c5, b - c5, a + c4, b - y3, a + x3); cubicTo(b, a + c2, b, a + c1, b, a + e)
            lineTo(b, b - e)
            cubicTo(b, b - c1, b, b - c2, b - n, b - m); lineTo(b - y3, b - x3)
            cubicTo(b - c5, b - c4, b - c4, b - c5, b - x3, b - y3); cubicTo(b - c2, b, b - c1, b, b - e, b)
            lineTo(a + e, b)
            cubicTo(a + c1, b, a + c2, b, a + m, b - n); lineTo(a + x3, b - y3)
            cubicTo(a + c4, b - c5, a + c5, b - c4, a + y3, b - x3); cubicTo(a, b - c2, a, b - c1, a, b - e)
            lineTo(a, a + e)
            cubicTo(a, a + c1, a, a + c2, a + n, a + m); lineTo(a + y3, a + x3)
            cubicTo(a + c5, a + c4, a + c4, a + c5, a + x3, a + y3); cubicTo(a + c2, a, a + c1, a, a + e, a)
            close()
        }
    }
}
