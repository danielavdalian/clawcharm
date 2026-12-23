package app.clawcharm.agents.domain

class ModelInfo(val provider: String, val id: String, val available: Boolean) { val key get() = "$provider/$id" }

/** Los modelos que hay en tu OpenClaw. */
class Models {
    /** Los ligeros, para la charla de las llamadas. */
    var fast = emptyList<String>(); private set
    /** Todos los que saben escribir, para elegir a mano. */
    var every = emptyList<String>(); private set
    /** Los de tus proveedores, sin intermediarios ni versiones con fecha: para tu agente. */
    val main get() = every.filter { !it.startsWith("$RESELLER/") && !DATED.containsMatchIn(it) }
    /** Ya se ha preguntado. */
    var known = false; private set

    /** [home]: el proveedor de tu agente, que va delante. */
    fun arrived(all: List<ModelInfo>, home: String) {
        fast = lightest(all, home); known = true
        every = all.filter { it.available && !OTHER.containsMatchIn(it.id) }.map { it.key }.distinct().sorted()
    }

    companion object {
        /** En vez de un modelo: ninguno, o el que ya esté puesto. */
        const val NONE = "-"
        private const val RESELLER = "openrouter"
        private val DATED = Regex("\\d{8}")
        private val OTHER = Regex("embed|image|audio|tts|transcribe|realtime|whisper|rerank|moderation|video", RegexOption.IGNORE_CASE)
        private val LIGHT = Regex("(?<![a-z])(haiku|luna|mini|nano|flash|lite|gemma|small|instant)", RegexOption.IGNORE_CASE)
        private val HEAVY = Regex("\\d{8}|embed|image|audio|tts|transcribe|realtime")

        /** Los ligeros que ya tienes conectados, el más nuevo de cada familia. Sin los intermediarios que cobran aparte. */
        fun lightest(all: List<ModelInfo>, home: String): List<String> {
            val best = LinkedHashMap<String, Pair<List<Int>, String>>()
            for (m in all) {
                if (!m.available || m.provider == RESELLER || "/" in m.id || HEAVY.containsMatchIn(m.id)) continue
                val family = "${m.provider}/${LIGHT.find(m.id)?.value?.lowercase() ?: continue}"
                val version = Regex("\\d+").findAll(m.id).map { it.value.toIntOrNull() ?: 0 }.toList()
                if (best[family]?.let { !newer(version, it.first) } != true) best[family] = version to m.key
            }
            return best.values.map { it.second }.sortedBy { if (it.substringBefore('/') == home) 0 else 1 }.take(5)
        }
        private fun newer(a: List<Int>, b: List<Int>): Boolean { for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) return a[i] > b[i]; return a.size > b.size }
        /** «proveedor/claude-haiku-4-5-latest» se lee «Claude Haiku 4.5». */
        fun nice(m: String) = m.substringAfterLast('/').removeSuffix("-latest").replace(Regex("(\\d)-(\\d)"), "$1.$2").split('-').take(3).joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    }
}
