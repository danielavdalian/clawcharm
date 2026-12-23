package app.clawcharm.pairing

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.linkSettings
import app.clawcharm.lock.Gate
import app.clawcharm.pets.adapters.PetService
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.card
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.field
import app.clawcharm.shared.design.group
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Address
import app.clawcharm.shared.openclaw.OpenClaw

/** Conectar la app con tu OpenClaw, cambiar su dirección y olvidarlo. [language]: la fila para cambiar de idioma. */
class PairingCard(private val a: MainActivity, private val language: () -> View) {
    val view = a.column()
    private val host = a.field("192.168.1.20", InputType.TYPE_TEXT_VARIATION_URI).apply { setText(linkSettings.host()) }
    private val token = a.field(tr("Pégala aquí"), InputType.TYPE_TEXT_VARIATION_PASSWORD)
    private var shown = ""
    /** La próxima vez se dibuja entera, aunque parezca igual. */
    fun redraw() { shown = "" }
    /** Devuelve si ha cambiado algo. */
    fun refresh(): Boolean {
        val key = "${OpenClaw.paired}${Pairing.active}${Pairing.requestId}${Pairing.message}"
        if (key == shown) return false
        shown = key; view.removeAllViews(); view.visibility = if (OpenClaw.paired && !Pairing.active) View.GONE else View.VISIBLE
        // La clave del Gateway no debe salir en capturas ni en la lista de apps recientes.
        if (a.resources.getBoolean(R.bool.secure) && !OpenClaw.paired) a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        for (v in listOf(host, token)) (v.parent as? LinearLayout)?.removeView(v)
        val id = Pairing.requestId
        if (!OpenClaw.paired || Pairing.active) view.addView(when {
            Pairing.active && id != null -> {
                val cmd = "openclaw devices approve $id"
                a.card(tr("Falta un paso en tu equipo"), tr("En el equipo de tu OpenClaw, abre un terminal y escribe:"),
                    a.text(cmd, 14f, R.color.on).apply { typeface = Typeface.MONOSPACE; background = a.round(R.color.surface, 16); setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10)); setTextIsSelectable(true) },
                    a.text(tr("Es la única aprobación que hace falta. Da permiso de propietario a este móvil, protegido por tu huella. La app se encarga del resto."), 14f),
                    a.main(tr("Copiar la orden")) { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("orden", cmd)) },
                    a.tonal(tr("Cancelar")) { Pairing.cancel() })
            }
            Pairing.active -> a.card(tr("Conectando"), Pairing.message, a.tonal(tr("¿Cómo lo preparo?")) { help() }, a.tonal(tr("Cancelar")) { Pairing.cancel() })
            else -> a.card(tr("Conéctala con tu OpenClaw"), tr("La clave se usa una vez y no se guarda."), a.group(language(), color = R.color.surface),
                a.column(a.text(tr("Dirección"), 14f, R.color.on, true), host, gap = 6), a.column(a.text(tr("Clave o contraseña del Gateway"), 14f, R.color.on, true), token, gap = 6),
                *listOfNotNull(Pairing.message.takeIf { it.isNotEmpty() }?.let { a.text(it, 15f, R.color.primary, true) }).toTypedArray(),
                a.main(tr("Conectar")) { connect() }, a.tonal(tr("¿Cómo lo preparo?")) { help() })
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        return true
    }

    private fun checked(s: String): String? {
        val u = Address.parse(s)
        if (u == null) { a.toast(tr("Esa dirección no es válida.")); return null }
        if (!Address.safe(u)) { a.toast(tr("Fuera de tu red solo me conecto con wss:// o por Tailscale.")); return null }
        return s.trim()
    }

    private fun connect() {
        val at = checked(host.text.toString()) ?: return; val t = token.text.toString().trim()
        if (t.isEmpty()) { a.toast(tr("Pega la clave del Gateway.")); return }
        Gate.open(a, tr("Proteger la llave de propietario"), ok = {
            linkSettings.setHost(at); token.setText("")
            Pairing.start(t)?.let(a::toast)
        }, no = {})
    }

    fun editHost() {
        val f = a.field("", InputType.TYPE_TEXT_VARIATION_URI, R.color.highest); f.setText(linkSettings.host())
        val box = a.column(f); box.setPadding(a.dp(20), a.dp(12), a.dp(20), 0)
        a.dialog(tr("Dirección de tu OpenClaw")).setView(box)
            .setPositiveButton(tr("Guardar")) { _, _ -> checked(f.text.toString())?.let { linkSettings.setHost(it); OpenClaw.moved(); a.again() } }
            .setNegativeButton(tr("Cancelar"), null).show()
    }

    fun forget() {
        a.dialog(tr("¿Desconectar este móvil?")).setMessage(tr("Dejará de tener acceso a tu OpenClaw. Para volver, necesitarás la clave de tu OpenClaw y aprobar el móvil allí."))
            .setPositiveButton(tr("Desconectar")) { _, _ -> Gate.open(a, tr("Desconectar"), ok = {
                OpenClaw.unlock(); Pairing.forget { ok -> PetService.sync(a); a.again()
                    if (!ok) a.toast(tr("Aquí ya no quedan llaves. En tu OpenClaw no he podido borrarlas: mira «openclaw devices list».")) }
            }, no = {}) }.setNegativeButton(tr("Cancelar"), null).show()
    }

    private fun help() { a.dialog(tr("¿Cómo lo preparo?")).setMessage(listOf(
            tr("1. Tu OpenClaw suele aceptar solo conexiones de su propio equipo. Para que llegue este móvil, escribe allí, en un terminal:"), "openclaw config set gateway.bind lan\nopenclaw gateway restart",
            tr("Hazlo solo en una red de confianza. Si usas Tailscale, también vale su dirección."),
            tr("2. La dirección es la de ese equipo en tu red, por ejemplo 192.168.1.20."),
            tr("3. La clave está en ese equipo, en el archivo ~/.openclaw/openclaw.json, dentro de gateway.auth: es «token» o «password»."),
            tr("4. Al conectar verás aquí una orden para aprobar este móvil en tu equipo. Es solo la primera vez.")).joinToString("\n\n"))
        .setPositiveButton(tr("Entendido"), null).show().findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true) }
}
