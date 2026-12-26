package app.clawcharm.settings

import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.TextView
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.appSettings
import app.clawcharm.channel
import app.clawcharm.shared.design.card
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.OpenClaw

/** El canal de la app en tu OpenClaw: en Ajustes dice cómo está y, si solo falta apuntar este móvil, lo ofrece en Inicio. Al conectar por primera vez se hace solo. */
class ChannelCard(private val a: MainActivity, private val set: SettingsRows) {
    val view = a.column()
    private var shown = ""
    fun refresh() {
        val show = OpenClaw.paired && (channel.busy || channel.state == Channel.State.OFFERED && !appSettings.noChannel())
        val key = "$show${channel.busy}"; if (key == shown) return
        shown = key; view.removeAllViews(); view.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        view.addView(if (channel.busy) a.card(tr("Canal de Clawcharm"), tr("Preparando el chat. Tarda unos segundos."))
            else a.card(tr("Canal de Clawcharm"), tr("Tu OpenClaw ya lo tiene. Con él, tu agente sabe que le escribes tú desde la app y puede mandarte botones."),
                a.row(a.main(tr("Activar")) { ask() }.weight(), a.tonal(tr("Ahora no")) { appSettings.setNoChannel(true); a.toast(tr("Puedes activarlo cuando quieras en Ajustes.")); set.redraw() }.weight(), gap = 8)))
    }
    /** Lo que dice su fila de Ajustes. */
    fun now() = when {
        channel.busy -> tr("Un momento")
        channel.state == Channel.State.READY -> tr("Activo. Tu agente sabe que le escribes desde la app.")
        channel.state == Channel.State.OFFERED -> tr("Falta activarlo en este móvil. Toca para hacerlo.")
        channel.state == Channel.State.MISSING -> tr("Sin instalar: la app escribe como si fuera la web. Toca para ver cómo se instala.")
        else -> tr("Preguntando a tu OpenClaw")
    }
    fun open() { when { channel.busy -> {}
        channel.state == Channel.State.OFFERED -> ask()
        channel.state == Channel.State.MISSING -> help()
        channel.state == Channel.State.READY -> a.dialog(tr("Canal de Clawcharm")).setMessage(tr("Tus mensajes llegan a tu agente por el canal de Clawcharm. Sin la huella, este móvil solo puede leer la conversación y pedir el resumen.")).setPositiveButton(tr("Entendido"), null).show()
        else -> a.toast(tr("Aún no he podido preguntar a tu OpenClaw.")) } }

    private fun ask() { if (channel.busy) return
        a.dialog(tr("Canal de Clawcharm")).setMessage(listOf(tr("Tu OpenClaw apuntará este móvil como tuyo: lo que escribas tras la huella lo tomará como una orden tuya. Sin la huella, solo se podrá leer la conversación y pedir el resumen."),
            tr("El chat empezará vacío. Lo anterior sigue en tu OpenClaw, en la conversación de siempre.")).joinToString("\n\n"))
            .setPositiveButton(tr("Activar")) { _, _ -> set.withOwner(tr("Activar el canal de Clawcharm")) { end -> channel.enrol { why -> end(); if (!a.isDestroyed) { if (why == null) a.toast(tr("Listo. Ya hablas con tu agente por el canal de Clawcharm.")) else told(why) } } } }
            .setNegativeButton(tr("Cancelar"), null).show() }
    private fun told(why: String) { a.dialog(tr("Canal de Clawcharm")).setMessage(tr("No se ha podido activar: %s", why)).setPositiveButton(tr("Entendido"), null).show() }

    private fun help() { a.dialog(tr("Canal de Clawcharm")).setMessage(listOf(
        tr("Es un complemento que se instala en el equipo de tu OpenClaw, no desde la app. Con él, tu agente distingue la app de la web y puede mandarte botones."),
        tr("Allí, en un terminal, escribe:"), INSTALL,
        tr("Cuando OpenClaw vuelva a arrancar, la app lo verá sola y te ofrecerá activarlo. No hay que volver a conectar el móvil.")).joinToString("\n\n"))
        .setPositiveButton(tr("Entendido"), null).setNeutralButton(tr("Ver las instrucciones")) { _, _ -> runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GUIDE))) } }
        .show().findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true) }

    private companion object {
        const val GUIDE = "https://github.com/danielavdalian/clawcharm/tree/main/plugin"
        const val INSTALL = "git clone https://github.com/danielavdalian/clawcharm\nopenclaw plugins install ./clawcharm/plugin --force --accept-capabilities\nopenclaw gateway restart"
    }
}
