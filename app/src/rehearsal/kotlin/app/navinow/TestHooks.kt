package app.navinow

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.navinow.core.*
import kotlinx.coroutines.*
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
                    val raw = c.assets.open("wav/$f").use { it.readBytes() }
                    val pcm = ShortArray((raw.size - 44) / 2).also { ByteBuffer.wrap(raw, 44, raw.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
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
                                "scroll" -> put("direction", a); "press" -> put("key", a); "open_url" -> put("url", a); "wait" -> put("seconds", 1)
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
                val o = overlay ?: Overlay(s, Vault(c)) {}.also { o -> s.phone.around = o::under }.also { overlay = it }
                Navi.phase.value = Phase.valueOf(p); Navi.heard.value = heard; Navi.said.value = heard; Navi.action.value = act; Navi.level.value = .55f
                if (p == "ASLEEP") { o.hide(); Navi.target.value = null } else o.show()
                "shown"
            }
            // A whole conversation with scripts/fake-google.py: heard, understood, done on screen, told, back to sleep.
            "talk" -> { Gemini.host = "http://127.0.0.1:$arg"; Vault(c).run { enabled = false; s!!.refresh(); enabled = true; s.refresh() }; "restarted=${s!!.assistant != null}" }
            "wake" -> { s!!.assistant!!.wake(); "awake" }
            "state" -> "connected=${Navi.connected.value} phase=${Navi.phase.value} assistant=${s?.assistant != null} mic=${!Navi.micBlocked.value}"
            else -> "?"
        }
    }

    companion object { private var overlay: Overlay? = null }
}
