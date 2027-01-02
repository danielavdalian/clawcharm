package app.clawcharm.esp.adapters

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import app.clawcharm.esp.domain.BoardHello
import app.clawcharm.esp.domain.EchoProtocol
import app.clawcharm.esp.domain.OtaProtocol
import app.clawcharm.esp.ports.EspLink
import app.clawcharm.esp.ports.EspLinkListener
import app.clawcharm.esp.ports.LinkState
import app.clawcharm.shared.language.tr
import java.util.UUID

/**
 * El enlace con la placa por BLE: busca el servicio de [EchoProtocol], conecta, pide MTU 247 y
 * prioridad alta (intervalos de ~11-15 ms), se asegura de que está vinculada y se suscribe a TX, control y firmware.
 *
 * Solo llega a READY una placa vinculada con el código de su pantalla (emparejado de Android, LE Secure Connections) que además
 * demuestra tener la clave que se le dio entonces ([BoardHello]). Vincular es siempre cosa tuya: [pair].
 *
 * SIN PROBAR EN UN MÓVIL: solo está escrito contra la API. Los permisos (BLUETOOTH_SCAN/CONNECT o
 * ubicación en API 29-30) los pide quien lo use antes de llamar a [connect].
 *
 * Android solo admite una operación GATT a la vez, así que las escrituras (tramas sin respuesta y
 * órdenes con respuesta) pasan por una cola propia y la siguiente sale cuando vuelve `onCharacteristicWrite`.
 */
@SuppressLint("MissingPermission")
class BleEspLink(private val ctx: Context) : EspLink {
    private class Op(val chr: BluetoothGattCharacteristic, val data: ByteArray, val type: Int)

    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = ctx.getSystemService(BluetoothManager::class.java)?.adapter
    @Volatile private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private var ctl: BluetoothGattCharacteristic? = null
    private var fw: BluetoothGattCharacteristic? = null
    private val keys = BoardKeys(ctx)
    private val subscribe = ArrayDeque<BluetoothGattCharacteristic>()
    private val ops = ArrayDeque<Op>()
    private var busy = false
    private var scanning = false
    @Volatile override var state = LinkState.OFF; private set
    @Volatile override var maxFrame = 0; private set
    @Volatile override var dropped = 0; private set
    override var listener: EspLinkListener? = null
    @Volatile override var peer: String? = null; private set
    /** Esperando a una placa conocida, sin buscar: si alguien la pide ya, se deja y se busca. */
    private var waiting = false

    /** Estás vinculando: se acepta una placa nueva. */
    @Volatile private var pairing = false
    @Volatile override var blocked = false; private set
    /** Veces seguidas que la placa conecta y no llega a identificarse. */
    private var bad = 0
    private var hello: BoardHello? = null
    /** Ya se ha pedido a Android que vuelva a mirar los servicios. */
    private var refreshed = false

    /** READY implica que la placa aceptó la prueba en su CTL protegido y devolvió el HMAC.
     * El bond almacenado por Android debe seguir vigente en la conexión actual. */
    fun boardProof(): ByteArray? {
        val g = gatt ?: return null
        return runCatching {
            if (state == LinkState.READY && !keys.fresh && g.device.bondState == BluetoothDevice.BOND_BONDED)
                keys.key(g.device.address) else null
        }.getOrNull()
    }

    private fun set(s: LinkState, detail: String) { state = s; listener?.onState(s, detail) }
    private val giveUp = Runnable { if (scanning) { stopScan(); set(LinkState.LOST, tr("No se ve la placa: ¿está encendida y cerca?")) } }
    private val slow = Runnable { if (state == LinkState.PAIRING || state == LinkState.CONNECTING && !waiting) strike(tr("La placa no contesta.")) }
    private fun patience(ms: Long) { main.removeCallbacks(slow); main.postDelayed(slow, ms) }

    /** Suelta lo que haya y lo cuenta. [stop]: insistir no sirve. */
    private fun fail(why: String, stop: Boolean) {
        main.removeCallbacks(slow); hello = null
        synchronized(ops) { ops.clear(); busy = false }
        runCatching { gatt?.disconnect(); gatt?.close() }; gatt = null; rx = null; ctl = null; fw = null; maxFrame = 0
        if (stop) { blocked = true; pairing = false; watchBonds(false) }
        set(LinkState.LOST, why)
    }
    /** Ha conectado pero no se ha identificado. Una vez puede ser la radio; varias seguidas, que ya no se reconocen. */
    private fun strike(why: String) { if (pairing) fail(tr("No se ha podido vincular. Si la placa ya tenía un móvil, mantén pulsado su botón lateral 5 segundos y prueba otra vez."), true) else if (++bad >= STRIKES) fail(tr("La placa ya no reconoce este móvil. Mantén pulsado su botón lateral 5 segundos y vuelve a vincularla."), true) else fail(why, false) }

