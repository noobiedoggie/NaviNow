package app.navinow.core

import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.Base64

/** Real-time spoken conversation over the Live API: 16 kHz PCM in, 24 kHz PCM out. Callbacks arrive on the socket thread. */
class Voice(
    private val key: String,
    private val model: String,
    private val voiceName: String,
    private val system: String,
    private val listener: Listener,
    private val host: String = Gemini.host,
    private val http: OkHttpClient = Gemini.http,
) {
    interface Listener {
        fun onReady() {}
        fun onAudio(pcm: ByteArray) {}
        fun onHeard(text: String) {}
        fun onSaid(text: String) {}
        fun onInterrupted() {}
        fun onTurnDone() {}
        fun onCall(call: Call) {}
        fun onClosed(error: BrainError?) {}
    }

    private val lock = Any()
    private var ws: WebSocket? = null
    private var ready = false
    private var closed = false
    private val pending = ArrayList<String>()

    fun connect() {
        ws = http.newWebSocket(Gemini.liveRequest(key, host), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setup()) }
            override fun onMessage(webSocket: WebSocket, text: String) = handle(Json.parseToJsonElement(text).jsonObject)
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = onMessage(webSocket, bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                finish(if (code == 1000) null else BrainError(if ("quota" in reason) 429 else if ("API key" in reason) 401 else code, reason, Gemini.retryDelay(reason)))
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                finish(BrainError(response?.code ?: 0, t.message ?: "Connection lost"))
        })
    }

    private fun setup() = buildJsonObject {
        putJsonObject("setup") {
            put("model", "models/$model")
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add("AUDIO") }
                putJsonObject("speechConfig") { putJsonObject("voiceConfig") { putJsonObject("prebuiltVoiceConfig") { put("voiceName", voiceName) } } }
            }
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system) } } }
            putJsonArray("tools") { addJsonObject { putJsonArray("functionDeclarations") { Tools.voice.forEach { add(it) } } } }
            putJsonObject("realtimeInputConfig") {
                putJsonObject("automaticActivityDetection") { put("prefixPaddingMs", 200); put("silenceDurationMs", 650) }
            }
            putJsonObject("inputAudioTranscription") {}
            putJsonObject("outputAudioTranscription") {}
            putJsonObject("contextWindowCompression") { putJsonObject("slidingWindow") {} }
        }
    }.toString()

    private fun handle(m: JsonObject) {
        if ("setupComplete" in m) {
            synchronized(lock) { ready = true; pending.forEach { ws?.send(it) }; pending.clear() }
            listener.onReady()
        }
        m["toolCall"]?.jsonObject?.get("functionCalls")?.jsonArray?.forEach { listener.onCall(Gemini.call(it.jsonObject)) }
        val sc = m["serverContent"]?.jsonObject ?: return
        if (sc["interrupted"]?.jsonPrimitive?.booleanOrNull == true) listener.onInterrupted()
        (sc["inputTranscription"] as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull?.let(listener::onHeard)
        (sc["outputTranscription"] as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull?.let(listener::onSaid)
        (sc["modelTurn"] as? JsonObject)?.get("parts")?.jsonArray?.forEach { p ->
            (p.jsonObject["inlineData"] as? JsonObject)?.get("data")?.jsonPrimitive?.contentOrNull?.let { listener.onAudio(Base64.getDecoder().decode(it)) }
        }
        if (sc["turnComplete"]?.jsonPrimitive?.booleanOrNull == true) listener.onTurnDone()
    }

    /** Anything sent before the session is ready is kept and delivered in order, so the first words are never lost. */
    private fun send(o: JsonObject) = synchronized(lock) {
        when { closed -> {}; ready -> ws?.send(o.toString()); else -> pending += o.toString() }
        Unit
    }

    fun audio(pcm: ByteArray) = send(buildJsonObject { putJsonObject("realtimeInput") { putJsonObject("audio") { put("mimeType", "audio/pcm;rate=16000"); put("data", Gemini.b64(pcm)) } } })
    fun audioEnd() = send(buildJsonObject { putJsonObject("realtimeInput") { put("audioStreamEnd", true) } })
    fun text(t: String) = send(buildJsonObject { putJsonObject("realtimeInput") { put("text", t) } })
    fun image(jpeg: ByteArray) = send(buildJsonObject { putJsonObject("realtimeInput") { putJsonObject("video") { put("mimeType", "image/jpeg"); put("data", Gemini.b64(jpeg)) } } })

    fun respond(call: Call, result: String) = send(buildJsonObject {
        putJsonObject("toolResponse") {
            putJsonArray("functionResponses") {
                addJsonObject { call.id?.let { put("id", it) }; put("name", call.name); putJsonObject("response") { put("result", result) } }
            }
        }
    })

    private fun finish(e: BrainError?) {
        synchronized(lock) { if (closed) return; closed = true }
        listener.onClosed(e)
    }

    fun close() {
        synchronized(lock) { if (closed) return; closed = true }
        ws?.close(1000, null)
    }
}
