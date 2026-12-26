package app.clawcharm.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomTest {
    private val z = Zoom()
    @Test fun `se abre entera y centrada`() {
        z.fit(1000, 2000, 500, 250); assertEquals(2f, z.scale, .001f); assertEquals(0f, z.x, .001f); assertEquals(750f, z.y, .001f)
    }
    @Test fun `al ampliar, lo que tocas se queda bajo los dedos`() {
        z.fit(1000, 1000, 1000, 1000); z.pinch(2f, 300f, 600f); assertEquals(2f, z.size, .001f); assertEquals(-300f, z.x, .001f); assertEquals(-600f, z.y, .001f)
    }
    @Test fun `al moverla no se sale de la pantalla`() {
        z.fit(1000, 1000, 1000, 1000); z.pinch(2f, 500f, 500f); z.drag(9999f, -9999f); assertEquals(0f, z.x, .001f); assertEquals(-1000f, z.y, .001f)
        z.pinch(.01f, 0f, 0f); assertEquals(1f, z.size, .001f); assertEquals(0f, z.x, .001f); assertEquals(0f, z.y, .001f)
    }
    @Test fun `dos toques acercan y otros dos la devuelven entera`() {
        z.fit(1000, 2000, 1000, 500); z.toggle(500f, 1000f); assertEquals(4f, z.size, .001f); z.toggle(10f, 10f); assertEquals(1f, z.size, .001f); assertEquals(750f, z.y, .001f)
    }
    @Test fun `cuando llega con más detalle no se mueve`() {
        z.fit(1000, 1000, 500, 500); z.pinch(3f, 200f, 800f); val x = z.x; val y = z.y
        z.fit(1000, 1000, 2000, 2000, keep = true); assertEquals(3f, z.size, .001f); assertEquals(x, z.x, .01f); assertEquals(y, z.y, .01f); assertEquals(1.5f, z.scale, .001f)
    }
    @Test fun `sin tamaño todavía no falla`() { z.fit(0, 0, 500, 500); z.toggle(1f, 1f); z.drag(3f, 3f); assertTrue(z.scale.isFinite() && z.x.isFinite() && z.y.isFinite()) }
    @Test fun `una foto enorme se reduce hasta caber en memoria`() {
        assertEquals(1, shrink(1080, 1920, 2_400_000)); assertEquals(8, shrink(8000, 6000, 2_400_000)); assertEquals(2, shrink(8000, 6000, 12_000_000)); assertEquals(2, shrink(700, 16000, 12_000_000))
    }
}
