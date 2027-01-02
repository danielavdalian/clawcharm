package app.clawcharm.esp.ports

/** Cómo va el enlace con la placa. */
enum class LinkState { OFF, SCANNING, CONNECTING,
    /** Esperando a que escribas en el móvil el código que enseña la placa. */
    PAIRING, READY, LOST }

/** Quien escucha al enlace. Se llama desde el hilo que tenga el transporte: quien lo use debe pasarlo a su hilo. */
interface EspLinkListener {
    fun onState(state: LinkState, detail: String)
    /** Una trama llegada de la placa (característica TX). */
    fun onFrame(frame: ByteArray)
    /** Un informe de la placa (característica de control). */
    fun onControl(report: ByteArray)
    /** Lo que contesta la placa sobre su firmware. */
    fun onOta(note: ByteArray) {}
}

/**
 * El transporte con la placa, sea BLE (GATT propio) u otro: el medidor y, más adelante, el
 * `OpenMic`/`VoiceLine` del hito 3 solo hablan con esto. Para pasarlo a Wi-Fi basta otra implementación.
 */
interface EspLink {
    val state: LinkState
    /** Bytes que caben en una trama (MTU − 3 en BLE); 0 hasta que haya enlace. */
    val maxFrame: Int
    /** Tramas que el transporte tuvo que tirar en el móvil (cola llena o escritura rechazada). */
    val dropped: Int
    var listener: EspLinkListener?
    /** La dirección de la placa conectada, para reconocerla la próxima vez. */
    val peer: String?
    /**
     * Con tu placa, [known], ya vinculada: una cualquiera no vale ([pair]). [patient]: no busca activamente, espera a que aparezca
     * sin prisa y sin gastar batería.
     */
    fun connect(known: String? = null, patient: Boolean = false)
    /** Enlace rápido (llamada, imágenes) o tranquilo (en espera, gasta menos en los dos lados). */
    fun fast(on: Boolean) {}
    /** Vincula una placa nueva, la primera que aparezca: se escribe en el móvil el código de su pantalla. La que hubiera se olvida. */
    fun pair() {}
    /** Insistir no sirve: hay que volver a vincular, o flashear la placa. */
    val blocked: Boolean get() = false
    fun disconnect()
    /** Manda una trama sin esperar respuesta. Falso si no hay enlace o se tiró. */
    fun send(frame: ByteArray): Boolean
    /** Manda una orden de control. */
    fun control(command: ByteArray): Boolean
    /** Manda algo por el canal del firmware; los trozos, sin esperar respuesta. */
    fun ota(message: ByteArray): Boolean = false
}
