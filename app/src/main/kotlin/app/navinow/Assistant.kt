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
class Assistant(private val service: NaviService, private val phone: Phone, private val vault: Vault) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val speaker = Speaker(service)
    private val ear = Ear(service, ::woken, ::pcm)
    private val overlay = Overlay(service, vault, ::halt)
    private val power = service.getSystemService(PowerManager::class.java)
    private val awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "navi:ear").apply { setReferenceCounted(false) }

    // Conversation. Audio captured before the session is ready waits in [early].
    private val lock = Any()
    private var voice: Voice? = null
    private var ready = false
    private val early = ArrayList<ByteArray>()
    private val intro = ArrayList<String>()
    private var model = 0
    private var private = false
    private var leaving = false
    @Volatile private var waiting = false
    @Volatile private var lastLoud = 0L
    private var lastActive = 0L
    private var ticker: Job? = null

    // Task
    private var task: Job? = null
    private var goal = ""
    private var question: CompletableDeferred<String>? = null
    private val corrections = ConcurrentLinkedQueue<String>()
    private var taps = 0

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

    private fun woken(preroll: ByteArray) {
        synchronized(lock) { if (voice == null) { early.clear(); early += preroll } }
        lastLoud = System.currentTimeMillis()
        ear.streaming = true
        scope.launch { wake() }
    }

    private fun pcm(bytes: ByteArray, rms: Float) {
        // On the loudspeaker Navi would answer itself. "Navi now" still cuts it off: the spotter keeps running.
        val deaf = speaker.speaking && !private
        val out = if (deaf) ByteArray(bytes.size) else bytes
        if (!deaf) {
            if (rms > 500) lastLoud = System.currentTimeMillis()
            if (!speaker.speaking) Navi.level.value = (rms / 3500f).coerceIn(0f, 1f)
        }
        synchronized(lock) { if (ready) voice?.audio(out) else if (early.size < 160) early += out }
    }

    // ---- Conversation

    /** Called by the wake word, or by a tap on the boat in the app. */
    fun wake() {
        buzz()
        lastActive = System.currentTimeMillis()
        leaving = false
        Navi.heard.value = ""
        if (speaker.speaking) speaker.hush()
        if (!power.isInteractive) @Suppress("DEPRECATION")
            power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "navi:screen").acquire(4000)
        if (voice == null) scope.launch {
            // The glass of the square refracts what is on screen right now.
            Navi.behind.value = withTimeoutOrNull(180) { phone.display() }
            overlay.show()
        } else overlay.show()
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
        val key = vault.key() ?: return failed("Ajoute ta clé API dans l'appli.")
        synchronized(lock) { ready = false }
        val locale = Locale.getDefault()
        val prompt = Prompts.voice(locale.getDisplayLanguage(Locale.ENGLISH), SimpleDateFormat("EEEE d MMMM yyyy HH:mm", Locale.ENGLISH).format(Date()))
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
            override fun onAudio(pcm: ByteArray) { waiting = false; if (voice === v) speaker.play(pcm) }
            override fun onHeard(text: String) = main(v) { Navi.said.value = ""; Navi.heard.value += text; waiting = true; lastActive = System.currentTimeMillis() }
            override fun onSaid(text: String) = main(v) { Navi.said.value += text; lastActive = System.currentTimeMillis() }
            override fun onInterrupted() { if (private) speaker.hush() }
            override fun onTurnDone() = main(v) { waiting = false; Navi.heard.value = "" }
            override fun onCall(call: Call) = main(v) { waiting = false; lastActive = System.currentTimeMillis(); v.respond(call, runCatching { handle(call, v) }.getOrElse { "failed: ${it.message}" }) }
            override fun onClosed(error: BrainError?) = main(v) { dropped(error) }
        })
        voice = v
        v.connect()
    }

    private fun main(v: Voice, block: suspend () -> Unit) { scope.launch { if (voice === v) block() } }

    private fun dropped(e: BrainError?) {
        Log.w(Ear.TAG, "voice closed: ${e?.code} ${e?.message}")
        voice = null
        if (!ready && e != null) {
            // This voice is unavailable: the next one gets everything already said.
            if (++model < VOICE_MODELS.size && e.code !in listOf(400, 401, 403)) return connect()
            return failed(Agent.friendly(e))
        }
        close()
    }

    private fun failed(why: String) {
        val pending = intro.firstOrNull { SAY in it }?.substringAfter(SAY)
        close()
        speakLocally(pending ?: why)
    }

    private fun close() {
        voice?.close()
        voice = null
        synchronized(lock) { ready = false; early.clear(); intro.clear() }
        ear.streaming = false
        waiting = false
        question?.complete("no answer")
        Navi.heard.value = ""
        Navi.said.value = ""
    }

    /** Has Navi say something, opening a voice if none is up. The microphone stays closed unless [listen]. */
    private fun tell(text: String, listen: Boolean) {
        lastActive = System.currentTimeMillis()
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
                if (speaker.speaking) lastActive = now
                val idle = now - lastActive
                if (voice != null && !speaker.speaking) {
                    if (leaving && idle > 500) close()
                    else if (question == null && idle > (if (waiting) 12_000 else if (!ear.streaming) 2500 else if (busy) 5000 else 7000)) close()
                }
                Navi.phase.value = when {
                    speaker.speaking -> Phase.SPEAKING
                    waiting && now - lastLoud > 450 -> Phase.THINKING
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

    // ---- What the voice can do

    private suspend fun handle(c: Call, v: Voice): String {
        val locked = service.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val hidden = "The phone is locked. Ask the user to unlock it, then to ask again."
        fun done(ok: Boolean) = if (ok) "done" else "failed"
        return when (c.name) {
            "run_task" -> if (locked) hidden else { begin(c.str("goal") ?: return "missing goal"); "Started. You will be told when it ends." }
            "open_app" -> if (locked) hidden else phone.openApp(c.str("name").orEmpty())?.let { "opened $it" } ?: "This app is not installed."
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
            "play_pause" -> media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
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
            if (x != null && y != null) {
                Navi.target.value = Target(x, y, ++taps)
                delay(110) // the drop reaches its target
            }
        }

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
    }

    // ---- Small senses

    private fun buzz() = service.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))

    /** The phone's own voice, for when Google cannot be reached. */
    private fun speakLocally(text: String) {
        Navi.said.value = text
        val say = { t: TextToSpeech -> t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "navi"); Unit }
        tts?.let(say) ?: run { tts = TextToSpeech(service) { if (it == TextToSpeech.SUCCESS) tts?.let(say) } }
    }

    companion object {
        private const val SAY = " Tell the user: "
        private val VOICE_MODELS = listOf(Gemini.LIVE, Gemini.LIVE_EYES, "gemini-3.1-flash-live-preview")
    }
}
