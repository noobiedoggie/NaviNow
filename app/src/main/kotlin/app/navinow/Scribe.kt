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
 * What it writes is only shown. Navi acts on what Google heard. Between conversations, it looks for Navi's nicknames.
 */
class Scribe(private val context: Context) {
    /** What was read in a clip, and when each token was said, in seconds from its start. */
    class Reading(val text: String, val tokens: List<String>, val times: List<Float>)
    private class Clip(val sound: List<ShortArray>, val leads: List<Float>, val round: Int, val use: (Reading) -> Boolean)

    /** Live sound, or a [Clip]. */
    private val inbox = LinkedBlockingQueue<Any>()
    @Volatile private var alive = true
    @Volatile private var fresh = false
    /** Clips of an earlier round are no longer of use. */
    @Volatile private var round = 0
    private val thread = Thread({ loop() }, "navi-scribe").apply { start() }

    fun feed(pcm: ShortArray) { if (alive) inbox.add(pcm) }

    /** Forgets what was said and starts a new line. */
    fun restart() { fresh = true; inbox.removeIf { it is ShortArray }; Navi.draft.value = "" }

    /** Navi was called: the clips still waiting are dropped, for what is said now to be written without delay. */
    fun hurry() { round++; inbox.removeIf { it is Clip } }

    /** Reads a short clip up to twice, or in every way it can when [all] is on, until [use] has what it wants. [use] runs on the reader's thread. False when there is no reader. */
    fun read(clip: List<ShortArray>, all: Boolean = false, use: (Reading) -> Boolean): Boolean =
        alive && inbox.add(Clip(clip, if (all) listOf(.3f, 1f, .7f, 0f) else listOf(.3f, 1f), round, use))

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
            val next = try { inbox.take() } catch (_: InterruptedException) { break }
            if (next is Clip) { read(engine, next); continue }
            val pcm = next as ShortArray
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

    /** A word on its own is hard to make out. Heard after a longer silence, it falls elsewhere in the engine's steps and may come out better. */
    private fun read(engine: OnlineRecognizer, clip: Clip) {
        val x = Ear.floats(clip.sound)
        for (lead in clip.leads) {
            val s = engine.createStream()
            val r = try {
                s.acceptWaveform(FloatArray((lead * Ear.RATE).toInt()), Ear.RATE)
                s.acceptWaveform(x, Ear.RATE)
                s.acceptWaveform(FloatArray(Ear.RATE * 13 / 10), Ear.RATE)
                while (engine.isReady(s)) { if (clip.round != round) return; engine.decode(s) }
                engine.getResult(s)
            } finally { s.release() }
            if (clip.use(Reading(r.text, r.tokens.toList(), r.timestamps.map { it - lead }))) return
        }
    }
}
