package app.navinow

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize

/** Where Navi's square sits on screen: the finger moves it, the interface draws it. Pixels, from its centre. */
class Dock(private val density: Float, private val top: Int, private val vault: Vault, size: IntSize) {
    var at by mutableStateOf(Offset.Zero); private set
    var held by mutableStateOf(false); private set
    var moved: () -> Unit = {}
    private var screen = size
    private var small = false
    private var fling = Offset.Zero

    val side get() = (if (small) SMALL else BIG) * density

    /** Navi shrinks while it works, to hide less of the screen. */
    fun follow(phase: Phase) {
        if (phase != Phase.ASLEEP && phase != Phase.OFF) small = phase == Phase.ACTING
        rest()
    }

    fun resize(size: IntSize) { if (size != screen) { screen = size; rest() } }

    private fun rest() {
        if (held) return
        val (x, y) = vault.spot ?: if (small) 1f to .2f else .5f to 0f
        at = inside(Offset(x * screen.width, y * screen.height))
        moved()
    }

    fun drag(to: Offset) {
        held = true
        at = Offset(to.x.coerceIn(side / 3, screen.width - side / 3), to.y.coerceIn(side / 3, screen.height - side / 3))
    }

    fun drop(speed: Offset) {
        fling = Offset(speed.x.coerceIn(-5000f, 5000f), speed.y.coerceIn(-5000f, 5000f))
        held = false
        at = inside(at + fling * .09f)
        vault.spot = at.x / screen.width to at.y / screen.height
        moved()
    }

    /** The speed of the finger when it let go, handed once to the animation. */
    fun momentum() = fling.also { fling = Offset.Zero }

    private fun inside(o: Offset): Offset {
        val m = side / 2 + 8 * density
        return Offset(o.x.coerceIn(m, maxOf(m, screen.width - m)), o.y.coerceIn(top + m, maxOf(top + m, screen.height - m - 14 * density)))
    }

    companion object { const val BIG = 88; const val SMALL = 56 }
}
