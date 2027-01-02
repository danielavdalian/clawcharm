package app.clawcharm.esp.domain

/**
 * La placa no envía tramas sin B. Los ceros generados aquí mantienen el reloj del detector y permiten que el
 * reconocedor cierre la frase al soltarlo. Nunca vienen del micrófono ni viajan por BLE.
 */
class PttMic(private val each: (ShortArray) -> Unit) {
    private val feed = MicFeed(each)
    private var last = Long.MIN_VALUE
    private var closed = false

    @Synchronized fun onFrame(raw: ByteArray, now: Long) {
        if (closed) return
        val frames = feed.frames
        feed.onFrame(raw)
        if (feed.frames != frames) last = now
    }

    @Synchronized fun tick(now: Long) {
        if (!closed && (last == Long.MIN_VALUE || now - last >= 60)) each(ShortArray(320))
    }

    @Synchronized fun close() { closed = true }
}
