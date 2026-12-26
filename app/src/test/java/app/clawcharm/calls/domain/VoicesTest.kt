package app.clawcharm.calls.domain

import app.clawcharm.Pets
import app.clawcharm.calls.ports.OwnVoices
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
    @Test fun `el modelo de voz rápido es el de siempre en ElevenLabs`() { assertEquals("eleven_flash_v2_5", voices(talk = "elevenlabs").model); assertEquals("", voices().model); assertEquals("Flash v2.5", Voices.nice("eleven_flash_v2_5")) }
}
