package app.clawcharm.lock

import android.view.View
import android.widget.LinearLayout
import app.clawcharm.BuildConfig
import app.clawcharm.R
import app.clawcharm.lockSettings
import app.clawcharm.esp.adapters.EspCall
import app.clawcharm.esp.adapters.EspSession
import app.clawcharm.settings.Rows
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.check
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.group
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.sheet
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr

/** Para qué y cada cuánto se pide la huella. */
class LockRows(private val r: Rows) {
    private val a = r.a
    fun all(): Array<View> = arrayOf(
        r.line(tr("Para qué se pide"), { val off = lockSettings.off(); if (off.isEmpty()) tr("Para todo") else if (off.size == Sit.entries.size) tr("Nunca, salvo con el móvil bloqueado") else Sit.entries.filter { it.key !in off }.joinToString(", ") { if (Language.ui == "de") it.label else it.label.replaceFirstChar(Char::lowercase) }.replaceFirstChar(Char::uppercase) }, R.drawable.i_lock) { lockWhen() },
        r.line(tr("Cada cuánto se pide"), { Lock.timeName(lockSettings.after()) }, R.drawable.i_lock) { r.pick(tr("Cada cuánto se pide"), Lock.TIMES, lockSettings.after(), Lock::timeName) { if (it != lockSettings.after()) setLock(lockSettings.off(), it) } },
        *(if (BuildConfig.ESP || Lock.boardEnabled()) arrayOf(r.switch(tr("Permitir llamar desde la placa con el móvil bloqueado"), icon = R.drawable.i_lock, now = Lock::boardEnabled, set = ::board)) else emptyArray()))

    private fun board(on: Boolean) {
        if (!on) {
            EspCall.revoke()
            if (!Lock.disableBoard()) a.toast(tr("No se ha podido borrar el permiso de llamada de la placa."))
            r.refresh()
            return
        }
        val binding = EspSession.boardProof() ?: return a.toast(tr("Conecta primero tu placa vinculada."))
        val title = tr("Permitir llamar desde la placa con el móvil bloqueado")
        a.dialog(title)
            .setMessage(tr("Quien tenga tu placa podrá iniciar y contestar llamadas y dar órdenes a tu agente con tus permisos (casa, servidores y otros servicios). El móvil guardará una copia de la llave de propietario que la app puede leer sin desbloquearlo. No abre el chat. Si pierdes la placa, desactiva este permiso."))
            .setPositiveButton(tr("Activar")) { _, _ ->
                Gate.open(a, title, ok = {
                    val error = if (EspSession.boardProof()?.contentEquals(binding) == true) Lock.enableBoard(binding)
                        else tr("Conecta primero tu placa vinculada.")
                    if (error != null) a.toast(error)
                    r.refresh()
                }, no = { r.refresh() })
            }
            .setNegativeButton(tr("Cancelar"), null).show()
    }

    private fun lockWhen() {
        val l = Sit.entries; val on = BooleanArray(l.size) { l[it].key !in lockSettings.off() }
        a.sheet(tr("Pedir la huella para")) { body, close ->
            body.addView(a.group(*l.mapIndexed { i, s -> a.check(s.label, now = { on[i] }) { on[i] = it }.view }.toTypedArray(), color = R.color.lowest), LinearLayout.LayoutParams(MATCH, WRAP))
            body.addView(a.main(tr("Guardar")) { close(); val off = l.indices.filter { !on[it] }.map { l[it].key }.toSet(); val was = lockSettings.off()
                if (off == was) return@main
                if ((off - was).isEmpty()) setLock(off, lockSettings.after())
                else a.dialog(tr("¿Quitar la huella ahí?")).setMessage(tr("Quien tenga tu móvil desbloqueado podrá usar a tu agente, con todos sus permisos, para: %s.", l.filter { it.key in off }.joinToString(", ") { it.label.replaceFirstChar(Char::lowercase) }))
                    .setPositiveButton(tr("Quitarla")) { _, _ -> setLock(off, lockSettings.after()) }.setNegativeButton(tr("Cancelar"), null).show() }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = a.dp(16) })
        }
    }

    /** Cambiar esto pide la huella siempre, elijas lo que elijas. */
    private fun setLock(off: Set<String>, after: Int) = Gate.open(a, tr("Cambiar cuándo pido la huella"), ok = { val e = Lock.set(off, after); if (e != null) a.toast(e); r.refresh() }, no = {})
}
