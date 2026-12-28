package app.navinow

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import app.navinow.core.Gain
import app.navinow.core.Voiceprint
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Recognises "Navi now" on the phone itself. */
class Spotter(context: Context) {
    private val engine = KeywordSpotter(context.assets, KeywordSpotterConfig(
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig("kws/encoder.onnx", "kws/decoder.onnx", "kws/joiner.onnx"),
            tokens = "kws/tokens.txt", numThreads = 1, modelType = "zipformer2",
        ),
        maxActivePaths = 8, keywordsFile = "kws/keywords.txt", keywordsScore = 1f, keywordsThreshold = .25f, numTrailingBlanks = 1,
    ))
    private var stream: OnlineStream = engine.createStream()
    private val gain = Gain()

    fun feed(pcm: ShortArray): Boolean {
        stream.acceptWaveform(gain.apply(pcm), Ear.RATE)
        while (engine.isReady(stream)) {
            engine.decode(stream)
            if (engine.getResult(stream).keyword.isNotEmpty()) { restart(); return true }
        }
        return false
    }

    fun restart() { stream.release(); stream = engine.createStream() }
    fun release() { stream.release(); engine.release() }
}

/**
 * Turns a stretch of speech into the numbers that tell voices apart, on the phone itself. Two engines with an equal say:
 * they are seldom wrong about the same person.
 */
class Listener(context: Context) {
    private val engines = listOf("kws/speaker.onnx", "kws/speaker2.onnx").map { SpeakerEmbeddingExtractor(context.assets, SpeakerEmbeddingExtractorConfig(it, numThreads = 2)) }

    fun voice(x: FloatArray): FloatArray = Voiceprint.join(engines.map { e ->
        val s = e.createStream()
        try { s.acceptWaveform(x, Ear.RATE); s.inputFinished(); e.compute(s) } finally { s.release() }
    })

    fun release() = engines.forEach { it.release() }

    companion object { /** How many numbers describe a voice. */ const val SIZE = 448 }
}

/**
 * The single microphone loop. Asleep, audio only reaches the on-device spotter; it is handed to [onPcm] only
 * while [streaming] is on, that is after the wake word said by the owner, once Navi has learnt their voice.
 */
class Ear(private val context: Context, private val print: Voiceprint?, private val onWake: (preroll: List<ShortArray>) -> Unit, private val onPcm: (ShortArray, Float, Boolean) -> Unit) {
    @Volatile var streaming = false
    @Volatile private var alive = false
    private var thread: Thread? = null
    private var listener: Listener? = null
    private var almost = 0L

    /** How much [clip] sounds like the owner, null when no voice was learnt. Only called on this thread. */
    private fun likeness(clip: List<ShortArray>): Float? =
        listener?.voice(floats(clip).let { all -> Voiceprint.trim(all).takeIf { it.size > RATE * .4f } ?: all })?.let { print?.likeness(it) }?.also { Log.i(TAG, "voice %.2f".format(it)) }

    /** Whether the owner speaks in [clip], null when no voice was learnt. A bit [easy] right after the wake word. */
    fun mine(clip: List<ShortArray>, easy: Boolean): Boolean? {
        if (print == null || listener == null) return null
        return clip.isEmpty() || likeness(clip)!! >= print.bar - (if (easy) .16f else .08f)
    }

    /** "Navi now" is short: when in doubt, saying it twice settles it. */
    private fun owner(clip: List<ShortArray>): Boolean {
        val k = likeness(clip) ?: return true
        val now = System.currentTimeMillis(); val twice = now - almost < 7000
        val near = k >= print!!.bar - .08f
        almost = if (near) now else 0
        // Over Navi's own voice the owner is harder to make out.
        return (k >= print.bar || near && (twice || streaming)).also { if (!it) Navi.stranger.value++ }
    }

    fun start() {
        if (alive) return
        alive = true
        thread = Thread({ loop() }, "navi-ear").apply { start() }
    }

