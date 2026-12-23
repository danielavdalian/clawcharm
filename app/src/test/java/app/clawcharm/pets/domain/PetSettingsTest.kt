package app.clawcharm.pets.domain

import app.clawcharm.Pets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PetSettingsTest {
    private val on = "perpet" to true

    @Test fun `manda lo de la mascota y lo que no ha cambiado sale de la general`() {
        val p = Pets(on, "how" to "breve", "think" to "low", "how@p1" to "de usted", "petid" to "p1"); val s = p.settings
        assertEquals("de usted", s.how()); assertEquals("low", s.think()); assertTrue(s.own(Part.HOW)); assertFalse(s.own(Part.THINK))
        assertEquals("breve", s.general { s.how() })
        p.roster.choose("p2"); assertEquals("breve", s.how())
    }
    @Test fun `un cambio va para quien se diga`() {
        val p = Pets(on, "petid" to "p1"); val s = p.settings
        s.setHow("a", To.PET); assertEquals("a", p.store.text("how@p1")); assertFalse("how" in p.store)
        s.setHow("b"); assertEquals("b", s.how()); assertFalse("how" in p.store)     // donde ya estaba: en la mascota
        s.setHow("c", To.GENERAL); assertEquals("b", s.how()); assertEquals("c", s.general { s.how() })
        s.setHow("d", To.ALL); assertEquals("d", s.how()); assertFalse(s.own(Part.HOW))
        s.setThink("low"); assertEquals("low", p.store.text("think"))                 // no tiene lo suyo: en la general
    }
    @Test fun `volver a la general borra todo lo de ese grupo`() {
        val p = Pets(on, "petid" to "p1"); val s = p.settings; s.setVoice("talk", "V1", To.PET)
        assertEquals(listOf("talk", "V1", "elevenlabs"), listOf(s.voiceVia(), s.voiceId(), s.voiceFor()))
        s.drop(Part.VOICE); assertTrue(p.store.all.keys.none { it.endsWith("@p1") })
    }
    @Test fun `las instrucciones tienen un límite`() { val s = Pets(on).settings; s.setHow(" " + "x".repeat(3000)); assertEquals(PetSettings.HOW_MAX, s.how().length) }

    // ---- El agente de cada mascota ----
    @Test fun `un agente recién creado empieza sin instrucciones de llamada`() {
        val p = Pets(on, "how" to "breve", "petid" to "p1"); p.settings.give("p1", "luna"); assertEquals("luna", p.settings.agent()); assertEquals("", p.settings.how()) }
    @Test fun `sabe si un agente lo usa alguien más`() {
        val p = Pets(on, "agent@p1" to "luna", "agent@p2" to "sol", "agent" to "sol"); assertFalse(p.settings.shared("luna", "p1")); assertTrue(p.settings.shared("sol", "p2"))
        p.settings.give("p2", "luna"); assertTrue(p.settings.shared("luna", "p1"))
    }
    @Test fun `si un agente desaparece, quien lo tuviera vuelve al de la general`() {
        val p = Pets(on, "agent@p1" to "luna", "agent" to "luna", "petid" to "p1"); p.settings.unlink("luna"); assertEquals("", p.settings.agent()); assertEquals(null, p.settings.petAgent("p1")) }
    @Test fun `al borrar una mascota se va lo suyo y nada más`() {
        val p = Pets(on, "how@p1" to "a", "how@p2" to "b", "how" to "c"); p.settings.forget("p1"); assertEquals(setOf("perpet", "how@p2", "how"), p.store.all.keys) }

    // ---- De la 3.7 o anterior ----
    @Test fun `la mascota que llevaba un agente se lo queda con sus instrucciones`() {
        val p = Pets("petid" to "", "petfor_ingeniero" to "p1", "how_main" to "breve", "how_ingeniero" to "técnico", "lighthow_main" to "rápido", ids = listOf("p1"))
        p.settings.migrate(listOf("main", "ingeniero"), "main", emptySet()); val s = p.store
        assertEquals("ingeniero", s.text("agent@p1")); assertEquals("breve", s.text("how")); assertEquals("técnico", s.text("how@p1"))
        assertEquals("rápido", s.text("lighthow")); assertTrue("lighthow@p1" in s); assertEquals("", s.text("lighthow@p1"))
        assertTrue(s.yes("perpet")); assertTrue(s.all.keys.none { it.startsWith("petfor_") || it.startsWith("how_") || it.startsWith("lighthow_") })
    }
    @Test fun `el agente creado para la langosta es suyo y la general se queda con el principal`() {
        val p = Pets("agent" to "ingeniero", "petid" to "", "how_main" to "breve"); p.settings.migrate(listOf("main", "ingeniero"), "main", setOf("ingeniero")); val s = p.store
        assertEquals("ingeniero", s.text("agent@")); assertEquals("", s.text("agent")); assertEquals("breve", s.text("how")); assertTrue("how@" in s); assertEquals("", s.text("how@"))
    }
    @Test fun `solo se pasa una vez`() { val p = Pets(on, "how" to "x", "how_main" to "y"); p.settings.migrate(listOf("main"), "main", emptySet()); assertEquals("x", p.settings.how()) }
    @Test fun `antes de pasar, valen las instrucciones del agente de ahora`() { assertEquals("mías", Pets("how_luna" to "mías", agentNow = "luna").settings.how()); assertEquals("de antes", Pets("style" to "de antes").settings.how()) }
}

class PetRosterTest {
    @Test fun `el nombre se guarda limpio y el de siempre no cuenta como puesto`() {
        val r = Pets().roster; r.rename("p1", "  Luna   llena  "); assertEquals("Luna llena", r.name("p1")); r.rename("p1", "x".repeat(60)); assertEquals(PetRoster.NAME_MAX, r.name("p1").length)
        r.rename(PetRoster.LOBSTER, "Langosta"); assertEquals("", r.given(PetRoster.LOBSTER)); assertEquals("Langosta", r.name(PetRoster.LOBSTER))
    }
    @Test fun `la langosta siempre está, la primera`() { val r = Pets().roster; r.remove("p1"); r.add("p9", "Nueva"); assertEquals(listOf("", "p2", "p9"), r.all()); assertTrue(r.has("")); assertFalse(r.has("p1")) }
}
