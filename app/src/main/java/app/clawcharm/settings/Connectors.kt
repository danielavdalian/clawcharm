package app.clawcharm.settings

import android.view.View
import android.widget.LinearLayout
import app.clawcharm.R
import app.clawcharm.agentBook
import app.clawcharm.chat.ChatActivity
import app.clawcharm.conversation
import app.clawcharm.lock.Gate
import app.clawcharm.lock.Sit
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.group
import app.clawcharm.shared.design.heading
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.sheet
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import org.json.JSONArray
import org.json.JSONObject

/** Los canales, habilidades y complementos de tu OpenClaw, y pedirle a tu agente que añada otros. */
class Connectors(private val r: Rows) {
    private val a = r.a
    /** Un encargo para tu agente, que puedes retocar antes de mandarlo. */
    fun request(text: String) = r.write(tr("Pedírselo a %s", agentBook.label), tr("Lo hará tu agente en tu OpenClaw. No escribas aquí claves ni contraseñas: si hacen falta, ponlas tú en tu equipo."), text, tr("Enviar"), 4) { t ->
        if (t.isNotEmpty()) Gate.open(a, tr("Pedírselo a tu agente"), Sit.SET, ok = { val e = OpenClaw.unlock(); if (e != null) a.toast(e) else { conversation.send(t); a.startActivity(ChatActivity.intent(a, true)) } }, no = {}) }
    private class Item(val name: String, val state: String, val good: Boolean, val bad: Boolean = false)
    /** OpenClaw solo enumera los canales que ya tienes puestos: estos son los habituales de su documentación. */
    private val COMMON = listOf("telegram" to "Telegram", "whatsapp" to "WhatsApp", "discord" to "Discord", "slack" to "Slack", "signal" to "Signal", "googlechat" to "Google Chat", "msteams" to "Microsoft Teams", "matrix" to "Matrix", "imessage" to "iMessage")

    fun open(busy: (Boolean) -> Unit) {
        val g = OpenClaw.best
        if (!g.on) return a.toast(tr("Sin conexión con tu equipo."))
        val found = LinkedHashMap<String, List<Item>>(); var left = 3; busy(true) // recién arrancado puede tardar unos segundos
        fun got(k: String, l: List<Item>) { found[k] = l.sortedBy { if (it.good) 0 else 1 }; if (--left == 0 && !a.isDestroyed) { busy(false); if (a.front && a.tab == 3) list(found) } }
        val chan = tr("Canales"); val skill = tr("Habilidades"); val plug = tr("Complementos"); for (k in listOf(chan, skill, plug)) found[k] = emptyList()
        g.request("channels.status", JSONObject().put("probe", false)) { r, _ -> val names = r?.optJSONObject("channelLabels"); val acc = r?.optJSONObject("channelAccounts"); val o = r?.optJSONArray("channelOrder")
            got(chan, (0 until (o?.length() ?: 0)).map { o!!.optString(it) }.map { id -> val l = acc?.optJSONArray(id); val s = (0 until (l?.length() ?: 0)).mapNotNull { l!!.optJSONObject(it) }.filter { it.optBoolean("configured") }
                val on = s.any { it.optBoolean("connected") || it.optBoolean("running") }
                Item(names?.optString(id).orEmpty().ifEmpty { id }, if (on) tr("conectado") else if (s.isNotEmpty()) tr("puesto, pero parado") else tr("sin configurar"), on, !on && s.isNotEmpty()) }.let { l -> l + COMMON.filter { (id, _) -> (0 until (o?.length() ?: 0)).none { o!!.optString(it) == id } }.map { Item(it.second, tr("sin configurar"), false) } }) }
        g.request("skills.status", JSONObject().apply { conversation.agentInKey.takeIf { it.isNotEmpty() }?.let { put("agentId", it) } }) { r, _ -> got(skill, all(r?.optJSONArray("skills")) { s -> val ok = s.optBoolean("eligible") && !s.optBoolean("disabled")
            Item(s.optString("name"), if (ok) tr("lista") else if (s.optBoolean("disabled")) tr("apagada") else tr("le falta algo"), ok, !ok && !s.optBoolean("disabled")) }) }
        g.request("plugins.list") { r, _ -> got(plug, all(r?.optJSONArray("plugins")) { p -> val ok = p.optBoolean("enabled"); if (p.optBoolean("installed", true)) Item(p.optString("name").ifEmpty { p.optString("id") }, if (ok) tr("activado") else tr("apagado"), ok) else null }) }
    }

    private fun all(l: JSONArray?, f: (JSONObject) -> Item?) = (0 until (l?.length() ?: 0)).mapNotNull { l!!.optJSONObject(it) }.mapNotNull(f).filter { it.name.isNotEmpty() }

    private fun list(m: Map<String, List<Item>>) {
        if (m.values.all { it.isEmpty() }) return a.toast(tr("Tu OpenClaw no me ha dado la lista."))
        a.sheet(tr("Conectores de tu OpenClaw"), tr("Toca uno para pedirle a tu agente que lo configure o te lo explique.")) { body, close ->
            fun put(v: View, top: Int) = body.addView(v, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = a.dp(top) })
            for ((k, l) in m) { if (l.isEmpty()) continue
                put(a.heading(tr("%s: %s de %s en marcha", k, l.count { it.good }, l.size)), if (body.childCount == 1) 0 else 20)
                put(a.group(*l.map { i -> a.row(a.text(i.name, 16f, R.color.on).weight(), a.text(i.state, 14f, if (i.bad) R.color.primary else R.color.onv, i.bad), gap = 12).apply {
                    setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(8)); minimumHeight = a.dp(52); isClickable = true; isFocusable = true
                    setOnClickListener { close(); request(if (i.good) tr("Sobre %s: ¿cómo está configurado en tu OpenClaw y qué puedes hacer con ello?", i.name) else tr("Quiero usar %s. Mira qué le falta en tu OpenClaw, déjalo configurado si puedes y dime paso a paso lo que tenga que hacer yo. No me pidas claves por el chat.", i.name)) } } }.toTypedArray(), color = R.color.lowest), 8) }
            put(a.main(tr("Pedir otro conector"), R.drawable.i_add) { close(); request(tr("Quiero conectarte con ")) }, 20)
        }
    }

}
