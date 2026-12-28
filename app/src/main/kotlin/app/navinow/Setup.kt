package app.navinow

import android.Manifest
import android.annotation.SuppressLint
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
    KEY("Coller ma clé Gemini", ""),
    MIC("Autoriser le micro", ""),
    CONTROL("Activer le contrôle", "Applis téléchargées › Navi Now"),
    AUTOSTART("Démarrage automatique", "Active Navi Now dans la liste"),
    POPUP("Ouvrir des applis", "Autorise les fenêtres en arrière-plan"),
    BATTERY("Rester à l'écoute", "Batterie sans restriction");
}

class Setup(private val c: Context, private val vault: Vault) {
    private val xiaomi = Build.MANUFACTURER.lowercase().let { it in listOf("xiaomi", "redmi", "poco") }

    fun missing(): List<Step> = Step.entries.filter { !done(it) }

    private fun done(s: Step): Boolean = when (s) {
        Step.KEY -> vault.hasKey()
        Step.MIC -> c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        Step.CONTROL -> Navi.connected.value
        Step.AUTOSTART -> !xiaomi || miui(10008) ?: vault.visited(s.name)
        Step.POPUP -> !xiaomi || miui(10021) ?: vault.visited(s.name)
        Step.BATTERY -> c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) || vault.visited(s.name)
    }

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
            Step.KEY, Step.MIC -> return
            Step.CONTROL -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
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

    fun appInfo() { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
