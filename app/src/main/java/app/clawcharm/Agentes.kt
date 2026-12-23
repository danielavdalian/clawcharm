package app.clawcharm

import android.app.Dialog
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** Crear un agente en tu OpenClaw y decidir a qué otros agentes puede pedir ayuda. Todo con la conexión de propietario. */
object Agentes {
    const val ALL = "*"; const val NOBODY = "-"
    private const val OPEN = "<!-- clawcharm:agents -->"; private const val CLOSE = "<!-- /clawcharm:agents -->"

    /** Un identificador legible y libre: «Luna del día» pasa a «luna-del-dia». */
    fun slug(name: String, taken: Collection<String>): String {
        val s = java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), "-").trim('-').take(32).trim('-').ifEmpty { "agent" }
        val busy = taken.toSet() + "main"; if (s !in busy) return s
        return (2..999).map { "$s-$it" }.first { it !in busy }
    }

    // ---- A quién consulta ----
    private fun strings(a: JSONArray?) = a?.let { l -> (0 until l.length()).map { l.optString(it) }.filter(String::isNotEmpty) }
    private fun entry(cfg: JSONObject, id: String): JSONObject? { val a = cfg.optJSONObject("agents") ?: return null
        return a.optJSONObject("entries")?.optJSONObject(id) ?: a.optJSONArray("list")?.let { l -> (0 until l.length()).mapNotNull { l.optJSONObject(it) }.firstOrNull { it.optString("id") == id } } }
    /** El ajuste general de tu OpenClaw no deja que este agente escriba a otros, se ponga lo que se ponga en él. */
    private fun shut(cfg: JSONObject, id: String): Boolean { val g = cfg.optJSONObject("tools")?.optJSONObject("agentToAgent") ?: return false
        if (g.has("enabled") && !g.optBoolean("enabled", true)) return true
        val l = strings(g.optJSONArray("allow")).orEmpty(); return l.isNotEmpty() && id !in l && l.none { '*' in it } }
    /** «*», todos; «-», nadie; si no, sus identificadores separados por comas. Sin nada puesto, OpenClaw deja escribir a todos. */
    fun read(cfg: JSONObject, id: String): String {
        if (shut(cfg, id)) return NOBODY
        val l = strings(entry(cfg, id)?.optJSONObject("tools")?.optJSONObject("agentToAgent")?.optJSONArray("send"))
        if (l == null) { val v = cfg.optJSONObject("tools")?.optJSONObject("sessions")?.optString("visibility").orEmpty(); return if (v.isEmpty() || v == "all") ALL else NOBODY }
        return if (l.isEmpty()) NOBODY else if (ALL in l) ALL else l.joinToString(",")
    }
    fun name(who: String): String = when (who) { ALL -> tr("A cualquiera"); NOBODY -> tr("A nadie"); else -> who.split(',').joinToString(", ") { id -> Ligera.agents.firstOrNull { it.id == id }?.name?.ifEmpty { id } ?: id } }

    /** Le da permiso para escribir a esos agentes y para encargarles trabajos. [done]: el error, o un aviso si el ajuste general lo impide. */
    fun allow(id: String, who: String, done: (error: String?, blocked: Boolean) -> Unit) = Claw.owner.request("config.get") { r, e ->
        val cfg = r?.let { it.optJSONObject("config") ?: it.optJSONObject("resolved") } ?: return@request done(e?.message.orEmpty(), false)
        val l = JSONArray(if (who == NOBODY) emptyList<String>() else who.split(','))
        val set = JSONObject().put("subagents", JSONObject().put("allowAgents", l)).put("tools", JSONObject().put("agentToAgent", JSONObject().put("send", l)))
        val keyed = cfg.optJSONObject("agents")?.optJSONObject("entries") != null
        val agents = if (keyed) JSONObject().put("entries", JSONObject().put(id, set)) else JSONObject().put("list", JSONArray().put(set.put("id", id)))
        val at = if (keyed) "agents.entries.$id" else "agents.list[]"
        // Acortar una lista hay que decirlo a propósito: si no, OpenClaw no lo acepta.
        val p = JSONObject().put("raw", JSONObject().put("agents", agents).toString()).put("baseHash", r.optString("hash")).put("replacePaths", JSONArray(listOf("$at.subagents.allowAgents", "$at.tools.agentToAgent.send")))
        Claw.owner.request("config.patch", p, 120_000) { ok, x -> if (ok != null) Claw.knowAsks(id, if (shut(cfg, id)) NOBODY else who); done(if (ok != null) null else x?.message.orEmpty(), ok != null && who != NOBODY && shut(cfg, id)) }
    }

    /** Lo que se deja escrito en sus normas: sin esto, un modelo sencillo no sabe esperar la respuesta del otro. */
    fun rules(who: String): String { if (who == NOBODY) return ""
        val l = if (who == ALL) emptyList() else who.split(',')
        return buildString {
            append(OPEN).append("\n## Consulting other agents\n\nThe person may ask you, in a chat or in a phone call, to check something with another agent or to hand a job to one (\"ask X\", \"check it with X\").\n\n")
            append(if (l.isEmpty()) "- You may contact any agent here. Use `agents_list` to see their ids.\n" else "- You may contact only these agents: ${l.joinToString(", ") { "`$it` (${name(it)})" }}.\n")
            append("- To get an answer, use `sessions_send` with its `agentId` and `timeoutSeconds` of at least 120. Without `timeoutSeconds` the answer never reaches you.\n")
            append("- It cannot see this conversation: put everything it needs in `message`.\n")
            append("- For a long job, use `sessions_spawn` with its `agentId` and tell the person you will report back.\n")
            append("- Before you ask, say so in one short sentence. Then give the answer in your own words and say who it comes from. If there is no answer, say that. Never make one up.\n")
            append("- Answer yourself whatever you can. Ask another agent when the person wants it or when the job is clearly theirs.\n").append(CLOSE).append('\n') }
    }
    private fun merge(old: String, block: String): String { val i = old.indexOf(OPEN); val j = old.indexOf(CLOSE)
        val rest = if (i >= 0 && j > i) old.substring(0, i) + old.substring(j + CLOSE.length) else old
        return listOf(rest.trim(), block.trim()).filter { it.isNotEmpty() }.joinToString("\n\n") + "\n" }
    /** [only]: solo si la app ya escribió ahí. Las normas de un agente que no ha creado ella no se tocan. */
    fun write(id: String, who: String, only: Boolean, done: (String?) -> Unit) = Claw.owner.request("agents.files.get", JSONObject().put("agentId", id).put("name", "AGENTS.md")) { r, e ->
        val f = r?.optJSONObject("file"); val old = f?.optString("content").orEmpty()
        if (r == null) return@request done(e?.message.orEmpty())
        if (only && OPEN !in old) return@request done(null)
        val p = JSONObject().put("agentId", id).put("name", "AGENTS.md").put("content", merge(old, rules(who))); f?.optString("hash")?.takeIf { it.isNotEmpty() }?.let { p.put("expectedHash", it) }
        Claw.owner.request("agents.files.set", p) { ok, x -> done(if (ok != null) null else x?.message.orEmpty()) }
    }

    // ---- Cambiar de nombre ----
    private fun edit(id: String, file: String, f: (String) -> String, done: (String?) -> Unit) = Claw.owner.request("agents.files.get", JSONObject().put("agentId", id).put("name", file)) { r, e ->
        val o = r?.optJSONObject("file"); val old = o?.optString("content").orEmpty(); val new = f(old)
        if (r == null) return@request done(e?.message.orEmpty()); if (old.isEmpty() || new == old) return@request done(null)
        val p = JSONObject().put("agentId", id).put("name", file).put("content", new); o?.optString("hash")?.takeIf { it.isNotEmpty() }?.let { p.put("expectedHash", it) }
        Claw.owner.request("agents.files.set", p) { ok, x -> done(if (ok != null) null else x?.message.orEmpty()) }
    }
    /** En OpenClaw, en sus instrucciones y en la lista de los agentes creados aquí que pueden consultarle. Su identificador no cambia. */
    fun rename(id: String, old: String, new: String, done: (String?) -> Unit) = Claw.owner.request("agents.update", JSONObject().put("agentId", id).put("name", new), 120_000) { r, e ->
        if (r == null) return@request done(e?.message.orEmpty())
        val word = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(old) + "(?![\\p{L}\\p{N}])"); val to = Regex.escapeReplacement(new)
        val mates = Prefs.made(Claw.context).filter { m -> m != id && Ligera.agents.any { it.id == m } }
        fun next(i: Int) { val m = mates.getOrNull(i) ?: return done(null); edit(m, "AGENTS.md", { t -> val x = t.indexOf(OPEN); val y = t.indexOf(CLOSE)
            if (x < 0 || y < x) t else t.substring(0, x) + t.substring(x, y).replace("`$id` ($old)", "`$id` ($new)") + t.substring(y) }) { next(i + 1) } }
        edit(id, "SOUL.md", { it.replace(word, to) }) { x -> if (x != null) done(x) else next(0) }
    }

    // ---- Eliminar ----
    /** Los que ha creado esta app y siguen en tu OpenClaw. Los demás no se pueden eliminar desde aquí. */
    fun mine(): List<Ligera.Agent> { val m = Prefs.made(Claw.context); return Ligera.agents.filter { it.id in m } }
    /**
     * OpenClaw lo quita y manda sus archivos a la papelera de su equipo. Si hablabas con él, vuelves al principal.
     * [done]: el error si sigue ahí, o un aviso si ya no está pero le ha quedado algo por limpiar.
     */
    fun delete(id: String, done: (error: String?, left: String?) -> Unit) { val g = Claw.owner
        fun gone(left: String?) { val c = Claw.context; if (Claw.agentId == id) Claw.pickAgent(""); Prefs.dropMade(c, id); Ligera.load(c, g, Claw.mainKey) { done(null, left) } }
        g.request("agents.delete", JSONObject().put("agentId", id).put("deleteFiles", true), 180_000) { r, e -> if (r != null) return@request gone(null)
            val why = e?.message.orEmpty()
            g.request("agents.list") { l, _ -> val a = l?.optJSONArray("agents")
                if (a != null && a.length() > 0 && (0 until a.length()).none { a.optJSONObject(it)?.optString("id") == id }) gone(why) else done(why, null) } }
    }

    // ---- Crear ----
    /**
     * Lo crea, le escribe sus instrucciones y le da permiso para consultar.
     * [done]: su identificador, si se ha llegado a crear, y lo que haya fallado.
     */
    fun create(name: String, prompt: String, model: String, who: String, step: (String) -> Unit, done: (id: String?, error: String?, blocked: Boolean) -> Unit) {
        val g = Claw.owner; step(tr("Creando a %s", name))
        g.request("agents.list") { l, _ ->
            val taken = l?.optJSONArray("agents")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id") } } ?: Ligera.agents.map { it.id }
            val p = JSONObject().put("name", name).put("agentId", slug(name, taken)); if (model.isNotEmpty()) p.put("model", model)
            // Puede tardar: OpenClaw prepara su carpeta y su memoria.
            g.request("agents.create", p, 120_000) { r, e ->
                val id = r?.optString("agentId").orEmpty(); if (id.isEmpty()) return@request done(null, e?.message ?: tr("respuesta vacía"), false)
                step(tr("Escribiendo sus instrucciones"))
                // Con sus instrucciones puestas, OpenClaw se salta la presentación con la que empieza un agente sin configurar.
                g.request("agents.files.set", JSONObject().put("agentId", id).put("name", "SOUL.md").put("content", "# $name\n\n$prompt\n")) { s, x ->
                    if (s == null) return@request done(id, x?.message.orEmpty(), false)
                    write(id, who, false) { w -> if (w != null) return@write done(id, w, false)
                        step(tr("Dándole permiso para consultar")); allow(id, who) { err, blocked -> done(id, err, blocked) } } } } }
    }
}

