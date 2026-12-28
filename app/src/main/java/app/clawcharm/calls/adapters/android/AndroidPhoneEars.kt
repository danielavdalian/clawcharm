package app.clawcharm.calls.adapters.android

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import app.clawcharm.BuildConfig
import app.clawcharm.calls.domain.MicFormat
import app.clawcharm.calls.ports.Journal
import app.clawcharm.calls.ports.PhoneEars
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.testbench.TestBench
import app.clawcharm.shared.time.Timer
import java.io.IOException
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

class AndroidPhoneEars(private val app: Context, private val timer: Timer, private val journal: Journal) : PhoneEars {
    private class Engine(val who: ComponentName?, val lang: String?, val piped: Boolean)
    private lateinit var host: PhoneEars.Host
    private var engines = emptyList<Engine>()
    private var engine = 0
    private var misses = 0
    private var rec: SpeechRecognizer? = null
    private var ends: Array<ParcelFileDescriptor>? = null
    private val pipe = LinkedBlockingDeque<ShortArray>(200) // 4 s de margen si el reconocedor tarda en abrir
    @Volatile private var pouring = false

    override val piped get() = engines.getOrNull(engine)?.piped == true
    override val able get() = engines().isNotEmpty()
    override fun choose(host: PhoneEars.Host) { this.host = host; engines = engines(); engine = 0; misses = 0 }
    override fun send(frame: ShortArray) { while (!pipe.offer(frame)) pipe.poll() }
    override fun clear() = pipe.clear()
    /** Se le cierra el audio al reconocedor para que dé ya la frase entera. Lo que digas mientras se reabre queda guardado. */
    override fun flush() { if (rec != null) pouring = false }
    override fun stop() { rec?.let { runCatching { it.cancel(); it.destroy() } }; rec = null; ends?.forEach { runCatching { it.close() } }; ends = null }

    /** Con qué escuchar: en continuo con cada reconocedor del móvil y, si ninguno puede, por turnos. */
    private fun engines(): List<Engine> {
        val all = app.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
        val (google, others) = all.partition { it.packageName.startsWith("com.google.") }
        val who = (if (SpeechRecognizer.isRecognitionAvailable(app)) listOf(null) else emptyList<ComponentName?>()) + google + others
        val mine = Language.tag
        // En continuo, solo el reconocedor elegido en el móvil y los de Google: el audio de la llamada no se reparte por otras apps.
        val live = if (Build.VERSION.SDK_INT >= 33 && !(BuildConfig.PRUEBA && TestBench.turns)) (who - others.toSet()).distinct().map { Engine(it, mine, true) } else emptyList()
        return live + who.map { Engine(it, mine, false) } + who.map { Engine(it, null, false) }
    }
    private fun next() { engine++; journal.log("otro reconocedor: $engine"); if (engine < engines.size) host.engineChanged() }

    override fun listen() {
        if (rec != null) return
        val e = engines.getOrNull(engine) ?: return host.deaf(tr("Este móvil no puede escucharte: le falta el reconocimiento de voz en tu idioma. Elige en los ajustes que te escuche tu OpenClaw."))
        if (!e.piped && !host.free) return
        val r = if (e.who == null) SpeechRecognizer.createSpeechRecognizer(app) else SpeechRecognizer.createSpeechRecognizer(app, e.who)
        rec = r
        Session(e, r).start()
    }

    private inner class Session(private val e: Engine, private val r: SpeechRecognizer) : RecognitionListener {
        private val at = timer.now
        private val mine get() = rec === r
        private var got = false
        private fun again(ms: Long) { if (mine) { stop(); host.segmentLost() }; host.again(ms) }
        private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

        fun start() {
            r.setRecognitionListener(this)
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).apply { if (e.lang != null) putExtra(RecognizerIntent.EXTRA_LANGUAGE, e.lang) }
            if (e.piped && Build.VERSION.SDK_INT >= 33) {
                val p = try { ParcelFileDescriptor.createPipe() } catch (x: Exception) { return again(1000) }
                ends = p
                i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, p[0]).putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT).putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, MicFormat.RATE)
                    .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                pouring = true; Thread({ pour(p[1]) { mine && pouring } }, "tubo").start()
                timer.after(100, Useless())
            }
            try { r.startListening(i) } catch (x: Exception) { journal.log("reconocedor: ${x.javaClass.simpleName}"); next(); again(300) }
        }
        /** Si hay voz y no llega ni una palabra, ese reconocedor no acepta el audio en continuo: se prueba otro. */
        private inner class Useless : Runnable {
            private var loud = 0
            override fun run() {
                if (!mine || got || host.everHeard) return
                if (host.voiceNow) loud++
                if (loud >= 30) { next(); again(0) } else timer.after(100, this)
            }
        }

        override fun onPartialResults(b: Bundle?) { if (mine && best(b).isNotBlank()) { got = true; heard(best(b), false) } }
        override fun onSegmentResults(b: Bundle) { if (mine) { got = true; heard(best(b), true) } }
        override fun onResults(b: Bundle?) { if (mine) { heard(best(b), true); again(if (e.piped) 0 else 700) } }
        override fun onEndOfSegmentedSession() { if (mine) again(0) }
        private fun heard(t: String, final: Boolean) { if (t.isNotBlank()) misses = 0; host.hear(t, final) }
        override fun onError(x: Int) {
            if (!mine) return
            val took = timer.now - at; journal.log("reconocedor: error $x a los $took ms")
            when (x) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { stop(); host.deaf(tr("Falta el permiso del micrófono.")) }
                    else { next(); again(100) } // el permiso le falta al reconocedor, no a esta app
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    if (!e.piped) { misses = 0; host.deafNoMore() }
                    if (took < 1000 && !got && !host.everHeard && ++misses % 6 == 0) next()
                    again(if (took < 1000) 300 else 0)
                }
                // 12, 13 y 14: el reconocedor no tiene ese idioma. Se prueba el siguiente.
                12, 13, 14 -> { next(); again(100) }
                else -> {
                    if (++misses % 3 == 0) { if (engine < engines.size - 1) next() else host.deaf(tr("No consigo escucharte. Lo sigo intentando.")) }
                    again(700)
                }
            }
        }
        override fun onReadyForSpeech(p: Bundle?) { journal.log("reconocedor listo: ${timer.now - at} ms") }
        override fun onBeginningOfSpeech() {} ; override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {} ; override fun onEndOfSpeech() {} ; override fun onEvent(t: Int, p: Bundle?) {}
    }

    private fun pour(w: ParcelFileDescriptor, alive: () -> Boolean) {
        try { ParcelFileDescriptor.AutoCloseOutputStream(w).use { o ->
            val b = ByteArray(MicFormat.FRAME * 2)
            while (alive()) {
                val f = pipe.poll(40, TimeUnit.MILLISECONDS) ?: continue
                for (i in f.indices) { b[i * 2] = f[i].toByte(); b[i * 2 + 1] = (f[i].toInt() shr 8).toByte() }
                try { o.write(b) } catch (e: IOException) { pipe.offerFirst(f); throw e }
            }
        } } catch (_: Exception) {}
    }
}
