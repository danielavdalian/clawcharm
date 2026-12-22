package app.langosta.maqueta

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.WindowManager
import android.widget.Toast
import java.io.File

/** Una nota de voz: mantienes pulsada la mascota, hablas y sueltas. */
object Nota {
    enum class Step { OFF, WAIT, REC, READY }
    var step = Step.OFF; private set
    /** El dedo está lejos: al soltar se descarta. */
    var away = false; private set
    private var held = false
    private var startedAt = 0L
    private var ms = 0L
    private var host: NoteActivity? = null
    private var rec: MediaRecorder? = null
    private var file: File? = null
    private var ears: SpeechRecognizer? = null
    private var said = ""; private var part = ""
    private val h = Handler(Looper.getMainLooper())
    private const val MAX_MS = 5 * 60_000
    private const val MIN_MS = 700L
    val on get() = step != Step.OFF
    val label get() = when {
        step == Step.WAIT || step == Step.REC && away -> if (away) tr("Suelta para cancelar") else tr("Un momento")
        step == Step.REC -> { val s = (SystemClock.elapsedRealtime() - startedAt) / 1000; "● %d:%02d · ".format(s / 60, s % 60) + tr("suelta para enviar") }
        else -> tr("Enviando")
    }

    /** Android solo deja usar el micrófono con una pantalla delante: se abre una transparente que no quita el toque. */
    fun press(c: Context) {
        if (on) return
        step = Step.WAIT; away = false; held = true; said = ""; part = ""; ms = 0
        c.startActivity(Intent(c, NoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)); Claw.changed()
        h.postDelayed({ if (step == Step.WAIT && host == null) end() }, 4000)
    }
    fun move(far: Boolean) { if (far != away && held) { away = far; Claw.changed() } }
    fun release(cancel: Boolean) {
        if (!held) return
        held = false; if (cancel) away = true
        if (step == Step.REC) stop()
    }

    fun attach(a: NoteActivity) {
        host = a
        if (step != Step.WAIT) { if (step == Step.OFF) a.finish(); return }
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { held = false; a.solid(); Prefs.setAskedMic(a); a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return }
        if (!held) { say(tr("Mantenla pulsada mientras hablas y suelta para enviar.")); end(); return }
        if (Claw.notesByPhone()) listen(a) else record(a)
    }
    fun allowed(a: Activity, ok: Boolean) {
        if (ok) say(tr("Ya puedes: mantenla pulsada, habla y suelta.")) else { say(tr("Falta el permiso del micrófono.")); a.startActivity(MainActivity.intent(a)) }
        end() }
    fun detach(a: NoteActivity) { if (host === a) { host = null; if (on) { release(true); end() } } }

