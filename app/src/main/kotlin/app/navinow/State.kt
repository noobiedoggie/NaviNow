package app.navinow

import android.graphics.Bitmap
import android.content.res.Resources
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.hypot

/** MUTED: the conversation waits, with the microphone off. */
enum class Phase { OFF, ASLEEP, LISTENING, THINKING, SPEAKING, ACTING, MUTED }

/** Where the mouse goes on screen, in pixels, and how long it takes. [n] changes every time; [pull] when the button is held down. */
data class Target(val x: Int, val y: Int, val n: Int, val ms: Int, val pull: Boolean = false)

/** Everything the interface shows, written by the service and read by the app and the overlay. */
object Navi {
    val phase = MutableStateFlow(Phase.OFF)
    val connected = MutableStateFlow(false)
    val micBlocked = MutableStateFlow(false)
    /** The microphone belongs to the lesson while the owner's voice is learnt. */
    val learning = MutableStateFlow(false)
    /** The app is on screen: its water follows the microphone, even before the wake word. */
    val looking = MutableStateFlow(false)
    /** Goes up when someone else says "Navi now". */
    val stranger = MutableStateFlow(0)
    /** The user turned the microphone off. */
    val muted = MutableStateFlow(false)
    /** What to say to call Navi: the first nickname, if there is one. */
    val call = MutableStateFlow(WAKE)
    fun named(vault: Vault) { call.value = vault.names.firstOrNull()?.name ?: WAKE }
    const val WAKE = "Navi now"
    val heard = MutableStateFlow("")
    /** What is being said right now, before Google sends its own version. */
    val draft = MutableStateFlow("")
    val said = MutableStateFlow("")
    val action = MutableStateFlow("")
    val level = MutableStateFlow(0f)
    val target = MutableStateFlow<Target?>(null)
    private var moves = 0

    /** Sends the mouse to a point and returns when it is there: longer when far, never long. */
    suspend fun point(x: Int, y: Int) {
        val far = target.value?.let { hypot((x - it.x).toFloat(), (y - it.y).toFloat()) / Resources.getSystem().displayMetrics.density } ?: 500f
        val ms = (110 + far * .24f).toInt().coerceAtMost(250)
        target.value = Target(x, y, ++moves, ms)
        delay(ms.toLong())
    }

    /** The mouse follows a finger that drags. */
    fun pull(x: Int, y: Int, ms: Int) { target.value = Target(x, y, ++moves, ms, pull = true) }

    /** What was on screen when Navi woke up: the glass refracts it. */
    val behind = MutableStateFlow<Bitmap?>(null)
}
