package app.clawcharm

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.text.Normalizer
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

/**
 * La llamada, en directo. El micrófono está abierto siempre, también mientras ella piensa o habla.
 * Lo que dices se transcribe sobre la marcha (ElevenLabs en tu OpenClaw o, si no está puesto, el móvil), entra en la
 * conversación de tu agente con permiso de propietario y vuelve con la voz que tiene puesta tu OpenClaw.
 * Si hablas mientras habla ella, se calla en cuanto detecta tu voz y te cede el turno en cuanto entiende una palabra.
 */
object Voice {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var c: Call? = null
    private var gen = 0
    private val gw get() = Claw.owner
    private val now get() = SystemClock.elapsedRealtime()
    /** Solo tiempos, nunca lo que se dice. */
    fun log(s: String) { Log.i("ClawcharmVoz", s) }

    // ---- Ciclo ----
    fun start(ctx: Context, call: Call) {
        app = ctx.applicationContext; c = call; gen++; hinted = false; handed = false; told = false; times = Tiempos(); local = false; sttFails = 0; speakVia = "talk.speak"; tune = 0; langOk = true; heardVoice = false
        voices = 0; heardFor.fill(0); passedAt = now; down = Mic.Baja(); dots = false; vad = Vad().also { it.strict(Prefs.hush(app), 50) }; door = Puerta(); tone = Tono(); measuring = false; known = Prefs.loud(app); doorAt = now + 15_000; loudYet = false; cuts = IntArray(3); falseCuts.clear(); lately.clear(); softAt = -9999L; everHeard = false; tailLag = 500; skip.clear(); backlog.clear(); pipe.clear(); clearTurn(); usedRaw = emptyList(); rawSeen = emptyList(); segEcho = false
        if (BuildConfig.PRUEBA) Prueba.init(app)
        resetSpeech(); route = Route(app) { vad.forget(); door.forget(); falseCuts.clear(); Claw.changed() }.also { it.open() }; focus(true)
        val g = gen; h.postDelayed({ if (g == gen && c?.ready == false) Claw.endCall(tr("No he podido hablar con tu OpenClaw. %s", gw.reason).trim()) }, 25_000)
        linkChanged()
    }
    fun stop() {
        if (c?.ready == true) times.info("${vad.numbers()}; ${door.numbers()}; cortes: voz ${cuts[0]}, texto ${cuts[1]}, para nada ${cuts[2]}")
        times.save(app); gen++; closeStt(); stopLocal(); mic?.quit(); mic = null; resetSpeech(); speaker?.kill(); speaker = null
        focus(false); route?.close(); route = null; h.removeCallbacks(turn); h.removeCallbacks(cut); h.removeCallbacks(doubt); level = 0f; c = null
    }
    private var route: Route? = null
    @Volatile private var measuring = false
    /** Ignorar la tele y el ruido. Al ponerlo se calla un momento y mide lo que hay de fondo. */
    fun hush(on: Boolean) {
        val call = c ?: return; Prefs.setHush(app, on); if (softPaused) resume(); falseCuts.clear(); door.forget(); clearTurn(); usedRaw = rawSeen
        vad.strict(on, 100); if (!on) { call.note = ""; Claw.changed(); return }
        measuring = true; talking = false; speaker?.hold(true); player?.let { runCatching { it.pause() } }; note(tr("Un momento sin hablar: mido el ruido."), "ruido")
        val g = gen; h.postDelayed({ if (g == gen && measuring) { measuring = false; if (c?.phase == Mood.TALK) { talking = sounding; speaker?.hold(false); player?.let { runCatching { it.start() } } }
            if (c?.noteBy == "ruido") note(tr("Listo. Háblame cerca del móvil."), "ruido"); h.postDelayed({ if (g == gen && c?.noteBy == "ruido") note("") }, 5000) } }, 2200)
    }
    val exits get() = route?.exits.orEmpty()
    val exit get() = route?.now
    fun exit(e: Exit) { route?.choose(e); Claw.changed() }

    private val cut = Runnable { Claw.endCall(tr("Se perdió la conexión con tu equipo.")) }
    fun linkChanged() {
        val call = c ?: return
        h.removeCallbacks(cut)
        if (!gw.on) { sttId = null; if (call.ready) { call.ready = false; call.caption = tr("Se ha ido la conexión. La recupero."); h.postDelayed(cut, 30_000) }; return }
        if (call.ready || opening) return
        if (Claw.catalog == null) { val g = gen; Claw.loadCatalog(gw, 5) { if (g == gen && gw.on) openStt() } } else openStt()
    }
    private fun live() {
        val call = c ?: return
        if (call.ready) return
        call.ready = true; call.caption = if (piped) tr("Habla cuando quieras. También puedes interrumpirme.") else tr("Te escucho.")
        if (call.reason?.isNotBlank() == true && !heardVoice) { heardVoice = true; call.caption = call.reason; call.phase = Mood.TALK; feed("motivo", call.reason, true) }
        Claw.changed(); listen()
    }
    private var heardVoice = false
    private var hinted = false
    private fun note(s: String, by: String = "") { c?.let { it.note = s; it.noteBy = by }; Claw.changed() }
    fun muteChanged() { if (c?.muted == true) { h.removeCallbacks(turn); clearTurn(); usedRaw = rawSeen; if (softPaused) resume() }; if (local && !piped) { if (c?.muted == true) stopLocal() else listen() } }

    // ---- Micrófono, siempre abierto ----
    private var mic: Mic? = null
    private var vad = Vad()
    private var door = Puerta()
    /** El detector ya te ha notado en esta llamada. Si hablas tan bajo que no te nota, a los 15 s se deja pasar todo, para no dejarte sin voz. */
    @Volatile private var loudYet = false
    private var doorAt = 0L; private var known = false
    private var cuts = IntArray(3)
    /** Para que la pantalla enseñe que te está oyendo. */
    @Volatile var level = 0f; private set
    @Volatile private var talking = false
    private var down = Mic.Baja()
    private val batch = java.io.ByteArrayOutputStream()
    private val backlog = ArrayDeque<String>()
    private val pipe = LinkedBlockingDeque<ShortArray>(200) // 4 s de margen si el reconocedor tarda en abrir

