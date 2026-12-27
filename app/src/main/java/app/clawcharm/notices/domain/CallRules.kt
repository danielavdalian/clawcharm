package app.clawcharm.notices.domain

import app.clawcharm.shared.storage.Store
import java.time.Instant
import java.time.ZoneId

/** Cuándo puede llamarte tu agente. Lo decide el móvil, con su hora: así vale para cualquier manera que tenga de llamarte. */
class CallRules(private val s: Store, private val now: () -> Long = System::currentTimeMillis, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    /** [code] y [why] son para tu agente, así que van en inglés. */
    class No(val code: String, val why: String)
    /** Las horas en las que no suena: de la primera a la segunda. */
    data class Night(val from: Int, val to: Int) {
        /** Puede pasar por medianoche. */
        operator fun contains(hour: Int) = if (from < to) hour in from until to else hour >= from || hour < to
        override fun toString() = "$from-$to"
    }

    /** Null: suena a cualquier hora. */
    fun night(): Night? = s.text(NIGHT).let { if (it.isEmpty()) USUAL else read(it) }
    fun setNight(n: Night?) = s.put(NIGHT to (n?.toString() ?: ANY))
    /** Cuántas veces puede sonar en una hora; 0, las que quiera. */
    fun hourly() = s.number(HOURLY, 3)
    fun setHourly(n: Int) = s.put(HOURLY to n)

    /** Por qué no puede sonar ahora, o null si puede. Lo urgente suena también de noche, pero cuenta para el límite. */
    fun refuses(urgent: Boolean): No? {
        val at = Instant.ofEpochMilli(now()).atZone(zone()); val n = night(); val max = hourly()
        if (!urgent && n != null && at.hour in n) return No("QUIET_HOURS", "it is %02d:%02d for the user, who does not want calls from %02d:00 to %02d:00, so the phone did not ring. Write to them instead, or call after %02d:00. If it cannot wait, or they asked to be called at any hour, use clawcharm_call with urgent=true.".format(java.util.Locale.ROOT, at.hour, at.minute, n.from, n.to, n.to))
        val l = recent(); if (max == 0 || l.size < max) return null
        val wait = ((l[l.size - max] + HOUR - now() + 59_999) / 60_000).coerceAtLeast(1)
        return No("CALL_LIMIT", "you have already called ${l.size} ${if (l.size == 1) "time" else "times"} in the last hour and the user allows $max, so the phone did not ring. Write to them instead. You can call again in $wait ${if (wait == 1L) "minute" else "minutes"}.")
    }
    /** Ha sonado. */
    fun rang() = s.put(RANG to (recent() + now()).takeLast(50).joinToString(","))
    /** Si alguien atrasa el reloj, lo que queda en el futuro no cuenta. */
    private fun recent() = s.text(RANG).split(',').mapNotNull(String::toLongOrNull).filter { now() - it in 0 until HOUR }

    companion object {
        private const val NIGHT = "callnight"; private const val HOURLY = "callhourly"; private const val RANG = "callrang"; private const val ANY = "any"; private const val HOUR = 3_600_000L
        val USUAL = Night(23, 8)
        /** Lo que se puede elegir en Ajustes. */
        val NIGHTS = listOf(Night(22, 7), Night(22, 8), Night(22, 9), Night(23, 7), USUAL, Night(23, 9), Night(0, 7), Night(0, 8), Night(0, 9), null)
        val LIMITS = listOf(1, 2, 3, 5, 10, 0)
        /** «23-8». Null si no son dos horas distintas. */
        fun read(v: String): Night? = Regex("(\\d{1,2})-(\\d{1,2})").matchEntire(v)?.let { Night(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }?.takeIf { it.from < 24 && it.to < 24 && it.from != it.to }
    }
}
