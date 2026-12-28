package app.navinow

import android.content.Context
import android.os.Process
import android.util.Log
import app.navinow.core.Draft
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.util.concurrent.LinkedBlockingQueue

/**
 * Writes what the user says while they say it, on the phone itself: Google only sends the words once the sentence is over.
 * What it writes is only shown. Navi acts on what Google heard.
 */
class Scribe(private val context: Context) {
    private val inbox = LinkedBlockingQueue<ShortArray>()
    @Volatile private var alive = true
    @Volatile private var fresh = false
    private val thread = Thread({ loop() }, "navi-scribe").apply { start() }

    fun feed(pcm: ShortArray) { if (alive) inbox.add(pcm) }

    /** Forgets what was said and starts a new line. */
    fun restart() { fresh = true; inbox.clear(); Navi.draft.value = "" }

    fun release() { alive = false; thread.interrupt() }

    private fun loop() {
        // Loading takes a moment, and everything else goes first.
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val engine = try {
            OnlineRecognizer(context.assets, OnlineRecognizerConfig(
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig("asr/encoder.bin", "asr/decoder.onnx", "asr/joiner.onnx"),
                    tokens = "asr/tokens.txt", numThreads = 1, modelType = "zipformer2",
                ),
                endpointConfig = EndpointConfig(), enableEndpoint = false, decodingMethod = "greedy_search",
            ))
        } catch (e: Throwable) { Log.w(Ear.TAG, "no live text: ${e.message}"); alive = false; inbox.clear(); return }
        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
        val draft = Draft()
        // The engine works by steps of 1.28 s. The second reader starts half a step earlier: words come twice as often.
        fun open() = listOf(engine.createStream(), engine.createStream().also { it.acceptWaveform(FloatArray(Ear.RATE * 64 / 100), Ear.RATE) })
        var readers: List<OnlineStream> = open()
        while (alive) {
            val pcm = try { inbox.take() } catch (_: InterruptedException) { break }
            if (fresh) { fresh = false; readers.forEach { it.release() }; readers = open(); draft.clear() }
            val x = Ear.floats(listOf(pcm))
            readers.forEachIndexed { i, s ->
                s.acceptWaveform(x, Ear.RATE)
                while (engine.isReady(s)) {
                    engine.decode(s)
                    val t = engine.getResult(s).text
                    if (i == 0) draft.lead(t) else draft.tail(t)
                    // What was said before a restart is not shown after it.
                    if (!fresh) Navi.draft.value = draft.text
                }
            }
        }
        readers.forEach { it.release() }
        engine.release()
    }
}
