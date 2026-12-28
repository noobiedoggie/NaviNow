package app.navinow

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import android.util.Log

/** Shows that Navi is listening, and keeps the system from putting it to sleep. */
class MicService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(1, notice(this, "Dis « Navi now »"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Not allowed from the background after a reboot: the accessibility service carries on by itself.
            Log.w(Ear.TAG, "foreground refused: ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, MicService::class.java)) }.onFailure { Log.w(Ear.TAG, "mic service: ${it.message}") } }
        fun stop(c: Context) { c.stopService(Intent(c, MicService::class.java)) }

        fun notice(c: Context, text: String): Notification {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("navi", "Écoute", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            return Notification.Builder(c, "navi")
                .setSmallIcon(Icon.createWithResource(c, R.drawable.ic_boat))
                .setColor(0xFF46B4F7.toInt())
                .setContentTitle(text)
                .setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .build()
        }
    }
}
