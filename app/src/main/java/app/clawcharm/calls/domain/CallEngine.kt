package app.clawcharm.calls.domain

import app.clawcharm.calls.ports.AgentLine
import app.clawcharm.calls.ports.CallHost
import app.clawcharm.calls.ports.CallSound
import app.clawcharm.calls.ports.Ears
import app.clawcharm.calls.ports.Exit
import app.clawcharm.calls.ports.Journal
import app.clawcharm.calls.ports.Mouth
import app.clawcharm.calls.ports.OpenMic
import app.clawcharm.calls.ports.Opening
import app.clawcharm.calls.ports.PhoneEars
import app.clawcharm.calls.ports.Playing
import app.clawcharm.calls.ports.SoundRoute
import app.clawcharm.calls.ports.Tone
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.time.Timer

/**
 * La llamada, en directo. El micrófono está abierto siempre, también mientras ella piensa o habla.
 * Lo que dices se transcribe sobre la marcha (en tu OpenClaw o, si no puede, en el móvil), entra en la conversación
 * de tu agente y vuelve con su voz. Si hablas mientras habla ella, se calla en cuanto detecta tu voz y te cede el
 * turno en cuanto entiende una palabra.
 */
class CallEngine(
    private val ears: Ears, private val phone: PhoneEars, private val sound: CallSound, mouth: Mouth,
    private val agent: AgentLine, private val fast: FastVoice, private val host: CallHost,
    private val settings: CallSettings, private val pets: PetSettings, private val timer: Timer, private val journal: Journal,
) {
    private val now get() = timer.now
    private var c: Call? = null
    /** Cambia con cada llamada: lo que llegue de otra anterior ya no vale. */
    private var gen = 0
    private var times = CallTimings(journal)

    // ---- Ciclo ----
    fun start(call: Call) {
        c = call; gen++; hinted = false; handed = false; told = false; busyDue = false; times = CallTimings(journal)
        local = false; sttFails = 0; langOk = true; strange = 0; opened = false; everHeard = false
        voiceMs.fill(0); passedAt = now; down = UlawDown(); dots = false; pitch = Pitch(); door = NearGate()
        vad = Vad { timer.now }.also { it.strict(settings.hush(), 50) }
        begun = false; away = false; greeting = ""; measuring = false; known = settings.loud(); doorAt = now + 15_000; loudYet = false
        cuts = IntArray(3); falseCuts.clear(); softAt = -9999L; tailLag = 500; skip.clear(); backlog.clear(); phone.clear()
        clearTurn(); usedRaw = emptyList(); rawSeen = emptyList(); segEcho = false
        answer.begin(); resetAnswer()
        route = sound.route { vad.forget(); door.forget(); falseCuts.clear(); host.changed() }.also { it.open() }
        takeSound()
        // Si te ha llamado ella, ya habéis descolgado.
        askedAt = NEVER; call.ringing = call.reason.isNullOrBlank(); if (call.ringing) call.caption = calling(); call.moved = ::tones
        val g = gen; still = false; if (call.ringing && settings.hush()) lookAround(); tones()
        timer.after(25_000) { if (g == gen && !begun) host.end(tr("No he podido hablar con tu OpenClaw. %s", agent.why).trim()) }
        linkChanged()
    }
    fun stop() {
        if (c?.ready == true) times.info("${vad.numbers()}; ${door.numbers()}; cortes: voz ${cuts[0]}, texto ${cuts[1]}, para nada ${cuts[2]}")
        times.save(settings); gen++; silence(); closeEars(); phone.stop(); mic?.quit(); mic = null; resetAnswer()
        sound.leave(); route?.close(); route = null
        timer.cancel(turn); timer.cancel(cut); timer.cancel(doubt); timer.cancel(busy); level = 0f; c = null
    }

    private var route: SoundRoute? = null
    val exits get() = route?.exits.orEmpty()
    val exit get() = route?.now
    fun exit(e: Exit) { route?.choose(e); host.changed() }

    /** Otra app se queda con el sonido un rato: la llamada se silencia y luego vuelve. */
    private var mutedByOther = false
    private fun takeSound() {
        mutedByOther = false
        sound.take(phoneListens = { local },
            lost = { if (c?.muted == false) { interrupt(); mutedByOther = true; host.toggleMute(); note(tr("En pausa: otra app usa el sonido.")) } },
            back = { if (mutedByOther && c?.muted == true) { mutedByOther = false; note(""); host.toggleMute() } })
    }

    @Volatile private var measuring = false
    /** Ignorar la tele y el ruido. Al ponerlo se calla un momento y mide lo que hay de fondo. */
    fun hush(on: Boolean) {
        val call = c ?: return
        settings.setHush(on); if (softPaused) resume(); falseCuts.clear(); door.forget(); clearTurn(); usedRaw = rawSeen
        // Mientras da tono ya se mide solo.
        vad.strict(on, if (call.ringing) 50 else 100); if (on && call.ringing) lookAround(); if (!on || call.ringing) { call.note = ""; host.changed(); return }
        measuring = true; talking = false; answer.hold(true); note(tr("Un momento sin hablar: mido el ruido."), NOISE)
        val g = gen
        timer.after(2200) { if (g == gen && measuring) {
            measuring = false; if (c?.phase == Mood.TALK) { talking = answer.sounding; answer.hold(false) }
            if (c?.noteBy == NOISE) note(tr("Listo. Háblame cerca del móvil."), NOISE)
            timer.after(5000) { if (g == gen && c?.noteBy == NOISE) note("") } } }
    }

    private val cut = Runnable { host.end(tr("Se perdió la conexión con tu equipo.")) }
    /** Ya se ha podido hablar en esta llamada: desde ahí, si algo falla, se espera a que vuelva. */
    private var begun = false
    /** Sin conexión, esperando a que vuelva. */
    private var away = false
    private fun cutIn(ms: Long) { timer.cancel(cut); timer.after(ms, cut) }
    fun linkChanged() {
        val call = c ?: return
        if (!agent.connected) {
            earsId = null
            if (call.ready) { call.ready = false; call.caption = tr("Se ha ido la conexión. La recupero."); tones() }
            if (begun && !away) { away = true; cutIn(30_000) } // puede avisar varias veces: cuenta desde la primera
            return
        }
        // Ha vuelto, pero aún falta que te oiga: si eso tampoco llega, no se queda esperando para siempre.
        if (away) { away = false; if (call.ready) timer.cancel(cut) else cutIn(45_000) }
        if (call.ready || opening) return
        val g = gen; agent.ready { if (g == gen && agent.connected) openEars() }
    }
    private fun live() {
        val call = c ?: return
        if (call.ready) return
        begun = true; if (!away) timer.cancel(cut)
        call.ready = true; call.caption = if (!call.allowPhoneEars) tr("Mantén B para hablar") else if (piped) tr("Habla cuando quieras. También puedes interrumpirme.") else tr("Te escucho.")
        // Empieza ella: con su saludo o, si te ha llamado, diciendo para qué.
        if (!opened) { opened = true; val hi = if (call.reason.isNullOrBlank()) fast.greeting() else call.reason
            if (hi.isBlank()) answered() else { if (call.ringing) { greeting = hi; fast.agentSaid(hi) }; call.caption = if (call.ringing) calling() else hi; call.phase = Mood.TALK; answer.feed("motivo", hi, true)
                // El tono sigue hasta que se la oye. Si su voz no llega, no se queda sonando.
                val g = gen; timer.after(8000) { if (g == gen && c?.ringing == true) answered() } } }
        tones(); host.changed(); listen()
    }
    /** Ya ha saludado, o ha dicho por qué te llamaba. */
    private var opened = false
    private var greeting = ""
    private fun calling() = tr("Llamando a %s.", fast.agent)

    // ---- Tonos: mientras contesta a la llamada y mientras piensa ----
    private var tone: Tone? = null; private var playing: Playing? = null
    @Volatile private var ringAt = 0L
    /** Aún no suena nada: se escucha la habitación. */
    @Volatile private var still = false
    /** Para no hacer caso a la tele hay que conocerla antes de que contesten: el primer tono espera un segundo, como en una llamada de verdad, y el resto se mide entre tono y tono. */
    private fun lookAround() { if (!sound.micAllowed) return; openMic(); if (tone != null) return; still = true; val g = gen; timer.after(1000) { if (g == gen) { still = false; tones() } } }
    /** Cuándo acabaste de hablar. */
    private var askedAt = NEVER
    /** Hace sonar lo que toca en este momento. Se mira cada vez que ella cambia de hacer una cosa a otra. */
    private fun tones() {
        val call = c; val late = askedAt + THINKS - now
        val want = when {
            call == null -> null
            call.ringing -> if (still) null else Tone.RING
            !call.ready || call.phase != Mood.THINK && call.phase != Mood.WORK || settings.thinking() == CallSettings.SILENT -> null
            // Si tarda, basta con algo más espaciado: solo dice que sigue ahí.
            late > 0 -> Tone.THINK
            else -> Tone.WAIT
        }
        if (want == Tone.THINK) { timer.cancel(slower); timer.after(late, slower) }
        if (want == tone) return
        playing?.stop(); tone = want; if (want == Tone.RING) ringAt = now; playing = want?.let(sound::tone)
    }
    private val slower = Runnable { tones() }
    private fun silence() { c?.moved = {}; timer.cancel(slower); playing?.stop(); playing = null; tone = null }
    /** Ha contestado: deja de dar tono y el micrófono empieza a contar. */
    private fun answered() { val call = c ?: return; if (!call.ringing) return; call.ringing = false; synchronized(batch) { batch.reset() }; backlog.clear(); tones() }
    private fun note(s: String, by: String = "") { c?.let { it.note = s; it.noteBy = by }; host.changed() }
    fun muteChanged() {
        val muted = c?.muted == true
        if (muted) { timer.cancel(turn); clearTurn(); usedRaw = rawSeen; if (softPaused) resume() }
        if (local && !piped) { if (muted) phone.stop() else listen() }
    }

    // ---- Micrófono, siempre abierto. Cada tramo llega en su propio hilo ----
    private var mic: OpenMic? = null
    private var vad = Vad { timer.now }
    private var door = NearGate()
    private var pitch = Pitch()
    private var down = UlawDown()
    /** El detector ya te ha notado en esta llamada. Si hablas tan bajo que no te nota, a los 15 s se deja pasar todo, para no dejarte sin voz. */
    @Volatile private var loudYet = false
    private var doorAt = 0L; private var known = false
    /** Para que la pantalla enseñe que te está oyendo. */
    @Volatile var level = 0f; private set
    /** Está sonando su voz. */
    @Volatile private var talking = false
    private val batch = java.io.ByteArrayOutputStream()
    private val backlog = ArrayDeque<ByteArray>()

    private fun openMic() {
        if (mic != null) return
        val g = gen
        mic = sound.mic(each = ::frame, broken = { timer.post { if (g == gen) {
            mic = null; note(tr("No puedo abrir el micrófono. Lo sigo intentando."))
            timer.after(2000) { if (g == gen && (!local || piped)) openMic() } } } })
    }
    private fun frame(f: ShortArray) {
        // Aún no ha contestado nadie. El tono tampoco debe contar como tu voz, ni como el ruido de la habitación.
        if (c?.ringing == true) { level = 0f; doorAt += 20; if (still || Tones.betweenRings(now - ringAt)) vad.room(f); return }
        if (c?.muted != false) f.fill(0)
        if (vad.feed(f, talking)) { val on = vad.on; timer.post { voice(on) } }
        level = vad.level
        if (vad.on && !talking) loudYet = true
        val pass = door.pass(f, vad.near, vad.soft)
        if (door.open) passedAt = now
        if (vad.soft && pitch.voiced(f)) heardAdd() else pitch.skip(f)
        if (talking) doorAt += 20 // mientras habla ella no se espera que digas nada
        // Si nunca te ha notado, no se sabe si hablas flojo: pasa todo hasta que te oiga una vez.
        for (x in if (loudYet || vad.strict || known && now < doorAt) pass else listOf(f)) send(x)
    }
    private fun send(f: ShortArray) {
        if (local) return phone.send(f)
        synchronized(batch) {
            batch.write(down.ulaw(f)); if (batch.size() < 640) return
            val b = batch.toByteArray(); batch.reset(); val g = gen; timer.post { if (g == gen) append(b) }
        }
    }
    private fun append(b: ByteArray) {
        if (c == null || local) return
        backlog += b; while (backlog.size > 40) backlog.removeFirst() // hasta 3 s guardados mientras se abre la escucha
        val id = earsId ?: return; if (id !in readyIds) return
        while (backlog.isNotEmpty()) ears.send(id, backlog.removeFirst())
    }

    /** Cuánta voz con tono ha oído el micrófono en los últimos ocho segundos y cuándo se mandó la última. */
    private val voiceSec = LongArray(8); private val voiceMs = IntArray(8)
    @Volatile private var passedAt = 0L
    private fun heardAdd() { val s = now / 1000; val i = (s % 8).toInt(); if (voiceSec[i] != s) { voiceSec[i] = s; voiceMs[i] = 0 }; voiceMs[i] += 20 }
    private fun heardMs(): Int { val s = now / 1000; return voiceSec.indices.sumOf { if (s - voiceSec[it] < 8) voiceMs[it] else 0 } }

    // ---- Oír a través de tu OpenClaw ----
    private var earsId: String? = null
    private var opening = false
    private var langOk = true // decirle el idioma a quien transcribe
    private var sttFails = 0
    private val readyIds = HashSet<String>()

    private fun openEars() {
        if (c == null || opening) return
        if (local) { live(); return }
        if (!sound.micAllowed) { note(tr("Falta el permiso del micrófono.")); live(); return }
        val service = ears.service() ?: return goLocal(tr("Te escucha el móvil."))
        opening = true; val g = gen; val hinted = langOk
        ears.open(service, if (hinted) Language.talk else null) { r ->
            opening = false
            if (g != gen) { if (r is Opening.Ready) ears.close(r.id); return@open }
            when (r) {
                is Opening.Refused -> if (!r.cut) { if (hinted) { langOk = false; openEars() } else earsBroken(r.why) }
                Opening.WrongFormat -> goLocal(tr("Tu OpenClaw pide otro formato de audio; te escucha el móvil."))
                is Opening.Ready -> {
                    val id = r.id; earsId = id; openMic()
                    if (id in readyIds) live() else timer.after(12_000) { if (g == gen && earsId == id && c?.ready == false) earsBroken(tr("No contesta")) }
                    // OpenClaw corta cada escucha a los 30 minutos: se renueva antes, en un silencio.
                    timer.after(25 * 60_000L) { if (g == gen && earsId == id) renew() }
                }
            }
        }
    }
    private fun renew() { if (turnText().isEmpty() && !vad.on) { closeEars(); openEars() } else { val g = gen; timer.after(2000) { if (g == gen) renew() } } }
    private fun closeEars() { earsId?.let(ears::close); earsId = null; readyIds.clear() }
    private fun earsBroken(why: String) {
        earsId = null
        if (++sttFails <= 2) { val g = gen; timer.after(700L * sttFails) { if (g == gen && agent.connected && earsId == null) openEars() } }
        else { journal.log("escucha: $why"); goLocal(tr("Tu OpenClaw no puede escuchar ahora. Te escucha el móvil.")) }
    }
    /** Lo que cuenta quien transcribe. */
    fun earsReady(id: String) { readyIds += id; if (id == earsId) live() }
    fun earsHeard(id: String, text: String, final: Boolean) { if (id != earsId) return; if (!final) sttFails = 0; hear(text, final) }
    fun earsFailed(id: String, why: String) { if (id != earsId) return; earsId = null; segmentLost(); earsBroken(why) }
    fun earsClosed(id: String) { if (id != earsId) return; earsId = null; segmentLost(); if (c != null && !opening) openEars() }

    // ---- Oír con el propio móvil ----
    // El micrófono sigue siendo el nuestro: el audio, ya sin eco, se le pasa al reconocedor en continuo.
    @Volatile private var local = false
    private val piped get() = !local || phone.piped
    private fun goLocal(why: String) {
        if (c?.allowPhoneEars == false) {
            val g = gen
            timer.post { if (g == gen) host.end(tr("Para llamar desde la placa, tu OpenClaw tiene que poder escuchar.")) }
            return
        }
        backlog.clear(); local = true; tailLag = 1000; note(why); phone.choose(phoneHost)
        usePhone(); live(); listen()
    }
    private fun usePhone() {
        if (piped) openMic()
        else { mic?.quit(); mic = null; phone.clear(); level = 0f; note(tr("Este móvil solo deja escuchar por turnos: para cortarla, toca su dibujo.")) }
    }
    private fun listen() { if (c != null && local && c?.ready == true) phone.listen() }
    private val phoneHost = object : PhoneEars.Host {
        override val everHeard get() = this@CallEngine.everHeard
        override val voiceNow get() = vad.on && !talking
        override val free get() = c?.let { it.phase == Mood.IDLE && !it.muted } == true
        override fun hear(text: String, final: Boolean) = this@CallEngine.hear(text, final)
        override fun segmentLost() = this@CallEngine.segmentLost()
        override fun again(ms: Long) { val g = gen; timer.after(ms) { if (g == gen) listen() } }
        override fun deaf(why: String) { c?.let { it.deaf = true; it.caption = why; host.changed() } }
        override fun deafNoMore() = this@CallEngine.deafNoMore()
        override fun engineChanged() = usePhone()
    }
    private fun deafNoMore() { c?.let { if (it.deaf) { it.deaf = false; it.caption = tr("Te escucho."); host.changed() } } }

    // ---- Tu turno ----
    private var said = ""                       // frases ya cerradas de este turno
    private var part = ""                       // lo que se está transcribiendo ahora mismo
    private var rawSeen = emptyList<String>()   // la frase abierta, tal como llega
    private var usedRaw = emptyList<String>()   // lo que ya se envió de la frase abierta
    private var segEcho = false                 // la frase abierta empezó con ella hablando
    private var textAt = 0L; private var turnAt = 0L; private var sentAt = 0L; private var tailLag = 500L
    private var fromTalk = false                // este turno empezó cortándola
    private var held = false                    // tienes tú la palabra: ella no suena
    private var everHeard = false
    private fun turnText() = "$said $part".trim()
    private fun clearTurn() { said = ""; part = ""; fromTalk = false; held = false }
    private fun segmentLost() { if (part.isNotEmpty()) { said = turnText(); part = "" }; rawSeen = emptyList(); usedRaw = emptyList(); segEcho = false }

    private fun hear(text: String, final: Boolean) {
        val call = c ?: return
        val raw = Words.split(text)
        // En semidúplex no se corta una respuesta por texto que llegó tarde.
        if (!call.allowPhoneEars && call.phase == Mood.TALK) { rawSeen = if (final) emptyList() else raw; usedRaw = rawSeen; return }
        if (raw.isNotEmpty()) { if (!everHeard) { everHeard = true; journal.log("primera transcripcion") }; deafNoMore() }
        if (raw.isNotEmpty() && ghost(raw.size, raw.sumOf { it.length })) {
            journal.log("fantasma: ${raw.size} palabras, tono ${heardMs()} ms, hace ${now - passedAt} ms")
            if (final) { rawSeen = emptyList(); usedRaw = emptyList(); segEcho = false }
            return
        }
        if (call.muted || call.ringing || !call.ready || measuring) { rawSeen = if (final) emptyList() else raw; usedRaw = rawSeen; return }
        // Tu móvil sabe en qué idioma hablas; quien transcribe en tu OpenClaw, no siempre.
        if (!local && !ears.apart() && !Language.writes(text)) { if (final) misheard(call, raw.size); return }
        if (call.allowPhoneEars && (call.phase == Mood.TALK || now - answer.spokeAt < 1500)) segEcho = true
        val changed = raw != rawSeen; rawSeen = raw
        var w = raw
        // Esa frase ya se envió: solo cuenta lo nuevo, si has seguido hablando o si faltaba el final.
        if (usedRaw.isNotEmpty()) w = when {
            vad.lastVoice > sentAt + 150 -> raw.drop(usedRaw.size)
            final && (call.phase == Mood.THINK || call.phase == Mood.WORK) && Words.starts(raw, usedRaw) -> raw // faltaba el final: va la frase entera
            else -> emptyList()
        }
        if (segEcho && w.isNotEmpty()) {
            val voiced = softPaused || now - softAt < 2500
            // Si el micrófono ha notado una voz, su eco sería de ese momento; si no, de hace un rato, porque transcribir tarda.
            val near = if (voiced) answer.between(softAt - 1500, softAt + 700) else answer.between(now - 3500, now + 700)
            w = Words.withoutEcho(w, answer.said, sure = sureVoice, voiced = voiced, near = near, final = final)
        }
        if (final) { rawSeen = emptyList(); usedRaw = emptyList(); segEcho = false }
        if (w.isEmpty()) { if (final && part.isNotEmpty()) { said = turnText(); part = "" }; return }
        if (call.phase != Mood.IDLE) takeFloor()
        if (turnText().isEmpty()) turnAt = now
        held = true
        val t = w.joinToString(" ")
        if ((changed || final) && part != t) textAt = now
        if (final) { val lag = (textAt - vad.lastVoice).coerceIn(0, 3000); tailLag = maxOf(tailLag * 7 / 10, lag); said = "$said $t".trim(); part = "" } else part = t
        call.caption = tr("Tú: %s", turnText()); host.changed()
        if (t.any { it in ".?!" }) dots = true
        timer.cancel(turn); timer.after(40, turn)
    }

    /** Las veces que te han entendido en otro idioma en esta llamada. */
    private var strange = 0
    /** Ha llegado en un alfabeto que no es el tuyo: eso no lo has dicho, y nadie debe contestar a ello. Se te pide que lo repitas y, si vuelve a pasar, te escucha el móvil. */
    private fun misheard(call: Call, words: Int) {
        val hers = (segEcho || call.phase == Mood.TALK || now - answer.spokeAt < 1500) && !softPaused && now - softAt >= 2500
        journal.log("otro alfabeto: $words palabras${if (hers) ", mientras hablaba ella" else ""}"); segmentLost()
        if (hers) return
        strange++
        if (call.phase == Mood.IDLE && turnText().isEmpty()) { val s = Language.pack.again; call.phase = Mood.TALK; call.caption = s; answer.feed("repite${++turns}", s, true); host.changed() }
        if (strange >= 2 && phone.able) { closeEars(); goLocal(tr("Quien pasa tu voz a texto no acierta con tu idioma. Te escucha el móvil.")) }
    }

    /** Texto sin voz que lo explique: quien transcribe a veces se inventa frases con el silencio, la tele o un golpe. */
    private fun ghost(words: Int, letters: Int) = !local && loudYet && turnText().isEmpty() && usedRaw.isEmpty() &&
        (now - passedAt > 5000 || heardMs() < minOf(maxOf(words * 60, letters * 12), 1200))
    /** La frase va por la mitad: acaba en puntos suspensivos o sin punto, y quien transcribe sí los pone. */
    private var dots = false
    private fun halfway(): Boolean { val t = turnText()
        return (dots || ears.punctuates()) && !local && t.last() !in ".?!»\")" && !Words.isStop(t) || t.endsWith("-") || t.endsWith("...") || t.endsWith("…") }

    private val turn = object : Runnable { override fun run() {
        if (c == null || turnText().isEmpty()) return
        val quiet = now - vad.lastVoice
        // Si solo te conoce por el texto (hablas muy bajo o hay eco), espera a que el texto se pare.
        if (local && part.isNotEmpty() && quiet >= 600) flushPhone()
        val end = TurnEnd(quiet, still = now - textAt, phone = local, open = part.isNotEmpty(), halfway = halfway(),
            onlyText = vad.lastVoice < turnAt - 3000, strict = vad.strict, lag = tailLag, slowed = answer.pendingVoices)
        if (end.done) commit() else timer.after(40, this)
    } }
    private fun flushPhone() { if (local && piped) phone.flush() }

    /** Has terminado: lo que has dicho va a quien le toque. */
    private fun commit() {
        val call = c ?: return; val t = turnText(); val wasTalk = fromTalk; val open = part.isNotEmpty()
        journal.log("turno: silencio=${now - vad.lastVoice} texto=${now - textAt} abierta=$open")
        clearTurn(); if (open) usedRaw = rawSeen; sentAt = now
        vad.learn(); if (loudYet != known && (loudYet || now > doorAt)) { known = loudYet; settings.setLoud(known) }
        val ours = if (fast.on) agent.ours else agent.busy
        if (Words.isStop(t) && (wasTalk || ours || fast.busy)) return hushed(ours)
        times.turn(vad.lastVoice, now)
        askedAt = now
        // Si tu agente está con algo tuyo, le sigues hablando a él. Si no, contesta la voz rápida.
        if (!fast.on) sayDirect(call, t) else if (ours) sayMore(t) else askFast(call, t)
        if (settings.thinking() == CallSettings.SAID && !answer.sounding) answer.feed("oido${++turns}", Language.pack.heard[turns % 3], true)
    }
    /** «Para», «calla», «espera»: se calla y escucha, sin darle conversación. */
    private fun hushed(ours: Boolean) {
        fast.cancel(); if (ours) stopAgent()
        resetAnswer(); c?.let { it.phase = Mood.IDLE; it.caption = tr("Vale. Te escucho.") }; host.changed(); listen()
    }
    /** Lo que quede de su respuesta ya no se dice. */
    private fun skipRun() { agent.run?.let { skip += it } }
    private fun stopAgent() { skipRun(); agent.abort() }
    private fun sayMore(t: String) {
        val answering = agent.answering
        if (answering) { skipRun(); resetAnswer() }
        fast.toAgent(t); toAgent(t, if (answering) INTERRUPT else STEER, "")
    }
    private fun askFast(call: Call, t: String) {
        resetAnswer(); call.phase = Mood.THINK; call.caption = tr("Tú: %s", t); if (!piped) phone.stop(); firstSound = true
        val g = gen; host.changed()
        fast.ask(t) { s, words -> if (g != gen) return@ask
            if (s != null) { times.answered(fast.using.orEmpty(), now, true); answer.feed("ligera${++turns}", s, true) } else handOff(words) }
    }
    /** Sin nadie en medio. Si está haciendo una tarea, lo que dices se suma a ella; si solo contestaba, tu frase sustituye a esa respuesta. */
    private fun sayDirect(call: Call, t: String) {
        val mode = if (!agent.busy) null else if (agent.working) STEER else INTERRUPT
        if (mode == INTERRUPT) skipRun()
        if (mode != STEER) resetAnswer()
        call.phase = if (mode == STEER) Mood.WORK else Mood.THINK; call.caption = tr("Tú: %s", t); if (!piped) phone.stop()
        val hint = if (hinted) "" else CallHint.of(pets.how(), greeting = first(call)) + call.reason?.takeIf { it.isNotBlank() }?.let(CallHint::answering).orEmpty()
        hinted = true; firstSound = true; fast.toAgent(t); times.asked(now)
        agent.say(t, hint, mode)
        // Aquí no hay quien diga que está en ello: si tarda, lo dice la app, una vez, contando desde tu última frase.
        if (mode != STEER || busyDue) { timer.cancel(busy); busyDue = true; timer.after(6000, busy) }
    }
    private var busyDue = false
    private val busy = Runnable {
        busyDue = false; val call = c ?: return@Runnable
        if (!held && !answer.sounding && call.phase in listOf(Mood.THINK, Mood.WORK) && call.caption.startsWith(tr("Tú: %s", "").trim())) answer.feed("espera${++turns}", waiting(), true)
    }
    private fun waiting() = Language.pack.wait[turns % 3]

    private var hinted = false                  // tu agente ya sabe que es una llamada
    private var handed = false; private var turns = 0
    /** Que se lo pasa a tu agente se dice una vez por llamada; después basta con saber que está en ello. */
    private var told = false
    /** Hay algo que hacer: tu agente recibe tus palabras tal cual, y lo hablado antes si no lo sabía. */
    private fun handOff(words: String) {
        val call = c ?: return; handed = true
        times.answered("${CallTimings.PASSED}${fast.agent}${fast.why}", now)
        toAgent(words, if (agent.busy && agent.ours) STEER else null, fast.catchUp(words))
        if (held) { call.phase = Mood.IDLE; return }
        // La tuya se dice en cada encargo; la de siempre, solo en el primero, para no repetirse.
        val run = "paso${++turns}"
        answer.feed(run, if (fast.why.isEmpty() && (!told || pets.pass().isNotEmpty())) { told = true; fast.phrase() } else waiting(), true)
    }
    private fun toAgent(t: String, mode: String?, before: String) {
        val call = c ?: return; handed = true
        call.phase = if (agent.working) Mood.WORK else Mood.THINK; call.caption = tr("Tú: %s", t); if (!piped) phone.stop(); firstSound = true
        val hi = if (hinted) null else first(call); hinted = true
        times.asked(now); agent.say(t, CallHint.of(pets.how(), before, hi), mode)
    }
    /** Con lo que ha saludado, para que tu agente sepa cómo ha empezado; null si te ha llamado él. */
    private fun first(call: Call) = if (call.reason.isNullOrBlank()) greeting else null

    // ---- Cortarla al hablar ----
    private var softPaused = false; private var softAt = -9999L; private var sureVoice = false
    /** Cuántas veces ha callado por tu voz, por el texto y por nada. */
    private var cuts = IntArray(3)
    private val falseCuts = ArrayDeque<Long>()
    /** Veces que ha callado por nada en los últimos 25 s. */
    private fun recentFalse(): Int {
        while (falseCuts.isNotEmpty() && now - falseCuts.first() > 25_000) falseCuts.removeFirst()
        if (falseCuts.isEmpty()) vad.boost = 1.0
        return falseCuts.size
    }
    /** El micrófono ha notado que empieza o acaba una voz. */
    private fun voice(on: Boolean) {
        val call = c ?: return
        if (!on) timer.after(350) { if (!vad.on && now - vad.lastVoice >= 500) flushPhone() } // también para un «sí» o un «para» sueltos
        if (!call.allowPhoneEars || !on || call.muted || call.phase != Mood.TALK || softPaused || !answer.sounding || recentFalse() >= 4) return
        // Primero se calla, sin saber aún qué dices. Si resulta ser un ruido, sigue por donde iba.
        softPaused = true; softAt = now; sureVoice = false; answer.hold(true); talking = false
        journal.log("pausa"); timer.cancel(doubt); timer.after(50, doubt)
    }
    private val doubt = object : Runnable { override fun run() {
        if (!softPaused) return
        val kept = vad.lastVoice - softAt; val quiet = now - maxOf(vad.lastVoice, softAt)
        if (kept > 300) sureVoice = true
        // Si la voz se apaga justo al callarse ella, seguramente se oía a sí misma.
        val echo = kept < 250
        // El móvil tarda en dar una palabra suelta («para»): la primera vez se le espera callada. Si ya ha callado por nada hace poco, menos.
        val wait = if (local && recentFalse() == 0 && kept > 20) 2300 else (if (echo) 650 else 900) + (if (!local && answer.pending) 1200 else 0)
        if (quiet >= wait || now - softAt > 6000) { falseCuts += now; cuts[2]++; if (echo) vad.boost *= 1.25; journal.log("sigue: voz=$kept eco=$echo"); resume() }
        else timer.after(50, this)
    } }
    private fun resume() { softPaused = false; sureVoice = false; if (c?.phase == Mood.TALK) { talking = answer.sounding; answer.hold(false) } }
    /** Tienes la palabra: se tira lo que le quedaba por decir. */
    private fun takeFloor() {
        val call = c ?: return
        if (call.phase == Mood.TALK) {
            fromTalk = true; cuts[if (softPaused) 0 else 1]++; falseCuts.clear(); vad.boost = 1.0
            journal.log("corte: ${if (softPaused) "callada desde hace ${now - softAt} ms" else "por el texto"}")
        }
        answer.drop(); quiet(); held = true; call.phase = Mood.IDLE
    }
    /** Tocar la cara también la corta. */
    fun interrupt() {
        // Tocarla también le hace olvidar tu volumen, por si te has alejado y ya no te hace caso.
        val call = c ?: return; vad.forget(); if (call.phase == Mood.IDLE) return
        fast.cancel(); if (if (fast.on) agent.ours else agent.busy) stopAgent()
        resetAnswer(); held = false; call.phase = Mood.IDLE; call.caption = tr("Te escucho."); host.changed(); listen()
    }

    // ---- Lo que contesta ----
    private val skip = LinkedHashSet<String>()
    /** Tu agente piensa o trabaja. */
    fun mood(m: Mood) {
        val call = c ?: return
        if (fast.on && !agent.ours) return
        if (call.ready && !held && call.phase != Mood.TALK && (m == Mood.THINK || m == Mood.WORK)) { if (local && !piped) phone.stop(); call.phase = m }
    }
    /** Lo que tu agente lleva escrito de su respuesta. */
    fun heard(run: String, text: String, done: Boolean) {
        if (c == null || run in skip || text.isBlank() && !done) return
        // Con la voz rápida, lo que tu agente hable en otros sitios no se cuela en la llamada, salvo que ya le hayas pasado algo.
        if (fast.on && !handed && !agent.isMine(run)) return
        if (text.isNotBlank()) times.agent(fast.agent, now)
        if (done) fast.agentSaid(text)
        answer.feed(run, text, done)
    }
    /** [mine]: lo que ha fallado lo habías pedido desde este móvil. */
    fun failed(why: String, mine: Boolean) { if (!mine && fast.on) return; val call = c ?: return; resetAnswer(); if (!held) { call.phase = Mood.IDLE; call.caption = why }; listen() }

    private var firstSound = false
    private fun quiet() { talking = false; softPaused = false; timer.cancel(doubt) }
    private fun resetAnswer() { answer.reset(); quiet(); sureVoice = false }
    private val answer = Answer(sound, mouth, timer, journal, object : Answer.Host {
        override val live get() = c != null
        override val held get() = this@CallEngine.held
        override val paused get() = softPaused
        override fun begun(text: String) {
            val call = c ?: return; answered(); if (!measuring) vad.measured()
            talking = !softPaused && !measuring; call.phase = Mood.TALK; call.caption = text
            if (call.noteBy == Answer.VOICE) { call.note = ""; call.noteBy = "" }
            if (firstSound) { firstSound = false; times.sound(now); journal.log("primera voz tras tu turno: ${now - sentAt}; tras tu última palabra: ${now - vad.lastVoice}") }
            host.changed(); if (vad.on) voice(true) // ya estabas hablando: no arranca encima de ti
        }
        override fun shown(text: String) { answered(); c?.let { it.phase = Mood.TALK; it.caption = text; host.changed() } }
        override fun silent() { talking = false }
        override fun finished() = this@CallEngine.finished()
        override fun note(s: String, by: String) = this@CallEngine.note(s, by)
        override fun voiced(ms: Long, by: String) = times.voice(ms, by)
    })
    private fun finished() {
        val call = c ?: return
        if (call.phase == Mood.IDLE) return
        answer.close()
        // Ha dicho «un momento», o que te ha oído, y sigue con ello: aún no te toca.
        call.phase = if (if (fast.on) agent.ours || fast.busy else agent.busy) (if (agent.working) Mood.WORK else Mood.THINK) else Mood.IDLE
        host.changed(); listen()
    }

    private companion object { const val STEER = "steer"; const val INTERRUPT = "interrupt"; const val NOISE = "ruido"
        const val NEVER = -99_999L
        /** Lo que se tarda en contestar normalmente. */
        const val THINKS = 12_000L }
}