    fun stop() {
        alive = false
        streaming = false
        thread?.interrupt() // it frees the microphone by itself, the screen does not wait
        thread = null
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val spotter = try { Spotter(context) } catch (e: Throwable) { Log.e(TAG, "wake engine", e); alive = false; return }
        listener = if (print == null) null else runCatching { Listener(context) }.onFailure { Log.e(TAG, "voice engine", it) }.getOrNull()
        val chunk = ShortArray(CHUNK)
        val history = ArrayDeque<ShortArray>()
        while (alive) {
            // Muted, the microphone is not merely ignored: it is given back to Android, whose green dot goes out.
            if (Navi.muted.value) { Navi.micBlocked.value = false; sleep(80); continue }
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    max(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), CHUNK * 2 * 8))
                    .also { it.startRecording() }
            }.getOrNull()
            if (rec == null || rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                rec?.release()
                Navi.micBlocked.value = true
                sleep(2000)
                continue
            }
            var floor = 200f
            var hang = 0
            var mute = 0
            while (alive && !Navi.muted.value) {
                val n = rec.read(chunk, 0, CHUNK)
                if (n <= 0) break
                val pcm = replay?.poll() ?: chunk.copyOf(n)
                val rms = rms(pcm)

                // Android feeds pure zeros to apps it does not allow to listen.
                mute = if (rms == 0f) mute + 1 else 0
                val blocked = mute > 4000 / CHUNK_MS
                if (Navi.micBlocked.value != blocked) Navi.micBlocked.value = blocked

                history.addLast(pcm)
                if (history.size > 28) history.removeFirst()

                // In silence the engine rests, which is most of the day: that is what spares the battery.
                floor = if (rms < floor) floor * .8f + rms * .2f else min(floor * 1.004f + .05f, 3000f)
                val loud = rms > max(30f, floor * 1.35f)
                if (streaming) onPcm(pcm, rms, rms > max(80f, floor * 1.9f)) else if (Navi.looking.value) Navi.level.value = loudness(rms, floor)
                val before = hang
                hang = if (loud) 1200 / CHUNK_MS else max(0, hang - 1)
                if (hang == 0) { if (before > 0) spotter.restart(); continue }
                val hit = if (before == 0) history.takeLast(8).any { spotter.feed(it) } else spotter.feed(pcm)
                if (hit && owner(history.takeLast(1500 / CHUNK_MS))) onWake(history.takeLast(PREROLL_MS / CHUNK_MS))
            }
            runCatching { rec.stop() }
            rec.release()
            if (Navi.muted.value) { history.clear(); spotter.restart(); Navi.level.value = 0f }
            else if (alive) sleep(300)
        }
        spotter.release()
        listener?.release()
    }

    private fun sleep(ms: Long) = try { Thread.sleep(ms) } catch (_: InterruptedException) {}

    companion object {
        const val TAG = "Navi"
        const val RATE = 16000
        const val CHUNK_MS = 64
        const val CHUNK = RATE * CHUNK_MS / 1000
        /** The spotter fires about 0.2 s after "now": this much audio already belongs to the request. */
        private const val PREROLL_MS = 256

        /** Sound played instead of the microphone, only by the tests. */
        @Volatile var replay: ConcurrentLinkedQueue<ShortArray>? = null

        fun floats(c: List<ShortArray>): FloatArray { val f = FloatArray(c.sumOf { it.size }); var i = 0; for (s in c) for (v in s) f[i++] = v / 32768f; return f }
        /** From 0 to 1, what the water shows: how far a voice stands out of the room, however faint the microphone. */
        fun loudness(rms: Float, floor: Float) = (log10(rms.coerceAtLeast(1f) / (max(floor, 40f) * 1.6f)) / 1.1f).coerceIn(0f, 1f)
        fun rms(s: ShortArray): Float { var e = 0.0; for (v in s) e += v.toDouble() * v; return sqrt(e / max(1, s.size)).toFloat() }
        fun bytes(s: ShortArray): ByteArray = ByteBuffer.allocate(s.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(s) }.array()
    }
}
