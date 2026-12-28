package app.navinow.core

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.*
import kotlin.test.*

class RouterTest {
    private val ask = Ask("s", "t", null, Tools.agent)
    private class Fake(override val name: String, val ms: Long, var error: BrainError? = null) : Brain {
        var asked = 0
        override suspend fun decide(ask: Ask): List<Call> { asked++; delay(ms); error?.let { throw it }; return listOf(Call(name, JsonObject(emptyMap()))) }
    }

    @Test fun `Helium answers alone when healthy`() = runBlocking {
        val a = Fake("helium", 10); val b = Fake("backup", 10)
        assertEquals("helium", Router(listOf(a, b), 200).decide(ask).first().name)
        assertEquals(0, b.asked)
    }

    @Test fun `overload switches at once and Helium comes back later`() = runBlocking {
        var now = 0L
        val a = Fake("helium", 5, BrainError(503, "high demand")); val b = Fake("backup", 5)
        val r = Router(listOf(a, b), 5000, clock = { now })
        val t = System.currentTimeMillis()
        assertEquals("backup", r.decide(ask).first().name)
        assertTrue(System.currentTimeMillis() - t < 1500)
        assertEquals("backup", r.decide(ask).first().name)
        assertEquals(1, a.asked, "Helium must rest right after a failure")
        now += 25_000; a.error = null
        assertEquals("helium", r.decide(ask).first().name)
    }

    @Test fun `slow Helium is overtaken`() = runBlocking {
        val a = Fake("helium", 30_000); val b = Fake("backup", 20)
        val t = System.currentTimeMillis()
        assertEquals("backup", Router(listOf(a, b), 150).decide(ask).first().name)
        assertTrue(System.currentTimeMillis() - t < 2000)
    }

    @Test fun `all down reports the error`() = runBlocking<Unit> {
        val e = assertFailsWith<BrainError> { Router(listOf(Fake("a", 1, BrainError(503, "x")), Fake("b", 1, BrainError(429, "y"))), 50).decide(ask) }
        assertEquals(429, e.code)
    }

    @Test fun `quota delay is parsed`() {
        assertEquals(64_377_048L, Gemini.retryDelay("Please retry in 17h52m57.048647235s."))
        assertEquals(900L, Gemini.retryDelay("retry in 0.9s"))
        assertNull(Gemini.retryDelay("nothing"))
    }

    @Test fun `REST request and answer`() = runBlocking {
        val s = MockWebServer()
        s.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"thoughtSignature":"x"},{"functionCall":{"name":"tap","args":{"id":3},"id":"c1"}}]}}]}"""))
        s.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"code":503,"message":"high demand"}}"""))
        s.start()
        val b = RestBrain({ "secret" }, "gemini-helium", "LOW", s.url("/").toString().trimEnd('/'))
        val c = b.decide(Ask("sys", "txt", byteArrayOf(1, 2), Tools.agent)).single()
        assertEquals(3, c.int("id"))
        val r = s.takeRequest()
        assertEquals("secret", r.getHeader("x-goog-api-key"))
        assertFalse("secret" in r.path!!, "the key must never be in a URL")
        assertEquals(503, assertFailsWith<BrainError> { b.decide(ask) }.code)
        s.shutdown()
    }
}
