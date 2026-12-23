package app.clawcharm.shared.openclaw

import java.net.URI

object Address {
    const val PORT = 18789
    /** Acepta "192.168.0.10", "equipo:18789", "ws://…" o "wss://…". */
    fun parse(s: String): URI? {
        val t = s.trim().trimEnd('/'); if (t.isEmpty()) return null
        val u = runCatching { URI(if ("://" in t) t.replace("https://", "wss://").replace("http://", "ws://") else "ws://$t") }.getOrNull() ?: return null
        if (u.host == null || u.scheme !in listOf("ws", "wss")) return null
        val port = if (u.port > 0) u.port else if (u.scheme == "wss") 443 else PORT
        return URI(u.scheme, null, u.host, port, u.path?.ifEmpty { "/" } ?: "/", null, null)
    }
    /** Sin cifrar solo se permite dentro de casa o por Tailscale, que ya cifra. */
    fun safe(u: URI): Boolean {
        if (u.scheme == "wss") return true
        val h = u.host.lowercase().removeSurrounding("[", "]")
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".ts.net") || h.endsWith(".lan") || ('.' !in h && ':' !in h)) return true
        if (':' in h) return h == "::1" || h.startsWith("fe80") || h.startsWith("fd") || h.startsWith("fc")
        val p = h.split('.').map { it.toIntOrNull() ?: return false }
        return p.size == 4 && (p[0] == 10 || p[0] == 127 || p[0] == 192 && p[1] == 168 || p[0] == 172 && p[1] in 16..31 || p[0] == 100 && p[1] in 64..127 || p[0] == 169 && p[1] == 254)
    }
}