/**
 * La pantalla para crear un agente contando cómo quieres que sea. [pet]: la mascota que llevará.
 * [back]: la que vuelve a ponerse el agente de ahora, si la nueva se ha añadido solo para este.
 */
class NuevoAgente(private val a: MainActivity, private val s: Ajustes, name: String = "", prompt: String = "", private var pet: String = Prefs.petId(a), private val back: String? = null) {
    private var model = ""; private var who = Agentes.ALL; private var busy = false
    private val d = Dialog(a, R.style.Whole)
    private val title = a.field(tr("Por ejemplo: Luna"), InputType.TYPE_TEXT_FLAG_CAP_WORDS, R.color.container).apply { setText(name); filters = arrayOf(android.text.InputFilter.LengthFilter(30)) }
    private val text = a.field(tr("Por ejemplo: eres un ayudante sencillo para el día a día. Contestas corto y con buen humor. Si algo es de programación, se lo preguntas a mi agente programador."),
        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE, R.color.container).apply { setText(prompt); minLines = 6; maxLines = 14; gravity = android.view.Gravity.TOP; filters = arrayOf(android.text.InputFilter.LengthFilter(8000)) }
    private val brain = a.text("", 14f); private val ask = a.text("", 14f); private val face = a.text("", 14f); private val note = a.text("", 14f)
    private val go = a.main(tr("Crear agente"), h = 56) { create() }
    private fun draw() { brain.text = if (model.isEmpty()) tr("El que tu OpenClaw pone por defecto") else Ligera.nice(model); ask.text = Agentes.name(who); face.text = Pets.name(a, pet); go.isEnabled = !busy }

