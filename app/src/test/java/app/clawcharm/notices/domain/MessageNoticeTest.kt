package app.clawcharm.notices.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageNoticeTest {
    @Test fun `avisa de otras conversaciones del mismo agente, no de sus tareas internas`() {
        assertTrue(MessageNotice.otherChat("agent:main:telegram:direct:123", "main"))
        assertTrue(MessageNotice.otherChat("agent:main:dashboard:abc", "main"))
        assertFalse(MessageNotice.otherChat("agent:otro:main", "main"))
        assertFalse(MessageNotice.otherChat("agent:main:subagent:x", "main"))
        assertFalse(MessageNotice.otherChat("agent:main:cron:diario", "main"))
        assertFalse(MessageNotice.otherChat("agent:main:hook:gmail", "main"))
        assertFalse(MessageNotice.otherChat("main", "main"))
        assertFalse(MessageNotice.otherChat("agent:main:main", ""))
    }
    @Test fun `no avisa de lo que contesta en grupos y canales`() {
        assertFalse(MessageNotice.otherChat("agent:main:telegram:group:-100123:topic:42", "main"))
        assertFalse(MessageNotice.otherChat("agent:main:whatsapp:group:120363@g.us", "main"))
        assertFalse(MessageNotice.otherChat("agent:main:discord:channel:123:thread:9", "main"))
    }
    @Test fun `dice por qué app va cada conversación`() {
        assertEquals("Telegram", MessageNotice.appOf("agent:main:telegram:direct:123"))
        assertEquals("WhatsApp", MessageNotice.appOf("agent:main:whatsapp:direct:+34"))
        assertEquals("", MessageNotice.appOf("agent:main:dashboard:abc")); assertEquals("", MessageNotice.appOf("main"))
    }
    @Test fun `lo de otra conversación avisa aunque tengas la app abierta o estés en una llamada`() {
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