    private fun openMic() {
        if (mic != null) return
        val g = gen
        mic = Mic(each = { f -> frame(f) }, broken = { h.post { if (g == gen) { mic = null; note(tr("No puedo abrir el micrófono. Lo sigo intentando.")); h.postDelayed({ if (g == gen && (!local || piped)) openMic() }, 2000) } } }).also { it.start() }
    }
    private fun frame(f: ShortArray) {
        val muted = c?.muted != false
        if (muted) f.fill(0)
        if (vad.feed(f, talking)) { val on = vad.on; h.post { voice(on) } }
        level = vad.level
        if (vad.on && !talking) loudYet = true
        val pass = door.pass(f, vad.near, vad.soft)
        if (door.open) passedAt = now; if (vad.soft && tone.voiced(f)) heardAdd() else tone.skip(f)
        // Si nunca te ha notado, no se sabe si hablas flojo: pasa todo hasta que te oiga una vez.
        if (talking) doorAt += 20 // mientras habla ella no se espera que digas nada
        for (x in if (loudYet || vad.strict || known && now < doorAt) pass else listOf(f)) send(x)
    }
    private fun send(f: ShortArray) {
        if (local) { while (!pipe.offer(f)) pipe.poll() ; return }
        synchronized(batch) { batch.write(down.ulaw(f)); if (batch.size() < 640) return
            val s = Base64.encodeToString(batch.toByteArray(), Base64.NO_WRAP); batch.reset(); h.post { append(s) } }
    }
    private fun append(s: String) {
        if (c == null || local) return
        backlog += s; while (backlog.size > 40) backlog.removeFirst() // hasta 3 s guardados mientras se abre la escucha
        val id = sttId ?: return; if (id !in readyIds) return
        while (backlog.isNotEmpty()) gw.request("talk.session.appendAudio", JSONObject().put("sessionId", id).put("audioBase64", backlog.removeFirst()), 10_000)
    }

    // ---- Oír: ElevenLabs a través de OpenClaw ----
    private var sttId: String? = null
    private var opening = false
    private var langOk = true // decirle el idioma a quien transcribe
    private var sttFails = 0
    @Volatile private var local = false
    private val readyIds = HashSet<String>()

    private fun openStt() {
        if (c == null || opening) return
        if (local) { live(); return }
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { note(tr("Falta el permiso del micrófono.")); live(); return }
        val ears = Claw.ears() ?: run { goLocal(tr("Te escucha el móvil.")); return }
        opening = true; val g = gen
        val p = JSONObject().put("mode", "transcription").put("transport", "gateway-relay").put("brain", "none").put("provider", ears)
        val hinted = langOk; if (hinted) p.put("language", L.talk)
        gw.request("talk.session.create", p, 15_000) { r, e ->
            opening = false
            val id = r?.optString("sessionId").orEmpty()
            if (g != gen) { if (id.isNotEmpty()) gw.request("talk.session.close", JSONObject().put("sessionId", id)); return@request }
            if (e != null) { if (e.code == "CLOSED") return@request; if (hinted) { langOk = false; openStt(); return@request }; sttBroken(e.message.orEmpty()); return@request }
            val a = r!!.optJSONObject("audio")
            if (a != null && (a.optString("inputEncoding", "g711_ulaw") != "g711_ulaw" || a.optInt("inputSampleRateHz", 8000) != 8000)) {
                gw.request("talk.session.close", JSONObject().put("sessionId", id)); goLocal(tr("Tu OpenClaw pide otro formato de audio; te escucha el móvil.")); return@request }
            sttId = id; openMic()
            if (id in readyIds) live() else h.postDelayed({ if (g == gen && sttId == id && c?.ready == false) sttBroken(tr("No contesta")) }, 12_000)
            // OpenClaw corta cada escucha a los 30 minutos: se renueva antes, en un silencio.
            h.postDelayed({ if (g == gen && sttId == id) renew() }, 25 * 60_000L)
        }
    }
    private fun renew() { if (turnText().isEmpty() && !vad.on) { closeStt(); openStt() } else { val g = gen; h.postDelayed({ if (g == gen) renew() }, 2000) } }
    private fun closeStt() { sttId?.let { gw.request("talk.session.close", JSONObject().put("sessionId", it)) }; sttId = null; readyIds.clear() }
    private fun sttBroken(why: String) {
        sttId = null
        if (++sttFails <= 2) { val g = gen; h.postDelayed({ if (g == gen && gw.on && sttId == null) openStt() }, 700L * sttFails) }
        else { log("escucha: $why"); goLocal(tr("Tu OpenClaw no puede escuchar ahora. Te escucha el móvil.")) }
    }

    fun event(p: JSONObject) {
        val id = p.optString("transcriptionSessionId"); if (id.isEmpty()) return
        val type = p.optString("type")
        if (type == "ready") { readyIds += id; if (id == sttId) live(); return }
        if (id != sttId) return
        when (type) {
            "partial" -> { sttFails = 0; hear(p.optString("text"), false) }
            "transcript" -> hear(p.optString("text"), true)
            "error" -> { sttId = null; segmentLost(); sttBroken(p.optString("message").take(90)) }
            "close" -> { sttId = null; segmentLost(); if (c != null && !opening) openStt() }
        }
    }

    // ---- Tu turno ----
    private var said = ""                       // frases ya cerradas de este turno
    private var part = ""                       // lo que se está transcribiendo ahora mismo
    private var rawSeen = emptyList<String>()   // la frase abierta, tal como llega
    private var usedRaw = emptyList<String>()   // lo que ya se envió de la frase abierta
    private var segEcho = false                 // la frase abierta empezó con ella hablando
    private var textAt = 0L; private var turnAt = 0L; private var sentAt = 0L; private var spokeAt = 0L; private var tailLag = 500L
    private var fromTalk = false                // este turno empezó cortándola
    private var held = false                    // tienes tú la palabra: ella no suena
    private var everHeard = false
    private fun caption(s: String) { c?.let { it.caption = s; Claw.changed() } }
    private fun turnText() = "$said $part".trim()
    private fun clearTurn() { said = ""; part = ""; fromTalk = false; held = false }
    private fun segmentLost() { if (part.isNotEmpty()) { said = turnText(); part = "" }; rawSeen = emptyList(); usedRaw = emptyList(); segEcho = false }

    private fun hear(text: String, final: Boolean) {
        val call = c ?: return
        val raw = Words.split(text); if (raw.isNotEmpty() && !everHeard) { everHeard = true; log("primera transcripcion") }
        if (raw.isNotEmpty()) deafNoMore()
        if (raw.isNotEmpty() && ghost(raw.size, raw.sumOf { it.length })) { log("fantasma: ${raw.size} palabras, tono ${heardMs()} ms, hace ${now - passedAt} ms"); if (final) { rawSeen = emptyList(); usedRaw = emptyList(); segEcho = false }; return }
        if (call.muted || !call.ready || measuring) { rawSeen = if (final) emptyList() else raw; usedRaw = rawSeen; return }
        if (call.phase == Mood.TALK || now - spokeAt < 1500) segEcho = true
        val changed = raw != rawSeen; rawSeen = raw
        var w = raw
        if (usedRaw.isNotEmpty()) {
            // Esa frase ya se envió: solo cuenta lo nuevo, si has seguido hablando o si faltaba el final.
            w = if (vad.lastVoice > sentAt + 150) raw.drop(usedRaw.size)
                else if (final && (call.phase == Mood.THINK || call.phase == Mood.WORK) && Words.starts(raw, usedRaw)) raw // faltaba el final: va la frase entera
                else emptyList()
        }
        if (segEcho && w.isNotEmpty()) w = Words.withoutEcho(w, lately.map { it.first }, sure = sureVoice, voiced = softPaused || now - softAt < 2500)
        if (final) { rawSeen = emptyList(); usedRaw = emptyList(); segEcho = false }
        if (w.isEmpty()) { if (final && part.isNotEmpty()) { said = turnText(); part = "" }; return }
        if (call.phase != Mood.IDLE) takeFloor()
        if (turnText().isEmpty()) turnAt = now
        held = true
        val t = w.joinToString(" ")
        if (changed || final) { if (part != t) textAt = now }
        if (final) { val lag = (textAt - vad.lastVoice).coerceIn(0, 3000); tailLag = maxOf(tailLag * 7 / 10, lag); said = "$said $t".trim(); part = "" } else part = t
        call.caption = tr("Tú: %s", turnText()); Claw.changed()
        if (t.any { it in ".?!" }) dots = true
        h.removeCallbacks(turn); h.postDelayed(turn, 40)
    }

