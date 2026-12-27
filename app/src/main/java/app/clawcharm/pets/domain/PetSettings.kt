package app.clawcharm.pets.domain

import app.clawcharm.shared.storage.Store

/** Lo que cada mascota puede tener a su manera. La primera clave de cada grupo dice si lo tiene. */
enum class Part(vararg val keys: String) {
    AGENT("agent"), LIGHT("light", "lightwas"), VOICE("via", "voiceid", "voicefor"), SPEECH("voicemodel"), THINK("think"),
    PASS("pass"), TALK("talklang"), HOW("how"), FAST("lighthow"), GREET("greet")
}

/** Para quién es un cambio. */
enum class To {
    /** Donde esté puesto ahora: en la mascota o en la general. */
    HERE,
    /** Solo la mascota que llevas. */
    PET,
    /** La general, y la que llevas deja de tener lo suyo. */
    ALL,
    /** Solo la general. */
    GENERAL
}

/**
 * La configuración general y la de cada mascota: manda lo suyo, y lo que no ha cambiado sale de la general.
 * Lo de una mascota se guarda como «clave@mascota»; lo general, con la clave sola.
 */
class PetSettings(
    private val s: Store, private val roster: PetRoster,
    /** El agente con el que se habla ahora; solo hace falta antes de [migrate]. */
    private val agentNow: () -> String,
    /** El servicio que pone la voz en las llamadas. */
    private val voiceService: () -> String,
) {
    private val plain = ThreadLocal<Boolean>()
    /** Lo que se lea dentro es lo de la general, lleves la mascota que lleves. Solo en este hilo. */
    fun <T> general(f: () -> T): T { val was = plain.get(); plain.set(true); try { return f() } finally { plain.set(was) } }
    val isGeneral get() = plain.get() == true

    // ---- Leer y guardar ----
    private fun key(k: String, pet: String = roster.current()) = "$k@$pet"
    /** La mascota que llevas tiene eso a su manera. */
    fun own(x: Part) = !isGeneral && key(x.keys[0]) in s
    private fun get(x: Part, i: Int = 0) = s.text(if (own(x)) key(x.keys[i]) else x.keys[i])
    private fun put(x: Part, to: To, vararg v: String) {
        val mine = to == To.PET || to == To.HERE && own(x)
        val clear = if (to == To.ALL) x.keys.map { key(it) to null } else emptyList()
        s.put(*(clear + v.mapIndexed { i, t -> (if (mine) key(x.keys[i]) else x.keys[i]) to t }).toTypedArray())
    }
    /** Vuelve a usar la general. */
    fun drop(x: Part) = s.put(*x.keys.map { key(it) to null }.toTypedArray())

    /** Vacío: el principal de tu OpenClaw. */
    fun agent() = get(Part.AGENT)
    fun setAgent(id: String, to: To = To.HERE) {
        put(Part.AGENT, to, id)
        if (to != To.PET || id.isEmpty()) return
        // Instrucciones de antes, de cuando las guardaba cada agente y ninguna mascota lo llevaba.
        for (k in WORDS) s.text("${k}_$id").takeIf { it.isNotEmpty() && key(k) !in s }?.let { s.put(key(k) to it, "${k}_$id" to null) }
    }
    /** Modelo para la charla: vacío, el que elija la app; «-», siempre tu agente. */
    fun light() = get(Part.LIGHT)
    /** El modelo de la charla que había antes de hablar directo con tu agente. */
    fun lightWas() = get(Part.LIGHT, 1)
    fun setLight(v: String, to: To = To.HERE, was: String = lightWas()) = put(Part.LIGHT, to, v, was)
    /** Tu frase al pasar un encargo; vacía, la de siempre. */
    fun pass() = get(Part.PASS)
    fun setPass(v: String, to: To = To.HERE) = put(Part.PASS, to, v)
    /** El saludo al contestar: vacío, el de siempre. */
    fun greet() = get(Part.GREET)
    fun setGreet(v: String, to: To = To.HERE) = put(Part.GREET, to, v)
    /** Cuánto piensa tu agente en las llamadas. */
    fun think() = get(Part.THINK)
    fun setThink(v: String, to: To = To.HERE) = put(Part.THINK, to, v)
    fun voiceModel() = get(Part.SPEECH)
    fun setVoiceModel(v: String, to: To = To.HERE) = put(Part.SPEECH, to, v)
    /** Idioma de la llamada: vacío, el de la app. */
    fun talkLang() = get(Part.TALK)
    fun setTalkLang(v: String, to: To = To.HERE) = put(Part.TALK, to, v)
    /** De qué ajuste de tu OpenClaw sale la voz: vacío, automático; «talk» o «tts». */
    fun voiceVia() = get(Part.VOICE)
    /** La voz concreta, solo con «talk». */
    fun voiceId() = get(Part.VOICE, 1)
    /** El servicio en el que elegiste esa voz. */
    fun voiceFor() = get(Part.VOICE, 2)
    fun setVoice(via: String, id: String, to: To = To.HERE) = put(Part.VOICE, to, via, id, if (id.isEmpty()) "" else voiceService())
    /** Instrucciones para las llamadas, con tus palabras: las de tu agente y las del modelo rápido que habla por él. */
    fun how() = words(Part.HOW)
    fun setHow(v: String, to: To = To.HERE) = put(Part.HOW, to, v.trim().take(HOW_MAX))
    fun lightHow() = words(Part.FAST)
    fun setLightHow(v: String, to: To = To.HERE) = put(Part.FAST, to, v.trim().take(HOW_MAX))
    private fun words(x: Part) = if (migrated) get(x) else before(x.keys[0], agentNow())

    // ---- El agente de cada mascota ----
    /** El agente que esa mascota tiene para ella; null si usa el de la general. */
    fun petAgent(pet: String): String? = key("agent", pet).let { if (it in s) s.text(it) else null }
    /** Un agente recién creado para esa mascota, que empieza sin instrucciones de llamada. */
    fun give(pet: String, id: String) = s.put(key("agent", pet) to id, key("how", pet) to "", key("lighthow", pet) to "")
    /** Lo usan también otras mascotas o la general. */
    fun shared(id: String, pet: String) = s.text("agent") == id || roster.all().any { it != pet && petAgent(it) == id }
    /** Ese agente ya no existe: quien lo tuviera vuelve al de la general, y la general al principal. */
    fun unlink(id: String) {
        s.put(*s.all.filter { (k, v) -> k.startsWith("agent@") && v == id }.keys.map { it to null }.toTypedArray())
        if (s.text("agent") == id) s.put("agent" to "")
    }
    /** La mascota se borra, y con ella lo que tuviera a su manera. */
    fun forget(pet: String) = s.put(*s.all.keys.filter { it.endsWith("@$pet") }.map { it to null }.toTypedArray())

    // ---- De antes ----
    private val migrated get() = s.yes("perpet")
    private fun before(k: String, agent: String) = if ("${k}_$agent" in s) s.text("${k}_$agent") else s.text("style")
    /**
     * Antes lo tenía cada agente y todo lo demás era común: eso pasa a la general, y cada mascota se queda con el agente que la llevaba.
     * [ids]: los agentes que hay; [main]: el principal; [made]: los creados desde la app.
     */
    fun migrate(ids: List<String>, main: String, made: Set<String>) {
        if (migrated) return
        val now = s.text("agent").ifEmpty { main }
        val pet = roster.current(); val pets = roster.all()
        val out = LinkedHashMap<String, Any?>()
        fun give(p: String, id: String) { out[key("agent", p)] = id; for (k in WORDS) { out[key(k, p)] = before(k, id); out["${k}_$id"] = null } }
        // El que creaste para tu mascota es suyo: la general se queda con el principal.
        val base = if (now != main && now in made) main else now
        val done = hashSetOf(pet)
        if (base != now) { give(pet, now); out["agent"] = ""; if ("petfor_$base" in s) done += s.text("petfor_$base") }
        for (k in WORDS) { out[k] = before(k, base); out["${k}_$base"] = null }
        for (id in ids) if (id != now && id != base && "petfor_$id" in s) s.text("petfor_$id").let { if (it in pets && done.add(it)) give(it, id) }
        s.all.keys.filter { it.startsWith("petfor_") }.forEach { out[it] = null }
        out["style"] = null; out["perpet"] = true
        s.put(*out.toList().toTypedArray())
    }

    companion object { const val HOW_MAX = 1000; private val WORDS = listOf("how", "lighthow") }
}
