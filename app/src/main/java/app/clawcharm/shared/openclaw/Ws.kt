package app.clawcharm.shared.openclaw

import android.util.Base64
import app.clawcharm.shared.design.size
import app.clawcharm.shared.language.tr
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal fun port(url: URI) = if (url.port > 0) url.port else if (url.scheme == "wss") 443 else 80
/** Conecta con esa dirección, cifrando si es «wss». [made] recibe cada conexión en cuanto existe, para poder cortarla mientras tanto. */
internal fun dial(url: URI, made: (Socket) -> Unit = {}): Socket {
    val host = url.host.removeSurrounding("[", "]")
    val s = Socket(); made(s)
    s.tcpNoDelay = true; s.connect(InetSocketAddress(host, port(url)), 8000); s.soTimeout = 15_000
    if (url.scheme != "wss") return s
    val t = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(s, host, port(url), true) as SSLSocket; made(t)
    t.sslParameters = t.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
    t.startHandshake(); return t
}

/** Cliente WebSocket mínimo (RFC 6455): solo texto, sin extensiones. Los avisos llegan en su propio hilo. */
class Ws(private val url: URI, private val onText: (String) -> Unit, private val onClosed: (String) -> Unit) {
    private val out = Executors.newSingleThreadExecutor { Thread(it, "ws-out").apply { isDaemon = true } }
    private val rnd = SecureRandom()
    @Volatile private var sock: Socket? = null
    @Volatile private var closed = false
    private lateinit var os: OutputStream

    fun open() { Thread({
        var why = tr("Se cerró la conexión")
        try { run() } catch (e: Exception) { why = explain(e) }
        val told = closed; shut()
        if (!told) onClosed(why)
    }, "ws-in").apply { isDaemon = true }.start() }

    private fun run() {
        val s = dial(url) { sock = it }
        if (closed) return
        os = s.getOutputStream()
        val key = Base64.encodeToString(ByteArray(16).also(rnd::nextBytes), Base64.NO_WRAP)
        val path = (url.rawPath?.ifEmpty { "/" } ?: "/") + (url.rawQuery?.let { "?$it" } ?: "")
        os.write(("GET $path HTTP/1.1\r\nHost: ${url.host}:${port(url)}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray()); os.flush()
        val ins = DataInputStream(BufferedInputStream(s.getInputStream(), 32 * 1024))
        val head = line(ins)
        if (!head.contains(" 101")) throw IOException(tr("Ahí no responde un OpenClaw"))
        val want = Base64.encodeToString(MessageDigest.getInstance("SHA-1")
            .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()), Base64.NO_WRAP)
        var ok = false
        while (true) { val l = line(ins); if (l.isEmpty()) break
            if (l.startsWith("sec-websocket-accept:", true) && l.substringAfter(':').trim() == want) ok = true }
        if (!ok) throw IOException(tr("Ahí no responde un OpenClaw"))
        // El Gateway late cada 15-30 s: si calla 80 s, la conexión está muerta.
        s.soTimeout = 80_000
        val msg = ByteArrayOutputStream()
        while (!closed) {
            val b0 = ins.readUnsignedByte(); val b1 = ins.readUnsignedByte()
            if (b0 and 0x70 != 0 || b1 and 0x80 != 0) throw IOException(tr("Respuesta no válida"))
            var n = (b1 and 0x7f).toLong()
            if (n == 126L) n = ins.readUnsignedShort().toLong() else if (n == 127L) n = ins.readLong()
            if (n < 0 || n + msg.size() > MAX) throw IOException(tr("Respuesta demasiado grande"))
            val data = ByteArray(n.toInt()); ins.readFully(data)
            when (b0 and 0x0f) {
                0, 1, 2 -> { msg.write(data); if (b0 and 0x80 != 0) { val t = msg.toString("UTF-8"); msg.reset(); if (!closed) onText(t) } }
                8 -> { val why = if (data.size > 2) String(data, 2, data.size - 2, Charsets.UTF_8) else ""
                    throw IOException(why.ifEmpty { tr("Tu OpenClaw cerró la conexión") }) }
                9 -> frame(0xA, data)
            }
        }
    }

    private fun line(i: DataInputStream): String {
        val b = StringBuilder()
        while (b.length < 8192) { val c = i.readUnsignedByte(); if (c == 10) return b.toString().trimEnd('\r'); b.append(c.toChar()) }
        throw IOException(tr("Ahí no responde un OpenClaw"))
    }

    fun send(text: String) = frame(1, text.toByteArray())

    private fun frame(op: Int, data: ByteArray) {
        if (closed) return
        try { out.execute {
            try {
                val h = ByteArrayOutputStream(14); h.write(0x80 or op)
                when {
                    data.size < 126 -> h.write(0x80 or data.size)
                    data.size < 65536 -> { h.write(0x80 or 126); h.write(data.size shr 8); h.write(data.size and 255) }
                    else -> { h.write(0x80 or 127); for (i in 7 downTo 0) h.write((data.size.toLong() shr (8 * i)).toInt() and 255) }
                }
                val mask = ByteArray(4).also(rnd::nextBytes); h.write(mask)
                val m = ByteArray(data.size) { (data[it].toInt() xor mask[it and 3].toInt()).toByte() }
                os.write(h.toByteArray()); os.write(m); os.flush()
            } catch (_: Exception) { runCatching { sock?.close() } }
        } } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    /** Cierra sin avisar: quien llama ya lo sabe. */
    fun close() { closed = true; shut() }
    private fun shut() { closed = true; out.shutdown(); Thread { runCatching { sock?.close() } }.start() }

    companion object {
        private const val MAX = 40L * 1024 * 1024
        /** Por qué ha fallado, dicho para quien usa la app. */
        fun explain(e: Exception) = when (e) {
            is java.net.UnknownHostException -> tr("No encuentro esa dirección")
            is java.net.SocketTimeoutException -> tr("Tu equipo no responde")
            is java.net.ConnectException, is java.net.NoRouteToHostException -> tr("No llego a tu equipo")
            is javax.net.ssl.SSLException -> tr("La conexión segura no es válida")
            else -> e.message ?: tr("Se cortó la conexión")
        }
    }
}
