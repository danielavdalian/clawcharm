package app.clawcharm.lock

import app.clawcharm.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockSettingsTest {
    @Test fun `de fábrica el chat pide la huella y los avisos no enseñan el mensaje`() {
        val s = LockSettings(MemoryStore())
        assertTrue(s.chatAsks()); assertFalse(s.noticeText())
    }
    @Test fun `enseñar el mensaje en los avisos no quita la huella de ningún sitio`() {
        val s = LockSettings(MemoryStore()); s.setNoticeText(true)
        assertTrue(s.noticeText()); assertTrue(s.chatAsks()); assertEquals(emptySet<String>(), s.off())
        s.set(setOf(Sit.CHAT.key), 60); assertFalse(s.chatAsks()); assertTrue(s.noticeText())
        s.setNoticeText(false); assertFalse(s.noticeText())
    }
}
