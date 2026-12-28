package app.navinow

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.navinow.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Lets the CI emulator exercise the real phone control and wake engine, without any API key. */
class TestHooks : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        GlobalScope.launch(Dispatchers.Main) {
            val r = runCatching { run(app, i.getStringExtra("do").orEmpty(), i.getStringExtra("arg").orEmpty()) }.getOrElse { "ERROR ${it.stackTraceToString()}" }
            r.chunked(3500).forEach { Log.i("NaviTest", "${i.getStringExtra("do")} => $it") }
        }
    }

    private suspend fun run(c: Context, what: String, arg: String): String {
        val s = NaviService.instance
        return when (what) {
            "key" -> { Vault(c).run { saveKey(arg); "stored=${c.getSharedPreferences("navi", 0).getString("key", "")!!.let { arg !in it }} read=${key() == arg}" }.also { s?.refresh() } }
            "spot" -> withContext(Dispatchers.Default) {
                val sp = Spotter(c)
                val t = System.nanoTime()
                var ms = 0L
                val out = c.assets.list("wav").orEmpty().sorted().joinToString(" ") { f ->
                    val pcm = wav(c, "wav/$f")
                    ms += pcm.size / 16
                    sp.restart()
                    var hit = false
                    (ShortArray(4800) + pcm + ShortArray(12800)).toList().chunked(1024).forEach { if (sp.feed(it.toShortArray())) hit = true }
                    "${f.removeSuffix(".wav")}=$hit"
                }
                sp.release()
                "$out load=${"%.3f".format((System.nanoTime() - t) / 1e6 / ms)}"
            }
            "see" -> { s!!.watch(true); val x = s.phone.observe(); x.jpeg?.let { File(c.getExternalFilesDir(null), "see.jpg").writeBytes(it) }; "app=${x.app} nodes=${x.nodes.size} jpeg=${x.jpeg?.size} px=${x.pixels?.width}x${x.pixels?.height}\n${x.describe()}" }
            // A scripted brain drives the real agent on the real screen: "open_app|Settings;tap|Network;done|"
            "script" -> {
                s!!.watch(true)
                val steps = arg.split(";").map { it.split("|") }.toMutableList()
                val brain = object : Brain {
                    override val name = "script"
                    var late = 0
                    override suspend fun decide(ask: Ask): List<Call> {
                        val (n, a) = steps.first().let { it[0] to it.getOrElse(1) { "" } }
                        val id = Regex("(?m)^(\\d+) \\w+ \"[^\"]*${Regex.escape(a)}", RegexOption.IGNORE_CASE).find(ask.text)?.groupValues?.get(1)?.toInt()
                        // The emulator is slow: give the screen a few seconds to appear.
                        if ((n == "tap" && id == null || n == "type_text" && !Regex("(?m)^\\d+ field").containsMatchIn(ask.text)) && ++late < 8) return listOf(Call("wait", buildJsonObject { put("seconds", 1) }))
                        steps.removeAt(0); late = 0
                        return listOf(Call(n, buildJsonObject {
                            when (n) {
                                "tap" -> put("id", id ?: error("\"$a\" not on screen:\n${ask.text}"))
                                "type_text" -> { put("text", a); put("submit", false); Regex("(?m)^(\\d+) field").find(ask.text)?.let { put("id", it.groupValues[1].toInt()) } }
                                "scroll" -> put("direction", a); "open_store" -> put("query", a); "press" -> put("key", a); "open_url" -> put("url", a); "wait" -> put("seconds", 1)
                                "play_chess" -> {}
                                "done" -> { put("summary", "ok"); put("success", true) }
                                else -> put("name", a)
                            }
                            put("label", "$n $a".take(18))
                        }))
                    }
                }
                val hands = object : AgentListener {
                    override suspend fun onAction(label: String, x: Int?, y: Int?) { Log.i("NaviTest", "action $label $x,$y"); Navi.action.value = label; if (x != null && y != null) Navi.point(x, y) }
                    override fun onDrag(x: Int, y: Int, ms: Int) = Navi.pull(x, y, ms)
                    override suspend fun ask(question: String) = "oui"
                }
                val t = System.currentTimeMillis()
                val out = withContext(Dispatchers.Default) { Agent(s.phone, brain, hands).run("test") }
                s.watch(false); Navi.target.value = null
                "$out in ${System.currentTimeMillis() - t} ms"
            }
            "mouse" -> { val (x, y) = arg.split(",").map { it.toInt() }; Navi.point(x, y); "there" }
            "overlay" -> {
                val (p, heard, act) = arg.split("|")
                Navi.behind.value = s!!.phone.display()
                val o = overlay ?: Overlay(s, Vault(c), {}, {}).also { o -> s.phone.around = o::under }.also { overlay = it }
                Navi.phase.value = Phase.valueOf(p); Navi.heard.value = ""; Navi.draft.value = heard; Navi.said.value = heard; Navi.action.value = act; Navi.level.value = .55f
                if (p == "ASLEEP") { o.hide(); Navi.target.value = null } else o.show()
                "shown"
            }
            // A whole conversation with scripts/fake-google.py: heard, understood, done on screen, told, back to sleep.
            "talk" -> { Gemini.host = "http://127.0.0.1:$arg"; Vault(c).run { enabled = false; s!!.refresh(); enabled = true; s.refresh() }; "restarted=${s!!.assistant != null}" }
            // Recordings of one owner and two strangers. "who": is each told apart? "hear": they speak into the microphone.
            "who" -> withContext(Dispatchers.Default) {
                val l = Listener(c); val t = System.nanoTime()
                val x = c.assets.list("voices").orEmpty().sorted().associate { it.removeSuffix(".wav") to Voiceprint.trim(Ear.floats(listOf(wav(c, "voices/$it")))) }
                val v = x.mapValues { l.voice(it.value) }
                val ms = (System.nanoTime() - t) / 1e6 / x.size
                val mine = List(9) { "orus_0$it" }
                val p = Voiceprint.learn(mine.take(5).map(v::getValue), mine.drop(5).map(v::getValue), mine.map { l.voice(Voiceprint.noise(x.getValue(it))) })
                l.release()
                v.keys.filter { it !in mine }.joinToString(" ") { "$it=${p.likeness(v.getValue(it)) >= p.bar}" } + " bar=${p.bar} " + v.keys.joinToString { "$it %.2f".format(p.likeness(v.getValue(it))) } + " %.0f ms each".format(ms)
            }
            "hear" -> {
                val d = Ear.replay ?: java.util.concurrent.ConcurrentLinkedQueue()
                fun quiet(ms: Int) = repeat(ms / Ear.CHUNK_MS) { n -> d += ShortArray(Ear.CHUNK) { (((it * 7919 + n * 104729) % 41) - 20).toShort() } }
                quiet(600)
                for (f in arg.split(",")) { wav(c, "voices/$f.wav").toList().chunked(Ear.CHUNK).forEach { if (it.size == Ear.CHUNK) d += it.toShortArray() }; quiet(1100) }
                played = System.nanoTime(); Ear.replay = d
                "playing ${d.size * Ear.CHUNK_MS} ms"
            }
            "print" -> Vault(c).print.let { "learnt=${it != null} bar=${it?.bar}" }
            "refused" -> { s!!.assistant!!.speakLocally("Ta clé API est refusée par Google."); "asked" }
            "google" -> { Gemini.host = "http://127.0.0.1:$arg"; "host set" }
            "wake" -> { s!!.assistant!!.wake(); "awake" }
            "state" -> "connected=${Navi.connected.value} phase=${Navi.phase.value} assistant=${s?.assistant != null} mic=${!Navi.micBlocked.value} muted=${Navi.muted.value} " +
                "recording=${c.getSystemService(android.media.AudioManager::class.java).activeRecordingConfigurations.size} text=${Navi.heard.value}|${Navi.draft.value}|"
            // What is said is on screen for a moment only: it is watched from here, and how long it took since the sound started is told.
            "text" -> StringBuilder("seen=").apply {
                val all = withTimeoutOrNull(20_000) { arg.split(";").forEach { w -> append("[${Navi.draft.first { Regex(w) in it }}] %.1f s ".format((System.nanoTime() - played) / 1e9)) }; true }
                append("all=${all == true}")
            }.toString()
            "apps" -> withContext(Dispatchers.Default) { s!!.phone.apps().joinToString() }
            // Where the finger finds the square.
            "square" -> s!!.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds.let {
                val d = Dock(c.resources.displayMetrics.density, 100, Vault(c), androidx.compose.ui.unit.IntSize(it.width(), it.height())).at; "at ${d.x.toInt()} ${d.y.toInt()}" }
            "names" -> Vault(c).run { "names=${names.joinToString { n -> "${n.name}${n.heard}" }} unsaid=$unsaid call=${Navi.call.value}" }
            // Is a name recognised in a recording, and how long does it take?
            "called" -> withContext(Dispatchers.Default) {
                val calls = app.navinow.core.Calls(listOf(app.navinow.core.Nickname("Capitaine"))); val out = StringBuilder()
                for (f in arg.split(",")) {
                    val x = wav(c, "voices/$f.wav"); val done = CompletableDeferred<String>(); val t = System.nanoTime(); var n = 0
                    s!!.scribe!!.read(listOf(x.copyOf(minOf(x.size, 28800)))) { r -> val w = calls.find(r.text); n++; if (w > 0 || n == 2) done.complete("$f=${w > 0} (${r.text})"); w > 0 }
                    out.append(withTimeoutOrNull(20_000) { done.await() } ?: "$f=late").append(" %.0f ms ".format((System.nanoTime() - t) / 1e6))
                }
                out.toString()
            }
            "memory" -> android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }.let { "total=${it.totalPss / 1024} MB native=${it.nativePss / 1024} MB" }
            else -> "?"
        }
    }

    private fun wav(c: Context, path: String): ShortArray {
        val raw = c.assets.open(path).use { it.readBytes() }
        return ShortArray((raw.size - 44) / 2).also { ByteBuffer.wrap(raw, 44, raw.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
    }

    companion object {
        private var overlay: Overlay? = null
        /** When the last sound started. */
        private var played = 0L
    }
}
