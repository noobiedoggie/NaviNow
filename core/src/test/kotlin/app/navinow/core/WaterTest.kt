package app.navinow.core

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.*

class WaterTest {
    private fun Water.run(seconds: Float, ax: Float = 0f, ay: Float = 0f, stir: Float = 0f) = repeat((seconds * 120).toInt()) { step(1f / 120, ax, ay, stir) }

    @Test fun `still water stays still`() {
        val w = Water().apply { run(2f) }
        assertEquals(0f, w.h.maxOf { abs(it) }); assertEquals(0f, w.lean); assertEquals(0f, w.y)
    }

    @Test fun `a push to the right piles water on the left and leans the boat with the surface`() {
        val w = Water().apply { run(.25f, ax = 1f) }
        assertTrue(w.h.first() > .05f && w.h.last() < -.05f, w.h.joinToString())
        assertTrue(w.lean > .05f, "lean ${w.lean}"); assertTrue(w.x < 0f, "the boat lags behind: ${w.x}")
    }

    @Test fun `it sloshes back, then settles`() {
        val w = Water().apply { run(.25f, ax = 1.5f) }
        var back = false
        repeat(120) { w.step(1f / 120, 0f, 0f, 0f); if (w.h.last() > .02f) back = true }
        assertTrue(back, "the wave must come back")
        w.run(5f)
        assertTrue(w.h.all { abs(it) < .004f } && abs(w.lean) < .02f && abs(w.y) < .01f, "${w.h.max()} ${w.lean} ${w.y}")
    }

    @Test fun `no shake breaks it`() {
        val r = Random(1); val w = Water()
        repeat(4000) {
            w.step(r.nextFloat() * .06f, r.nextFloat() * 40 - 20, r.nextFloat() * 40 - 20, r.nextFloat())
            if (it % 500 == 0) w.launch()
            assertTrue(w.h.all { h -> h.isFinite() && abs(h) <= .25f }); assertTrue(abs(w.lean) < 1.2f, "lean ${w.lean}"); assertTrue(abs(w.x) <= .13f && abs(w.y) < .9f, "${w.x} ${w.y}")
        }
    }

    @Test fun `the voice raises ripples`() {
        val w = Water().apply { run(1f, stir = 1f) }
        assertTrue(w.h.maxOf { abs(it) } in .01f..(.2f), "${w.h.max()}")
    }

    /** Drags the square [far] dp to the right in [time] seconds, like a finger would. Returns the steepest lean and wave. */
    private fun drag(far: Float, time: Float): Pair<Float, Float> {
        val tank = Tank(); var lean = 0f; var wave = 0f
        for (f in 0..((time + .5f) * 120).toInt()) {
            val u = (f / 120f / time).coerceAtMost(1f)
            tank.frame(1f + f / 120f, far * u * u * (3 - 2 * u), 0f, 0f)
            lean = maxOf(lean, abs(tank.water.lean)); wave = maxOf(wave, tank.water.h.maxOf { abs(it) })
        }
        return lean to wave
    }

    @Test fun `slow and fast drags both show, neither overflows`() {
        val (slowLean, slowWave) = drag(150f, 1f); val (fastLean, fastWave) = drag(260f, .28f)
        println("slow $slowLean rad $slowWave, fast $fastLean rad $fastWave")
        assertTrue(slowLean > .06f && slowWave > .03f); assertTrue(fastLean > slowLean * 1.5f && fastLean < 1f); assertTrue(fastWave < .25f)
    }
}
