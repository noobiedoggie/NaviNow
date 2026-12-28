package app.navinow

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import app.navinow.core.Take
import app.navinow.core.Voiceprint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.max
import kotlin.math.min

/** Learns the owner's voice from a few lines read aloud. The recordings vanish with this object, only the voiceprint stays. */
class Lesson(private val context: Context, private val vault: Vault) {
    class Line(val text: String, val call: Boolean)

    /** Which line is being read, how much of it was heard, how loud it is right now. */
    val at = MutableStateFlow(0)
    val part = MutableStateFlow(0f)
    val level = MutableStateFlow(0f)
    /** Goes up each time a line has to be said again. */
    val again = MutableStateFlow(0)
    /** True once the voice is learnt, false when the microphone is not available. */
    val over = MutableStateFlow<Boolean?>(null)

    @Volatile private var alive = true
    private val thread = Thread({ runCatching { learn() }.onFailure { Log.e(Ear.TAG, "lesson", it); over.value = false } }, "navi-lesson")

    fun start() = thread.start()
    fun stop() { alive = false; thread.interrupt() }

    @SuppressLint("MissingPermission")
    private fun learn() {
        val spotter = Spotter(context); val ear = Listener(context)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Ear.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Ear.CHUNK * 2 * 16)
        try {
            rec.startRecording()
            val clips = ArrayList<FloatArray>(); val voices = ArrayList<FloatArray>()
            val chunk = ShortArray(Ear.CHUNK)
            var floor = 200f
            for ((i, line) in LINES.withIndex()) {
                at.value = i; part.value = 0f
                val take = Take(Ear.CHUNK_MS, if (line.call) 350 else 1200)
                var hit = false; var missed = 0
                spotter.restart()
                while (alive) {
                    val n = rec.read(chunk, 0, Ear.CHUNK)
                    if (n <= 0) { over.value = false; return }
                    val pcm = Ear.replay?.removeFirstOrNull() ?: chunk.copyOf(n)
                    val rms = Ear.rms(pcm)
                    floor = if (rms < floor) floor * .8f + rms * .2f else min(floor * 1.004f + .05f, 3000f)
                    val voiced = rms > max(80f, floor * 1.9f)
                    level.value = Ear.loudness(rms, floor)
                    if (line.call && spotter.feed(pcm)) hit = true
                    val done = take.feed(pcm, voiced)
                    part.value = take.part
                    if (!done) continue
                    // A click or a cough, not a try.
                    if (take.length < 200) { take.clear(); part.value = 0f; continue }
                    val good = take.part >= 1f && (hit || !line.call || missed >= 2 && take.length < 1800)
                    val x = if (good) Voiceprint.trim(Ear.floats(listOf(take.sound()))) else null
                    val v = x?.let(ear::voice)
                    // Someone else, or a noise: it must not become part of the owner's voice.
                    val same = v != null && (voices.size < 2 ||
                        Voiceprint.dot(Voiceprint.mean(voices), Voiceprint.unit(v)) > (if (line.call) .4f else .48f) - .12f * missed)
                    take.clear(); part.value = 0f; hit = false
                    if (same) { clips += x!!; voices += Voiceprint.unit(v!!); tap(); break }
                    missed++; again.value++
                }
                if (!alive) return
            }
            at.value = LINES.size; level.value = 0f
            val calls = LINES.indices.filter { LINES[it].call }
            val print = Voiceprint.learn(calls.map { voices[it] }, (LINES.indices - calls.toSet()).map { voices[it] }, clips.map { ear.voice(Voiceprint.noise(it)) })
            vault.print = print
            Log.i(Ear.TAG, "voice learnt, bar %.2f".format(print.bar))
            over.value = true
        } finally {
            runCatching { rec.stop() }; rec.release(); spotter.release(); ear.release()
        }
    }

    private fun tap() = context.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))

    companion object {
        val LINES = listOf(
            Line("Navi now", true), Line("Navi now", true), Line("Navi now", true),
            Line("Mets de la musique et monte un peu le son.", false),
            Line("Envoie un message à Maman : j'arrive dans dix minutes.", false),
            Line("Navi now", true),
            Line("Quel temps va-t-il faire demain matin ?", false),
            Line("Trouve-moi un bon restaurant pas trop loin d'ici.", false),
            Line("Navi now", true),
        )
    }
}
