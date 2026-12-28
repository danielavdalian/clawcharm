package app.clawcharm.settings

import android.view.View
import app.clawcharm.MainActivity
import app.clawcharm.appSettings
import app.clawcharm.calls
import app.clawcharm.calls.domain.Voices.Tongue
import app.clawcharm.hearing
import app.clawcharm.shared.design.card
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.voices

/** Que quien pasa tu voz a texto sepa en qué idioma hablas. OpenClaw no le dice el de la app: hay que dejarlo puesto en su configuración. */
class HearCard(private val a: MainActivity, private val set: SettingsRows) {
    val view = a.column()
    private var busy = false
    private var shown = ""
    private val who get() = voices.hearer
    private val state get() = voices.tongue(who?.id)
    private val label get() = who?.label.orEmpty()
    private val mine get() = Language.called(Language.talk)
    /** El que tiene puesto ahora. */
    private val theirs get() = Language.called(voices.tongues?.get(who?.id).orEmpty())
    private val wrong get() = state == Tongue.GUESSES || state == Tongue.OTHER
    /** Decir que no vale para ese servicio y ese idioma: si cambias de idioma, se vuelve a ofrecer. */
    private val key get() = "${who?.id}:${Language.talk}:$state"

    fun refresh() {
        // Si tu idioma no está entre los de la app, no se sabe cuál hablas: no se propone ninguno.
        val show = OpenClaw.paired && Language.sure && wrong && !appSettings.noTongue(key)
        val now = "$show$busy$key$label"; if (now == shown) return
        shown = now; view.removeAllViews(); view.visibility = if (show) View.VISIBLE else View.GONE
        if (show) view.addView(a.card(tr("Que te entienda en tu idioma"), why(),
            a.row(a.main(if (busy) tr("Ver lo que hace") else tr("Decírselo")) { ask() }.weight(),
                a.tonal(tr("Ahora no")) { appSettings.setNoTongue(key); a.toast(tr("Puedes cambiarlo cuando quieras en la pestaña Llamada.")); set.redraw() }.weight(), gap = 8)))
    }
    private fun why() = if (state == Tongue.OTHER) tr("En las llamadas, %1\$s espera que hables en %2\$s, y tú hablas en %3\$s.", label, theirs, mine)
        else tr("En las llamadas, %s pasa tu voz a texto sin saber en qué idioma hablas. Lo adivina, y a veces falla.", label)

    /** La fila solo sirve si hay a quién decírselo. */
    val useful get() = OpenClaw.paired && state != null
    fun value() = when (state) {
        Tongue.GUESSES -> tr("%s lo adivina. Toca para decírselo.", label)
        Tongue.OTHER -> tr("%1\$s espera %2\$s. Toca para cambiarlo.", label, theirs)
        else -> if (free) tr("%s lo detecta", label) else tr("%1\$s sabe que hablas en %2\$s", label, theirs)
    }
    /** En tu OpenClaw han puesto que lo detecte. */
    private val free get() = voices.tongues?.get(who?.id)?.lowercase() in listOf("auto", "multi")

    /** Es un ajuste de tu OpenClaw entero, no solo de esta app: antes cuenta qué va a pasar. */
    fun ask() {
        if (busy) return set.showWork()
        val s = who ?: return; val to = Language.talk; val lang = mine
        if (calls.on) return a.toast(tr("Cuelga antes de cambiarlo."))
        val d = a.dialog(tr("Que te entienda en tu idioma")).setMessage(listOfNotNull(
            if (wrong) why() else "${value()}.",
            tr("Es un ajuste de tu OpenClaw: vale para todo lo que %s transcriba en directo, no solo para esta app.", s.label),
            if (wrong) tr("Si en las llamadas mezclas idiomas, deja que lo adivine.") else null).joinToString("\n\n"))
        if (wrong || voices.apart(s.id)) d.setPositiveButton(tr("Hablo en %s", lang)) { _, _ -> tell(s.id, to, tr("Listo. %1\$s ya sabe que hablas en %2\$s.", s.label, lang)) }
        if (state != Tongue.GUESSES) d.setNeutralButton(tr("Que lo adivine")) { _, _ -> tell(s.id, null, tr("Listo. %s volverá a adivinar en qué idioma hablas.", s.label)) }
        d.setNegativeButton(tr("Cancelar"), null).show()
    }
    private fun tell(service: String, language: String?, ok: String) = set.work(tr("Decir en qué idioma hablas")) { end -> wait(true)
        hearing.tell(service, language) { e -> wait(false)
            end.with(if (e == null) ok else if (e.isEmpty()) tr("No he podido comprobar si ha cambiado. Lo volveré a mirar al conectar.") else tr("Tu OpenClaw no lo ha cambiado: %s", e), e == null) } }
    private fun wait(on: Boolean) { busy = on; set.redraw() }
}
