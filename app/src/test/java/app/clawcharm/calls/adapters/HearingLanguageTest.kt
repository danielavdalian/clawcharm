package app.clawcharm.calls.adapters

import app.clawcharm.FakeTimer
import app.clawcharm.FakeWires
import app.clawcharm.Pets
import app.clawcharm.calls.adapters.openclaw.HearingLanguage
import app.clawcharm.calls.domain.CallSettings
import app.clawcharm.calls.domain.OwnVoice
import app.clawcharm.calls.domain.Voices
import app.clawcharm.calls.ports.OwnVoices
import app.clawcharm.shared.openclaw.ConfigChange
import app.clawcharm.shared.openclaw.GwError
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decirle a tu OpenClaw en qué idioma hablas: qué lee, qué toca y qué cuenta si algo sale mal. */
class HearingLanguageTest {
    private val timer = FakeTimer(); private val net = FakeWires(); private val pets = Pets("perpet" to true); private var tells = 0
    private val voices = Voices(pets.settings, CallSettings(pets.store), object : OwnVoices { override fun known(agent: String) = true; override fun of(agent: String): OwnVoice? = null; override fun save(agent: String, voice: OwnVoice?) {} }) { "main" }
    private val hearing = HearingLanguage(voices, ConfigChange(net, timer)) { tells++ }
    private fun cfg(providers: String) = JSONObject("{plugins:{entries:{'voice-call':{config:{streaming:{providers:$providers}}}}}}")

    /** Un OpenClaw que mezcla lo que se le manda como el de verdad: null borra la clave. */
    private inner class Box(var config: JSONObject) { var hash = 1; var says: GwError? = null; var down = 0; var saves = true
        init {
            net.owner.answers["config.get"] = { if (down > 0) { down--; GwError("CLOSED", "cortado", null, null) } else JSONObject().put("hash", "h$hash").put("config", JSONObject(config.toString())) }
            net.owner.answers["config.patch"] = { p -> if (p.getString("baseHash") != "h$hash") GwError("INVALID_REQUEST", "config changed since last load", null, null) else { if (saves) { hash++; merge(config, JSONObject(p.getString("raw"))) }; says ?: JSONObject() } }
        }
        private fun merge(into: JSONObject, from: JSONObject) { for (k in from.keys()) { val v = from.get(k); if (v == JSONObject.NULL) into.remove(k) else if (v is JSONObject) merge(into.optJSONObject(k) ?: JSONObject().also { into.put(k, it) }, v) else into.put(k, v) } }
        val providers get() = config.getJSONObject("plugins").getJSONObject("entries").getJSONObject("voice-call").getJSONObject("config").getJSONObject("streaming").getJSONObject("providers").toString() }
    private fun tell(service: String, code: String?): List<String?> { val said = ArrayList<String?>(); hearing.tell(service, code) { said += it }; timer.run(60_000); return said }

    @Test fun `se lee como lo hace OpenClaw`() {
        hearing.know(JSONObject()); assertEquals("", voices.tongues!!["elevenlabs"]); assertEquals(null, voices.tongues!!["mistral"]); assertEquals(1, tells); hearing.know(JSONObject()); assertEquals(1, tells)
        fun of(p: String, id: String) = HearingLanguage.read(cfg(p))[id]
        assertEquals("fr", of("{elevenlabs:{languageCode:'fr',language:'es'}}", "elevenlabs")); assertEquals("es", of("{elevenlabs:{language:'es'}}", "elevenlabs")); assertEquals("de-CH", of("{deepgram:{language:'de-CH'}}", "deepgram"))
        assertEquals("", of("{elevenlabs:{languageCode:' '}}", "elevenlabs")); assertEquals(Voices.AUTO, of("{xai:{language:'\${IDIOMA}'}}", "xai"))
    }
    @Test fun `solo cambia el idioma de ese servicio, en el que sea`() {
        val b = Box(cfg("{elevenlabs:{apiKey:'x',modelId:'m'},openai:{model:'o'}}")); assertEquals(listOf(null), tell("elevenlabs", "pt")); assertEquals("pt", voices.tongues!!["elevenlabs"])
        assertTrue(JSONObject(b.providers).similar(JSONObject("{elevenlabs:{apiKey:'x',modelId:'m',languageCode:'pt'},openai:{model:'o'}}")))
        tell("openai", "it"); assertEquals("it", voices.tongues!!["openai"]); assertEquals(listOf(null), tell("elevenlabs", null)); assertEquals("", voices.tongues!!["elevenlabs"])
        assertTrue(JSONObject(b.providers).similar(JSONObject("{elevenlabs:{apiKey:'x',modelId:'m'},openai:{model:'o',language:'it'}}")))
        val n = net.owner.all("config.patch").size; tell("openai", "it"); assertEquals(n, net.owner.all("config.patch").size)
    }
    @Test fun `si dice que ha fallado pero está puesto, vale`() { val b = Box(JSONObject()); b.says = GwError("UNAVAILABLE", "persisted but was not applied", null, null); assertEquals(listOf(null), tell("elevenlabs", "de")); assertEquals("de", voices.tongues!!["elevenlabs"]) }
    @Test fun `si se reinicia espera a que vuelva, y si no vuelve no lo da por hecho`() {
        val b = Box(JSONObject()); net.owner.answers["config.patch"].let { was -> net.owner.answers["config.patch"] = { p -> b.down = 12; was!!(p) } }; assertEquals(listOf(null), tell("elevenlabs", "es"))
        net.owner.answers["config.patch"].let { was -> net.owner.answers["config.patch"] = { p -> val r = was!!(p); b.down = 99; r } }; assertEquals(listOf(""), tell("elevenlabs", "fr"))
    }
    @Test fun `si no lo cambia, dice por qué y se queda como estaba`() { val b = Box(cfg("{elevenlabs:{languageCode:'it'}}")); b.saves = false; b.says = GwError("INVALID_REQUEST", "no", null, null); assertEquals(listOf("no"), tell("elevenlabs", "es")); assertEquals("it", voices.tongues!!["elevenlabs"])
        net.owner.on = false; assertEquals(1, tell("elevenlabs", "es").size) }
}
