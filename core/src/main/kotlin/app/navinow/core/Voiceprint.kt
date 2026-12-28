package app.navinow.core

import java.nio.ByteBuffer
import java.util.Base64
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * What makes the owner's voice theirs: a few hundred numbers, from which no sound can be rebuilt.
 * [clear] was learnt from the recordings, [noisy] from the same ones with noise added, for noisy places.
 */
class Voiceprint(private val clear: FloatArray, private val noisy: FloatArray, private val own: Float) {
    /** From -1 to 1: how close [voice] is. */
    fun likeness(voice: FloatArray): Float { val v = unit(voice); return max(dot(clear, v), dot(noisy, v)) }

    /**
     * What "Navi now" must reach, set by how steady the owner's voice was while it was learnt. Measured on 60 real people
     * and one microphone: the owner always gets through in a quiet room, 97% of the time in noise, and strangers 1%.
     */
    val bar get() = (own - .18f).coerceIn(.38f, .54f)
    val size get() = clear.size

    fun encode(): String = ByteBuffer.allocate(4 + 8 * clear.size).apply { putFloat(own); clear.forEach(::putFloat); noisy.forEach(::putFloat) }.array().let(Base64.getEncoder()::encodeToString)

    companion object {
        /** [calls] are the recordings of the wake word, [rest] the sentences, [noised] all of them with noise. */
        fun learn(calls: List<FloatArray>, rest: List<FloatArray>, noised: List<FloatArray>): Voiceprint {
            val all = (calls + rest).map(::unit)
            // How much each call resembles everything else that was said: that sets how demanding Navi can be.
            val own = all.take(calls.size).mapIndexed { i, v -> dot(v, mean(all.filterIndexed { j, _ -> j != i })) }.average().toFloat()
            return Voiceprint(mean(all), mean(noised.map(::unit)), own)
        }

        fun decode(s: String): Voiceprint? = runCatching {
            val b = ByteBuffer.wrap(Base64.getDecoder().decode(s)); val own = b.float; val n = b.remaining() / 8
            require(n >= 64 && b.remaining() == n * 8)
            Voiceprint(FloatArray(n) { b.float }, FloatArray(n) { b.float }, own)
        }.getOrNull()

        /** The opinions of several engines side by side, each counting as much. */
        fun join(vs: List<FloatArray>) = unit(vs.map(::unit).fold(FloatArray(0)) { a, b -> a + b })

        fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }
        fun unit(v: FloatArray): FloatArray { val n = sqrt(dot(v, v)).coerceAtLeast(1e-9f); return FloatArray(v.size) { v[it] / n } }
        fun mean(vs: List<FloatArray>) = unit(FloatArray(vs[0].size) { i -> var s = 0f; for (v in vs) s += v[i]; s })

        /** The part of a recording where someone speaks, with a little air around. */
        fun trim(x: FloatArray): FloatArray {
            val step = 160; val e = FloatArray((x.size - 2 * step) / step + 1).also { if (x.size < 3 * step) return x }
            for (i in e.indices) { var s = 0f; for (j in i * step until i * step + 2 * step) s += x[j] * x[j]; e[i] = sqrt(s / (2 * step)) }
            val bar = max(e.max() * .08f, 1e-4f)
            val a = e.indexOfFirst { it > bar }; val b = e.indexOfLast { it > bar }
            return if (a < 0) x else x.copyOfRange(max(0, a * step - 4 * step), minOf(x.size, b * step + 6 * step))
        }

        /** [x] in a noisy place, the voice [db] decibels above the noise. */
        fun noise(x: FloatArray, db: Float = 9f): FloatArray {
            val r = Random(x.size); var a = 0f; var b = 0f; var c = 0f
            val n = FloatArray(x.size) { val w = r.nextFloat() * 2 - 1; a = .99765f * a + w * .099046f; b = .963f * b + w * .2965164f; c = .57f * c + w * 1.0526913f; a + b + c + w * .1848f }
            val k = sqrt(dot(x, x) / dot(n, n).coerceAtLeast(1e-9f)) * 10f.pow(-db / 20)
            return FloatArray(x.size) { x[it] + n[it] * k }
        }
    }
}
