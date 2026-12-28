package app.navinow

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What Android opens when the power button is held, once Navi is the phone's assistant. It shows nothing itself: the square
 * appears over whatever is on screen.
 */
class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        MainScope().launch {
            // Android may have just started the whole app for this: the service takes a moment to come up.
            val on = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains(app.packageName) == true
            for (i in 1..25) if (on && !Navi.connected.value) delay(80)
            NaviService.instance?.assistant?.wake() ?: app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