    private fun record(a: Activity) {
        val f = File(a.cacheDir, "nota.ogg"); f.delete(); file = f
        @Suppress("DEPRECATION") val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(a) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC); r.setOutputFormat(MediaRecorder.OutputFormat.OGG); r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
            r.setAudioChannels(1); r.setAudioSamplingRate(48_000); r.setAudioEncodingBitRate(32_000); r.setMaxDuration(MAX_MS); r.setOutputFile(f.path)
            r.setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED && step == Step.REC) { say(tr("Cinco minutos es el máximo.")); stop() } }
            r.prepare(); r.start()
        } catch (e: Exception) { r.release(); say(tr("No puedo abrir el micrófono.")); end(); return }
        rec = r; begin()
    }
    private fun begin() { startedAt = SystemClock.elapsedRealtime(); step = Step.REC; Claw.changed() }

    /** Tu OpenClaw no sabe transcribir, o prefieres que escuche el móvil: se manda el texto. */
    private fun listen(a: Activity) {
        if (!SpeechRecognizer.isRecognitionAvailable(a)) { say(tr("Ni tu OpenClaw ni este móvil pueden transcribir audios.")); end(); return }
        val r = SpeechRecognizer.createSpeechRecognizer(a); ears = r
        fun go() = r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, L.tag).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        fun closed(t: String) { if (ears !== r) return; said = "$said $t".trim(); part = ""; if (step == Step.REC) h.post { if (ears === r && step == Step.REC) go() } else finishHearing() }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(b: Bundle?) { best(b).takeIf { it.isNotBlank() }?.let { part = it } }
            override fun onResults(b: Bundle?) = closed(best(b).ifBlank { part })
            override fun onError(x: Int) {
                if (x == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || x == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || x == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    if (ears === r) { say(tr("Este móvil no entiende audios en tu idioma. Escríbelo en el chat.")); end() }
                } else h.postDelayed({ closed(part) }, 150) }
            override fun onReadyForSpeech(p: Bundle?) {} ; override fun onBeginningOfSpeech() {} ; override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {} ; override fun onEndOfSpeech() {} ; override fun onEvent(t: Int, p: Bundle?) {}
        })
        go(); begin()
    }
    private fun finishHearing() {
        val t = said; ears?.let { runCatching { it.destroy() } }; ears = null
        if (t.isBlank()) { say(tr("No te he oído nada.")); end() } else deliver { Claw.send(t) }
    }

    private fun stop() {
        ms = SystemClock.elapsedRealtime() - startedAt; step = Step.READY; Claw.changed()
        val r = rec; rec = null
        // Deja entrar la última sílaba antes de cerrar.
        if (r != null) h.postDelayed({
            val ok = runCatching { r.stop() }.isSuccess; r.release()
            val b = file?.takeIf { ok && it.exists() }?.readBytes(); file?.delete()
            when {
                away -> { say(tr("Audio descartado.")); end() }
                ms < MIN_MS -> { say(tr("Mantenla pulsada mientras hablas y suelta para enviar.")); end() }
                b == null || b.isEmpty() -> { say(tr("No se ha podido grabar el audio.")); end() }
                else -> { val x = if (BuildConfig.PRUEBA) Prueba.note() ?: b else b; deliver { Claw.sendNote(x, ms) } }
            } }, 150)
        else ears?.let { e ->
            if (away || ms < MIN_MS) { say(if (away) tr("Audio descartado.") else tr("Mantenla pulsada mientras hablas y suelta para enviar.")); end() }
            else { runCatching { e.stopListening() }; h.postDelayed({ if (ears === e) { said = "$said $part".trim(); finishHearing() } }, 5000) } }
    }
    private fun deliver(send: () -> Unit) {
        val a = host ?: return end()
        a.solid(); a.busy = true
        Gate.open(a, tr("Enviar el audio"), Sit.NOTE, ok = { val e = Claw.unlock(); if (e != null) say(e) else send(); end() }, no = { say(tr("Audio descartado.")); end() })
    }
    private fun end() {
        step = Step.OFF; held = false; away = false
        rec?.let { r -> runCatching { r.stop() }; r.release() }; rec = null; ears?.let { runCatching { it.destroy() } }; ears = null; file?.delete()
        host?.let { it.finish(); it.overridePendingTransition(0, 0) }; host = null; Claw.changed()
    }
    private fun say(s: String) { host?.let { Toast.makeText(it.applicationContext, s, Toast.LENGTH_LONG).show() } }
}

/** Transparente y sin tocar nada: solo está para poder grabar y pedir la huella. */
class NoteActivity : Activity() {
    var busy = false
    private var started = false
    private val pass = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
    override fun onCreate(b: Bundle?) { super.onCreate(b); window.addFlags(pass); setContentView(android.view.View(this)) }
    override fun onResume() { super.onResume(); if (!started) { started = true; Nota.attach(this) } }
    fun solid() = window.clearFlags(pass)
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) = Nota.allowed(this, r.firstOrNull() == PackageManager.PERMISSION_GRANTED)
    override fun onDestroy() { Nota.detach(this); super.onDestroy() }
}
