package app.clawcharm.shared.openclaw

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DownloadTest {
    private val sound = ByteArray(100_000) { (it * 7).toByte() }
    /** Un servidor que contesta una vez. Devuelve lo que le han pedido. */
    private fun <T> serve(head: String, body: ByteArray, use: (URI) -> T): Pair<T, List<String>> {
        val asked = ArrayList<String>()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { s ->
            val t = thread { runCatching { s.accept().use { c ->
                val r = c.getInputStream().bufferedReader(); while (true) { val l = r.readLine() ?: break; if (l.isEmpty()) break; asked += l }
                c.getOutputStream().run { write((head + "\r\n\r\n").toByteArray()); write(body); flush() } } } }
            val v = use(URI("ws://127.0.0.1:${s.localPort}/openclaw/")); t.join(3000); return v to asked
        }
    }
    private fun fails(head: String, body: ByteArray = sound, max: Int = 1 shl 20) = serve(head, body) { u -> assertThrows(IOException::class.java) { Download.get(u, "/x", max = max) } }

    @Test fun `baja el archivo entero y respeta la carpeta en la que está tu OpenClaw`() {
        val (b, asked) = serve("HTTP/1.1 200 OK\r\nContent-Length: ${sound.size}", sound) { Download.get(it, "/api/chat/media/outgoing/a%3Ab/1/full?mediaTicket=c%2Ft") }
        assertArrayEquals(sound, b); assertEquals("GET /openclaw/api/chat/media/outgoing/a%3Ab/1/full?mediaTicket=c%2Ft HTTP/1.0", asked[0])
    }
    @Test fun `sin saber el tamaño, llega hasta que se cierra`() = assertArrayEquals(sound, serve("HTTP/1.0 200 OK", sound) { Download.get(it, "/x") }.first)
    @Test fun `no da por bueno lo que falta, lo cortado ni lo enorme`() {
        fails("HTTP/1.1 404 Not Found\r\nContent-Length: 9", "not found".toByteArray())
        fails("HTTP/1.1 200 OK\r\nContent-Length: ${sound.size + 1}")
        fails("HTTP/1.1 200 OK\r\nContent-Length: ${sound.size}", max = 1000); fails("HTTP/1.0 200 OK", max = 1000)
    }
    @Test fun `enseña la llave solo cuando hace falta`() {
        assertEquals(listOf("Authorization: Bearer abc"), serve("HTTP/1.0 200 OK", sound) { Download.get(it, "/x", "abc") }.second.filter { it.startsWith("Authorization") })
        assertEquals(emptyList<String>(), serve("HTTP/1.0 200 OK", sound) { Download.get(it, "/x") }.second.filter { it.startsWith("Authorization") })
        assertThrows(IOException::class.java) { Download.get(URI("ws://127.0.0.1:1/"), "/x", "abc\r\nX: y") }
    }
    @Test fun `una página web no es un audio`() { fails("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8") }
    @Test fun `solo pide a tu OpenClaw`() {
        for (p in listOf("https://otro.sitio/x", "//otro.sitio/x", "/x\r\nHost: otro", "x", "")) assertThrows(IOException::class.java) { Download.get(URI("ws://127.0.0.1:1/"), p) }
    }
}
