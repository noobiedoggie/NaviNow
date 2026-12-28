package app.navinow

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import app.navinow.core.Calls
import app.navinow.core.Nickname
import app.navinow.core.Take
import app.navinow.core.Voiceprint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.max
import kotlin.math.min

/**
 * Learns the owner's voice from a few lines read aloud, and how each nickname sounds when they say it. The recordings vanish
 * with this object: only the voiceprint, and the way the names were heard, stay.
 */
class Lesson(private val context: Context, private val vault: Vault) {
    class Line(val text: String, val call: Boolean, val name: Boolean = false)

    private val names = vault.names.map { it.name }
    val lines = lines(names)

    /** Which line is being read, how much of it was heard, how loud it is right now. */
    val at = MutableStateFlow(0)
    val part = MutableStateFlow(0f)
    val level = MutableStateFlow(0f)
    /** Goes up each time a line has to be said again. */
    val again = MutableStateFlow(0)
    /** True once the voice is learnt, false when the microphone is not available. */
    val over = MutableStateFlow<Boolean?>(null)
    /** A nickname Navi could hardly make out. */
    val vague = MutableStateFlow<String?>(null)

    @Volatile private var alive = true
    private val thread = Thread({ runCatching { learn() }.onFailure { Log.e(Ear.TAG, "lesson", it); over.value = false } }, "navi-lesson")

    fun start() = thread.start()
    fun stop() { alive = false; thread.interrupt() }

    @SuppressLint("MissingPermission")
    private fun learn() {
        val spotter = Spotter(context); val ear = Listener(context)
        val lent = NaviService.instance?.scribe
        val scribe = if (names.isEmpty()) null else lent ?: Scribe(context)
        val takes = names.associateWith { java.util.Collections.synchronizedList(ArrayList<List<String>>()) }
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Ear.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Ear.CHUNK * 2 * 16)
        try {
            rec.startRecording()
            val clips = ArrayList<FloatArray>(); val voices = ArrayList<FloatArray>()
            val chunk = ShortArray(Ear.CHUNK)
            var floor = 200f
            for ((i, line) in lines.withIndex()) {
                at.value = i; part.value = 0f
                val least = if (line.name) 190 else if (line.call) 350 else 1200
                val take = Take(Ear.CHUNK_MS, least)
                var hit = false; var missed = 0
                spotter.restart()
                while (alive) {
                    val n = rec.read(chunk, 0, Ear.CHUNK)
                    if (n <= 0) { over.value = false; return }
                    val pcm = Ear.replay?.poll() ?: chunk.copyOf(n)
                    val rms = Ear.rms(pcm)
                    floor = if (rms < floor) floor * .8f + rms * .2f else min(floor * 1.004f + .05f, 3000f)
                    val voiced = rms > max(80f, floor * 1.9f)
                    level.value = Ear.loudness(rms, floor)
                    if (line.call && spotter.feed(pcm)) hit = true
                    val done = take.feed(pcm, voiced)
                    part.value = take.part
                    if (!done) continue
                    // A click or a cough, not a try.
                    if (take.length < minOf(least, 200)) { take.clear(); part.value = 0f; continue }
                    val good = take.part >= 1f && (hit || !line.call || line.name && take.length < 2500 || missed >= 2 && take.length < 1800)
                    val sound = take.sound()
                    val x = if (good) Voiceprint.trim(Ear.floats(listOf(sound))) else null
                    val v = x?.let(ear::voice)
                    // Someone else, or a noise: it must not become part of the owner's voice.
                    val same = v != null && (voices.size < 2 ||
                        Voiceprint.dot(Voiceprint.mean(voices), Voiceprint.unit(v)) > (if (line.call) .34f else .42f) - .1f * missed)
                    take.clear(); part.value = 0f; hit = false
                    // Written down in every way the engine hears it.
                    if (same && line.name) ArrayList<String>().let { all -> takes[line.text]?.add(all); scribe?.read(listOf(sound), all = true) { r -> all += r.text; false } }
                    if (same) { clips += x!!; voices += Voiceprint.unit(v!!); tap(); break }
                    missed++; again.value++
                }
                if (!alive) return
            }
            at.value = lines.size; level.value = 0f
            val calls = lines.indices.filter { lines[it].call }
            val print = Voiceprint.learn(calls.map { voices[it] }, (lines.indices - calls.toSet()).map { voices[it] }, clips.map { ear.voice(Voiceprint.noise(it)) })
            if (scribe != null) {
                val read = java.util.concurrent.CountDownLatch(1)
                if (scribe.read(listOf(ShortArray(Ear.CHUNK))) { read.countDown(); true }) read.await(15, java.util.concurrent.TimeUnit.SECONDS)
                if (!alive) return
                val all = takes.mapValues { (_, t) -> synchronized(t) { t.map { it.toList() } } }
                vault.names = names.map { Nickname.learn(it, all.getValue(it)) }
                vague.value = vault.names.firstOrNull { n -> val c = Calls(listOf(n)); all.getValue(n.name).let { t -> t.count { w -> w.any { c.find(it) > 0 } } * 2 < t.size } }?.name
                Log.i(Ear.TAG, "names learnt: ${vault.names.joinToString { n -> "${n.name}=${n.heard}" }} hard: ${vague.value}")
            }
            vault.unsaid = false
            vault.print = print
            Log.i(Ear.TAG, "voice learnt, bar %.2f".format(print.bar))
            over.value = true
        } finally {
            runCatching { rec.stop() }; rec.release(); spotter.release(); ear.release()
            if (scribe !== lent) scribe?.release()
        }
    }

    private fun tap() = context.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))

    companion object {
        private val TALK = listOf("Mets de la musique et monte un peu le son.", "Envoie un message à Maman : j'arrive dans dix minutes.",
            "Quel temps va-t-il faire demain matin ?", "Trouve-moi un bon restaurant pas trop loin d'ici.").map { Line(it, false) }

        /** "Navi now" and each nickname come back a few times, spread between sentences. */
        fun lines(names: List<String>): List<Line> {
            val navi = Line(Navi.WAKE, true)
            val round = if (names.isEmpty()) listOf(navi) else names.map { Line(it, call = true, name = true) }
            return listOf(navi, navi, navi, TALK[0], TALK[1]) + round + TALK[2] + (if (names.size in 1..2) round else emptyList()) + TALK[3] + round
        }
    }
}
