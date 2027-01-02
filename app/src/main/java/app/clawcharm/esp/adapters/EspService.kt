package app.clawcharm.esp.adapters

import android.app.Notification
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.notices.Notif
import app.clawcharm.shared.language.tr

/**
 * Servicio en primer plano de tipo `connectedDevice`: mantiene vivo el enlace con la placa aunque la app no esté a la vista, que es lo
 * que deja usar su botón con la pantalla apagada. Android 14 exige tener ya concedido BLUETOOTH_CONNECT (o _SCAN) al arrancarlo, y
 * Android 12 o más solo deja arrancarlo con la app a la vista o al encender el móvil: [sync] se llama en esos dos momentos.
 * SIN PROBAR EN UN MÓVIL.
 */
class EspService : Service() {
    /** Al apagar el Bluetooth no siempre avisa el enlace; al encenderlo, hay que volver a por la placa. */
    private val radio = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) { BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> EspSession.link?.disconnect(); BluetoothAdapter.STATE_ON -> EspSession.start(c, any = false) } } }

    override fun onBind(i: Intent?) = null
    override fun onCreate() { super.onCreate(); registerReceiver(radio, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)) }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val n = Notification.Builder(this, "pet").setSmallIcon(R.drawable.ic_stat).setColor(getColor(R.color.coral)).setOngoing(true)
            .setContentTitle(tr("Placa de Clawcharm")).setContentText(tr("Pulsa su botón para empezar o terminar una llamada."))
            .setContentIntent(Notif.activity(this, MainActivity.intent(this), 9)).build()
        try { startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
        catch (e: Exception) { stopSelf(); return START_NOT_STICKY }   // sin permiso de Bluetooth, o Android no deja ahora
        if (i?.getBooleanExtra(PAIR, false) == true) EspSession.pair(this) else EspSession.start(this, any = i?.getBooleanExtra(ANY, false) ?: false)
        return if (EspSession.kept(this)) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() { unregisterReceiver(radio); EspSession.stop(); super.onDestroy() }

    companion object {
        private const val ID = 20; private const val ANY = "any"; private const val PAIR = "pair"
        /** Lo pides tú: si aún no hay ninguna placa vinculada, se vincula la que aparezca. */
        fun start(c: Context) { c.startForegroundService(Intent(c, EspService::class.java).putExtra(ANY, true)) }
        /** Vincular de nuevo: se olvida la placa que hubiera. */
        fun pair(c: Context) { c.startForegroundService(Intent(c, EspService::class.java).putExtra(PAIR, true)) }
        fun stop(c: Context) { c.stopService(Intent(c, EspService::class.java)) }
        /** Lo para, salvo que el enlace deba quedarse abierto. */
        fun release(c: Context) { if (!EspSession.pinned && !EspSession.kept(c) && !EspCall.active) stop(c) }
        /** Lo arranca si hay una placa conocida y quieres tenerla siempre conectada. */
        fun sync(c: Context) {
            if (!EspSession.kept(c) || BlePermissions.missing(c).isNotEmpty()) return
            try { c.startForegroundService(Intent(c, EspService::class.java)) } catch (e: IllegalStateException) { /* Android no deja ahora; lo hará al abrir la app */ }
        }
    }
}