    /** Cuánta voz con tono ha oído el micrófono en los últimos ocho segundos y cuándo se mandó la última. */
    private var tone = Tono()
    private val heardIn = LongArray(8); private val heardFor = IntArray(8); @Volatile private var passedAt = 0L
    private fun heardAdd() { val s = now / 1000; val i = (s % 8).toInt(); if (heardIn[i] != s) { heardIn[i] = s; heardFor[i] = 0 }; heardFor[i] += 20 }
    private fun heardMs(): Int { val s = now / 1000; return heardIn.indices.sumOf { if (s - heardIn[it] < 8) heardFor[it] else 0 } }
    /** Texto sin voz que lo explique: quien transcribe a veces se inventa frases con el silencio, la tele o un golpe. */
    private fun ghost(words: Int, letters: Int) = !local && loudYet && turnText().isEmpty() && usedRaw.isEmpty() && (now - passedAt > 5000 || heardMs() < minOf(maxOf(words * 60, letters * 12), 1200))
    /** La frase va por la mitad: acaba en puntos suspensivos o sin punto, y quien transcribe sí los pone. */
    private var dots = false
    private fun halfway(): Boolean { val t = turnText(); return (dots || Claw.ears() == "elevenlabs") && !local && t.last() !in ".?!»\")" && !Words.isStop(t) || t.endsWith("-") || t.endsWith("...") || t.endsWith("…") }

    /** Has terminado cuando callas y el texto ya no cambia. Si hay ruido de fondo, manda el texto. */
    private val turn = object : Runnable { override fun run() {
        if (c == null || turnText().isEmpty()) return
        val quiet = now - vad.lastVoice; val still = now - textAt
        // Si solo te conoce por el texto (hablas muy bajo o hay eco), espera a que el texto se pare.
        if (local && part.isNotEmpty() && quiet >= 600) flush()
        // El móvil suele dar la última palabra solo al cerrar la frase: con la frase abierta no se envía, para no mandar una orden a medias.
        // Ha habido voz después del último texto: falta por llegar lo que acabas de decir.
        val owed = local && part.isEmpty() && still > quiet + 300 && quiet in 600..1500
        val done = if (owed || halfway() && quiet < 1700 && still < 3000) false else if (local && part.isNotEmpty()) still >= 3000 else if (vad.lastVoice < turnAt - 3000) still >= (if (part.isEmpty()) 700 else 1300) else if (part.isEmpty()) quiet >= 600 && still >= 60 || still >= (if (quiet < 300 && !vad.strict) 2200 else 1500) else quiet >= (tailLag + 200).coerceIn(700, 2200) && still >= 300 && voices == 0 || still >= 2500
        if (done) commit() else h.postDelayed(this, 40)
    } }
    private fun commit() {
        val call = c ?: return; val t = turnText(); val wasTalk = fromTalk; val open = part.isNotEmpty()
        log("turno: silencio=${now - vad.lastVoice} texto=${now - textAt} abierta=$open")
        clearTurn(); if (open) usedRaw = rawSeen; sentAt = now
        vad.learn(); if (loudYet != known && (loudYet || now > doorAt)) { known = loudYet; Prefs.setLoud(app, known) }
        val ours = if (Ligera.on) Claw.ours else Claw.busy
        if (Words.isStop(t) && (wasTalk || ours || Ligera.busy)) {
            // «Para», «calla», «espera»: se calla y escucha, sin darle conversación.
            Ligera.cancel(); if (ours) { Claw.run?.let { skip += it }; Claw.abort() }
            resetSpeech(); call.phase = Mood.IDLE; call.caption = tr("Vale. Te escucho."); Claw.changed(); listen(); return
        }
        times.turn(vad.lastVoice, now)
        // Si tu agente está con algo tuyo, le sigues hablando a él. Si no, contesta la voz rápida.
        if (Ligera.on) {
            if (ours) {
                val answering = Claw.mood2 == Mood.TALK
                if (answering) { Claw.run?.let { skip += it }; resetSpeech() }
                Ligera.toAgent(t); toAgent(t, if (answering) "interrupt" else "steer", ""); return
            }
            resetSpeech(); call.phase = Mood.THINK; call.caption = tr("Tú: %s", t); if (!piped) stopLocal(); firstSound = true
            val g = gen; Claw.changed()
            Ligera.ask(t) { s, words -> if (g != gen) return@ask
                if (s != null) { times.answered(Ligera.using.orEmpty(), now, true); feed("ligera${++turns}", s, true) } else handOff(words) }
            return
        }
        // Si está haciendo una tarea, lo que dices se suma a ella; si solo contestaba, tu frase sustituye a esa respuesta.
        val mode = if (!Claw.busy) null else if (Claw.working) "steer" else "interrupt"
        if (mode == "interrupt") Claw.run?.let { skip += it }
        if (mode != "steer") resetSpeech()
        call.phase = if (mode == "steer") Mood.WORK else Mood.THINK; call.caption = tr("Tú: %s", t); if (!piped) stopLocal()
        val hint = if (hinted) "" else Claw.voiceHint() + (call.reason?.takeIf { it.isNotBlank() }?.let { if (L.talk == "es") "Me has llamado tú por esto: «$it». Te contesto: " else "You called me about this: “$it”. My answer: " } ?: "")
        hinted = true; firstSound = true; Ligera.toAgent(t); times.asked(now)
        Claw.send(t, voice = true, hint = hint, queueMode = mode)
        // Hablando directo con tu agente no hay quien diga que está en ello: si tarda, lo dice la app, una vez por frase.
        val g = gen; if (mode != "steer") h.postDelayed({ if (g == gen && c === call && !held && !sounding && call.phase in listOf(Mood.THINK, Mood.WORK) && call.caption.startsWith(tr("Tú: %s", "").trim())) feed("espera${++turns}", L.pack.wait[turns % 3], true) }, 6000)
    }

