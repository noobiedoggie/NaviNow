package app.navinow.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * The water in Navi's square, and the boat floating on it. Lengths are fractions of the square's side.
 * Shaking the square makes the water pile up behind the movement, slosh from wall to wall and settle.
 */
class Water(private val n: Int = 28) {
    /** Surface height at each column, positive upwards, zero at rest. */
    val h = FloatArray(n)
    private val v = FloatArray(n)

    /** The boat: offset from the centre, height above the still surface, and lean in radians (positive clockwise). */
    var x = 0f; private set
    var y = 0f; private set
    var lean = 0f; private set
    private var vx = 0f
    private var vy = 0f
    private var vl = 0f
    private var clock = 0f
    private var owed = 0f

    /**
     * Advances by [dt] seconds. [ax] (positive to the right) and [ay] (positive upwards) are the acceleration of the
     * square, 1 being a brisk move. [stir] from 0 to 1 is the wind: the voice raises ripples.
     */
    fun step(dt: Float, ax: Float, ay: Float, stir: Float) {
        owed = (owed + dt.coerceIn(0f, .05f))
        val a = ax.coerceIn(-MAX, MAX)
        val b = ay.coerceIn(-MAX, MAX)
        while (owed >= TICK) { owed -= TICK; tick(a, b, stir.coerceIn(0f, 1f)) }
    }

    private fun tick(ax: Float, ay: Float, stir: Float) {
        clock += TICK
        for (i in 0 until n) {
            val s = 2f * i / (n - 1) - 1f
            val left = if (i == 0) h[0] else h[i - 1]
            val right = if (i == n - 1) h[n - 1] else h[i + 1]
            val push = -PUSH * ax * s + SPLASH * ay * cos(2 * PI.toFloat() * s) + WIND * stir * sin(s * 7.5f - clock * 9f)
            v[i] += (TENSION * (left + right - 2 * h[i]) - PULL * h[i] - DRAG * v[i] + push) * TICK
        }
        var mean = 0f
        for (i in 0 until n) { h[i] = (h[i] + v[i] * TICK); mean += h[i] }
        mean /= n
        // Water neither appears nor vanishes, and stays inside the glass.
        for (i in 0 until n) { h[i] -= mean; if (abs(h[i]) > TOP) { h[i] = h[i].coerceIn(-TOP, TOP); v[i] *= .5f } }

        val slope = (at(x + .17f) - at(x - .17f)) / .34f
        vl += ((-atan(slope) * .85f - lean) * 90f - 5f * vl) * TICK
        lean += vl * TICK
        vx += (-ax * 1.5f - 26f * x - 3.2f * vx) * TICK
        x += vx * TICK
        if (abs(x) > SIDE) { x = x.coerceIn(-SIDE, SIDE); vx *= -.35f }
        vy += ((at(x) - y) * 150f - 9f * vy - ay * 3f) * TICK
        y += vy * TICK
    }

    /** Surface height at [p], measured from the centre (-0.5 to 0.5). */
    fun at(p: Float): Float {
        val u = ((p + .5f) * (n - 1)).coerceIn(0f, n - 1.001f)
        val i = u.toInt()
        return h[i] + (h[i + 1] - h[i]) * (u - i)
    }

    /** The boat falls into the water. */
    fun launch() {
        y = .5f; vy = 0f; lean = -.28f; vl = 0f
        for (i in 0 until n) { val s = 2f * i / (n - 1) - 1f; v[i] -= 1.1f * cos(PI.toFloat() * s) }
    }

    private companion object {
        const val TICK = 1f / 240
        const val MAX = 2.2f
        const val TENSION = 2600f
        const val PULL = 46f
        const val DRAG = 1.9f
        const val PUSH = 6.4f
        const val SPLASH = 1.6f
        const val WIND = 5.5f
        const val TOP = .24f
        const val SIDE = .13f
    }
}

/** Turns the movement of the square on screen into what its water feels. */
class Tank {
    val water = Water()
    private var x = Float.NaN
    private var y = 0f
    private var vx = 0f
    private var vy = 0f
    private var ax = 0f
    private var ay = 0f
    private var then = 0f

    /** Called at each frame with the time in seconds and the place of the square, in dp. */
    fun frame(t: Float, toX: Float, toY: Float, wind: Float) {
        val dt = t - then
        if (dt <= 0f) return
        then = t
        if (x.isNaN() || dt > .2f) { x = toX; y = toY; vx = 0f; vy = 0f; ax = 0f; ay = 0f; return }
        // Fingers and frames are not in step: smooth the speed before deriving it.
        val soft = dt / (dt + .035f); val quick = dt / (dt + .02f)
        val nx = vx + ((toX - x) / dt - vx) * soft; val ny = vy + ((toY - y) / dt - vy) * soft
        ax += ((nx - vx) / dt - ax) * quick; ay += ((ny - vy) / dt - ay) * quick
        x = toX; y = toY; vx = nx; vy = ny
        // Moving along raises ripples of its own.
        water.step(dt, feel(ax), -feel(ay), max(wind, (hypot(vx, vy) / 1400f).coerceAtMost(.8f)))
    }

    /** Gentle moves show, brutal ones do not overflow. */
    private fun feel(a: Float) = sign(a) * (abs(a) / 3400f).pow(.68f)
}
