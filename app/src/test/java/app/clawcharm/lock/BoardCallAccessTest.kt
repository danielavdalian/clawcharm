package app.clawcharm.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class BoardCallAccessTest {
    @Test fun `solo permite llamar o contestar desde el enlace seguro con el móvil bloqueado y permiso explícito`() {
        val flags = listOf(false, true)
        for (enabled in flags) for (locked in flags) for (authenticated in flags) for (sit in Sit.entries) {
            val expected = enabled && locked && authenticated && sit in setOf(Sit.CALL, Sit.ANSWER)
            assertEquals("$enabled/$locked/$authenticated/$sit", expected, BoardCallAccess.allows(enabled, locked, sit, authenticated))
        }
    }
}
