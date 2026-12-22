package app.langosta.maqueta

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var face: ImageView
    private lateinit var state: TextView
    private lateinit var perms: LinearLayout
    private lateinit var petBtn: TextView
    private val onSim: () -> Unit = { face.setImageResource(Sim.mood.face); state.text = Sim.mood.label }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        face = ImageView(this).size(dp(96), dp(86))
        state = text("", 15f, R.color.deep, true)
        val head = row(face, column(
            text("Langosta", 30f, R.color.ink, true), state,
            text("Maqueta: todo es simulado. No se conecta a tu OpenClaw ni escucha.", 14f), gap = 2).weight(), gap = 16)
        perms = column()
        petBtn = button("") { togglePet() }

        val moods = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        Mood.entries.chunked(2).forEachIndexed { i, pair ->
            val cells = pair.map { m -> button(m.label, R.color.pale, R.color.ink) { Sim.preview(m) }.weight() }
            moods.addView(row(*cells.toTypedArray(), gap = 8), LinearLayout.LayoutParams(MATCH, WRAP).apply { if (i > 0) topMargin = dp(8) })
        }
        val sw = Switch(this).apply {
            text = "Mostrar el texto de la respuesta en el widget"; textSize = 15f; setTextColor(getColor(R.color.mid)); minHeight = dp(48)
            isChecked = Prefs.widgetText(this@MainActivity)
            setOnCheckedChangeListener { _, v -> Prefs.setWidgetText(this@MainActivity, v); Widgets.refresh(this@MainActivity) }
        }
        val body = column(
            head, perms,
            card("Mascota", "Arrástrala a cualquier borde. Tócala para abrir el chat.", petBtn),
            card("Widget", "También puedes añadirlo manteniendo pulsada la pantalla de inicio.",
                row(button("Grande") { pin(BigWidget::class.java) }.weight(), button("Pequeño") { pin(SmallWidget::class.java) }.weight(), gap = 8), sw),
            card("Llamada", "Verás la conversación escrita. No suena ninguna voz.",
                button("Llamar a la langosta") { startActivity(CallActivity.start(this)) },
                button("Que me llame en 8 segundos", R.color.blush, R.color.deep) {
                    Sim.ringLater(8000); Toast.makeText(this, "Puedes salir de la app o bloquear el móvil.", Toast.LENGTH_LONG).show()
                }),
            card("Sus caras", "Toca una para verla en la mascota y en el widget.", moods),
            gap = 16)
        body.setPadding(dp(20), dp(24), dp(20), dp(32))
        setContentView(ScrollView(this).apply { addView(body); fitsSystemWindows = true })
    }

    private fun card(title: String, sub: String, vararg v: View) =
        column(column(text(title, 19f, R.color.ink, true), text(sub, 14f), gap = 2), *v, gap = 12).apply {
            background = round(R.color.white, 16); setPadding(dp(18), dp(16), dp(18), dp(18))
        }

    override fun onResume() {
        super.onResume(); refresh(); Sim.listen(onSim)
        if (Prefs.pet(this)) PetService.sync(this) // por si Android cerró la app o se actualizó
    }
    override fun onPause() { super.onPause(); Sim.unlisten(onSim) }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) = refresh()

    private fun refresh() {
        perms.removeAllViews()
        val missing = mutableListOf<View>()
        fun ask(t: String, why: String, go: () -> Unit) {
            missing += row(column(text(t, 16f, R.color.ink, true), text(why, 14f)).weight(), button("Permitir", R.color.deep) { go() }, gap = 12)
        }
        val pkg = Uri.parse("package:$packageName")
        if (!Settings.canDrawOverlays(this)) ask("Mostrarse sobre otras apps", "Para que flote. Busca Langosta en la lista y actívala.") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            ask("Notificaciones", "Para ocultarla y para que pueda llamarte.") {
                if (Prefs.askedNotif(this) && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                else { Prefs.setAskedNotif(this); requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
            }
        if (Build.VERSION.SDK_INT >= 34 && !getSystemService(NotificationManager::class.java).canUseFullScreenIntent())
            ask("Llamada a pantalla completa", "Para verla con el móvil bloqueado.") {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg)) }
        perms.visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
        if (missing.isNotEmpty()) perms.addView(card("Antes de empezar", "Android pide estos permisos una sola vez.", *missing.toTypedArray()))
        petBtn.text = if (Prefs.pet(this) && Settings.canDrawOverlays(this)) "Ocultar la mascota" else "Mostrar la mascota"
    }

    private fun togglePet() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Primero permite que se muestre sobre otras apps.", Toast.LENGTH_LONG).show(); return
        }
        Prefs.setPet(this, !Prefs.pet(this)); PetService.sync(this); refresh()
    }

    private fun pin(c: Class<*>) {
        val m = getSystemService(AppWidgetManager::class.java)
        if (!m.isRequestPinAppWidgetSupported || !m.requestPinAppWidget(ComponentName(this, c), null, null))
            Toast.makeText(this, "Tu pantalla de inicio no lo permite desde aquí. Añádelo manteniéndola pulsada.", Toast.LENGTH_LONG).show()
    }
}
