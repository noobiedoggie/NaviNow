package app.navinow.core

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class BrainError(val code: Int, message: String, val retryAfterMs: Long? = null) : IOException(message)

class Ask(val system: String, val text: String, val jpeg: ByteArray?, val tools: List<JsonObject>)

interface Brain {
    val name: String
    /** The next actions, never empty. Throws on failure. */
    suspend fun decide(ask: Ask): List<Call>
}

object Gemini {
    const val HOST = "https://generativelanguage.googleapis.com"
    /** Only the tests ever change it. */
    @Volatile var host = HOST
    const val HELIUM = "gemini-helium"
    const val FAST = "gemini-3.5-flash-lite"
    const val LIVE = "gemini-4-live"
    const val LIVE_EYES = "gemini-3.8-live"

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun error(code: Int, body: String): BrainError {
        val msg = runCatching { Json.parseToJsonElement(body).jsonObject["error"]!!.jsonObject["message"]!!.jsonPrimitive.content }.getOrDefault("HTTP $code")
        return BrainError(code, msg.lineSequence().first().take(200), retryDelay(msg))
    }

    /** "Please retry in 17h52m57.04s" → milliseconds. */
    fun retryDelay(msg: String): Long? {
        val m = Regex("retry in (?:(\\d+)h)?(?:(\\d+)m(?!s))?(?:([\\d.]+)s)?").find(msg) ?: return null
        val (h, min, s) = m.destructured
        val ms = (h.toLongOrNull() ?: 0) * 3_600_000 + (min.toLongOrNull() ?: 0) * 60_000 + ((s.trimEnd('.').toDoubleOrNull() ?: 0.0) * 1000).toLong()
        return ms.takeIf { it > 0 }
    }

    fun liveRequest(key: String, host: String = this.host): Request = Request.Builder()
        .url("$host/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent")
        .header("x-goog-api-key", key).build()

    fun calls(parts: JsonArray?): List<Call> = parts.orEmpty().mapNotNull { p ->
        (p as? JsonObject)?.get("functionCall")?.jsonObject?.let(::call)
    }

    fun call(o: JsonObject) = Call(o["name"]!!.jsonPrimitive.content, o["args"] as? JsonObject ?: JsonObject(emptyMap()), o["id"]?.jsonPrimitive?.contentOrNull)
}

/** Plain generateContent. This is how Helium is reached. */
class RestBrain(
    private val key: () -> String,
    override val name: String,
    private val thinking: String?,
    private val host: String = Gemini.host,
    private val http: OkHttpClient = Gemini.http,
) : Brain {
    override suspend fun decide(ask: Ask): List<Call> {
        val body = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", ask.system) } } }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        ask.jpeg?.let { addJsonObject { putJsonObject("inlineData") { put("mimeType", "image/jpeg"); put("data", Gemini.b64(it)) } } }
                        addJsonObject { put("text", ask.text) }
                    }
                }
            }
            putJsonArray("tools") { addJsonObject { putJsonArray("functionDeclarations") { ask.tools.forEach { add(it) } } } }
            putJsonObject("toolConfig") { putJsonObject("functionCallingConfig") { put("mode", "ANY") } }
            putJsonObject("generationConfig") {
                put("maxOutputTokens", 4096)
                thinking?.let { putJsonObject("thinkingConfig") { put("thinkingLevel", it) } }
            }
        }
        val req = Request.Builder().url("$host/v1beta/models/$name:generateContent").header("x-goog-api-key", key())
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val res = http.newCall(req).await()
        val text = res.use { r -> withContext(Dispatchers.IO) { r.body?.string().orEmpty() }.also { if (!r.isSuccessful) throw Gemini.error(r.code, it) } }
        val parts = Json.parseToJsonElement(text).jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject?.get("content")?.jsonObject?.get("parts") as? JsonArray
        return Gemini.calls(parts).ifEmpty { throw BrainError(0, "$name returned no action") }
    }
}

/**
 * One decision over the Live API. Far quicker than a regular request and on separate capacity,
 * which makes it the safety net when Helium is saturated.
 */
