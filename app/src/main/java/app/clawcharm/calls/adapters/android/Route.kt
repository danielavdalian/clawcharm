package app.clawcharm.calls.adapters.android

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import app.clawcharm.calls.domain.CallSettings
import app.clawcharm.calls.ports.Exit
import app.clawcharm.calls.ports.SoundRoute

/** Deja el móvil en modo llamada: así el sistema puede restar del micrófono lo que suena por el altavoz. */
class Route(private val ctx: Context, private val settings: CallSettings, private val moved: () -> Unit) : SoundRoute {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val h = Handler(Looper.getMainLooper())
    private var before = AudioManager.MODE_NORMAL
    private var opened = false
    private var chosen: Exit? = null
    private var hadHeadset = false
    /** Lo último que se le pidió al sistema. Lo que él dice antes de entrar en modo llamada no vale: luego lo cambia solo. */
    private var asked = -1
    /** Las salidas que hay ahora mismo y la que se está usando. */
    override var exits = emptyList<Exit>(); private set
    override var now: Exit? = null; private set
    private val cb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(d: Array<out AudioDeviceInfo>?) = pick()
        override fun onAudioDevicesRemoved(d: Array<out AudioDeviceInfo>?) = pick()
    }
    /** Como en una llamada normal: con el móvil en la oreja se apaga la pantalla y no se pulsa nada sin querer. */
    private val near = ctx.getSystemService(PowerManager::class.java).let { p ->
        if (p.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) p.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "clawcharm:oreja").apply { setReferenceCounted(false) } else null }

    override fun open() { opened = true; before = am.mode.takeIf { it == AudioManager.MODE_NORMAL } ?: AudioManager.MODE_NORMAL; runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }; pick(); am.registerAudioDeviceCallback(cb, h) }
    override fun close() {
        opened = false; am.unregisterAudioDeviceCallback(cb)
        near?.let { l -> if (l.isHeld) runCatching { l.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) } }
        runCatching { if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else { @Suppress("DEPRECATION") am.isSpeakerphoneOn = false }; am.mode = before }
    }
    /** Lo que eliges se recuerda para la próxima llamada, salvo los auriculares, que mandan cuando están puestos. */
    override fun choose(e: Exit) { chosen = e; if (e != Exit.HEADSET) settings.setEar(e == Exit.EAR); pick() }

    /** Unos auriculares recién conectados pasan delante; al quitarlos se vuelve a lo que tenías. */
    private fun pick() { if (!opened) return; runCatching {
        val all = if (Build.VERSION.SDK_INT >= 31) am.availableCommunicationDevices else am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        fun find(vararg t: Int): AudioDeviceInfo? { for (k in t) all.firstOrNull { it.type == k }?.let { return it }; return null }
        val found = linkedMapOf<Exit, AudioDeviceInfo?>(Exit.EAR to find(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE), Exit.SPEAKER to find(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER), Exit.HEADSET to find(*HEADSETS))
        val headset = found[Exit.HEADSET] != null
        // Antes de Android 12, con auriculares puestos el sistema no deja elegir la oreja.
        if (Build.VERSION.SDK_INT < 31 && headset) found[Exit.EAR] = null
        if (headset != hadHeadset) chosen = if (headset) Exit.HEADSET else chosen.takeIf { it != Exit.HEADSET }
        hadHeadset = headset
        val list = found.filterValues { it != null }.keys.toList()
        val want = (chosen ?: if (settings.ear()) Exit.EAR else Exit.SPEAKER).takeIf { it in list } ?: listOf(Exit.SPEAKER, Exit.EAR).firstOrNull { it in list }
        val dev = want?.let { found[it] }; var ok = dev != null
        if (dev != null) if (Build.VERSION.SDK_INT >= 31) { if (asked != dev.id || am.communicationDevice?.id != dev.id) { ok = am.setCommunicationDevice(dev); if (ok) asked = dev.id } }
            else @Suppress("DEPRECATION") { am.isSpeakerphoneOn = want == Exit.SPEAKER }
        val to = if (ok) want else now
        near?.let { if (to == Exit.EAR) { if (!it.isHeld) it.acquire() } else if (it.isHeld) it.release() }
        if (to != now || list != exits) { val change = to != now; exits = list; now = to; CallJournal.log("suena por: ${to?.name}; hay: ${list.joinToString { it.name }}"); if (change) moved() }
    }.onFailure { CallJournal.log("sonido: ${it.javaClass.simpleName}") } }
    private companion object {
        val HEADSETS = intArrayOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, 26 /* BLE */, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_HEARING_AID)
    }
}