    fun show() {
        fun part(label: String, v: View) = a.column(a.text(label, 14f, R.color.on, true).apply { setPadding(a.dp(4), 0, a.dp(4), 0) }, v, gap = 6)
        note.text = tr("Se crea en tu OpenClaw con sus propias instrucciones y su propia memoria, y pasas a hablar con él en esta app. Los demás siguen igual y puedes volver a ellos en Ajustes, en Agente.")
        note.setPadding(a.dp(4), 0, a.dp(4), 0)
        val rows = a.group(a.item(tr("Modelo"), brain, R.drawable.i_gear) { if (!busy) models() }, a.item(tr("A quién puede consultar"), ask, R.drawable.i_speak) { if (!busy) s.consults(tr("A quién puede consultar"), "", who) { who = it; draw() } },
            a.item(tr("Mascota"), face, R.drawable.i_paw) { if (!busy) { val l = Pets.all(a); a.choose(tr("Mascota"), l.map { Pets.name(a, it) }, l.indexOf(pet)) { pet = l[it]; draw() } } })
        val body = a.column(part(tr("Nombre"), title), part(tr("Cómo es y qué hace"), text), rows, note, gap = 16).apply { setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(16)); isFocusableInTouchMode = true }
        val head = a.row(a.iconButton(R.drawable.i_back, tr("Cancelar")) { if (!busy) d.dismiss() }, a.text(tr("Agente nuevo"), 24f, R.color.on, true).apply { isAccessibilityHeading = true }.weight(), gap = 4).apply { setPadding(a.dp(4), a.dp(10), a.dp(16), a.dp(6)) }
        val foot = a.column(go.apply { layoutParams = LinearLayout.LayoutParams(MATCH, a.dp(56)) }).apply { setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(16)) }
        d.setContentView(a.column(head, android.widget.ScrollView(a).apply { addView(body) }.also { it.layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f) }, foot).apply { fitsSystemWindows = true; setBackgroundColor(a.getColor(R.color.surface)) })
        d.window?.setLayout(MATCH, MATCH); @Suppress("DEPRECATION") d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE); draw(); d.show()
    }
    private fun models() { if (Ligera.every.isEmpty()) return a.toast(tr("Aún no he podido preguntar a tu OpenClaw."))
        val l = (listOf("") + listOf(model) + Ligera.models + Ligera.main).distinct()
        a.choose(tr("Modelo"), l.map { if (it.isEmpty()) tr("El que tu OpenClaw pone por defecto") else Ligera.nice(it) }, l.indexOf(model), tr("Para el día a día basta con uno ligero: contesta antes y gasta menos.")) { model = l[it]; draw() } }
    private fun create() {
        val n = title.text.toString().replace(Regex("\\s+"), " ").trim(); val p = text.text.toString().trim()
        if (n.isEmpty()) return a.toast(tr("Ponle un nombre.")); if (p.isEmpty()) return a.toast(tr("Cuéntale cómo es y qué hace."))
        if (Ligera.agents.any { it.name.equals(n, true) }) return a.toast(tr("Ya tienes un agente que se llama así."))
        s.withOwner(tr("Crear un agente")) { end -> busy = true; d.setCancelable(false); draw()
            Agentes.create(n, p, model, who, { t -> go.text = t }) { id, e, blocked -> end(); busy = false; d.setCancelable(true); go.text = tr("Crear agente"); if (a.isDestroyed) return@create; draw()
                if (id == null) return@create a.toast(tr("Tu OpenClaw no lo ha creado: %s", e))
                // Empieza sin instrucciones de llamada, aunque antes hubiera otro con el mismo identificador.
                Prefs.setHow(a, id, ""); Prefs.setLightHow(a, id, ""); Prefs.addMade(a, id); Prefs.setPetFor(a, id, pet)
                back?.let { if (it in Pets.all(a)) Pets.use(a, it) }
                d.dismiss(); if (Claw.call == null) Claw.pickAgent(id); s.redraw()
                a.dialog(tr("%s ya está en tu OpenClaw", n)).setMessage(when { e != null -> tr("Está creado, pero no he podido terminar de configurarlo: %s", e); blocked -> tr("Ya hablas con él. Para que consulte a otros agentes, antes hay que permitirlo en los ajustes generales de tu OpenClaw (tools.agentToAgent).")
                    who == Agentes.NOBODY -> tr("Ya hablas con él en la app."); else -> tr("Ya hablas con él en la app. En el chat o en una llamada puedes decirle que consulte a otro agente por su nombre.") }).setPositiveButton(tr("Entendido"), null).show() } }
    }
}
