package app.navinow

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityEvent

/** Navi's home. Android starts it at boot and keeps it running once it is switched on. */
class NaviService : AccessibilityService() {
    lateinit var phone: Phone private set
    var assistant: Assistant? = null
        private set
    private lateinit var vault: Vault
    var scribe: Scribe? = null
        private set

    override fun onServiceConnected() {
        phone = Phone(this)
        vault = Vault(this)
        Navi.muted.value = vault.muted
        Navi.named(vault)
        instance = this
        Navi.connected.value = true
        watch(false)
        refresh()
    }

    /** Turns listening on or off according to the switch and the permissions. */
    fun refresh() {
        val ready = vault.enabled && !Navi.learning.value && vault.hasKey() && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (ready && assistant == null) {
            assistant = Assistant(this, phone, vault, scribe ?: Scribe(this).also { scribe = it }).also { it.start() }
            MicService.start(this)
        } else if (!ready && assistant != null) {
            assistant?.stop()
            assistant = null
            MicService.stop(this)
        }
        if (assistant == null) Navi.phase.value = Phase.OFF
    }

    /** Turns the microphone off, for real, or back on. [talk]: from the conversation on screen, which goes on afterwards. */
    fun mute(on: Boolean, talk: Boolean = false) {
        vault.muted = on
        Navi.muted.value = on
        assistant?.mute(on, talk)
        if (assistant != null) MicService.update(this)
    }

    /** Starts listening afresh, with the voice or the names just learnt or forgotten. */
    fun restart() { assistant?.stop(); assistant = null; refresh() }

    /** Screen events are only followed while Navi acts. The rest of the time they cost nothing. */
    fun watch(on: Boolean) {
        serviceInfo = (serviceInfo ?: return).apply {
            eventTypes = if (on) AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED else 0
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName == packageName) return
        phone.lastEvent = System.currentTimeMillis()
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) Navi.behind.value = null
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() { shutdown(); super.onDestroy() }

    private fun shutdown() {
        assistant?.stop()
        assistant = null
        scribe?.release()
        scribe = null
        if (instance === this) instance = null
        Navi.connected.value = false
        Navi.phase.value = Phase.OFF
        MicService.stop(this)
    }

    companion object {
        var instance: NaviService? = null
            private set
    }
}
