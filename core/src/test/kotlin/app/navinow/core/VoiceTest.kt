package app.navinow.core

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.*

class VoiceTest {
    private fun person(seed: Int) = Random(seed).let { r -> FloatArray(192) { r.nextFloat() - .5f } }
    private fun says(p: FloatArray, seed: Int, vary: Float) = Random(seed + 7000).let { r -> FloatArray(p.size) { p[it] + (r.nextFloat() - .5f) * vary } }

    @Test fun `the owner is told from others, also after being saved`() {
        val me = person(1); val calls = List(5) { says(me, it, 1.2f) }; val rest = List(5) { says(me, 50 + it, 1f) }
        val p = Voiceprint.learn(calls, rest, (calls + rest).map { says(it, 9, .6f) })
        val back = Voiceprint.decode(p.encode())!!
        assertTrue(back.bar in .38f.. .54f)
        assertEquals(p.likeness(calls[0]), back.likeness(calls[0]))
        repeat(30) { assertTrue(back.likeness(says(me, 200 + it, 1.2f)) > back.bar); assertTrue(back.likeness(says(person(5 + it), it, 1f)) < back.bar) }
        val a = floatArrayOf(3f, 0f); val b = floatArrayOf(0f, 0f, 5f); val c = floatArrayOf(1f, 0f, 0f)
        assertEquals(.5f, Voiceprint.dot(Voiceprint.join(listOf(a, b)), Voiceprint.join(listOf(a, c))), 1e-5f)
        assertNull(Voiceprint.decode("nonsense"))
    }

    @Test fun `trimming keeps the voice only`() {
        val x = FloatArray(32000) { if (it in 12000..20000) .3f * (if (it / 40 % 2 == 0) 1 else -1) else .001f }
        val t = Voiceprint.trim(x)
        assertTrue(t.size in 8000..10500, "${t.size}")
        assertEquals(100, Voiceprint.trim(FloatArray(100)).size)
        val n = Voiceprint.noise(t); var e = 0f; for (i in t.indices) e += (n[i] - t[i]) * (n[i] - t[i])
        assertTrue(abs(Voiceprint.dot(t, t) / e - 7.9f) < .5f)
    }

    /** Chunks are marked by their content: 1 the owner, 2 a stranger, 0 silence. */
    private fun run(script: String, learnt: Boolean = true, trust: Boolean = false): Pair<String, String> {
        val heard = StringBuilder(); val voice = StringBuilder()
        val g = Gate(100, { c -> if (!learnt) null else c.count { it[0] == 1.toShort() } >= c.count { it[0] == 2.toShort() } }) { p, v -> heard.append(p[0]); voice.append(if (v) 'x' else '.') }
        if (trust) g.trust()
        for (ch in script) g.feed(shortArrayOf((ch - '0').toShort()), ch != '0')
        return heard.toString() to voice.toString()
    }

    @Test fun `strangers become silence, the owner gets through whole`() {
        val mine = "000" + "1".repeat(25) + "0000000000"
        assertEquals(mine, run(mine).first); assertEquals(25, run(mine).second.count { it == 'x' })
        assertEquals("0".repeat(38), run("000" + "2".repeat(25) + "0000000000").first)
        // Before anything is learnt, everyone is heard, at once.
        assertEquals("0002", run("0002", learnt = false).first)
        // Right after the wake word nothing is held back.
        assertEquals("111", run("111", trust = true).first)
        // Short answers always pass.
        assertEquals("0110000", run("0110000").first)
    }

    @Test fun `the owner can take over from a stranger`() {
        val r = run("0" + "2".repeat(12) + "1".repeat(30) + "0".repeat(10)).first
        assertFalse('2' in r); assertTrue(r.count { it == '1' } >= 15, r)
    }

    @Test fun `a line ends after a pause, not in the middle`() {
        val t = Take(64, 1100); val s = ShortArray(1024)
        repeat(20) { assertFalse(t.feed(s, false)) }
        repeat(10) { assertFalse(t.feed(s, true)) }; repeat(6) { assertFalse(t.feed(s, false)) }; repeat(10) { assertFalse(t.feed(s, true)) }
        assertEquals(1f, t.part); var n = 0; while (!t.feed(s, false)) n++
        assertTrue(n in 7..9, "$n"); assertTrue(t.sound().size in 1024 * 30..1024 * 42)
    }
}
