package app.navinow.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class AgentTest {
    private class FakePhone : Device {
        val done = ArrayList<String>()
        override suspend fun observe() = Screen("app", 1000, 2000, listOf(Node(1, "button", "Jouer", 100, 200, 300, 400), Node(2, "field", "Recherche", 0, 0, 1000, 100, editable = true)), null)
        override suspend fun tap(x: Int, y: Int) = true.also { done += "tap $x,$y" }
        override suspend fun longPress(x: Int, y: Int) = true
        override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) = true.also { done += "drag $x1,$y1 $x2,$y2" }
        override suspend fun type(text: String, submit: Boolean, target: Node?) = true.also { done += "type $text $submit ${target?.id}" }
        override suspend fun press(key: String) = true.also { done += "press $key" }
        override suspend fun openApp(name: String) = if (name == "Chrome") "ok" else null
        override suspend fun openUrl(url: String) = true.also { done += "url $url" }
        override suspend fun settle(maxMs: Long) {}
    }
    private fun call(n: String, vararg a: Pair<String, Any>) = Call(n, buildJsonObject { a.forEach { (k, v) -> when (v) { is Int -> put(k, v); is Boolean -> put(k, v); else -> put(k, v.toString()) } } })
    private class Script(val steps: MutableList<List<Call>>, val seen: MutableList<String> = ArrayList()) : Brain {
        override val name = "script"
        override suspend fun decide(ask: Ask): List<Call> { seen += ask.text; return steps.removeAt(0) }
    }
    private val quiet = object : AgentListener { override suspend fun ask(question: String) = "oui" }

    @Test fun `ids, coordinates, typing, questions and end`() = runBlocking {
        val phone = FakePhone()
        val brain = Script(mutableListOf(
            listOf(call("open_url", "url" to "https://chess.com")),
            listOf(call("tap", "id" to 1, "note" to "niveau 250")),
            listOf(call("type_text", "id" to 2, "text" to "échecs", "submit" to true), call("tap", "x" to 500, "y" to 500)),
            listOf(call("ask_user", "question" to "On continue ?")),
            listOf(call("open_app", "name" to "Inconnue"), call("tap", "id" to 1)),
            listOf(call("done", "summary" to "C'est fait.", "success" to true)),
        ))
        val out = Agent(phone, brain, quiet).run("jouer")
        assertEquals(Outcome(true, "C'est fait."), out)
        assertEquals(listOf("url https://chess.com", "tap 200,300", "tap 500,50", "type échecs true 2", "tap 499,999"), phone.done)
        assertTrue("niveau 250" in brain.seen[2])
        assertTrue("user answered \"oui\"" in brain.seen[4])
        assertTrue("app not installed" in brain.seen[5], "a failed action must stop the batch and be reported")
        assertTrue("1 button \"Jouer\" @200,150" in brain.seen[0])
        assertTrue("has not changed" in brain.seen[3])
    }

    @Test fun `refused key ends cleanly`() = runBlocking {
        val brain = object : Brain { override val name = "x"; override suspend fun decide(ask: Ask): List<Call> = throw BrainError(403, "denied") }
        assertEquals("Ta clé API est refusée par Google.", Agent(FakePhone(), brain, quiet).run("x").summary)
    }

    @Test fun `wake words use only tokens the model knows`() {
        val known = javaClass.getResource("/tokens.txt")!!.readText().lines().map { it.substringBefore(' ') }.toSet()
        assertEquals(WakeWords.file(), java.io.File("../app/src/main/assets/kws/keywords.txt").readText())
        assertEquals(32, WakeWords.lines().size)
        WakeWords.lines().forEach { l -> assertTrue(l.substringBefore(" :").split(" ").all { it in known }, l) }
    }
}
