package app.navinow

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.navinow.core.Gemini
import app.navinow.core.await
import app.navinow.ui.HomeScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request

class MainActivity : ComponentActivity() {
    private lateinit var vault: Vault
    private lateinit var setup: Setup
    private var missing by mutableStateOf<List<Step>>(emptyList())
    private var tried by mutableIntStateOf(0)

    private val micRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        // Refused twice, Android no longer shows the question: only its settings page is left.
        if (r[Manifest.permission.RECORD_AUDIO] == false && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) setup.appInfo()
        sync()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        vault = Vault(this)
        setup = Setup(this, vault)
        missing = setup.missing()
        setContent {
            val connected by Navi.connected.collectAsState()
            LaunchedEffect(connected) { sync() }
            LifecycleResumeEffect(Unit) { sync(); onPauseOrDispose {} }
            // Xiaomi applies some switches a moment after coming back.
            LaunchedEffect(missing) { while (missing.isNotEmpty()) { delay(700); val m = setup.missing(); if (m != missing) sync() } }
            HomeScreen(
                step = missing.firstOrNull(),
                blocked = tried >= 1 && missing.firstOrNull() == Step.CONTROL,
                vault = vault,
                onStep = ::advance,
                onUnblock = setup::appInfo,
                onEnabled = { vault.enabled = it; sync() },
                onWake = { NaviService.instance?.assistant?.wake() },
                onKey = ::checkKey,
            )
        }
    }

    private fun sync() {
        missing = setup.missing()
        NaviService.instance?.refresh()
        // From here the app is visible, which is when Android lets the listening service start.
        if (NaviService.instance?.assistant != null) MicService.start(this)
    }

    private fun advance(s: Step) {
        if (s == Step.MIC) micRequest.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).let { if (android.os.Build.VERSION.SDK_INT >= 33) it else arrayOf(it[0]) })
        else { if (s == Step.CONTROL) tried++; setup.open(s) }
    }

    /** Stores the key once Google has accepted it. Returns what went wrong, or null. */
    private suspend fun checkKey(value: String): String? {
        val key = value.trim()
        if (key.length < 20 || key.any { it.isWhitespace() }) return "Copie d'abord ta clé"
        val code = runCatching {
            withContext(Dispatchers.IO) { Gemini.http.newCall(Request.Builder().url("${Gemini.HOST}/v1beta/models/${Gemini.HELIUM}").header("x-goog-api-key", key).build()).await().use { it.code } }
        }.getOrElse { return "Pas de connexion" }
        if (code in listOf(400, 401, 403)) return "Clé refusée"
        vault.saveKey(key)
        sync()
        return null
    }
}
