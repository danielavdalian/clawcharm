package app.clawcharm.notices.domain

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
    @Test fun `solo avisa si lo permites y no lo estás viendo`() {
        assertTrue(MessageNotice.wanted(alerts = true, chatOpen = false, appOpen = false, inCall = false, mine = false, petShown = true))
        assertFalse(MessageNotice.wanted(alerts = false, chatOpen = false, appOpen = false, inCall = false, mine = false, petShown = false))
        assertFalse(MessageNotice.wanted(alerts = true, chatOpen = true, appOpen = false, inCall = false, mine = false, petShown = false))
        assertFalse(MessageNotice.wanted(alerts = true, chatOpen = false, appOpen = true, inCall = false, mine = false, petShown = false))
        assertFalse(MessageNotice.wanted(alerts = true, chatOpen = false, appOpen = false, inCall = true, mine = false, petShown = false))
        assertFalse(MessageNotice.wanted(alerts = true, chatOpen = false, appOpen = false, inCall = false, mine = true, petShown = true))
        assertTrue(MessageNotice.wanted(alerts = true, chatOpen = false, appOpen = false, inCall = false, mine = true, petShown = false))
    }
    @Test fun `con huella en el chat no enseña el texto`() {
        assertFalse(MessageNotice.showsText(chatAsksLock = true))
        assertTrue(MessageNotice.showsText(chatAsksLock = false))
    }
}
