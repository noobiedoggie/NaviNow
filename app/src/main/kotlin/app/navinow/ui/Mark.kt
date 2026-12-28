package app.navinow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.*

object Ink {
    val Navy = Color(0xFF0B1F5C)
    val Soft = Color(0xFF5E7BA8)
    val Sky = Color(0xFF46B4F7)
    val Pale = Color(0xFFD9EFFF)
    val Ice = Color(0xFFF3FAFF)
    val Blue = Color(0xFF557FF0)
    val Cyan = Color(0xFFA4EBFF)
}

/** Seconds since first shown. Read it while drawing only, so nothing recomposes. */
@Composable
fun rememberClock(): FloatState {
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { t.floatValue = (it - start) / 1e9f }
    }
    return t
}

private class Shapes {
    val main = PathParser().parsePathString("M55.5 24 C67.5 33 75.6 46 77.4 61.2 C70 58.6 62.8 58 55.5 59 Z").toPath()
    val jib = PathParser().parsePathString("M51 33.5 C43.6 41.5 37 51.4 33.2 62.2 C39 60 45 59.2 51 59.6 Z").toPath()
    val hull = PathParser().parsePathString("M26.5 65.4 C44 63.6 63 62.6 83.5 62.2 C81 72.6 73.6 79 63.6 79 L44.5 79 C35.6 79 29 74 26.5 65.4 Z").toPath()
    val flower = Path()
    val wave = Path()
}

private val Petals = Brush.linearGradient(0f to Ink.Cyan, .5f to Ink.Sky, 1f to Ink.Blue, start = Offset(20f, 6f), end = Offset(88f, 102f))
private val Gloss = Brush.radialGradient(0f to Color.White.copy(.8f), .5f to Color.White.copy(.1f), 1f to Color.Transparent, center = Offset(34f, 20f), radius = 80f)
private val Deep = Brush.linearGradient(listOf(Color(0xFF2447B8), Color(0xFF06104A)), Offset(30f, 24f), Offset(80f, 80f))
private val Cloth = Brush.verticalGradient(listOf(Color.White, Color.White.copy(.8f)), 33f, 62f)

/** The logo, alive: petals breathe with [level], the boat rides the swell. */
@Composable
fun Mark(modifier: Modifier, clock: FloatState, level: () -> Float = { 0f }, halo: Boolean = false) {
    val s = remember { Shapes() }
    Canvas(modifier) {
        val t = clock.floatValue
        val v = level().coerceIn(0f, 1f)
        if (halo) {
            val r = size.minDimension * (.62f + .10f * v + .015f * sin(t * 1.3f))
            drawCircle(Brush.radialGradient(0f to Ink.Sky.copy(.42f), .6f to Ink.Cyan.copy(.20f), 1f to Color.Transparent, center = center, radius = r), r)
        }
        withTransform({ scale(size.minDimension / 108f, size.minDimension / 108f, Offset.Zero) }) {
            petals(s.flower, 31.5f + 1.5f * v + .25f * sin(t * 1.1f), 15.8f + 1.4f * v, t * 4f)
            drawPath(s.flower, Petals)
            drawPath(s.flower, Gloss)
            clipPath(s.flower) {
                val lift = 1.1f * sin(t * 1.5f) - 2f * v
                withTransform({ translate(0f, lift); rotate(-5f + (2.2f + 3f * v) * sin(t * 1.15f + .6f), Offset(54f, 66f)) }) {
                    drawPath(s.main, Deep); drawPath(s.jib, Cloth); drawPath(s.hull, Deep)
                }
                swell(s.wave, 76f, 2.6f + 3f * v, t * 1.5f); drawPath(s.wave, Color(0xFFBFEAFF), .62f)
                swell(s.wave, 82.5f, 2.2f + 2f * v, -t * 1.2f + 2f); drawPath(s.wave, Color.White, .5f)
            }
            drawPath(s.flower, Color.White, .95f, Stroke(2.6f))
        }
    }
}

/** Outline of eight circles set around the centre: the soft flower of the logo. */
private fun petals(p: Path, d: Float, r: Float, turn: Float) {
    p.rewind()
    val half = PI.toFloat() / 8
    val out = d * cos(half) + sqrt(r * r - (d * sin(half)).pow(2))
    for (i in 0 until 8) {
        val a = Math.toRadians(turn.toDouble()).toFloat() + half + i * 2 * half
        val cx = 54 + d * cos(a); val cy = 54 + d * sin(a)
        val from = atan2(54 + out * sin(a - half) - cy, 54 + out * cos(a - half) - cx)
        val to = atan2(54 + out * sin(a + half) - cy, 54 + out * cos(a + half) - cx)
        var sweep = Math.toDegrees((to - from).toDouble()).toFloat()
        if (sweep < 0) sweep += 360f
        p.arcTo(Rect(Offset(cx, cy), r), Math.toDegrees(from.toDouble()).toFloat(), sweep, i == 0)
    }
    p.close()
}

private fun swell(p: Path, y: Float, amp: Float, phase: Float) {
    p.rewind()
    p.moveTo(0f, 108f)
    var x = 0f
    while (x <= 108f) { p.lineTo(x, y + amp * sin(x * .085f + phase)); x += 4f }
    p.lineTo(108f, 108f)
    p.close()
}