    override fun pair() {
        val a = adapter
        if (a == null || !a.isEnabled) { set(LinkState.OFF, "Bluetooth apagado o ausente"); return }
        disconnect()
        keys.peer?.let { unbond(a.getRemoteDevice(it)) }; keys.forget()
        pairing = true; watchBonds(true); scan(null)
    }

    /** Android solo deja olvidar un emparejado desde sus ajustes; esta puerta no es oficial y puede no estar. */
    private fun unbond(d: BluetoothDevice) { if (d.bondState != BluetoothDevice.BOND_NONE) runCatching { d.javaClass.getMethod("removeBond").invoke(d) } }

    override fun connect(known: String?, patient: Boolean) {
        val a = adapter
        if (a == null || !a.isEnabled) { set(LinkState.OFF, "Bluetooth apagado o ausente"); return }
        if (state == LinkState.SCANNING || state == LinkState.PAIRING || state == LinkState.CONNECTING && (!waiting || patient) || state == LinkState.READY) return
        // Tras perder el enlace puede quedar un GATT a medias: se suelta antes de buscar de nuevo.
        runCatching { gatt?.disconnect(); gatt?.close() }; gatt = null
        waiting = false; blocked = false; talked = false; seen = false; main.removeCallbacks(slow)
        if (known == null || keys.key(known) == null) { blocked = true; set(LinkState.OFF, tr("Falta vincular la placa.")); return }
        if (patient) {
            // Conexión en segundo plano: el propio Bluetooth espera a que la placa aparezca, aunque tarde horas.
            val d = runCatching { a.getRemoteDevice(known) }.getOrNull() ?: run { set(LinkState.OFF, "Dirección de placa no válida"); return }
            waiting = true; set(LinkState.CONNECTING, "Esperando a la placa…"); gatt = d.connectGatt(ctx, true, gattCb, BluetoothDevice.TRANSPORT_LE); return
        }
        scan(known)
    }

    private fun scan(known: String?) {
        val filter = ScanFilter.Builder().apply { if (known != null) setDeviceAddress(known) }.setServiceUuid(ParcelUuid(UUID.fromString(EchoProtocol.SERVICE))).build()
        val cfg = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val scanner = adapter?.bluetoothLeScanner ?: run { set(LinkState.OFF, "Sin escáner BLE"); return }
        scanning = true; set(LinkState.SCANNING, "Buscando ${EchoProtocol.DEVICE_NAME}…")
        scanner.startScan(listOf(filter), cfg, scanCb)
        main.postDelayed(giveUp, 15_000)
    }