    private var handed = false; private var turns = 0
    /** Que se lo pasa a tu agente se dice una vez por llamada; después basta con saber que está en ello. */
    private var told = false
    /** Hay algo que hacer: tu agente recibe tus palabras tal cual, y lo hablado antes si no lo sabía. */
    private fun handOff(words: String) {
        val call = c ?: return; handed = true
        times.answered("pasa a ${Ligera.agent}${Ligera.why}", now)
        val foreign = Claw.busy && !Claw.ours
        toAgent(words, if (foreign) null else if (Claw.busy) "steer" else null, Ligera.catchUp(words))
        if (!held) { feed("paso${++turns}", // La tuya se dice en cada encargo; la de siempre, solo en el primero, para no repetirse.
            if (Ligera.why.isEmpty() && (!told || Prefs.pass(app).isNotEmpty())) { told = true; Ligera.phrase() } else L.pack.wait[turns % 3], true) }
        else call.phase = Mood.IDLE
    }
    private fun toAgent(t: String, mode: String?, before: String) {
        val call = c ?: return; handed = true
        call.phase = if (Claw.working) Mood.WORK else Mood.THINK; call.caption = tr("Tú: %s", t); if (!piped) stopLocal(); firstSound = true; hinted = true
        times.asked(now); Claw.send(t, voice = true, hint = Claw.voiceHint(before), queueMode = mode)
    }

    // ---- Cortarla al hablar ----
    private var softPaused = false; private var softAt = -9999L; private var sureVoice = false; private val falseCuts = ArrayDeque<Long>()
    /** Veces que ha callado por nada en los últimos 25 s. */
    private fun recentFalse(): Int { while (falseCuts.isNotEmpty() && now - falseCuts.first() > 25_000) falseCuts.removeFirst(); if (falseCuts.isEmpty()) vad.boost = 1.0; return falseCuts.size }
    /** El micrófono ha notado que empieza o acaba una voz. */
    private fun voice(on: Boolean) {
        val call = c ?: return
        if (!on) h.postDelayed({ if (!vad.on && now - vad.lastVoice >= 500) flush() }, 350) // también para un «sí» o un «para» sueltos
        if (!on || call.muted || call.phase != Mood.TALK || softPaused || !sounding || recentFalse() >= 4) return
        // Primero se calla, sin saber aún qué dices. Si resulta ser un ruido, sigue por donde iba.
        softPaused = true; softAt = now; sureVoice = false; speaker?.hold(true); player?.let { runCatching { it.pause() } }; talking = false
        log("pausa"); h.removeCallbacks(doubt); h.postDelayed(doubt, 50)
    }
    private val doubt = object : Runnable { override fun run() {
        if (!softPaused) return
        val kept = vad.lastVoice - softAt; val quiet = now - maxOf(vad.lastVoice, softAt)
        if (kept > 300) sureVoice = true
        // Si la voz se apaga justo al callarse ella, seguramente se oía a sí misma.
        val echo = kept < 250
        // El móvil tarda en dar una palabra suelta («para»): la primera vez se le espera callada. Si ya ha callado por nada hace poco, menos.
        val wait = if (local && recentFalse() == 0 && kept > 20) 2300 else (if (echo) 650 else 900) + (if (!local && asking) 1200 else 0)
        if (quiet >= wait || now - softAt > 6000) { falseCuts += now; cuts[2]++; if (echo) vad.boost *= 1.25; log("sigue: voz=$kept eco=$echo"); resume() } else h.postDelayed(this, 50)
    } }
    private fun resume() { softPaused = false; sureVoice = false; if (c?.phase == Mood.TALK) { talking = sounding; speaker?.hold(false); player?.let { runCatching { it.start() } } } }
    /** Tienes la palabra: se tira lo que le quedaba por decir. */
    private fun takeFloor() {
        val call = c ?: return
        if (call.phase == Mood.TALK) { fromTalk = true; cuts[if (softPaused) 0 else 1]++; falseCuts.clear(); vad.boost = 1.0; log("corte: ${if (softPaused) "callada desde hace ${now - softAt} ms" else "por el texto"}") }
        dropAudio(); held = true; call.phase = Mood.IDLE
    }

    /** Tocar la cara también la corta. */
    fun interrupt() {
        // Tocarla también le hace olvidar tu volumen, por si te has alejado y ya no te hace caso.
        val call = c ?: return; vad.forget(); if (call.phase == Mood.IDLE) return
        Ligera.cancel(); if (if (Ligera.on) Claw.ours else Claw.busy) { Claw.run?.let { skip += it }; Claw.abort() }
        resetSpeech(); held = false; call.phase = Mood.IDLE; call.caption = tr("Te escucho."); Claw.changed(); listen()
    }

    // ---- Lo que contesta ----
    fun mood(m: Mood) { val call = c ?: return; if (Ligera.on && !Claw.ours) return; if (call.ready && !held && call.phase != Mood.TALK && (m == Mood.THINK || m == Mood.WORK)) { if (local && !piped) stopLocal(); call.phase = m } }
    fun heard(run: String, text: String, done: Boolean) {
        if (c == null || run in skip) return
        if (text.isBlank() && !done) return
        // Con la voz rápida, lo que tu agente hable en otros sitios no se cuela en la llamada, salvo que ya le hayas pasado algo.
        if (Ligera.on && !handed && !Claw.mine(run)) return
        if (text.isNotBlank()) times.agent(Ligera.agent, now)
        if (done) Ligera.agentSaid(text)
        feed(run, text, done)
    }
    fun failed(why: String) { val call = c ?: return; resetSpeech(); if (!held) { call.phase = Mood.IDLE; call.caption = why }; listen() }

    private class Clip(val parts: List<String>) { val text = parts.joinToString(" "); var audio: ByteArray? = null; var rate = 0; var asked = false; var failed = false }
    private val clips = ArrayDeque<Clip>()      // pedidos o listos para sonar
    private val texts = ArrayDeque<String>()    // frases que aún no se han pedido
    private var asking = false
    private var times = Tiempos()
    /** Voces que OpenClaw está preparando ahora: mientras, la transcripción llega con retraso. */
    private var voices = 0
    /** Lo que tarda tu OpenClaw en devolver una frase hablada: con eso se decide cuánto pedir de una vez. */
    private var synth = 1500L
    private val skip = LinkedHashSet<String>()
    private var feedRun: String? = null
    private var spokenLen = 0
    private var spokenHead = ""
    private var already = ""                    // todo lo dicho en esta respuesta, solo letras y números
    private var runDone = false
    private var speaker: Speaker? = null; private var speakerRate = 0
    private var player: MediaPlayer? = null
    private var sounding = false
    private var speech = 0
    private var speakVia = "talk.speak"
    private var tune = 0 // 0: en el formato y el modelo más rápidos; 1: solo con la voz elegida; 2: tal como esté puesta
    private var firstSound = false
    private val lately = ArrayDeque<Pair<String, Long>>()

