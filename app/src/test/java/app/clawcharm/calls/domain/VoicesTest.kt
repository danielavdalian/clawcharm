package app.clawcharm.calls.domain

import app.clawcharm.Pets
import app.clawcharm.calls.ports.OwnVoices
import app.clawcharm.shared.language.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicesTest {
    private fun s(id: String) = VoiceService(id, id, emptyList())
    private fun voices(own: OwnVoice? = null, talk: String = "openai", tts: String = "openai", vararg settings: Pair<String, Any?>): Voices { val p = Pets("perpet" to true, *settings)
        return Voices(p.settings, CallSettings(p.store), object : OwnVoices { override fun known(agent: String) = true; override fun of(agent: String) = own; override fun save(agent: String, voice: OwnVoice?) {} }) { "main" }
            .also { it.known = true; it.talk = talk; it.tts = tts; it.talkServices = listOf(s("openai"), s("elevenlabs")); it.models = listOf("eleven_flash_v2_5", "eleven_v3") } }
    private fun own(from: String, service: String = "elevenlabs") = OwnVoice("main", service, "V1", emptyMap(), from)

    @Test fun `ElevenLabs gana aunque esté solo en la voz general`() { val v = voices(tts = "elevenlabs"); assertTrue(v.isTts); assertEquals("elevenlabs", v.by); assertEquals("elevenlabs", v.base) }
    @Test fun `la voz de tu agente se usa si las llamadas van por su servicio`() { val v = voices(own(OwnVoice.AGENT), talk = "elevenlabs"); assertEquals("V1", v.mine?.id); assertFalse(v.isTts); assertEquals(null, v.blocked) }
    @Test fun `si van por otro, se sabe que está bloqueada`() { val v = voices(own(OwnVoice.AGENT)); assertEquals(null, v.mine); assertEquals("V1", v.blocked?.id) }
    @Test fun `una voz elegida en otro servicio no se pide`() { val v = voices(settings = arrayOf("via" to "talk", "voiceid" to "X", "voicefor" to "elevenlabs")); assertEquals("", v.id); assertEquals("", v.via) }
    @Test fun `solo se ofrece activar los audios si se sabe que no puede mandarlos`() {
        val v = voices(); assertFalse(v.mute)
        v.aloud = "off"; v.speaks = true; assertTrue(v.mute); v.aloud = "inbound"; assertFalse(v.mute); v.aloud = "tagged"; assertFalse(v.mute)
        v.speaks = false; assertTrue(v.mute); v.reset(); assertFalse(v.mute)
    }
    @Test fun `quién escucha`() {
        val v = voices(); assertEquals(null, v.ears()); v.listeners = listOf(s("openai"), s("elevenlabs")); assertEquals("elevenlabs", v.ears())
        assertEquals("openai", voices(settings = arrayOf("ears" to "openai")).also { it.listeners = v.listeners }.ears()); assertEquals(null, voices(settings = arrayOf("ears" to "phone")).also { it.listeners = v.listeners }.ears())
    }
    private fun speaking(code: String, f: () -> Unit) { Language.use("es", code, emptyList()) { emptyMap() }; try { f() } finally { Language.use("es", "", emptyList()) { emptyMap() } } }
    @Test fun `se sabe si quien escucha espera tu idioma, sea cual sea`() {
        val v = voices(); v.listeners = listOf(s("elevenlabs")); assertEquals(null, v.tongue("elevenlabs"))
        for (code in Language.CODES) speaking(code) {
            v.tongues = mapOf("elevenlabs" to ""); assertEquals(code, Voices.Tongue.GUESSES, v.tongue("elevenlabs")); assertEquals("elevenlabs", v.ears())
            for (same in listOf(code, "$code-XX", code.uppercase(), java.util.Locale(code).isO3Language, "auto", "multi")) { v.tongues = mapOf("elevenlabs" to same); assertEquals(same, Voices.Tongue.KNOWS, v.tongue("elevenlabs")) }
            v.tongues = mapOf("elevenlabs" to Language.CODES.first { it != code }); assertEquals(code, Voices.Tongue.OTHER, v.tongue("elevenlabs"))
        }
        assertEquals(null, v.tongue("mistral")); assertEquals(null, v.tongue(null)); v.reset(); assertEquals(null, v.tongues)
    }
    @Test fun `un idioma que la app no tiene es cosa tuya, y te sigue escuchando el mismo`() { try {
        fun of(phone: String, pin: String) = voices().also { Language.use("", "", listOf(java.util.Locale.forLanguageTag(phone))) { emptyMap() }; it.listeners = listOf(s("elevenlabs")); it.tongues = mapOf("elevenlabs" to pin) }
        for ((phone, pin) in listOf("es-ES" to "ca", "ja-JP" to "ja", "en-US" to "ru", "ja-JP" to "fr")) { val v = of(phone, pin); assertEquals(pin, Voices.Tongue.KNOWS, v.tongue("elevenlabs")); assertEquals("elevenlabs", v.ears()); assertTrue(v.apart("elevenlabs")) }
        val fr = of("es-ES", "fr"); assertEquals(Voices.Tongue.OTHER, fr.tongue("elevenlabs")); assertEquals(null, fr.ears())
        for (pin in listOf("", "es", "es-MX", "spa")) { val v = of("es-ES", pin); assertFalse(pin, v.apart("elevenlabs")); assertEquals("elevenlabs", v.ears()) }; assertFalse(of("es-ES", "").apart(null))
    } finally { Language.use("es", "", emptyList()) { emptyMap() } } }
    @Test fun `si espera otro idioma te escucha otro, o el móvil, salvo que lo hayas elegido tú`() = speaking("fr") {
        val v = voices(); v.listeners = listOf(s("elevenlabs")); v.tongues = mapOf("elevenlabs" to "es", "openai" to ""); assertEquals(null, v.ears()); assertEquals("elevenlabs", v.hearer?.id)
        v.listeners = listOf(s("openai"), s("elevenlabs")); assertEquals("openai", v.ears()); assertEquals("elevenlabs", v.hearer?.id)
        val mine = voices(settings = arrayOf("ears" to "elevenlabs")); mine.listeners = v.listeners; mine.tongues = v.tongues; assertEquals("elevenlabs", mine.ears())
        assertEquals(null, voices(settings = arrayOf("ears" to "phone")).also { it.listeners = v.listeners }.hearer)
    }
    @Test fun `el modelo de voz rápido es el de siempre en ElevenLabs`() { assertEquals("eleven_flash_v2_5", voices(talk = "elevenlabs").model); assertEquals("", voices().model); assertEquals("Flash v2.5", Voices.nice("eleven_flash_v2_5")) }
}
