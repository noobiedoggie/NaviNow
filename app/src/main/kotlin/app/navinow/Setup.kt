package app.navinow

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/** The few switches Android keeps for the owner of the phone, in order. */
enum class Step(val title: String, val hint: String) {
    NAME("Comment veux-tu m'appeler ?", ""),
    KEY("Coller ma clé Gemini", ""),
    MIC("Autoriser le micro", ""),
    VOICE("Apprendre ma voix", "Navi ne répondra qu'à toi · Plus tard"),
    CONTROL("Activer le contrôle", "Applis téléchargées › Navi Now"),
    ASSIST("Ouvrir avec le bouton on/off", "Assistant numérique › Navi Now · Plus tard"),
    AUTOSTART("Démarrage automatique", "Active Navi Now dans la liste"),
    POPUP("Ouvrir des applis", "Autorise les fenêtres en arrière-plan"),
    BATTERY("Rester à l'écoute", "Batterie sans restriction");
}

class Setup(private val c: Context, private val vault: Vault) {
    private val xiaomi = Build.MANUFACTURER.lowercase().let { it in listOf("xiaomi", "redmi", "poco") }

    fun missing(): List<Step> = Step.entries.filter { !done(it) }

    private fun done(s: Step): Boolean = when (s) {
        Step.NAME -> vault.visits(s.name) > 0
        Step.KEY -> vault.hasKey()
        Step.MIC -> c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        Step.VOICE -> !vault.unsaid && (vault.visits(s.name) > 0 || vault.print != null)
        Step.CONTROL -> Navi.connected.value
        Step.ASSIST -> assistant() || vault.visits(s.name) > 1
        Step.AUTOSTART -> !xiaomi || xiaomi(10008, s)
        Step.POPUP -> !xiaomi || xiaomi(10021, s)
        Step.BATTERY -> c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) || vault.visits(s.name) > 0
    }

    /** Whether holding the power button, or whatever calls the phone's assistant, opens Navi. */
    fun assistant() = c.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)

    /** Some versions misreport a switch that is on: after a second visit, take the user's word for it. */
    private fun xiaomi(op: Int, s: Step) = miui(op).let { it == true || vault.visits(s.name) >= (if (it == null) 1 else 2) }

    /** Xiaomi's own permissions have no public API. Null when the phone does not say. */
    private fun miui(op: Int): Boolean? = runCatching {
        val ops = c.getSystemService(android.app.AppOpsManager::class.java)
        val m = ops.javaClass.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        (m.invoke(ops, op, android.os.Process.myUid(), c.packageName) as Int) == android.app.AppOpsManager.MODE_ALLOWED
    }.getOrNull()

    @SuppressLint("BatteryLife")
    fun open(s: Step) {
        val me = Uri.parse("package:${c.packageName}")
        val screens = when (s) {
            Step.NAME, Step.KEY, Step.MIC, Step.VOICE -> return
            Step.CONTROL -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            // Android does not let an app ask for this role: only the page where it is given can be opened.
            Step.ASSIST -> listOf(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            Step.AUTOSTART -> listOf(
                Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
                Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT))
            Step.POPUP -> listOf(
                Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", c.packageName),
                Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", c.packageName))
            Step.BATTERY -> listOf(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        vault.visit(s.name)
        for (i in screens + Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me))
            if (runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }

    /** Not now: the question does not come back, the settings of the app keep it. */
    fun skip(s: Step) { vault.visit(s.name); if (s == Step.ASSIST) vault.visit(s.name); if (s == Step.VOICE) vault.unsaid = false }

    fun appInfo() { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
