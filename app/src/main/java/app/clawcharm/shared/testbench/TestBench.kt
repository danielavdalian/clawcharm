package app.clawcharm.shared.testbench

import android.content.Context
import app.clawcharm.calls.adapters.android.CallJournal
import app.clawcharm.calls.domain.MicFormat
import app.clawcharm.calls.ports.Exit
import java.io.File
import java.util.ArrayDeque

/** Solo en las versiones de prueba: un micrófono de mentira que lee grabaciones y puede oír el eco. No va en la versión final. */
object TestBench {
    private var dir: File? = null
    private var voice = ShortArray(0); private var at = 0; private var n = 0
    private val eco = ArrayDeque<Short>(); private var gain = 0f; private var acc = 0
    /** Fuerza la escucha por turnos. */
    val turns get() = File(dir ?: File("/"), "turnos").exists()
    /** Lo que se «graba» en las pruebas. */
    fun note(): ByteArray? = File(dir ?: File("/"), "nota.ogg").takeIf { it.exists() }?.readBytes()
    /** Finge que hay varias salidas de sonido, para ver los botones. */
    fun exits() = if (File(dir ?: File("/"), "salidas").exists()) Exit.entries.toList() else null
    fun init(c: Context) { dir = c.getExternalFilesDir(null) }
    /** Una tele de fondo: fondo.wav en bucle, al volumen que diga el archivo «fondo». */
    private var tv = ShortArray(0); private var tvAt = 0; private var tvGain = 0f
    private fun pcm(w: File): ShortArray { val b = w.readBytes(); return ShortArray((b.size - 46) / 2) { (b[46 + it * 2].toInt() and 255 or (b[47 + it * 2].toInt() shl 8)).toShort() } }
    fun mix(f: ShortArray) {
        val d = dir ?: return
        if (n % 25 == 0) { tvGain = File(d, "fondo").takeIf { it.exists() }?.readText()?.trim()?.toFloatOrNull() ?: 0f; if (tv.isEmpty() && tvGain > 0) File(d, "fondo.wav").takeIf { it.exists() }?.let { tv = pcm(it) } }
        if (tvGain > 0 && tv.isNotEmpty()) for (i in f.indices) { f[i] = (f[i] + tv[tvAt] * tvGain).toInt().coerceIn(-32768, 32767).toShort(); tvAt = (tvAt + 1) % tv.size }
        if (n++ % 3 == 0 && at >= voice.size) { val w = File(d, "mic.wav"); if (w.exists()) { val b = w.readBytes(); w.delete(); at = 0
            voice = ShortArray((b.size - 46) / 2) { (b[46 + it * 2].toInt() and 255 or (b[47 + it * 2].toInt() shl 8)).toShort() }; CallJournal.log("prueba: voz empieza") }
            gain = File(d, "eco").takeIf { it.exists() }?.readText()?.trim()?.toFloatOrNull() ?: 0f }
        synchronized(eco) { for (i in f.indices) { val e = (if (eco.isEmpty()) 0f else eco.poll()!! * gain) + (if (tone.isEmpty()) 0f else tone[toneAt++ % tone.size] * gain)
            f[i] = (f[i] + (if (at < voice.size) voice[at++].toInt() else 0) + e).toInt().coerceIn(-32768, 32767).toShort() } }
        if (voice.isNotEmpty() && at >= voice.size) { voice = ShortArray(0); at = 0; CallJournal.log("prueba: voz acaba") }
    }
    fun echo(b: ByteArray, off: Int, len: Int, rate: Int) = synchronized(eco) { if (gain > 0) for (i in 0 until len / 2) { acc += MicFormat.RATE; if (acc >= rate) { acc -= rate
        eco += (b[off + i * 2].toInt() and 255 or (b[off + i * 2 + 1].toInt() shl 8)).toShort() } } }
    fun quiet() = synchronized(eco) { eco.clear() }
    /** El tono que suena, que también se cuela por el micrófono de mentira. */
    private var tone = ShortArray(0); private var toneAt = 0
    fun tone(name: String, pcm: ShortArray) { synchronized(eco) { tone = pcm; toneAt = 0 }; CallJournal.log("prueba: tono ${name.ifEmpty { "no" }}") }
}
