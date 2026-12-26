package app.clawcharm.settings

import android.view.View
import app.clawcharm.MainActivity
import app.clawcharm.appSettings
import app.clawcharm.shared.design.card
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.voiceDesk
import app.clawcharm.voices
import app.clawcharm.works

/** Parte de la puesta a punto: que tu agente pueda contestarte con audios. OpenClaw los trae apagados, y sin esto la app no recibiría ninguno. */
class AloudCard(private val a: MainActivity, private val set: SettingsRows) {
    val view = a.column()
    private var busy = false
    private var shown = ""
    fun refresh() {
        val show = OpenClaw.paired && voices.mute && !appSettings.noAloud()
        val key = "$show$busy"; if (key == shown) return
        shown = key; view.removeAllViews(); view.visibility = if (show) View.VISIBLE else View.GONE
        if (show) view.addView(a.card(tr("Audios de tu agente"), tr("OpenClaw los trae apagados. Si los activas, cuando le mandes un audio te contestará con otro."),
            a.row(a.main(if (busy) tr("Ver lo que hace") else tr("Activar")) { ask() }.weight(),
                a.tonal(tr("Ahora no")) { appSettings.setNoAloud(true); a.toast(tr("Puedes activarlos cuando quieras en Ajustes.")); set.redraw() }.weight(), gap = 8)))
    }

    /** Cambia tu OpenClaw entero, no solo esta app: antes cuenta qué va a pasar. */
    fun ask() {
        if (busy) return set.showWork()
        if (!voices.speaks && voices.tts.isNotEmpty()) return told("")
        val by = if (voices.speaks) name() else "Microsoft"
        a.dialog(tr("Audios de tu agente")).setMessage(listOfNotNull(
            tr("Cuando le mandes un audio, te contestará con otro. Si le escribes, seguirá contestando por escrito. Es un ajuste de tu OpenClaw y vale para todos sus chats, también los de Telegram o WhatsApp."),
            tr("La voz la pone %s: el texto de esos audios pasará por ese servicio.", by),
            if (voices.speaks) null else tr("Tu OpenClaw no tiene ahora ningún servicio de voz. Encenderé ese complemento, que es gratis y no pide clave.")).joinToString("\n\n"))
            .setPositiveButton(tr("Activar")) { _, _ -> set.work(tr("Activar los audios de tu agente")) { end -> wait(true); voiceDesk.answerAloud { e -> wait(false); if (e == null) end.with(tr("Listo. Mándale un audio y te contestará con otro."), true) else if (works.cut) end.with(tr("Tu OpenClaw no lo ha cambiado: %s", e), false) else { end(); told(e) } } } }
            .setNegativeButton(tr("Cancelar"), null).show()
    }
    /** El servicio que pone la voz. */
    private fun name() = voices.ttsServices.firstOrNull { it.id == voices.tts }?.label ?: voices.tts
    private fun wait(on: Boolean) { busy = on; set.redraw() }

    private fun told(e: String) {
        if (a.isDestroyed) return
        a.dialog(tr("Audios de tu agente")).setMessage(when {
            e.isNotEmpty() -> tr("Tu OpenClaw no lo ha cambiado: %s", e)
            voices.aloud == "off" && voices.speaks -> tr("Alguien apagó la voz de tu OpenClaw con una orden, y esa orden manda. Para encenderla, escribe /tts on en el chat: desde entonces contestará siempre con audios.")
            else -> tr("Tu OpenClaw tiene elegido %s para la voz, pero no está listo. Suele faltarle la clave.", name())
        }).setPositiveButton(tr("Pedírselo a tu agente")) { _, _ -> set.request(tr("Quiero que me contestes con audios cuando te mande uno. Mira qué le falta a tu OpenClaw para la voz (tts), déjalo configurado si puedes y dime paso a paso lo que tenga que hacer yo. No me pidas claves por el chat.")) }
            .setNegativeButton(tr("Ahora no"), null).show()
    }
}
