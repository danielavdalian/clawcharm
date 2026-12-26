package app.clawcharm.shared.openclaw

import app.clawcharm.shared.language.tr
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.URI

/**
 * Baja un archivo de tu OpenClaw por el mismo camino que [Ws]. Con las clases de Android no se podría:
 * no dejan usar HTTP sin cifrar, que es como se llega a casa o por Tailscale.
 */
object Download {
    private const val MAX = 25 * 1024 * 1024

    /** [path]: dentro de tu OpenClaw. [key]: la llave de este móvil, si la dirección no lleva ya un pase. Tarda: no se llama desde el hilo principal. */
    fun get(gateway: URI, path: String, key: String = "", max: Int = MAX): ByteArray {
        // Solo del propio OpenClaw, y sin que la dirección pueda colar otras cabeceras.
        if (!path.startsWith("/") || path.startsWith("//") || (path + key).any { it <= ' ' }) throw IOException(tr("Respuesta no válida"))
        val s = dial(gateway)
        try {
            // Con HTTP/1.0 el archivo llega entero y seguido, y al acabar se cierra.
            s.getOutputStream().run { write("GET ${gateway.rawPath.orEmpty().trimEnd('/')}$path HTTP/1.0\r\nHost: ${gateway.host}:${port(gateway)}\r\nAccept: */*\r\n${if (key.isEmpty()) "" else "Authorization: Bearer $key\r\n"}Connection: close\r\n\r\n".toByteArray()); flush() }
            val i = BufferedInputStream(s.getInputStream(), 32 * 1024)
            val code = line(i).split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException(tr("Respuesta no válida"))
            var size = -1L; var page = false
            while (true) { val l = line(i); if (l.isEmpty()) break
                if (l.startsWith("content-length:", true)) size = l.substringAfter(':').trim().toLongOrNull() ?: -1
                // Un OpenClaw que no conoce esa dirección contesta con su página web.
                if (l.startsWith("content-type:", true)) page = "text/html" in l.lowercase() }
            if (code != 200 || page) throw IOException(tr("Tu OpenClaw no encuentra ese archivo."))
            if (size > max) throw IOException(tr("Respuesta demasiado grande"))
            val out = ByteArrayOutputStream(if (size > 0) size.toInt() else 64 * 1024); val b = ByteArray(32 * 1024)
            while (size < 0 || out.size() < size) {
                val n = i.read(b); if (n < 0) break
                out.write(b, 0, n); if (out.size() > max) throw IOException(tr("Respuesta demasiado grande"))
            }
            if (out.size() < size) throw EOFException(tr("Se cortó la conexión"))
            return out.toByteArray()
        } finally { runCatching { s.close() } }
    }
    private fun line(i: InputStream): String {
        val b = StringBuilder()
        while (b.length < 8192) { val c = i.read(); if (c < 0) throw EOFException(tr("Se cortó la conexión")); if (c == 10) return b.toString().trimEnd('\r'); b.append(c.toChar()) }
        throw IOException(tr("Respuesta no válida"))
    }
}
