package app.clawcharm.shared.openclaw

import app.clawcharm.shared.time.Timer
import org.json.JSONObject

/** Cambia un ajuste de tu OpenClaw por la conexión de propietario, y no lo da por hecho hasta verlo allí. Solo se usa si lo has elegido. */
class ConfigChange(private val net: Wires, private val timer: Timer) {
    /** [done]: la configuración, con lo que hace falta para cambiarla sin pisar a nadie, o por qué no se ha podido leer. */
    fun read(done: (JSONObject?, String, GwError?) -> Unit) = net.owner.request("config.get") { r, e -> done(r?.config(), r?.optString("hash").orEmpty(), e) }
    /**
     * [looks]: cuántas veces se mira si ya está, cada dos segundos; al cambiarla, OpenClaw puede reiniciarse.
     * [there]: dice si ya está puesto. [done]: null si lo está, o por qué no; y si al final no se ha podido mirar.
     */
    fun make(raw: JSONObject, looks: Int, there: (JSONObject) -> Boolean, done: (why: String?, blind: Boolean) -> Unit) = go(raw, looks, 1, there, done)

    private fun go(raw: JSONObject, looks: Int, tries: Int, there: (JSONObject) -> Boolean, done: (String?, Boolean) -> Unit): Unit = read { cfg, hash, e -> when {
        cfg == null -> done(e?.message.orEmpty(), false)
        there(cfg) -> done(null, false)
        else -> net.owner.request("config.patch", JSONObject().put("raw", raw.toString()).put("baseHash", hash), 120_000) { _, x ->
            // Alguien ha cambiado la configuración a la vez: se lee otra vez y se repite, una sola vez.
            check(hash, looks, x, there, done) { if (tries > 0) go(raw, looks, tries - 1, there, done) else done(x?.message.orEmpty(), false) } }
    } }
    /** La respuesta puede perderse, o decir que ha fallado, con el cambio hecho: antes de decir nada, se mira. */
    private fun check(before: String, left: Int, e: GwError?, there: (JSONObject) -> Boolean, done: (String?, Boolean) -> Unit, again: () -> Unit): Unit = read { cfg, hash, _ -> when {
        cfg != null && there(cfg) -> done(null, false)
        cfg != null && hash != before && e != null -> again()
        left > 0 && (cfg == null || e == null) -> timer.after(2000) { check(before, left - 1, e, there, done, again) }
        else -> done(e?.message.orEmpty(), cfg == null)
    } }
}
