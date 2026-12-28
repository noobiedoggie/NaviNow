package app.navinow.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

/** Navi looks for apps before websites, and changes method instead of insisting or giving up. */
class MethodTest {
    private class Phone(val moving: Boolean = true) : Device {
        val done = ArrayList<String>(); private var n = 0
        override suspend fun observe() = Screen("app", 1000, 2000, listOf(Node(1, "button", "Installer", 100, 200, 300, 400), Node(2, "text", if (moving) "écran ${n++}" else "fixe", 0, 0, 9, 9)), null)
        override suspend fun tap(x: Int, y: Int) = true.also { done += "tap" }
        override suspend fun longPress(x: Int, y: Int) = true
        override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) = true
        override suspend fun type(text: String, submit: Boolean, target: Node?) = true
        override suspend fun press(key: String) = true
        override suspend fun openApp(name: String) = name.takeIf { it in apps() }
        override suspend fun openUrl(url: String) = true.also { done += "url $url" }
        override suspend fun openStore(query: String) = true.also { done += "store $query" }
        override suspend fun apps() = listOf("Chess", "GetApps", "Play Store")
        override suspend fun settle(maxMs: Long) {}
    }
    private class Script(vararg s: Call) : Brain {
        val steps = s.toMutableList(); val seen = ArrayList<String>()
        override val name = "script"
        override suspend fun decide(ask: Ask): List<Call> { seen += ask.text; return listOf(steps.removeAt(0)) }
    }
    private fun call(n: String, vararg a: Pair<String, Any>) = Call(n, buildJsonObject { a.forEach { (k, v) -> when (v) { is Int -> put(k, v); is Boolean -> put(k, v); else -> put(k, v.toString()) } } })
    private val quiet = object : AgentListener { override suspend fun ask(question: String) = "oui" }
    private fun quit(why: String?) = if (why == null) call("done", "summary" to "Bloqué.", "success" to false) else call("done", "summary" to "Bloqué.", "success" to false, "why" to why)

    @Test fun `installed apps are listed and a missing one points to the store`() = runBlocking {
        val p = Phone(); val b = Script(call("open_app", "name" to "Vinted"), call("open_store", "query" to "Vinted"), call("done", "summary" to "ok", "success" to true))
        assertTrue(Agent(p, b, quiet).run("trouve l'appli Vinted").success)
        assertTrue("Installed apps: Chess, GetApps, Play Store" in b.seen[0])
        assertTrue("open_store finds it" in b.seen[1])
        assertEquals(listOf("store Vinted"), p.done)
        assertTrue("open_store \"Vinted\" → ok" in b.seen[2])
    }

    @Test fun `giving up too soon is refused twice, then accepted`() = runBlocking {
        val b = Script(call("open_store", "query" to "x"), quit("method_failed"), call("open_url", "url" to "https://x.fr"), quit(null), quit("method_failed"))
        assertEquals(Outcome(false, "Bloqué."), Agent(Phone(), b, quiet).run("télécharge x"))
        assertTrue(b.steps.isEmpty())
        assertTrue("Not yet: use a method you have not tried" in b.seen[2])
        assertTrue("Already tried: open_store \"x\"." in b.seen[2])
        assertTrue("open_url \"https://x.fr\"" in b.seen[4].substringAfter("Already tried"))
        assertFalse("Warning" in b.seen[1])
    }

    @Test fun `what is forbidden or up to the user stops at once`() = runBlocking {
        for (why in listOf("not_allowed", "user_must_act")) assertFalse(Agent(Phone(), Script(quit(why)), quiet).run("x").success)
        val b = Script(quit("does_not_exist"), quit("does_not_exist"))
        assertFalse(Agent(Phone(), b, quiet).run("x").success); assertTrue(b.steps.isEmpty())
    }

    @Test fun `going round in circles is noticed`() = runBlocking {
        val tap = call("tap", "id" to 1)
        val b = Script(tap, tap, tap, tap, call("done", "summary" to "ok", "success" to true))
        Agent(Phone(), b, quiet).run("x")
        assertFalse("Warning" in b.seen[2])
        assertTrue("tap \"Installer\" was already done 3 times. Do something different." in b.seen[3])
        assertTrue("4 times. Change method" in b.seen[4])
        val s = Script(tap, tap, tap, call("done", "summary" to "ok", "success" to true))
        val still = Phone(moving = false)
        Agent(still, s, quiet).run("x")
        assertTrue("tap \"Installer\" → ok, but nothing changed on screen" in s.seen[1])
        assertTrue("has not changed for 2 steps" in s.seen[2])
        // The third time it is not even done.
        assertEquals(listOf("tap", "tap"), still.done)
        assertTrue("tap \"Installer\" → not done" in s.seen[3])
    }

    @Test fun `words appear early and stay put`() {
        val d = Draft()
        fun lead(s: String): String { d.lead(s); return d.text }
        fun tail(s: String): String { d.tail(s); return d.text }
        assertEquals("Trouve", tail("Trouve"))
        assertEquals("Trouve-moi un b", lead("Trouve-moi un b"))
        assertEquals("Trouve-moi un bon restaurant", tail("Trouve-moi un bon restaurant"))
        assertEquals("Trouve-moi un bon restaurant pas trop lo", lead("Trouve-moi un bon restaurant pas trop lo"))
        assertEquals("Trouve-moi un bon restaurant pas trop loin d’ici", tail("Trouve-moi un bon restaurant pas trop loin d’ici"))
        // A reader that lags behind takes nothing back.
        assertEquals("Trouve-moi un bon restaurant pas trop loin d’ici.", lead("Trouve-moi un bon restaurant pas trop loin d’ici."))
        d.clear(); assertEquals("", d.text)
        // They disagree on the first word: the leader's stays.
        tail("Découvre la"); assertEquals("Ouvre la page réseau", lead("ouvre la page réseau"))
        assertEquals("Ouvre la page réseau des paramètres", tail("Découvre la page réseau des paramètres"))
        d.clear(); assertEquals("Ouvre la page", lead("Navinao ouvre la page")); d.clear()
        assertEquals("", lead("Navi now")); assertEquals("Navigue sur le site", lead("Navigue sur le site"))
        d.clear(); tail("Et la la la"); assertEquals("Et la la la voilà", run { lead("Et la la l"); tail("Et la la la voilà") })
    }
}
