package app.clawcharm.notices.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageNoticeTest {
    @Test fun `sabe de qué agente es una conversación`() { assertEquals("luna", MessageNotice.agentOf("agent:luna:clawcharm:direct:owner")); assertEquals("", MessageNotice.agentOf("main")) }
    @Test fun `el aviso no lleva las marcas del formato`() {
        assertEquals("Todavía no. Innovación ya tiene 3 * 4 fotos", MessageNotice.plain("Todavía no. **Innovación** ya tiene 3 * 4 fotos"))
        assertEquals("Hoy\n• pan\n• usa ls -la", MessageNotice.plain("## Hoy\n- pan\n* usa `ls -la`"))
    }
    @Test fun `lo de otro de tus agentes avisa aunque tengas la app abierta o estés en una llamada`() {
        assertTrue(MessageNotice.wanted(alerts = true, here = false, chatOpen = true, appOpen = true, inCall = true, mine = false, petShown = true))
        assertFalse(MessageNotice.wanted(alerts = false, here = false, chatOpen = false, appOpen = false, inCall = false, mine = false, petShown = false))
    }
    @Test fun `solo avisa si lo permites y no lo estás viendo`() {
        assertTrue(MessageNotice.wanted(alerts = true, here = true, chatOpen = false, appOpen = false, inCall = false, mine = false, petShown = true))
        assertFalse(MessageNotice.wanted(alerts = false, here = true, chatOpen = false, appOpen = false, inCall = false, mine = false, petShown = false))
        assertFalse(MessageNotice.wanted(alerts = true, here = true, chatOpen = true, appOpen = false, inCall = false, mine = false, petShown = false))
        assertFalse(MessageNotice.wanted(alerts = true, here = true, chatOpen = false, appOpen = true, inCall = false, mine = false, petShown = false))
        assertFalse(MessageNotice.wanted(alerts = true, here = true, chatOpen = false, appOpen = false, inCall = true, mine = false, petShown = false))
        assertFalse(MessageNotice.wanted(alerts = true, here = true, chatOpen = false, appOpen = false, inCall = false, mine = true, petShown = true))
        assertTrue(MessageNotice.wanted(alerts = true, here = true, chatOpen = false, appOpen = false, inCall = false, mine = true, petShown = false))
    }
    @Test fun `con huella en el chat no enseña el texto, salvo que lo elijas`() {
        assertFalse(MessageNotice.showsText(chatAsksLock = true, chosen = false))
        assertTrue(MessageNotice.showsText(chatAsksLock = true, chosen = true))
        assertTrue(MessageNotice.showsText(chatAsksLock = false, chosen = false))
    }
}