    private fun dropAudio() {
        speech++; clips.clear(); texts.clear(); asking = false; speaker?.kill(); speaker = null; player?.let { runCatching { it.stop() }; it.release() }; player = null
        if (sounding) spokeAt = now; sounding = false; talking = false; softPaused = false; h.removeCallbacks(doubt)
    }
    private fun resetSpeech() { dropAudio(); sureVoice = false; feedRun = null; spokenLen = 0; spokenHead = ""; already = ""; runDone = false; feedStarted = false }

    private fun feed(run: String, text: String, done: Boolean) {
        if (run != feedRun) { feedRun = run; spokenLen = 0; spokenHead = ""; already = ""; feedStarted = sounding }
        if (text.isNotEmpty() && !text.startsWith(spokenHead)) {
            // Otro párrafo, o el mismo texto montado de otra forma: pasa cuando usa una herramienta a mitad de respuesta. Lo ya dicho no se repite.
            val n = Said.end(text, already, done) ?: return; spokenLen = n; spokenHead = text.take(n) }
        runDone = done
        if (held) { already = Said.join(already, text.substring(spokenLen)); spokenLen = text.length; spokenHead = text; return } // estás hablando tú: esto ya no se dice
        while (spokenLen < text.length) {
            val n = Speakable.cut(text, spokenLen, done, first = if (spokenLen == 0) (synth / 65).toInt().coerceIn(12, 60) else 0); if (n <= spokenLen) break
            val s = Speakable.clean(text.substring(spokenLen, n)); already = Said.join(already, text.substring(spokenLen, n)); spokenLen = n
            if (s.any { it.isLetterOrDigit() }) texts += s
        }
        spokenHead = text.take(spokenLen)
        pump()
    }

    /** OpenClaw prepara las voces de una en una: se pide una sola cosa a la vez y, tras la primera, todo lo que ya haya escrito. */
    private fun order() {
        if (asking || texts.isEmpty() || clips.size > 1 || (speaker?.aheadMs ?: 0) > maxOf(8000, synth * 2)) return
        val max = if (feedStarted) 500 else 1; val p = ArrayList<String>(); var n = 0
        while (texts.isNotEmpty() && (p.isEmpty() || n + texts.first().length <= max)) { n += texts.first().length; p += texts.removeFirst() }
        feedStarted = true; val k = Clip(p); clips += k; ask(k)
    }
    private var feedStarted = false

    private fun pump() {
        val call = c ?: return; if (held) return
        order()
        while (true) {
            val k = clips.firstOrNull() ?: break
            if (k.failed) { if (sounding) return
                clips.removeFirst(); call.phase = Mood.TALK; call.caption = k.text; Claw.changed(); val g = speech; sounding = true
                h.postDelayed({ if (g == speech) { sounding = false; pump() } }, (k.text.length * 45L).coerceIn(600, 5000)); return }
            val a = k.audio ?: return
            if (k.rate > 0) {
                if (player != null) return
                if (speaker != null && speakerRate != k.rate) { if (sounding) return; speaker?.kill(); speaker = null }
                clips.removeFirst(); sounding = true; val l = line(k.rate)
                // El texto en pantalla avanza frase a frase aunque el sonido venga junto.
                var from = 0; var seen = 0; val all = k.parts.sumOf { it.length }
                k.parts.forEachIndexed { i, t -> seen += t.length; val to = if (i == k.parts.size - 1) a.size else (a.size.toLong() * seen / all).toInt() / 2 * 2
                    if (to > from) l.say(t, a.copyOfRange(from, to)); from = to }
                order()
            } else { if (sounding) return; clips.removeFirst(); play(k.text, a); order(); return }
        }
        if (!sounding && texts.isEmpty() && runDone && feedRun != null && call.phase != Mood.IDLE) { runDone = false; feedRun = null
            call.phase = if (Ligera.on && Claw.ours) (if (Claw.working) Mood.WORK else Mood.THINK) else Mood.IDLE; Claw.changed(); listen() }
    }
    private fun line(rate: Int): Speaker = speaker ?: run { val g = speech
        Speaker(rate, attrs, started = { t -> if (g == speech) begun(t) }, written = { if (g == speech) pump() }, drained = { if (g == speech) { ended(); pump() } }).also { speaker = it; speakerRate = rate; it.start() } }
    private fun begun(t: String) {
        val call = c ?: return
        lately += t to now; while (lately.size > 40) lately.removeFirst()
        talking = !softPaused && !measuring; call.phase = Mood.TALK; call.caption = t; if (call.noteBy == "voz") { call.note = ""; call.noteBy = "" }
        if (firstSound) { firstSound = false; times.sound(now); log("primera voz tras tu turno: ${now - sentAt}; tras tu última palabra: ${now - vad.lastVoice}") }
        Claw.changed(); if (vad.on) voice(true) // ya estabas hablando: no arranca encima de ti
    }
    private fun ended() { sounding = false; talking = false; spokeAt = now }

    private fun ask(k: Clip) {
        if (k.asked) return
        k.asked = true; asking = true; val g = speech; val at = now
        var noTts = 0; var talkRef: (() -> Unit)? = null
        fun got(r: JSONObject) {
            val b = runCatching { Base64.decode(r.optString("audioBase64"), Base64.DEFAULT) }.getOrNull()
            if (b == null || b.isEmpty()) k.failed = true else Sound.read(b, r.optString("outputFormat")).let { k.audio = it.first; k.rate = it.second }
            asking = false; synth = (synth + (now - at)) / 2; times.voice(now - at, r.optString("provider"))
            log("sintesis: ${now - at} ms, ${k.text.length} letras, ${k.rate} Hz, ${r.optString("provider")}"); pump()
        }
        fun lost(e: GwError?) { asking = false; k.failed = true; note(tr("Sin voz: %s", e?.message.orEmpty().take(120)), "voz"); pump() }
        fun plain(first: GwError?) { voices++; gw.request("tts.speak", JSONObject().put("text", k.text), 30_000) { r, e -> voices--; if (g != speech) return@request; if (r != null) { speakVia = "tts.speak"; got(r) } else if (first == null && noTts++ == 0) talkRef?.invoke() else lost(first ?: e) } }
        fun talk() { val p = JSONObject().put("text", k.text); val step = tune; val own = Claw.ownVoice; val mine = own?.id ?: Claw.voiceId
            if (step < 2 && mine.isNotEmpty()) p.put("voiceId", mine); val vm = Claw.voiceModel
            if (step == 0 && L.chosen) p.put("language", L.talk)
            if (step == 0 && own != null) own.shape.keys().forEach { p.put(it, own.shape.get(it)) }
            if (step == 0) { p.put("outputFormat", "pcm_24000"); if (vm.isNotEmpty()) p.put("modelId", vm) }
            voices++; gw.request("talk.speak", p, 30_000) { r, e ->
                voices--
                if (g != speech) return@request
                when { r != null -> got(r)
                    e!!.code == "CLOSED" -> lost(e)
                    step == 0 -> { tune = if (mine.isEmpty()) 2 else 1; talk() }  // quizá no admite esos ajustes: con los tuyos tal cual
                    step == 1 -> { tune = 2; note(tr("Esa voz no funciona. Uso la que tiene puesta tu OpenClaw.")); talk() }
                    else -> plain(e) } } } // la voz puede estar puesta en «talk» o en «tts»
        talkRef = ::talk; if (speakVia == "tts.speak" || Claw.voiceIsTts) plain(null) else talk()
    }

