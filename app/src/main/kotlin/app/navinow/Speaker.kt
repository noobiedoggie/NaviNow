package app.navinow

import android.content.Context
import android.media.*
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Streams Navi's voice as it is generated. */
class Speaker(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    // As media, not as assistant: some phones give assistants a volume of their own, which may be at zero with nothing to show it.
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
    private val queue = LinkedBlockingDeque<ByteArray>()
    @Volatile private var alive = true
    @Volatile private var generation = 0
    @Volatile private var busyUntil = 0L

    /** True while sound is coming out, with a short tail for the room echo. */
    val speaking get() = queue.isNotEmpty() || System.nanoTime() < busyUntil

    /** With earphones Navi can listen while talking; on the loudspeaker it would hear itself. */
    val private: Boolean get() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    private val thread = Thread({
        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        var played = generation
        while (alive) {
            val pcm = try { queue.poll(250, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { break }
            if (pcm == null) {
                if (!speaking && track.playState == AudioTrack.PLAYSTATE_PLAYING) { track.pause(); track.flush(); Navi.level.value = 0f; audio.abandonAudioFocusRequest(focus) }
                continue
            }
            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                if (!hushing) audio.requestAudioFocus(focus)
                // Nobody would hear Navi: Android shows its volume bar.
                if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI) }
                track.play()
            }
            played = generation
            var i = 0
            // 40 ms slices keep the animation in step with the voice and let an interruption cut at once.
            while (i < pcm.size && played == generation && alive) {
                val n = minOf(1920, pcm.size - i)
                busyUntil = System.nanoTime() + 350_000_000
                track.write(pcm, i, n)
                Navi.level.value = level(pcm, i, n)
                i += n
            }
            if (played != generation) { track.pause(); track.flush(); busyUntil = 0 }
        }
        track.release()
        audio.abandonAudioFocusRequest(focus)
    }, "navi-voice").apply { start() }

    fun play(pcm: ByteArray) { queue.add(pcm) }

    private val hush = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener {}.build() // a listener of its own, or Android takes it for [focus]
    /** Whether music or a video was playing when the conversation started. */
    var music = false; private set
    @Volatile private var hushing = false

    /** Pauses videos and music during a conversation: Navi would listen to them instead of the user. */
    fun silence(on: Boolean) {
        hushing = on
        if (on) { music = audio.isMusicActive; audio.requestAudioFocus(hush) } else audio.abandonAudioFocusRequest(hush)
    }

    fun hush() { generation++; queue.clear(); Navi.level.value = 0f }

    /** Two soft rising notes: Navi is listening. */
    fun chime() = play(CHIME)

    fun release() { alive = false; queue.clear(); thread.interrupt() }

    companion object {
        const val RATE = 24000

        fun level(b: ByteArray, from: Int, n: Int): Float {
            var e = 0.0
            var i = from
            while (i + 1 < from + n) { val v = (b[i].toInt() and 255) or (b[i + 1].toInt() shl 8); e += v.toDouble() * v; i += 2 }
            return (sqrt(e / (n / 2).coerceAtLeast(1)) / 6000).toFloat().coerceIn(0f, 1f)
        }

        private val CHIME: ByteArray by lazy {
            val n = RATE * 26 / 100
            ByteArray(n * 2).also { out ->
                for (i in 0 until n) {
                    val t = i / RATE.toDouble()
                    fun note(f: Double, at: Double) = if (t < at) 0.0 else sin(2 * PI * f * (t - at)) * exp(-(t - at) * 16) * minOf(1.0, (t - at) * 400)
                    val v = ((note(880.0, 0.0) + note(1318.5, .075)) * 5200 * minOf(1.0, (n - i) / 600.0)).toInt()
                    out[i * 2] = v.toByte(); out[i * 2 + 1] = (v shr 8).toByte()
                }
            }
        }
    }
}