    private fun stopScan() { if (scanning) { scanning = false; main.removeCallbacks(giveUp); runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCb) } } }

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            if (!scanning) return
            stopScan(); set(LinkState.CONNECTING, tr("Conectando con la placa…"))
            // Una placa nueva que Android cree tener ya: lo de antes no vale y estorba.
            if (pairing && r.device.bondState == BluetoothDevice.BOND_BONDED) { unbond(r.device); openClean(r.device, 10) } else open(r.device)
        }
        override fun onScanFailed(code: Int) { scanning = false; main.removeCallbacks(giveUp); set(LinkState.LOST, "El escaneo falló (código $code)") }
    }

    private fun openClean(d: BluetoothDevice, n: Int) {
        if (!pairing || state != LinkState.CONNECTING) return
        if (d.bondState == BluetoothDevice.BOND_NONE) open(d)
        else if (n == 0) fail(tr("Android aún tiene guardada la placa. Olvídala en los ajustes de Bluetooth del móvil y vuelve a vincularla."), true)
        else main.postDelayed({ openClean(d, n - 1) }, 300)
    }
    private fun open(d: BluetoothDevice) { talked = false; seen = false; patience(25_000); gatt = d.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE) }

    // ---- Vincular ----
    /** Cómo ha propuesto Android el emparejado. Con esta placa siempre es escribir un código; si solo pide aceptar, no es ella. */
    private val bonds = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            @Suppress("DEPRECATION") val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
            if (d.address != gatt?.device?.address) return
            if (state == LinkState.READY && i.action == BluetoothDevice.ACTION_BOND_STATE_CHANGED &&
                i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1) != BluetoothDevice.BOND_BONDED) {
                fail(tr("Falta vincular la placa."), true); return
            }
            if (state != LinkState.PAIRING) return
            when (i.action) {
                BluetoothDevice.ACTION_PAIRING_REQUEST -> {
                    val how = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1)
                    if (how == BluetoothDevice.PAIRING_VARIANT_PASSKEY_CONFIRMATION || how == CONSENT) { unbond(d); fail(tr("Eso no parece tu placa: el móvil tiene que pedirte el código de 6 cifras de su pantalla."), true) }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> when (i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)) {
                    BluetoothDevice.BOND_BONDED -> bonded()
                    BluetoothDevice.BOND_NONE -> fail(tr("No se ha vinculado: el código no era ese, o se ha cancelado."), true)
                }
            }
        }
    }
    private var watching = false
    private fun watchBonds(on: Boolean) {
        if (on == watching) return
        watching = on
        if (on) ctx.registerReceiver(bonds, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_PAIRING_REQUEST) }) else ctx.unregisterReceiver(bonds)
    }

    /** Servicios vistos: ¿estamos vinculados? */
    private fun known(g: BluetoothGatt) {
        if (g !== gatt) return
        val d = g.device
        when {
            keys.key(d.address) != null && d.bondState == BluetoothDevice.BOND_BONDED -> { pairing = false; watchBonds(false); listen(g) }
            !pairing -> fail(tr("El móvil ha olvidado la placa. Mantén pulsado su botón lateral 5 segundos y vuelve a vincularla."), true)
            else -> {
                patience(100_000); set(LinkState.PAIRING, tr("Escribe en el móvil el código de 6 cifras que enseña la placa."))
                if (d.bondState == BluetoothDevice.BOND_BONDED) bonded() else if (d.bondState == BluetoothDevice.BOND_NONE && !d.createBond()) fail(tr("Android no ha querido vincular la placa."), true)
            }
        }
    }
    private fun bonded() {
        val g = gatt ?: return
        if (!pairing) return
        keys.make(g.device.address); pairing = false; watchBonds(false)
        set(LinkState.CONNECTING, tr("Conectando con la placa…")); listen(g)
    }
    private fun listen(g: BluetoothGatt) {
        patience(20_000)
        val tx = g.getService(UUID.fromString(EchoProtocol.SERVICE))?.getCharacteristic(UUID.fromString(EchoProtocol.TX))
        subscribe.clear(); listOfNotNull(tx, ctl, fw).forEach(subscribe::addLast)
        nextSubscription(g)
    }
    /** Suscrita a todo: que demuestre quién es. */
    private fun greet(g: BluetoothGatt) {
        val k = keys.key(g.device.address) ?: run { fail(tr("Falta vincular la placa."), true); return }
        val c = ctl ?: return
        hello = BoardHello(k, keys.fresh, { BoardKeys.random(16) }) { m -> synchronized(ops) { ops.addLast(Op(c, m, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)) }; pump() }.also { it.start() }
    }
    private fun heard(v: ByteArray) {
        when (hello?.heard(v) ?: return) {
            BoardHello.Result.OK -> { hello = null; bad = 0; refreshed = false; main.removeCallbacks(slow); keys.settled(); watchBonds(true); set(LinkState.READY, tr("Conectada")) }
            BoardHello.Result.IMPOSTOR -> fail(tr("La placa no ha podido demostrar que es la tuya. Si la has reiniciado de fábrica, vuelve a vincularla."), true)
            BoardHello.Result.WAIT -> {}
        }
    }

    override fun disconnect() {
        stopScan(); waiting = false; pairing = false; watchBonds(false); blocked = false; bad = 0; refreshed = false; hello = null; main.removeCallbacks(slow)
        synchronized(ops) { ops.clear(); busy = false }
        runCatching { gatt?.disconnect(); gatt?.close() }
        gatt = null; rx = null; ctl = null; fw = null; maxFrame = 0
        set(LinkState.OFF, "Desconectado")
    }

    override fun fast(on: Boolean) { runCatching { gatt?.requestConnectionPriority(if (on) BluetoothGatt.CONNECTION_PRIORITY_HIGH else BluetoothGatt.CONNECTION_PRIORITY_BALANCED) } }
    override fun send(frame: ByteArray): Boolean = enqueue(rx, frame, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE, limit = 64)
    override fun control(command: ByteArray): Boolean = enqueue(ctl, command, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT, limit = Int.MAX_VALUE)
    override fun ota(message: ByteArray): Boolean = if (message.isNotEmpty() && message[0].toInt() == OtaProtocol.DATA) enqueue(fw, message, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE, limit = 64)
        else enqueue(fw, message, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT, limit = Int.MAX_VALUE)

    private fun enqueue(c: BluetoothGattCharacteristic?, d: ByteArray, type: Int, limit: Int): Boolean {
        if (c == null || state != LinkState.READY) { dropped++; return false }
        synchronized(ops) { if (ops.size >= limit) { dropped++; return false }; ops.addLast(Op(c, d, type)) }
        pump(); return true
    }

    private fun pump() {
        val op = synchronized(ops) { if (busy) return; ops.removeFirstOrNull()?.also { busy = true } } ?: return
        if (!write(op)) { dropped++; synchronized(ops) { busy = false }; main.post { pump() } }
    }

    private fun write(op: Op): Boolean {
        val g = gatt ?: return false
        return if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(op.chr, op.data, op.type) == BluetoothStatusCodes.SUCCESS
        else oldWrite(g, op)
    }
    @Suppress("DEPRECATION")
    private fun oldWrite(g: BluetoothGatt, op: Op): Boolean { op.chr.writeType = op.type; op.chr.value = op.data; return g.writeCharacteristic(op.chr) }
    @Suppress("DEPRECATION")
    private fun oldDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor): Boolean { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; return g.writeDescriptor(d) }

    private fun nextSubscription(g: BluetoothGatt) {
        val c = subscribe.removeFirstOrNull()
        if (c == null) { greet(g); return }
        g.setCharacteristicNotification(c, true)
        val cccd = c.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
        if (cccd == null) { strike("Falta el descriptor de notificación"); return }
        val ok = if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        else oldDescriptor(g, cccd)
        if (!ok) strike("No se pudo suscribir a las notificaciones")
    }

    private fun arrived(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray) {
        // Hasta que no se identifica, lo único que se le escucha es el saludo.
        if (g !== gatt) return
        when (c.uuid.toString()) {
            EchoProtocol.TX -> if (state == LinkState.READY) listener?.onFrame(v)
            EchoProtocol.CTL -> main.post {
                if (g === gatt) {
                    if (state == LinkState.READY) listener?.onControl(v) else heard(v)
                }
            }
            EchoProtocol.OTA -> if (state == LinkState.READY) listener?.onOta(v)
        }
    }

    private fun gone(g: BluetoothGatt, status: Int) {
        runCatching { g.close() }
        if (g !== gatt) return   // uno anterior, ya soltado
        gatt = null; rx = null; ctl = null; fw = null; maxFrame = 0
        synchronized(ops) { ops.clear(); busy = false }
        val was = state
        // Se ha ido sin llegar a identificarse; esperando a que aparezca, no cuenta.
        if (was == LinkState.PAIRING || was == LinkState.CONNECTING && talked) strike(tr("Enlace perdido (estado %s)", status))
        else { main.removeCallbacks(slow); hello = null; if (pairing) { blocked = true; pairing = false; watchBonds(false) }; set(LinkState.LOST, tr("Enlace perdido (estado %s)", status)) }
    }

    /** En esta conexión: ha contestado la placa, y ya se ha mirado lo que ofrece (Android puede avisar dos veces). */
    private var talked = false
    private var seen = false
    private fun found(g: BluetoothGatt) {
        if (g !== gatt || seen) return
        val s = g.getService(UUID.fromString(EchoProtocol.SERVICE))
        fun chr(id: String) = s?.getCharacteristic(UUID.fromString(id))
        rx = chr(EchoProtocol.RX); ctl = chr(EchoProtocol.CTL); fw = chr(EchoProtocol.OTA); talked = true
        if (rx != null && ctl != null && fw != null && chr(EchoProtocol.TX) != null) { seen = true; known(g); return }
        // Android recuerda los servicios de las placas vinculadas; si ha cambiado el firmware, puede estar enseñando los de antes.
        if (!refreshed) { refreshed = true; if (runCatching { g.javaClass.getMethod("refresh").invoke(g) == true }.getOrDefault(false)) { main.postDelayed({ if (g === gatt) g.discoverServices() }, 600); return } }
        fail(tr("Esta placa lleva un firmware antiguo, sin conexión segura. Hay que actualizarla una vez por USB."), true)
    }

    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                waiting = false; peer = g.device.address; main.post { patience(25_000) }
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                if (!g.requestMtu(EchoProtocol.WANT_MTU)) g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                main.post { gone(g, status) }
            }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { maxFrame = if (status == BluetoothGatt.GATT_SUCCESS) mtu - 3 else 20; g.discoverServices() }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { main.post { found(g) } }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { main.post {
            if (g !== gatt) return@post
            if (status != BluetoothGatt.GATT_SUCCESS) strike("Suscripción rechazada (estado $status)") else nextSubscription(g) } }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { dropped++; main.post { if (g === gatt && hello != null) strike(tr("La placa no acepta este móvil (estado %s).", status)) } }
            synchronized(ops) { busy = false }; pump()
        }
        // API 33+ entrega el valor aquí; antes, en la versión antigua leyendo c.value.
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { arrived(g, c, value) }
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) { if (Build.VERSION.SDK_INT < 33) arrived(g, c, c.value ?: return) }
    }

    private companion object {
        const val STRIKES = 4
        /** `PAIRING_VARIANT_CONSENT`: aceptar sin más. Android no publica el nombre. */
        const val CONSENT = 3
    }
}
