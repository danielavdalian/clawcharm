package app.clawcharm.chat

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import app.clawcharm.BuildConfig
import app.clawcharm.MainActivity
import app.clawcharm.appSettings
import app.clawcharm.conversation
import app.clawcharm.lock.Gate
import app.clawcharm.lock.Sit
import app.clawcharm.shared.Changes
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.testbench.TestBench
import java.io.File

/**
 * Una nota de voz: mantienes pulsado, hablas y sueltas, en la mascota o en el micrófono del chat. A tu agente le llega el audio tal cual.
 * En el chat, además, la puedes fijar para seguir sin el dedo y escucharla antes de mandarla.
 */
object NoteRecorder {
    /** HEAR: ya está grabada y decides si la mandas. */
    enum class Step { OFF, WAIT, REC, HEAR, READY }
    var step = Step.OFF; private set
    /** El dedo está lejos: al soltar se descarta. */
    var away = false; private set
    /** Se graba desde el chat: ahí ya has pasado por la huella. */
    var inChat = false; private set
    /** Fijada: sigue grabando sin el dedo. */
    var locked = false; private set
    /** Cuánto dura, una vez grabada. */
    var ms = 0L; private set
    /** Lo grabado, mientras decides. */
    var take: ByteArray? = null; private set
    private var held = false
    /** Se está cerrando para que la escuches, no para mandarla. */
    private var toHear = false
    private var startedAt = 0L
    private var host: Activity? = null
    private var rec: MediaRecorder? = null
    private var file: File? = null
    private val h = Handler(Looper.getMainLooper())
    private const val MAX_MS = 5 * 60_000
    private const val MIN_MS = 700L
    val on get() = step != Step.OFF
    /** Depende del dedo, de principio a fin. */
    val byHand get() = on && !locked && !toHear && step != Step.HEAR
    /** Va de camino. */
    val sending get() = step == Step.READY && !toHear && !away
    /** Lo que llevas grabado. */
    val clock get() = time(SystemClock.elapsedRealtime() - startedAt)
    fun time(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
    val label get() = when {
        step == Step.WAIT || step == Step.REC && away -> if (away) tr("Suelta para cancelar") else tr("Un momento")
        step == Step.REC -> "● $clock · " + tr("suelta para enviar")
        else -> tr("Enviando")
    }

    /** Android solo deja usar el micrófono con una pantalla delante: se abre una transparente que no quita el toque. */
    fun press(c: Context) {
        if (on) return
        ready(); c.startActivity(Intent(c, NoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)); Changes.tell()
        h.postDelayed({ if (step == Step.WAIT && host == null) end() }, 4000)
    }
    private fun ready() { NotePlayer.stop(); step = Step.WAIT; away = false; held = true; ms = 0 }
    /** Desde el chat. Si falta el permiso, lo pide. [hands]: ya fijada, para quien no puede mantener el dedo, como con un lector de pantalla. */
    fun start(a: ChatActivity, hands: Boolean = false) {
        if (on) return
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { appSettings.setAskedMic(); a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return }
        ready(); inChat = true; host = a; if (hands) { held = false; locked = true }
        record(a)
    }
    fun move(far: Boolean) { if (far != away && held) { away = far; Changes.tell() } }
    /** Ya puedes levantar el dedo. Devuelve si se ha fijado ahora. */
    fun lock(): Boolean {
        if (!held || !inChat || step != Step.REC) return false
        held = false; away = false; locked = true; Changes.tell(); return true
    }
    /** El dedo se ha levantado. */
    fun release(cancel: Boolean) {
        if (!held) return
        held = false; if (cancel) away = true
        if (step == Step.REC) stop()
    }
    /** Para de grabar y la deja lista para escucharla. Sirve también si el sistema te quita el dedo: así ni se manda ni se pierde. */
    fun hear() { if (inChat && step == Step.REC) { held = false; away = false; stop(hear = true) } }
    fun send() { if (step == Step.REC) stop() else if (step == Step.HEAR) take?.let { step = Step.READY; deliver(it) } }
    fun discard() { if (step == Step.REC) { away = true; stop() } else if (step == Step.HEAR) end() }

    fun attach(a: NoteActivity) {
        host = a
        if (step != Step.WAIT) { if (step == Step.OFF) a.finish(); return }
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { held = false; a.solid(); appSettings.setAskedMic(); a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return }
        if (!held) { say(tr("Mantenla pulsada mientras hablas y suelta para enviar.")); end(); return }
        record(a)
    }
    fun allowed(a: Activity, ok: Boolean) {
        if (ok) say(tr("Ya puedes: mantenla pulsada, habla y suelta.")) else { say(tr("Falta el permiso del micrófono.")); a.startActivity(MainActivity.intent(a)) }
        end() }
    fun detach(a: Activity) {
        // Si ya le has dado a enviar, cerrar el chat no lo para.
        if (host !== a || inChat && step == Step.READY && !toHear) return
        if (inChat && on) say(tr("Audio descartado."))
        host = null; if (on) end()
    }

    private fun record(a: Activity) {
        val f = File(a.cacheDir, "nota.ogg"); f.delete(); file = f
        @Suppress("DEPRECATION") val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(a) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC); r.setOutputFormat(MediaRecorder.OutputFormat.OGG); r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
            r.setAudioChannels(1); r.setAudioSamplingRate(48_000); r.setAudioEncodingBitRate(32_000); r.setMaxDuration(MAX_MS); r.setOutputFile(f.path)
            // En el chat no se manda sin que lo digas tú: se queda para escucharla.
            r.setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED && step == Step.REC) { say(tr("Cinco minutos es el máximo.")); if (inChat) hear() else stop() } }
            r.prepare(); r.start()
        } catch (e: Exception) { r.release(); say(tr("No puedo abrir el micrófono.")); end(); return }
        rec = r; startedAt = SystemClock.elapsedRealtime(); step = Step.REC; Changes.tell()
    }

    private fun stop(hear: Boolean = false) {
        val r = rec ?: return end(); val f = file; rec = null
        ms = SystemClock.elapsedRealtime() - startedAt; toHear = hear; step = Step.READY; Changes.tell()
        // Deja entrar la última sílaba antes de cerrar.
        h.postDelayed({
            val ok = runCatching { r.stop() }.isSuccess; r.release()
            if (file === f) {
                val b = f?.takeIf { ok && it.exists() }?.readBytes()?.let { if (BuildConfig.PRUEBA) TestBench.note() ?: it else it }; f?.delete()
                when {
                    away || ms < MIN_MS -> { dropped(); end() }
                    b == null || b.isEmpty() -> { say(tr("No se ha podido grabar el audio.")); end() }
                    hear -> { take = b; toHear = false; step = Step.HEAR; Changes.tell() }
                    else -> deliver(b)
                }
            } }, 150)
    }
    /** Por qué no se manda. En el chat, si lo descartas tú, no hace falta contártelo. */
    private fun dropped() = when {
        away -> if (!inChat) say(tr("Audio descartado.")) else {}
        !inChat -> say(tr("Mantenla pulsada mientras hablas y suelta para enviar."))
        locked -> say(tr("El audio es demasiado corto."))
        else -> say(tr("Mantén pulsado para grabar. Desliza hacia arriba para fijar."))
    }
    private fun deliver(ogg: ByteArray) {
        fun go() { val e = OpenClaw.unlock(); if (e != null) say(e) else { val id = conversation.sendNote(ogg, ms); if (conversation.open) NotePlayer.keep(id, ogg) }; end() }
        if (inChat) return go()
        val a = host as? NoteActivity ?: return end()
        a.solid(); a.busy = true
        Gate.open(a, tr("Enviar el audio"), Sit.NOTE, ok = ::go, no = { say(tr("Audio descartado.")); end() })
    }
    private fun end() {
        NotePlayer.stop(NotePlayer.MINE)
        step = Step.OFF; held = false; away = false; locked = false; toHear = false; take = null
        rec?.let { r -> runCatching { r.stop() }; r.release() }; rec = null; file?.delete(); file = null
        (host as? NoteActivity)?.let { it.finish(); it.overridePendingTransition(0, 0) }; host = null; inChat = false; Changes.tell()
    }
    private fun say(s: String) { host?.let { Toast.makeText(it.applicationContext, s, Toast.LENGTH_LONG).show() } }
}
