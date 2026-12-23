package app.clawcharm.settings

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.appSettings
import app.clawcharm.linkSettings
import app.clawcharm.shared.design.card
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw

/** Los permisos de Android que faltan, cada uno con su botón y su motivo. */
class Permissions(private val a: MainActivity) {
    val view = a.column()
    fun refresh() {
        view.removeAllViews()
        val missing = mutableListOf<View>()
        fun ask(t: String, why: String, go: () -> Unit) {
            missing += a.row(a.column(a.text(t, 16f, R.color.on, true), a.text(why, 14f)).weight(), a.main(tr("Permitir")) { go() }, gap = 12).apply { setPadding(a.dp(4), 0, 0, 0) }
        }
        val pkg = Uri.parse("package:${a.packageName}")
        fun runtime(p: String, asked: Boolean, mark: () -> Unit, settings: Intent) {
            if (asked && !a.shouldShowRequestPermissionRationale(p)) a.startActivity(settings) else { mark(); a.requestPermissions(arrayOf(p), 1) }
        }
        if (!Settings.canDrawOverlays(a)) ask(tr("Mostrarse sobre otras apps"), tr("Para que flote. Busca Clawcharm en la lista y actívala.")) {
            a.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            ask(tr("Notificaciones"), tr("Para que pueda avisarte y llamarte.")) {
                runtime(Manifest.permission.POST_NOTIFICATIONS, appSettings.askedNotif(), { appSettings.setAskedNotif() },
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName)) }
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            ask(tr("Micrófono"), tr("Solo se usa en las llamadas y mientras grabas un audio.")) {
                runtime(Manifest.permission.RECORD_AUDIO, appSettings.askedMic(), { appSettings.setAskedMic() }, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
        if (Build.VERSION.SDK_INT >= 34 && !a.getSystemService(NotificationManager::class.java).canUseFullScreenIntent())
            ask(tr("Llamada a pantalla completa"), tr("Para verla con el móvil bloqueado.")) {
                a.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg)) }
        if (linkSettings.alerts() && !a.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(a.packageName))
            ask(tr("Funcionar en segundo plano"), tr("Para que pueda llamarte con el móvil en reposo.")) {
                @Suppress("BatteryLife") a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)) }
        val show = OpenClaw.paired && missing.isNotEmpty()
        view.visibility = if (show) View.VISIBLE else View.GONE
        if (show) view.addView(a.card(tr("Permisos"), tr("Hacen falta para que todo funcione."), *missing.toTypedArray()))
    }
}
