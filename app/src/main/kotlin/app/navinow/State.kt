package app.navinow

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow

enum class Phase { OFF, ASLEEP, LISTENING, THINKING, SPEAKING, ACTING }

/** Where the boat should sail on screen, in pixels. [n] changes on every tap so the ripple replays. */
data class Target(val x: Int, val y: Int, val n: Int)

/** Everything the interface shows, written by the service and read by the app and the overlay. */
object Navi {
    val phase = MutableStateFlow(Phase.OFF)
    val connected = MutableStateFlow(false)
    val micBlocked = MutableStateFlow(false)
    val heard = MutableStateFlow("")
    val said = MutableStateFlow("")
    val action = MutableStateFlow("")
    val level = MutableStateFlow(0f)
    val target = MutableStateFlow<Target?>(null)
    /** What was on screen when Navi woke up: the glass refracts it. */
    val behind = MutableStateFlow<Bitmap?>(null)
}
