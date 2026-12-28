package app.navinow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import app.navinow.core.Water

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

/** Turns the movement of the square on screen into the shaking its water feels. */
class Slosh {
    val water = Water()
    private var last = Offset.Unspecified
    private var speed = Offset.Zero
    private var push = Offset.Zero
    private var then = 0f

    /** [at] is where the square is now, in dp. */
    fun frame(t: Float, at: Offset, wind: Float) {
        val dt = t - then
        if (dt <= 0f) return
        then = t
        if (last == Offset.Unspecified || dt > .2f) { last = at; speed = Offset.Zero; push = Offset.Zero; return }
        val now = (at - last) / dt
        last = at
        // Fingers and frames are not in step: smooth the speed before deriving it.
        val soft = dt / (dt + .035f)
        val next = speed + (now - speed) * soft
        push += ((next - speed) / dt / G - push) * (dt / (dt + .02f))
        speed = next
        water.step(dt, push.x, -push.y, wind)
    }

    private companion object { const val G = 5200f }
}

/** The logo, alive: the boat floats, the water follows every move, [wind] raises waves. */
@Composable
fun Mark(modifier: Modifier, clock: FloatState, slosh: Slosh = remember { Slosh() }, at: () -> Offset = { Offset.Zero }, wind: () -> Float = { 0f }, clear: () -> Float = { 0f }) {
    val boat = remember { Boat() }
    Canvas(modifier) {
        val t = clock.floatValue
        slosh.frame(t, at(), wind())
        with(boat) { paint(slosh.water, t, clear()) }
    }
}
