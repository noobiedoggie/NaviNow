package app.navinow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import app.navinow.core.Tank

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

/** The logo, alive: the boat floats, the water follows every move, [wind] raises waves. [grey] takes its colours away: the microphone is off. */
@Composable
fun Mark(modifier: Modifier, clock: FloatState, tank: Tank = remember { Tank() }, at: () -> Offset = { Offset.Zero }, wind: () -> Float = { 0f }, clear: () -> Float = { 0f }, grey: () -> Float = { 0f }) {
    val boat = remember { Boat() }
    Canvas(modifier) {
        val t = clock.floatValue
        at().let { tank.frame(t, it.x, it.y, wind()) }
        with(boat) { paint(tank.water, t, clear(), grey()) }
    }
}