    /** Para voces que solo llegan como archivo entero. */
    private fun play(text: String, audio: ByteArray) {
        val g = speech; sounding = true; begun(text); talking = true
        val m = MediaPlayer(); player = m
        fun next() { if (g != speech) return; if (player === m) { m.release(); player = null }; ended(); pump() }
        try {
            m.setAudioAttributes(attrs)
            m.setDataSource(object : MediaDataSource() {
                override fun getSize() = audio.size.toLong(); override fun close() {}
                override fun readAt(pos: Long, b: ByteArray, off: Int, n: Int): Int {
                    if (pos >= audio.size) return -1; val k = minOf(n, audio.size - pos.toInt()); System.arraycopy(audio, pos.toInt(), b, off, k); return k }
            })
            m.setOnPreparedListener { if (g == speech && !softPaused) it.start() }
            m.setOnCompletionListener { next() }
            m.setOnErrorListener { _, _, _ -> note(tr("Sin voz: el móvil no entiende ese audio."), "voz"); next(); true }
            m.prepareAsync()
        } catch (e: Exception) { note(tr("Sin voz: %s", e.message), "voz"); next() }
    }

    // ---- Altavoz compartido con otras apps ----
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var focusReq: AudioFocusRequest? = null
    private var mutedByOther = false
    private fun focus(on: Boolean) {
        val am = app.getSystemService(AudioManager::class.java)
        focusReq?.let { am.abandonAudioFocusRequest(it) }; focusReq = null; mutedByOther = false
        if (on) focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).setOnAudioFocusChangeListener({ f ->
            val call = c
            // Cuando escucha el móvil, su reconocedor también pide el sonido: eso no es una interrupción.
            val ours = local && am.mode != AudioManager.MODE_IN_CALL && am.mode != AudioManager.MODE_RINGTONE && (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT || f == AudioManager.AUDIOFOCUS_LOSS)
            if (call != null && !ours) when (f) {
                AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (!call.muted) { interrupt(); mutedByOther = true; Claw.toggleMute(); note(tr("En pausa: otra app usa el sonido.")) }
                AudioManager.AUDIOFOCUS_GAIN -> if (mutedByOther && call.muted) { mutedByOther = false; note(""); Claw.toggleMute() }
            }
        }, h).build().also { am.requestAudioFocus(it) }
    }

    // ---- Oír con el propio móvil ----
    // El micrófono sigue siendo el nuestro: el audio, ya sin eco, se le pasa al reconocedor en continuo.
    private class Engine(val who: ComponentName?, val lang: String?, val piped: Boolean)
    private var rec: SpeechRecognizer? = null
    private var ends: Array<ParcelFileDescriptor>? = null
    private var engines = emptyList<Engine>()
    private var engine = 0
    private var misses = 0
    private val piped get() = !local || engines.getOrNull(engine)?.piped == true

    private fun goLocal(why: String) {
        backlog.clear(); local = true; tailLag = 1000; note(why); engines = engines(); engine = 0; misses = 0
        useEngine(); live(); listen()
    }
    private fun useEngine() { if (piped) openMic() else { mic?.quit(); mic = null; pipe.clear(); level = 0f; note(tr("Este móvil solo deja escuchar por turnos: para cortarla, toca su dibujo.")) } }
    /** Has callado: se le cierra el audio al reconocedor para que dé ya la frase entera. Lo que digas mientras se reabre queda guardado. */
    private fun flush() { if (local && piped && rec != null) pouring = false }
    @Volatile private var pouring = false
    private fun nextEngine() { engine++; log("otro reconocedor: $engine"); if (engine < engines.size) useEngine() }
    /** Con qué escuchar: en continuo con cada reconocedor del móvil y, si ninguno puede, por turnos. */
    private fun engines(): List<Engine> {
        val all = app.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
        val who = (if (SpeechRecognizer.isRecognitionAvailable(app)) listOf(null) else emptyList<ComponentName?>()) + all.filter { it.packageName.startsWith("com.google.") } + all.filter { !it.packageName.startsWith("com.google.") }
        val mine = L.tag
        // En continuo, solo el reconocedor elegido en el móvil y los de Google: el audio de la llamada no se reparte por otras apps.
        val live = if (Build.VERSION.SDK_INT >= 33 && !(BuildConfig.PRUEBA && Prueba.turns)) who.filter { it == null || it.packageName.startsWith("com.google.") }.distinct().map { Engine(it, mine, true) } else emptyList()
        return live + who.map { Engine(it, mine, false) } + who.map { Engine(it, null, false) }
    }
    private fun deaf(why: String) { c?.let { it.deaf = true; it.caption = why; Claw.changed() } }
    private fun deafNoMore() { misses = 0; c?.let { if (it.deaf) { it.deaf = false; it.caption = tr("Te escucho."); Claw.changed() } } }
    private fun stopLocal() { rec?.let { runCatching { it.cancel(); it.destroy() } }; rec = null; ends?.forEach { runCatching { it.close() } }; ends = null }
    private fun listen() {
        val call = c ?: return
        if (!local || !call.ready || rec != null) return
        val e = engines.getOrNull(engine) ?: run { deaf(tr("Este móvil no puede escucharte: le falta el reconocimiento de voz en tu idioma. Elige en los ajustes que te escuche tu OpenClaw.")); return }
        if (!e.piped && (call.phase != Mood.IDLE || call.muted)) return
        val r = if (e.who == null) SpeechRecognizer.createSpeechRecognizer(app) else SpeechRecognizer.createSpeechRecognizer(app, e.who); rec = r; val g = gen; val at = now; var got = false
        fun again(ms: Long) { if (rec === r) { stopLocal(); segmentLost() }; h.postDelayed({ if (g == gen) listen() }, ms) }
        fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        r.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(b: Bundle?) { if (rec === r && best(b).isNotBlank()) { got = true; hear(best(b), false) } }
            override fun onSegmentResults(b: Bundle) { if (rec === r) { got = true; hear(best(b), true) } }
            override fun onResults(b: Bundle?) { if (rec !== r) return; hear(best(b), true); again(if (e.piped) 0 else 700) }
            override fun onEndOfSegmentedSession() { if (rec === r) again(0) }
            override fun onError(x: Int) { if (rec !== r) return
                log("reconocedor: error $x a los ${now - at} ms")
                when (x) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { stopLocal(); deaf(tr("Falta el permiso del micrófono.")) }
                        else { nextEngine(); again(100) } // el permiso le falta al reconocedor, no a esta app
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { if (!e.piped) deafNoMore(); if (now - at < 1000 && !got && !everHeard && ++misses % 6 == 0) nextEngine(); again(if (now - at < 1000) 300 else 0) }
                    // 12, 13 y 14: el reconocedor no tiene ese idioma. Se prueba el siguiente.
                    12, 13, 14 -> { nextEngine(); again(100) }
                    else -> { if (++misses % 3 == 0) { if (engine < engines.size - 1) nextEngine() else deaf(tr("No consigo escucharte. Lo sigo intentando.")) }; again(700) }
                } }
            override fun onReadyForSpeech(p: Bundle?) { log("reconocedor listo: ${now - at} ms") }
            override fun onBeginningOfSpeech() {} ; override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {} ; override fun onEndOfSpeech() {} ; override fun onEvent(t: Int, p: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).apply { if (e.lang != null) putExtra(RecognizerIntent.EXTRA_LANGUAGE, e.lang) }
        if (e.piped && Build.VERSION.SDK_INT >= 33) {
            val p = try { ParcelFileDescriptor.createPipe() } catch (x: Exception) { again(1000); return }
            ends = p
            i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, p[0]).putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT).putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Mic.RATE)
                .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            pouring = true; Thread({ pour(p[1]) { rec === r && pouring } }, "tubo").start()
            // Si hay voz y no llega ni una palabra, ese reconocedor no acepta el audio en continuo: se prueba otro.
            var loud = 0
            h.postDelayed(object : Runnable { override fun run() { if (rec !== r || got || everHeard) return
                if (vad.on && !talking) loud++; if (loud >= 30) { nextEngine(); again(0) } else h.postDelayed(this, 100) } }, 100)
        }
        try { r.startListening(i) } catch (x: Exception) { log("reconocedor: ${x.javaClass.simpleName}"); nextEngine(); again(300) }
    }
    private fun pour(w: ParcelFileDescriptor, alive: () -> Boolean) {
        try { ParcelFileDescriptor.AutoCloseOutputStream(w).use { o -> val b = ByteArray(Mic.FRAME * 2)
            while (alive()) { val f = pipe.poll(40, TimeUnit.MILLISECONDS) ?: continue
                for (i in f.indices) { b[i * 2] = f[i].toByte(); b[i * 2 + 1] = (f[i].toInt() shr 8).toByte() }
                try { o.write(b) } catch (e: java.io.IOException) { pipe.offerFirst(f); throw e } } } } catch (_: Exception) {}
    }
}

