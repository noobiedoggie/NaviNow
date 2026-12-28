package app.navinow

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.AlarmClock
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.KeyEvent
import app.navinow.core.*
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

/** Ties the ear, the voice and the screen agent together. */
class Assistant(private val service: NaviService, private val phone: Phone, private val vault: Vault, private val scribe: Scribe) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val speaker = Speaker(service)
    private val ear = Ear(service, vault.print, vault.names, scribe, ::woken, ::pcm)
    private val gate = Gate(Ear.CHUNK_MS, { ear.mine(it, easy = System.currentTimeMillis() - wokenAt < 10_000) }, ::send)
    private val overlay = Overlay(service, vault, ::halt) { service.mute(!Navi.muted.value, talk = true) }
    private val power = service.getSystemService(PowerManager::class.java)
    private val awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "navi:ear").apply { setReferenceCounted(false) }

    // Conversation. Audio captured before the session is ready waits in [early].
    private val lock = Any()
    private var voice: Voice? = null
    private var ready = false
    private val early = ArrayList<ByteArray>()
    /** What was sent since Navi last reacted: said again to Google by itself if the line drops. */
    private val unheard = ArrayDeque<ByteArray>()
    private val intro = ArrayList<String>()
    private var model = 0
    private var private = false
    private var leaving = false
    @Volatile private var waiting = false
    @Volatile private var wokenAt = 0L
    /** When the user was last heard speaking, and for how long since Navi last reacted. */
    @Volatile private var lastVoice = 0L
    @Volatile private var spoken = 0
    /** All the speech since the wake word, the voices Navi does not know included. */
    @Volatile private var noise = 0
    @Volatile private var stale = false
    private var still = 0
    private var answered = false
    private var met = false
    private var misses = 0
    private var redials = 0
    private var lastActive = 0L
    private var ticker: Job? = null
    /** Until when the square waits on screen with the microphone off, so that one touch resumes the conversation. */
    private var parked = 0L

    // Task
    private var task: Job? = null
    private var goal = ""
    private var question: CompletableDeferred<String>? = null
    private val corrections = ConcurrentLinkedQueue<String>()

    private val brain = Router(listOf(
        RestBrain({ vault.key().orEmpty() }, Gemini.HELIUM, "LOW"),
        LiveBrain({ vault.key().orEmpty() }, Gemini.LIVE_EYES),
        RestBrain({ vault.key().orEmpty() }, Gemini.FAST, "MINIMAL"),
    ))

    private var tts: TextToSpeech? = null

    fun start() {
        phone.around = overlay::under
        @Suppress("WakelockTimeout") awake.acquire()
        ear.start()
        Navi.phase.value = Phase.ASLEEP
    }

    fun stop() {
        halt()
        ear.stop()
        speaker.release()
        overlay.hide()
        phone.around = null
        tts?.shutdown()
        if (awake.isHeld) awake.release()
        scope.cancel()
        Navi.phase.value = Phase.OFF
    }

    // ---- Ear thread

    private fun woken(preroll: List<ShortArray>) {
        synchronized(lock) { if (voice == null) { early.clear(); preroll.mapTo(early) { Ear.bytes(it) } } }
        wokenAt = System.currentTimeMillis()
        stale = false
        gate.trust()
        scribe.hurry(); scribe.restart(); preroll.forEach(scribe::feed); still = 0
        ear.streaming = true
        scope.launch { wake() }
    }

    private fun pcm(pcm: ShortArray, rms: Float, voiced: Boolean) {
        // On the loudspeaker Navi would answer itself. "Navi now" still cuts it off: the spotter keeps running.
        val deaf = speaker.speaking && !private
        if (deaf || stale) { if (stale || Navi.draft.value.isNotEmpty()) scribe.restart(); stale = false; gate.reset() }
        if (deaf) return send(ShortArray(pcm.size), false)
        if (voiced) noise += Ear.CHUNK_MS
        if (!speaker.speaking) Navi.level.value = (rms / 3500f).coerceIn(0f, 1f)
        val stranger = gate.foreign
        gate.feed(pcm, voiced)
        // The words of the owner only, and no work in silence.
        still = if (voiced) 0 else still + Ear.CHUNK_MS
        if (gate.foreign) { if (!stranger) scribe.restart() } else if (still < 2600) scribe.feed(pcm)
    }

    private fun send(pcm: ShortArray, speaking: Boolean) {
        if (speaking) { lastVoice = System.currentTimeMillis(); spoken += Ear.CHUNK_MS }
        val b = Ear.bytes(pcm)
        synchronized(lock) {
            if (!ready) { if (early.size < 320) early += b; return }
            voice?.audio(b)
            unheard += b
            if (unheard.size > 320) unheard.removeFirst()
        }
    }

    /** Navi answered or acted: nothing the user said is left hanging. */
    private fun reacted() {
        waiting = false; spoken = 0; misses = 0; redials = 0; answered = true; met = true
        synchronized(lock) { unheard.clear() }
        lastActive = System.currentTimeMillis()
    }

    // ---- Conversation

    /** Called by the wake word or a nickname, by a tap on the boat in the app, or by the power button. */
    fun wake() {
        if (Navi.muted.value) return service.mute(false, talk = true)
        buzz()
        parked = 0
        lastActive = System.currentTimeMillis()
        wokenAt = lastActive
        leaving = false; met = false; spoken = 0; noise = 0; misses = 0; redials = 0
        Navi.heard.value = ""
        if (speaker.speaking) speaker.hush()
        if (voice == null) speaker.silence(true)
        if (!power.isInteractive) @Suppress("DEPRECATION")
            power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "navi:screen").acquire(4000)
        if (voice == null) scope.launch {
            // The glass of the square refracts what is on screen right now.
            Navi.behind.value = withTimeoutOrNull(180) { phone.display() }
            overlay.show()
        } else overlay.show()
        scribe.hurry()
        ear.streaming = true
        if (voice == null) {
            if (task?.isActive == true) intro += "[NAVI] A task is running: \"$goal\". The user is calling you about it. Listen."
            open()
        }
    }

    private fun open() {
        private = speaker.private
        model = 0
        connect()
        tick()
    }

    private fun connect() {
        val key = vault.key() ?: return run { close(); speakLocally("Ajoute ta clé API dans l'appli.") }
        synchronized(lock) { ready = false }
        val locale = Locale.getDefault()
        val prompt = Prompts.voice(locale.getDisplayLanguage(Locale.ENGLISH), SimpleDateFormat("EEEE d MMMM yyyy HH:mm", Locale.ENGLISH).format(Date()), vault.names.map { it.name })
        lateinit var v: Voice
        v = Voice(key, VOICE_MODELS[model], vault.voice, prompt, object : Voice.Listener {
            override fun onReady() {
                synchronized(lock) {
                    if (voice !== v) return
                    intro.forEach(v::text); intro.clear()
                    early.forEach(v::audio); early.clear()
                    ready = true
                }
            }
            override fun onAudio(pcm: ByteArray) { if (voice === v) { reacted(); speaker.play(pcm) } }
            override fun onHeard(text: String) = main(v) { Navi.said.value = ""; Navi.heard.value += text; scribe.restart(); waiting = true; lastActive = System.currentTimeMillis() }
            override fun onSaid(text: String) = main(v) { Navi.said.value += text; lastActive = System.currentTimeMillis() }
            override fun onInterrupted() { if (private) speaker.hush() }
            override fun onTurnDone() = main(v) {
                // The model gave up in silence: the user must know.
                val silent = !answered && spoken > 500 && System.currentTimeMillis() - lastVoice > 400
                answered = false
                if (silent) lost() else { waiting = false; Navi.heard.value = ""; if (System.currentTimeMillis() - lastVoice > 900) scribe.restart() }
            }
            override fun onCall(call: Call) = main(v) { reacted(); v.respond(call, runCatching { handle(call, v) }.getOrElse { "failed: ${it.message}" }) }
            override fun onClosed(error: BrainError?) = main(v) { dropped(error) }
        })
        voice = v
        v.connect()
    }

    private fun main(v: Voice, block: suspend () -> Unit) { scope.launch { if (voice === v) block() } }

    private fun dropped(e: BrainError?) {
        Log.w(Ear.TAG, "voice closed: ${e?.code} ${e?.message}")
        voice = null
        val up = synchronized(lock) { ready }
        if (!up && e != null) {
            // This voice is unavailable: the next one gets everything already said.
            if (++model < VOICE_MODELS.size && e.code !in listOf(400, 401, 403)) return connect()
            return failed(e)
        }
        // The line dropped in the middle of a sentence: Navi calls back and hands over what was said, nobody notices.
        if (!leaving && ear.streaming && redials++ < 2) {
            synchronized(lock) { early.addAll(0, unheard); unheard.clear(); ready = false }
            lastActive = System.currentTimeMillis()
            model = 0
            return connect()
        }
        val cut = e != null && !leaving && (ear.streaming || intro.isNotEmpty())
        if (cut) failed(e!!) else close()
    }

    /** Navi heard its user but could make nothing of it. It says so and goes on listening. */
    private fun lost() {
        lastActive = System.currentTimeMillis()
        val v = voice
        if (v != null && !synchronized(lock) { ready }) { v.close(); return dropped(BrainError(408, "too slow")) }
        waiting = false; spoken = 0; noise = 0; wokenAt = lastActive; Navi.heard.value = ""; scribe.restart()
        synchronized(lock) { unheard.clear() }
        if (task?.isActive == true) return
        if (++misses > 2) { leaving = true; return say("silent") }
        say("again")
        // Twice in a row, the line itself may be to blame.
        if (misses == 2) { v?.close(); model = 0; connect() }
    }

    /** One of the lines recorded in advance with each of Navi's voices: at once, and without the network. */
    private fun say(line: String) {
        Log.i(Ear.TAG, "says $line")
        val pcm = runCatching { service.assets.open("say/${vault.voice.lowercase()}_$line.pcm").use { it.readBytes() } }.getOrNull() ?: return speakLocally(LINES.getValue(line))
        Navi.said.value = LINES.getValue(line)
        lastActive = System.currentTimeMillis()
        speaker.play(pcm)
        overlay.show()
        tick()
    }

    private fun failed(e: BrainError) {
        val pending = intro.firstOrNull { SAY in it }?.substringAfter(SAY)
        close()
        if (pending != null) return speakLocally(pending)
        when (e.code) { 429 -> say("quota"); 400, 401, 403 -> speakLocally(Agent.friendly(e)); 0 -> say("offline"); else -> say("silent") }
    }

    private fun close() {
        voice?.close()
        voice = null
        synchronized(lock) { ready = false; early.clear(); unheard.clear(); intro.clear() }
        ear.streaming = false
        stale = true
        speaker.silence(false)
        waiting = false; spoken = 0
        question?.complete("no answer")
        scribe.restart()
        Navi.heard.value = ""
        Navi.said.value = ""
    }

    /** Has Navi say something, opening a voice if none is up. The microphone stays closed unless [listen]. */
    private fun tell(text: String, listen: Boolean) {
        lastActive = System.currentTimeMillis()
        if (Navi.muted.value) parked = maxOf(parked, lastActive + 30_000) // the way back to the microphone
        val v = voice
        val up = synchronized(lock) { ready }
        if (v != null && up) v.text(text) else intro += text
        if (listen) { ear.streaming = true; overlay.show() }
        if (v == null) open()
    }

    private fun tick() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                val busy = task?.isActive == true
                // Never hang up on someone who is speaking. Three quarters of a minute without a pause is a television.
                if (speaker.speaking || now - lastVoice < 900 && spoken < 45_000) lastActive = now
                if (spoken < 500 && now - lastVoice > 2500) spoken = 0
                if (leaving && spoken > 600 && !speaker.speaking) leaving = false
                val idle = now - lastActive
                if (Navi.muted.value) {
                    // Nothing can be heard, so nothing is missing. The line is kept a while, then only the square stays.
                    if (leaving && idle > 500 && !speaker.speaking && (voice != null || parked > 0)) { parked = 0; close() }
                    else if (voice != null && !speaker.speaking && question == null && idle > (if (!ear.streaming) 2500 else if (waiting) 12_000 else if (busy) 5000 else 25_000)) close()
                } else if (voice != null && !speaker.speaking) {
                    if (leaving && idle > 500) close()
                    // Heard but not understood, or taken for someone else, or no line at all: never leave without a word.
                    else if (idle > (if (waiting) 9000 else 6000) && (spoken > 500 || !met && ear.streaming && (noise > 1200 || !synchronized(lock) { ready }))) lost()
                    else if (question == null && idle > (if (!ear.streaming) 2500 else if (busy) 5000 else 9000)) close()
                }
                Navi.phase.value = when {
                    speaker.speaking -> Phase.SPEAKING
                    waiting && now - lastVoice > 450 -> Phase.THINKING
                    Navi.muted.value && now < parked && (!busy || question != null) -> Phase.MUTED
                    voice != null && ear.streaming && (!busy || idle < 2500 || question != null) -> Phase.LISTENING
                    busy -> Phase.ACTING
                    voice != null -> Phase.THINKING
                    else -> Phase.ASLEEP
                }
                if (Navi.phase.value == Phase.ASLEEP) { overlay.hide(); Navi.level.value = 0f; break }
                delay(90)
            }
        }
    }

    /** The microphone goes off or comes back. With [talk], the conversation on screen waits for it, or resumes. */
    fun mute(on: Boolean, talk: Boolean) {
        val now = System.currentTimeMillis()
        lastActive = now
        stale = true
        Navi.level.value = 0f
        if (on) {
            // What was already said gets its answer: a moment of silence tells Google the sentence is over.
            if (voice != null && ear.streaming) repeat(900 / Ear.CHUNK_MS) { send(ShortArray(Ear.CHUNK), false) }
            spoken = 0; noise = 0
            parked = if (talk || voice != null) now + 120_000 else 0
            scribe.restart()
        } else {
            parked = 0
            if (!talk) return
            if (voice == null) return wake()
            wokenAt = now
            ear.streaming = true
        }
        if (parked > 0 || voice != null) tick()
    }

    // ---- What the voice can do

    private suspend fun handle(c: Call, v: Voice): String {
        val locked = service.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val hidden = "The phone is locked. Ask the user to unlock it, then to ask again."
        fun done(ok: Boolean) = if (ok) "done" else "failed"
        return when (c.name) {
            "run_task" -> if (locked) hidden else { begin(c.str("goal") ?: return "missing goal"); "Started. You will be told when it ends." }
            "open_app" -> if (locked) hidden else phone.openApp(c.str("name").orEmpty())?.let { "opened $it" }
                ?: "This app is not installed. If the user means one of the installed apps, open that one. Otherwise say it is not installed and ask whether to install it: only once they agree, call run_task. Installed: ${phone.apps().take(160).joinToString(", ")}"
            "open_url" -> if (locked) hidden else done(phone.openUrl(c.str("url").orEmpty()))
            "control" -> done(control(c.str("action").orEmpty()))
            "set_timer" -> done(phone.go(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, c.int("seconds") ?: return "missing duration")
                .putExtra(AlarmClock.EXTRA_MESSAGE, c.str("title") ?: "Navi").putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)))
            "set_alarm" -> done(phone.go(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, c.int("hour") ?: return "missing time")
                .putExtra(AlarmClock.EXTRA_MINUTES, c.int("minute") ?: 0).putExtra(AlarmClock.EXTRA_MESSAGE, c.str("title") ?: "Navi")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)))
            "see_screen" -> {
                val s = phone.observe()
                s.jpeg?.let(v::image)
                "App: ${s.app}. ${if (s.jpeg != null) "Screenshot sent." else ""} Text on screen:\n${s.describe(80)}"
            }
            "answer_task" -> {
                val t = c.str("text").orEmpty()
                question?.complete(t) ?: corrections.add(t)
                "passed on"
            }
            "stop_task" -> { cancelTask(); "stopped" }
            "goodbye" -> { leaving = true; "ok" }
            else -> "unknown"
        }
    }

    private suspend fun control(action: String): Boolean {
        val audio = service.getSystemService(AudioManager::class.java)
        fun media(code: Int): Boolean { audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)); return true }
        fun volume(dir: Int): Boolean { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI); return true }
        fun torch(on: Boolean) = runCatching {
            val cams = service.getSystemService(CameraManager::class.java)
            cams.setTorchMode(cams.cameraIdList.first { cams.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }, on)
        }.isSuccess
        return when (action) {
            "volume_up" -> { volume(AudioManager.ADJUST_RAISE); volume(AudioManager.ADJUST_RAISE) }
            "volume_down" -> { volume(AudioManager.ADJUST_LOWER); volume(AudioManager.ADJUST_LOWER) }
            "mute" -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            // Listening already paused the music: a plain toggle would start it again.
            "play_pause" -> media(if (speaker.music) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY)
            "next_track" -> media(KeyEvent.KEYCODE_MEDIA_NEXT)
            "previous_track" -> media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "flashlight_on" -> torch(true)
            "flashlight_off" -> torch(false)
            else -> phone.press(action)
        }
    }

    // ---- The screen agent

    fun begin(what: String) {
        task?.cancel()
        goal = what
        corrections.clear()
        Navi.action.value = ""
        service.watch(true)
        overlay.show()
        val job = scope.launch {
            val out = withContext(Dispatchers.Default) { Agent(phone, brain, hands).run(what) }
            Log.i(Ear.TAG, "task ended: $out via ${brain.name}")
            if (out.summary.isNotBlank()) tell("[NAVI] Task ${if (out.success) "finished" else "failed"}.$SAY${out.summary}", listen = false)
        }
        task = job
        job.invokeOnCompletion { scope.launch { if (task === job) { service.watch(false); Navi.target.value = null; Navi.action.value = "" } } }
        tick()
    }

    private val hands = object : AgentListener {
        override suspend fun onAction(label: String, x: Int?, y: Int?) {
            if (label.isNotBlank()) Navi.action.value = label
            if (x != null && y != null) Navi.point(x, y)
        }

        override fun onDrag(x: Int, y: Int, ms: Int) = Navi.pull(x, y, ms)

        override suspend fun ask(question: String): String = withContext(Dispatchers.Main) {
            val answer = CompletableDeferred<String>()
            this@Assistant.question = answer
            tell("[NAVI] The running task needs an answer. Ask the user, then pass the reply with answer_task.$SAY$question", listen = true)
            try { withTimeoutOrNull(90_000) { answer.await() } ?: "no answer" } finally { this@Assistant.question = null }
        }

        override fun corrections(): List<String> = generateSequence { this@Assistant.corrections.poll() }.toList()
    }

    private fun cancelTask() {
        question?.complete("cancelled")
        task?.cancel()
        task = null
        service.watch(false)
        Navi.target.value = null
        Navi.action.value = ""
    }

    /** One tap on the square stops everything. */
    fun halt() {
        speaker.hush()
        cancelTask()
        close()
        parked = 0
    }

    // ---- Small senses

    private fun buzz() = service.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))

    /** The phone's own voice, for when Google cannot be reached. */
    fun speakLocally(text: String) {
        Navi.said.value = text
        val say = { t: TextToSpeech -> t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "navi"); Unit }
        tts?.let(say) ?: run { tts = TextToSpeech(service) { Log.i(Ear.TAG, "phone voice: ${it == TextToSpeech.SUCCESS}"); if (it == TextToSpeech.SUCCESS) tts?.let(say) } }
    }

    companion object {
        private const val SAY = " Tell the user: "
        private val LINES = mapOf("again" to "Je n'ai pas compris. Tu peux répéter ?", "offline" to "Je n'ai pas de connexion.",
            "quota" to "La limite gratuite de ta clé est atteinte. Réessaie plus tard.", "silent" to "Google ne répond pas. Réessaie dans un instant.")
        private val VOICE_MODELS = listOf(Gemini.LIVE, Gemini.LIVE_EYES, "gemini-3.1-flash-live-preview")
    }
}
