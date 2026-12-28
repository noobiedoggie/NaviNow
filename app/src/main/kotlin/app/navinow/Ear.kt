package app.navinow

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import app.navinow.core.Gain
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
 * The single microphone loop. Asleep, audio only reaches the on-device spotter; it is handed to [onPcm] only
 * while [streaming] is on, that is after the wake word.
 */
class Ear(private val context: Context, private val onWake: (preroll: ByteArray) -> Unit, private val onPcm: (ByteArray, Float) -> Unit) {
    @Volatile var streaming = false
    @Volatile private var alive = false
    private var thread: Thread? = null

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
        val chunk = ShortArray(CHUNK)
        val history = ArrayDeque<ShortArray>()
        while (alive) {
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
            while (alive) {
                val n = rec.read(chunk, 0, CHUNK)
                if (n <= 0) break
                val pcm = chunk.copyOf(n)
                val rms = rms(pcm)

                // Android feeds pure zeros to apps it does not allow to listen.
                mute = if (rms == 0f) mute + 1 else 0
                val blocked = mute > 4000 / CHUNK_MS
                if (Navi.micBlocked.value != blocked) Navi.micBlocked.value = blocked

                history.addLast(pcm)
                if (history.size > 8) history.removeFirst()

                if (streaming) onPcm(bytes(pcm), rms)

                // In silence the engine rests, which is most of the day: that is what spares the battery.
                floor = if (rms < floor) floor * .8f + rms * .2f else min(floor * 1.004f + .05f, 3000f)
                val loud = rms > max(30f, floor * 1.35f)
                val before = hang
                hang = if (loud) 1200 / CHUNK_MS else max(0, hang - 1)
                if (hang == 0) { if (before > 0) spotter.restart(); continue }
                val hit = if (before == 0) history.toList().any { spotter.feed(it) } else spotter.feed(pcm)
                if (hit) onWake(history.takeLast(PREROLL_MS / CHUNK_MS).fold(ByteArray(0)) { a, b -> a + bytes(b) })
            }
            runCatching { rec.stop() }
            rec.release()
            if (alive) sleep(300)
        }
        spotter.release()
    }

    private fun sleep(ms: Long) = try { Thread.sleep(ms) } catch (_: InterruptedException) {}

    companion object {
        const val TAG = "Navi"
        const val RATE = 16000
        private const val CHUNK_MS = 64
        private const val CHUNK = RATE * CHUNK_MS / 1000
        /** The spotter fires about 0.2 s after "now": this much audio already belongs to the request. */
        private const val PREROLL_MS = 256

        fun rms(s: ShortArray): Float { var e = 0.0; for (v in s) e += v.toDouble() * v; return sqrt(e / max(1, s.size)).toFloat() }
        fun bytes(s: ShortArray): ByteArray = ByteBuffer.allocate(s.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(s) }.array()
    }
}