/** Cuánto se tarda en cada paso de la llamada. Solo números: nunca lo que se dice. */
class Tiempos {
    private class T(val end: Long, val sent: Long) { var who = ""; var text = 0L; var sound = 0L; var voice = 0L; var via = ""; var light = false }
    private val all = ArrayList<T>(); private val lines = ArrayList<String>(); private var askedAt = 0L; private val agents = ArrayList<Long>(); private var name = ""
    fun turn(end: Long, sent: Long) { all += T(end, sent) }
    fun answered(who: String, at: Long, light: Boolean = false) { all.lastOrNull()?.let { if (it.text == 0L) { it.text = at; it.who = who; it.light = light } } }
    fun asked(at: Long) { askedAt = at }
    fun info(s: String) { lines += s; Voice.log(s) }
    fun agent(who: String, at: Long) { if (askedAt > 0) { lines += "$who: primeras palabras a los ${at - askedAt} ms"; Voice.log(lines.last()); agents += at - askedAt; name = who; askedAt = 0 }; answered(who, at) }
    fun voice(ms: Long, via: String) { all.lastOrNull()?.let { if (it.voice == 0L) { it.voice = ms; it.via = via } } }
    fun sound(at: Long) { val t = all.lastOrNull() ?: return; if (t.sound > 0 || t.text == 0L) return; t.sound = at
        lines += "turno: oírte ${t.sent - t.end}, pensar ${t.text - t.sent} (${t.who}), voz ${t.sound - t.text} (${t.via} ${t.voice}), total ${t.sound - t.end}"; Voice.log(lines.last()) }
    fun save(c: Context) {
        if (lines.isEmpty()) return
        write(c, lines)
        if (agents.isEmpty() && all.none { it.light }) return
        fun half(l: List<Long>) = l.filter { it > 0 }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
        val heard = all.filter { it.sound > 0 && it.text > 0 }
        Prefs.setTook(c, mapOf("oir" to half(all.map { it.sent - it.end }.filter { it < 20_000 }), "pensar" to half(all.filter { it.text > 0 && (it.light || it.who.startsWith("pasa a ")) }.map { it.text - it.sent }), "agente" to half(agents), "voz" to half(heard.map { it.sound - it.text })))
    }
    companion object {
        fun write(c: Context, l: List<String>) { runCatching { val f = java.io.File(c.getExternalFilesDir(null), "tiempos.txt"); val old = if (f.exists()) f.readLines().takeLast(300) else emptyList()
            f.writeText((old + "--- ${java.util.Date()}" + l).joinToString("\n") + "\n") } }
    }
}

/** Comparar lo que se oye con lo que ella está diciendo. */
object Words {
    fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).filter { it.isLetterOrDigit() }
    fun split(s: String) = s.trim().split(Regex("\\s+")).filter { norm(it).isNotEmpty() }
    fun starts(all: List<String>, head: List<String>): Boolean {
        if (all.size <= head.size) return false
        return head.indices.count { norm(all[it]) == norm(head[it]) } >= head.size * 0.7
    }
    /** Parecidas: iguales, a medio decir o mal oídas por una letra o dos. */
    private fun like(a: String, b: String): Boolean {
        if (a == b) return true
        val n = minOf(a.length, b.length); if (n < 3) return false
        if (a.startsWith(b) || b.startsWith(a)) return true
        if (kotlin.math.abs(a.length - b.length) > 2) return false
        var p = IntArray(b.length + 1) { it }
        for (i in a.indices) { val q = IntArray(b.length + 1); q[0] = i + 1; for (j in b.indices) q[j + 1] = minOf(q[j] + 1, p[j + 1] + 1, p[j] + if (a[i] == b[j]) 0 else 1); p = q }
        return p[b.length] <= maxOf(a.length, b.length) / 3
    }
    /**
     * Quita del principio lo que sea su propia voz colada por el micrófono y deja lo tuyo.
     * sure: la voz siguió cuando ella se calló, así que hay alguien hablando. voiced: el micrófono acaba de notar una voz.
     */
    fun withoutEcho(w: List<String>, spoken: List<String>, sure: Boolean, voiced: Boolean): List<String> {
        val s = spoken.flatMap(::split).map(::norm); if (s.isEmpty()) return w
        val t = w.map(::norm); val stop = t.any { it in L.pack.stop }
        if (t.size < 3) { val near = spoken.takeLast(3).flatMap(::split).map(::norm)
            val hers = t.all { x -> near.any { like(x, it) } }
            return if (sure || stop && !hers) w else if (hers || !voiced && t.size < 2) emptyList() else w }
        // Lo suyo acaba donde mejor encaja con lo que ella ha dicho: cada palabra que casa suma y cada una que no, resta.
        var cut = 0; var top = 0.0; val n = t.size
        for (st in s.indices) { if (!like(t[0], s[st]) && !like(t[1], s[st]) && !like(t[2], s[st])) continue
            val win = s.subList(st, minOf(s.size, st + n + 4)); var p = IntArray(win.size + 1)
            for (i in 0 until n) { val q = IntArray(win.size + 1)
                for (j in win.indices) q[j + 1] = if (like(t[i], win[j])) maxOf(p[j] + 1, q[j], p[j + 1]) else maxOf(q[j], p[j + 1])
                p = q; val hit = p[minOf(win.size, i + 5)]; val score = hit - 1.2 * (i + 1 - hit)
                if (score > top) { top = score; cut = i + 1 } } }
        if (cut == 0 || top < 1.5) return w
        val rest = w.drop(cut)
        return if (rest.size < 2 && !(sure && rest.isNotEmpty()) && rest.none { norm(it) in L.pack.stop }) emptyList() else rest
    }
    fun isStop(t: String): Boolean { val w = split(t).map(::norm); return w.size in 1..5 && w.any { it in L.pack.stop } && w.all { it in L.pack.stop || it in L.pack.soft } }
}

