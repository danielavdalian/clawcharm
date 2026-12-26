package app.clawcharm.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RowsTest {
    private fun you(t: String, at: Long = 0) = Msg(true, t, at = at)
    private fun it(t: String, at: Long = 0) = Msg(false, t, at = at)
    private fun pairs(old: List<Msg>, new: List<Msg>) = pair(old, new).toList()

    @Test fun `el mismo historial leído otra vez no cambia nada`() {
        fun read() = listOf(you("Hola", 1), it("Uno", 2), you("Hola", 3), it("Uno", 4))
        assertEquals(listOf(0, 1, 2, 3), pairs(read(), read()))
    }
    @Test fun `lo que acabas de mandar es lo mismo que luego trae el historial`() {
        val old = listOf(you("Hola", 1), it("Uno", 2), you("¿Y tú?"), it("Bien")); assertEquals(listOf(0, 1, 2, 3), pairs(old, listOf(you("Hola", 1), it("Uno", 2), you("¿Y tú?", 3), it("Bien", 4))))
    }
    @Test fun `se va lo más antiguo y llega algo nuevo, aunque los textos se repitan`() {
        val old = listOf(you("Hola", 1), it("Uno", 2), you("Hola", 3), it("Uno", 4)); assertEquals(listOf(2, 3, -1, -1), pairs(old, listOf(you("Hola", 3), it("Uno", 4), you("Hola", 5), it("Uno", 6))))
    }
    @Test fun `un mensaje que cambia sigue siendo el mismo, y nunca se cruzan`() {
        assertEquals(listOf(0, 1), pairs(listOf(you("Hola", 1), it("Un", 2)), listOf(you("Hola", 1), it("Uno dos", 2))))
        for (new in listOf(listOf(it("a"), it("b")), listOf(it("b"), it("a")), listOf(it("b"), it("a"), it("b")))) { val p = pairs(listOf(it("a"), it("b")), new).filter { it >= 0 }; assertEquals(p.sorted().distinct(), p) }
    }
    @Test fun `repetir algo que ya dijiste no lo confunde con lo antiguo`() {
        val old = listOf(you("Vale", 1), it("Uno", 2), you("Hola", 3), it("Dos", 4)); val sent = old + you("Vale"); assertEquals(listOf(0, 1, 2, 3, -1), pairs(old, sent))
        assertEquals(listOf(0, 1, 2, 3, 4), pairs(sent, listOf(you("Vale", 1), it("Uno", 2), you("Hola", 3), it("Dos", 4), you("Vale", 5))))
    }
    @Test fun `un aviso de la app o un audio distinto no se confunden`() {
        assertFalse(Msg(false, "x", local = true).like(it("x"))); assertFalse(you("x").like(it("x")))
        val a = Msg(true, "", clips = listOf(Clip("sent:a", 0))); assertTrue(a.like(Msg(true, "", clips = listOf(Clip("sent:a", 5)), at = 9))); assertFalse(a.like(Msg(true, "", clips = listOf(Clip("sent:b", 0)))))
    }
}