class LiveBrain(
    private val key: () -> String,
    override val name: String,
    private val host: String = Gemini.host,
    private val http: OkHttpClient = Gemini.http,
) : Brain {
    override suspend fun decide(ask: Ask): List<Call> {
        val inbox = Channel<JsonObject>(Channel.UNLIMITED)
        val ws = http.newWebSocket(Gemini.liveRequest(key(), host), InboxListener(inbox))
        try {
            ws.send(buildJsonObject {
                putJsonObject("setup") {
                    put("model", "models/$name")
                    putJsonObject("generationConfig") { putJsonArray("responseModalities") { add("AUDIO") } }
                    putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", ask.system + "\nNever speak. Answer only with tool calls.") } } }
                    putJsonArray("tools") { addJsonObject { putJsonArray("functionDeclarations") { ask.tools.forEach { add(it) } } } }
                }
            }.toString())
            for (m in inbox) {
                if ("setupComplete" in m) {
                    ask.jpeg?.let { j -> ws.send(buildJsonObject { putJsonObject("realtimeInput") { putJsonObject("video") { put("mimeType", "image/jpeg"); put("data", Gemini.b64(j)) } } }.toString()) }
                    ws.send(buildJsonObject { putJsonObject("realtimeInput") { put("text", ask.text) } }.toString())
                }
                m["toolCall"]?.jsonObject?.get("functionCalls")?.jsonArray?.let { fc ->
                    val calls = fc.map { Gemini.call(it.jsonObject) }
                    if (calls.isNotEmpty()) return calls
                }
                if (m["serverContent"]?.jsonObject?.get("turnComplete")?.jsonPrimitive?.booleanOrNull == true) break
            }
            throw BrainError(0, "$name returned no action")
        } finally {
            ws.cancel()
            inbox.cancel()
        }
    }
}

/** Forwards server messages to a channel and closes it with the cause when the socket ends. */
class InboxListener(private val inbox: Channel<JsonObject>) : WebSocketListener() {
    override fun onMessage(webSocket: WebSocket, text: String) { inbox.trySend(Json.parseToJsonElement(text).jsonObject) }
    override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = onMessage(webSocket, bytes.utf8())
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
        inbox.close(if (code == 1000) null else BrainError(if ("quota" in reason) 429 else code, reason.ifBlank { "Closed $code" }, Gemini.retryDelay(reason)))
    }
    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        inbox.close(BrainError(response?.code ?: 0, t.message ?: "Connection lost"))
    }
}

/**
 * Asks Helium first. If it errors, or is still silent after [hedgeMs], the next brain starts in parallel and
 * the first valid answer wins. A failing brain is benched for a while so no step pays for it twice.
 */
class Router(
    private val brains: List<Brain>,
    private val hedgeMs: Long = 4500,
    private val timeoutMs: Long = 40_000,
    private val clock: () -> Long = System::currentTimeMillis,
) : Brain {
    override val name get() = last
    @Volatile var last: String = brains.first().name; private set
    private class Bench(var until: Long = 0, var strikes: Int = 0)
    private val bench = brains.associateWith { Bench() }

    override suspend fun decide(ask: Ask): List<Call> = coroutineScope {
        val now = clock()
        val (ready, resting) = brains.partition { bench.getValue(it).until <= now }
        // Benched brains stay reachable as a last resort.
        val queue = ArrayDeque(ready + resting.sortedBy { bench.getValue(it).until })
        val results = Channel<Pair<Brain, Result<List<Call>>>>(Channel.UNLIMITED)
        val running = linkedMapOf<Brain, Job>()
        var failure: Throwable? = null

        fun startNext() {
            val b = queue.removeFirstOrNull() ?: return
            running[b] = launch {
                val r = try { Result.success(withTimeout(timeoutMs) { b.decide(ask) }) }
                catch (e: TimeoutCancellationException) { Result.failure(BrainError(408, "${b.name} timed out")) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { Result.failure(e) }
                results.send(b to r)
            }
        }

        startNext()
        while (running.isNotEmpty()) {
            val out = if (queue.isEmpty()) results.receive() else withTimeoutOrNull(hedgeMs) { results.receive() }
            if (out == null) { startNext(); continue }
            val (b, r) = out
            running.remove(b)
            r.onSuccess { calls ->
                bench.getValue(b).run { strikes = 0; until = 0 }
                // Whoever started earlier and has still not answered was too slow.
                running.forEach { (slow, job) -> job.cancel(); if (brains.indexOf(slow) < brains.indexOf(b)) penalise(slow, null) }
                last = b.name
                return@coroutineScope calls
            }.onFailure { e ->
                failure = e
                penalise(b, e as? BrainError)
                if (queue.isNotEmpty()) startNext()
            }
        }
        throw failure ?: BrainError(0, "No brain available")
    }

    private fun penalise(b: Brain, e: BrainError?) = bench.getValue(b).run {
        strikes++
        val base = e?.retryAfterMs ?: (20_000L shl minOf(strikes - 1, 4))
        until = clock() + base.coerceAtMost(3_600_000)
    }
}

suspend fun okhttp3.Call.await(): Response = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onResponse(call: okhttp3.Call, response: Response) = c.resume(response)
        override fun onFailure(call: okhttp3.Call, e: IOException) { if (!c.isCancelled) c.resumeWithException(e) }
    })
}