/** Qué parte de una respuesta ya se ha dicho, aunque llegue montada de otra manera. */
object Said {
    fun join(a: String, t: String) = a + Words.norm(t)
    /** Desde dónde seguir en [t], o null si aún hay poco texto para saberlo. */
    fun end(t: String, said: String, done: Boolean): Int? {
        val at = ArrayList<Int>(); val b = StringBuilder()
        t.forEachIndexed { i, c -> for (x in Words.norm(c.toString())) { b.append(x); at += i + 1 } }
        val n = b.toString(); if (said.isEmpty() || n.isEmpty()) return 0
        if (n.length < MIN) return if (!done) null else if (said.endsWith(n)) t.length else 0
        if (n in said) return t.length
        // Lo último dicho está dentro: se sigue detrás. Si lo de delante no se llegó a decir, ya es pasado.
        val tail = said.takeLast(60); if (tail.length >= MIN) { val i = n.lastIndexOf(tail); if (i >= 0) return at[i + tail.length - 1] }
        for (k in minOf(n.length, said.length) downTo MIN) if (said.regionMatches(said.length - k, n, 0, k)) return at[k - 1]
        return 0
    }
    private const val MIN = 12
}

/** Convierte lo que se lee en lo que se dice. */
object Speakable {
    /** Hasta dónde se puede leer ya: frases completas, sin partir un bloque de código a medias. */
    fun cut(t: String, from: Int, done: Boolean, first: Int): Int {
        val rest = t.substring(from)
        if (Regex("```").findAll(rest).count() % 2 == 1 && !done) { val i = rest.indexOf("```"); return if (i > 0 && rest.substring(0, i).isNotBlank()) from + i else from }
        val min = if (first > 0) first else 30; var last = 0
        // Una frase larguísima tardaría en sonar: se parte por una coma.
        val stop = Regex("[.!?…:]+[\"»)*_]*(?=\\s)|\\n+").find(rest)?.range?.last ?: rest.length
        if (stop > 260) Regex("[,;](?=\\s)").findAll(rest.take(260)).lastOrNull { it.range.last >= 60 }?.let { return from + it.range.last + 1 }
        // Para empezar a hablar cuanto antes, el primer trozo puede acabar en una coma.
        if (first > 0) Regex("[.!?…:]+[\"»)*_]*(?=\\s)|[,;](?=\\s)|\\n+").findAll(rest).firstOrNull { it.range.last + 1 >= (if (it.value[0] in ",;") maxOf(30, min) else min) }?.let { return from + it.range.last + 1 }
        for (m in Regex("[.!?…:]+[\"»)*_]*(?=\\s)|\\n+").findAll(rest)) {
            if (m.range.last + 1 >= 600 && last > 0) break
            last = m.range.last + 1; if (last >= min) break
        }
        if (last >= min || last > 0 && done && last < rest.length) return from + last
        if (rest.length > 600) return from + rest.lastIndexOf(' ', 600).let { if (it <= 0) 600 else it }
        return if (done) t.length else from
    }
    fun clean(s: String) = s
        .replace(Regex("```[\\s\\S]*?(```|$)"), " ${L.pack.written} ")
        .replace(Regex("!?\\[([^\\]]*)\\]\\([^)]*\\)"), "$1").replace(Regex("https?://\\S+"), L.pack.link)
        .replace(Regex("(?m)^\\s{0,3}(#{1,6}|[-*+>]|\\d+[.)])\\s+"), "").replace(Regex("[*_`~|]+"), "")
        .replace(Regex("\\p{So}|\\p{Cs}|\\uFE0F"), "").replace(Regex("\\s+"), " ").trim()
}

/** Lo que devuelve cada servicio de voz: en crudo suena al momento; en archivo, entero. */
object Sound {
    /** El audio y su velocidad, o 0 si es un archivo que tiene que abrir el móvil. */
    fun read(b: ByteArray, format: String): Pair<ByteArray, Int> {
        val f = format.lowercase(); fun at(i: Int) = b.getOrElse(i) { 0 }.toInt() and 255
        val file = at(0) == 'R'.code && at(1) == 'I'.code || at(0) == 'O'.code && at(1) == 'g'.code || at(0) == 'I'.code && at(1) == 'D'.code || at(0) == 'f'.code && at(1) == 'L'.code || at(4) == 'f'.code && at(5) == 't'.code && at(6) == 'y'.code || at(0) == 0x1a && at(1) == 0x45
        if (file) return b to 0
        val n = Regex("(\\d{4,6})").find(f)?.value?.toInt() ?: Regex("(\\d+)khz").find(f)?.groupValues?.get(1)?.toInt()?.times(1000)
        if ("ulaw" in f || "mulaw" in f) return wide(b) to (n ?: 8000)
        // «pcm» a secas es a 24 kHz en OpenAI y en los que lo imitan.
        if ("pcm" in f) return b to (n ?: 24000)
        return b to 0
    }
    private fun wide(b: ByteArray) = ByteArray(b.size * 2).also { o -> for (i in b.indices) { val u = b[i].toInt().inv() and 255
        var v = ((u and 15 shl 3) + 0x84 shl (u shr 4 and 7)) - 0x84; if (u and 128 != 0) v = -v; o[i * 2] = v.toByte(); o[i * 2 + 1] = (v shr 8).toByte() } }
}
