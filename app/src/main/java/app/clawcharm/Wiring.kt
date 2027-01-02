package app.clawcharm

import android.content.Context
import app.clawcharm.agents.adapters.OpenClawAgents
import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.domain.AgentNotes
import app.clawcharm.agents.domain.AgentOffice
import app.clawcharm.agents.domain.Consults
import app.clawcharm.agents.domain.Models
import app.clawcharm.calls.Calls
import app.clawcharm.calls.adapters.StoredOwnVoices
import app.clawcharm.calls.adapters.android.AndroidCallSound
import app.clawcharm.calls.adapters.android.AndroidPhoneEars
import app.clawcharm.calls.adapters.android.CallJournal
import app.clawcharm.calls.adapters.openclaw.CallBranch
import app.clawcharm.calls.adapters.openclaw.ConversationLine
import app.clawcharm.calls.adapters.openclaw.HearingLanguage
import app.clawcharm.calls.adapters.openclaw.OpenClawEars
import app.clawcharm.calls.adapters.openclaw.OpenClawMouth
import app.clawcharm.calls.adapters.openclaw.OpenClawRunner
import app.clawcharm.calls.adapters.openclaw.OpenClawVoices
import app.clawcharm.calls.domain.CallEngine
import app.clawcharm.calls.domain.CallSettings
import app.clawcharm.calls.domain.FastVoice
import app.clawcharm.calls.domain.Line
import app.clawcharm.calls.domain.ModelRace
import app.clawcharm.calls.domain.Voices
import app.clawcharm.calls.ports.CallHost
import app.clawcharm.calls.ui.step
import app.clawcharm.esp.adapters.EspCall
import app.clawcharm.esp.adapters.EspCallSound
import app.clawcharm.chat.AgentWatcher
import app.clawcharm.chat.ChatSettings
import app.clawcharm.chat.Conversation
import app.clawcharm.lock.Lock
import app.clawcharm.lock.LockSettings
import app.clawcharm.notices.AgentRequests
import app.clawcharm.notices.Notif
import app.clawcharm.notices.Widgets
import app.clawcharm.notices.domain.AgentRing
import app.clawcharm.notices.domain.CallRules
import app.clawcharm.notices.domain.MessageNotice
import app.clawcharm.pairing.Pairing
import app.clawcharm.pets.adapters.PetService
import app.clawcharm.pets.adapters.StoredPetShelf
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.PetLook
import app.clawcharm.pets.domain.PetRoster
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.shared.AppSettings
import app.clawcharm.shared.Changes
import app.clawcharm.shared.language.LanguageLoader
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.ConfigChange
import app.clawcharm.shared.openclaw.Gw
import app.clawcharm.shared.openclaw.Link
import app.clawcharm.shared.openclaw.LinkSettings
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.shared.openclaw.Work
import app.clawcharm.shared.storage.AndroidStore
import app.clawcharm.shared.testbench.TestBench
import app.clawcharm.shared.time.AndroidTimer
import app.clawcharm.shared.time.Timer
import org.json.JSONObject

/*
 * El montaje de la app: el único sitio donde cada contrato recibe la pieza de Android o de OpenClaw que lo cumple.
 * Las reglas (carpetas «domain») no saben nada de esto; las pantallas usan lo que aquí se crea.
 */
private lateinit var app: Context
private val store by lazy { AndroidStore(app, "p") }
private val timer: Timer = AndroidTimer

// ---- Ajustes ----
val appSettings by lazy { AppSettings(store) }
val linkSettings by lazy { LinkSettings(store) }
val lockSettings by lazy { LockSettings(store) }
val callSettings by lazy { CallSettings(store) }
val chatSettings by lazy { ChatSettings(store) { language.isText(ChatSettings.USUAL, it) } }
val language by lazy { LanguageLoader(app, appSettings, petSettings) }

// ---- Mascotas ----
val petRoster by lazy { PetRoster(store, StoredPetShelf(store)) }
val petLook by lazy { PetLook(store) }
val petSettings: PetSettings by lazy { PetSettings(store, petRoster, agentNow = { conversation.agentId }, voiceService = { voices.talking?.id.orEmpty() }) }

// ---- Agentes ----
val agentNotes by lazy { AgentNotes(store) }
val agentBook by lazy { AgentBook(petSettings, agentNotes) }
val models = Models()
val consults by lazy { Consults(agentBook) }
val agentDesk by lazy { OpenClawAgents(agentBook, models, agentNotes, { conversation.agentInKey }, { calls.on }, lost = { conversation.follow() }, changed = Changes::tell) }
val agentOffice by lazy { AgentOffice(agentDesk, agentBook, agentNotes, petSettings, consults, conversation) }

// ---- Conversación ----
/** El canal de la app en tu OpenClaw. */
val channel: Channel by lazy { Channel(linkSettings, OpenClaw, timer, summary = { chatSettings.quick() }, companion = { OpenClaw.limited.ident?.id }, moved = { conversation.moved() }, changed = { conversation.fill(); Changes.tell() }) }
/** El cambio que se está haciendo ahora en tu OpenClaw, para poder verlo. */
val works by lazy { Work(OpenClaw, timer, Changes::tell) }
/** Este móvil se acaba de conectar y ya habla por el canal. */
var joined = false
/** Primera conexión: si tu OpenClaw tiene el canal, este móvil se apunta solo. Lo hace la conexión de propietario, que acabas de aprobar. */
private fun join() {
    if (!OpenClaw.owner.has(Channel.WHO)) return
    val free = OpenClaw.hold()
    fun go() = channel.enrol { why -> free(); joined = why == null
        works.end(if (why == null) tr("Listo. Ya hablas con tu agente por el canal de Clawcharm.") else tr("No se ha podido activar: %s", why), why == null); Changes.tell() }
    if (works.begin(tr("Activar el canal de Clawcharm"))) works.ready(::go) else go()
}
val conversation: Conversation by lazy { Conversation(petSettings, agentBook, chatSettings, OpenClaw, channel, timer, { calls.on }, reloadAgents = { agentDesk.load(then = it) }, changed = Changes::tell, arrived = ::arrived).also { it.watcher = watcher } }
/** Un mensaje de tu agente que no estás viendo: el aviso lleva su texto, salvo que el chat pida la huella y no hayas elegido verlo, y dice de qué agente es si no es del de este chat. */
private fun arrived(from: String, text: String, mine: Boolean) {
    val here = from == conversation.key
    if (!MessageNotice.wanted(linkSettings.alerts(), here, Screens.chat, Screens.main, calls.on, mine, petLook.shown())) return
    Notif.message(app, from, if (here) "" else agentBook.find(MessageNotice.agentOf(from))?.label.orEmpty(), MessageNotice.plain(text), MessageNotice.showsText(lockSettings.chatAsks(), lockSettings.noticeText()))
}

// ---- Llamadas ----
private val ownVoices by lazy { StoredOwnVoices(store) }
val voices by lazy { Voices(petSettings, callSettings, ownVoices) { conversation.agentId } }
private val agentIds get() = (agentBook.all.map { it.id } + conversation.agentId).distinct().filter { it.isNotEmpty() }
val voiceDesk by lazy { OpenClawVoices(voices, ownVoices, petSettings, timer, { agentIds }, read = { agentDesk.readAsks(it, agentIds); channel.know(it); hearing.know(it) }, changed = Changes::tell) }
val hearing by lazy { HearingLanguage(voices, ConfigChange(OpenClaw, timer), Changes::tell) }
private val runner by lazy { OpenClawRunner(timer) { agentDesk.load(OpenClaw.owner, it) } }
val fastVoice: FastVoice by lazy { FastVoice(runner, agentBook, models, petSettings, callSettings, timer, CallJournal) { calls.tell(it) } }
val modelRace by lazy { ModelRace(runner, fastVoice, agentBook, models, petSettings, callSettings, timer) { OpenClaw.tidy(); Changes.tell() } }
private fun callWire() = if (EspCall.active) checkNotNull(OpenClaw.boardCall) else OpenClaw.owner
private val ears by lazy { OpenClawEars(voices, ::callWire) { EspCall.active } }
internal fun boardCallLinked() {
    callEngine.linkChanged(); Changes.tell()
}
internal fun boardCallEvent(name: String, p: JSONObject) {
    if (name == "talk.event") ears.event(p, callEngine) else callBranch.event(name, p, board = true)
}
/** Con quién habla la llamada: con tu agente, en una rama del chat. */
private val callBranch: CallBranch by lazy { CallBranch(OpenClaw, conversation, ConversationLine(conversation, voices, voiceDesk), petSettings, timer, hold = { OpenClaw.hold() }, changed = Changes::tell,
    callWire = { OpenClaw.boardCall }, callVoices = { then -> if (voices.known) then() else OpenClaw.boardCall?.let { voiceDesk.load(it, 5, then) } ?: then() }
).also { it.watcher = inCall } }
val callEngine: CallEngine by lazy {
    CallEngine(ears, AndroidPhoneEars(app, timer, CallJournal), EspCallSound(AndroidCallSound(app, callSettings)), OpenClawMouth(voices, ::callWire), callBranch, fastVoice,
        object : CallHost {
            override fun changed() = Changes.tell()
            override fun end(why: String) = calls.end(why)
            override fun toggleMute() = calls.toggleMute()
        }, callSettings, petSettings, timer, CallJournal)
}
val calls: Calls by lazy {
    Calls(callEngine, fastVoice, timer, recent = { conversation.recent(4).map { Line(if (it.mine) Line.YOU else Line.AGENT, it.text.take(280)) } },
        before = { callBranch.begin(agentRing.taken(), isolated = EspCall.active); Notif.cancelMissed(app); if (BuildConfig.PRUEBA) TestBench.init(app) },
        link = { OpenClaw.tidy() }, began = { if (!EspCall.active) voiceDesk.refresh { conversation.loadSession() } },
        hung = callBranch::hang,
        ended = { why -> if (EspCall.active) EspCall.finish() else { Lock.touch(); OpenClaw.tidy(); conversation.follow() }; if (why != null) Notif.info(app, tr("La llamada se ha cortado"), why) },
        changed = Changes::tell)
}
private val inCall = object : AgentWatcher {
    override fun mood(m: Mood) = callEngine.mood(m)
    override fun heard(run: String, text: String, done: Boolean) = callEngine.heard(run, text, done)
    override fun failed(why: String, mine: Boolean) = callEngine.failed(why, mine)
}
/** Lo que pasa en el chat solo se oye en la llamada si se está hablando en él. */
private val watcher = object : AgentWatcher {
    override fun mood(m: Mood) { if (callBranch.shared) inCall.mood(m) }
    override fun heard(run: String, text: String, done: Boolean) { if (callBranch.shared) inCall.heard(run, text, done) }
    override fun failed(why: String, mine: Boolean) { if (callBranch.shared) inCall.failed(why, mine) }
}
val callRules by lazy { CallRules(store) }
val agentRing by lazy { AgentRing(timer) { Gw.awake(app, it) } }
private val requests by lazy { AgentRequests(app, petRoster, callRules, agentRing, { calls.on }, conversation::rang) }

// ---- Arranque ----
/** Lo que hace falta antes de enseñar nada. */
fun wire(c: Context) {
    app = c; language.load(); CallJournal.init(c)
    Lock.init(c, lockSettings, busy = { Screens.chat || calls.on && !EspCall.active }, inCall = { calls.on && !EspCall.active })
}
/** Abre las conexiones con tu OpenClaw y empieza a escuchar lo que cuente. */
fun connect() {
    OpenClaw.neededWhile { petLook.shown() || linkSettings.alerts() || Screens.main || conversation.summaries > 0 || conversation.sending }
    OpenClaw.neededWhile(owner = true) { Screens.chat || calls.on && !EspCall.active || modelRace.running || conversation.sendingAsOwner }
    OpenClaw.hurry = { calls.on }
    OpenClaw.onBoardReset = EspCall::revoke
    OpenClaw.asked = { m, over, e -> if (over) works.answered(m, e) else works.asked(m) }
    Pairing.init(app, linkSettings, lockSettings,
        paired = { appSettings.setNoAloud(false); appSettings.setNoChannel(false); voiceDesk.load(); PetService.sync(app); join() },
        leaving = channel::forget,
        forgotten = { calls.end(); channel.reset(); conversation.reset(); voices.reset() })
    Changes.always = { Widgets.refreshIfChanged(app) }
    OpenClaw.start(app, linkSettings, ::linked, ::event)
}
private fun linked(g: Gw) {
    if (g !== OpenClaw.node && g.on) {
        conversation.linked(g); channel.linked(g, g === OpenClaw.owner); voiceDesk.load(g); if (models.fast.isEmpty()) agentDesk.load(g)
        if (g === OpenClaw.owner) { fastVoice.ready(); voiceDesk.readOwn() }
    }
    if (Pairing.active) Pairing.step()
    if (g === OpenClaw.owner) { if (!EspCall.active) callEngine.linkChanged(); if (g.on) callBranch.linked() }
    if (g !== OpenClaw.node && g.link == Link.FAILED) conversation.error = g.reason
    Changes.tell()
}
private fun event(name: String, p: JSONObject) {
    if (callBranch.event(name, p)) return
    when (name) {
        "chat", "agent" -> conversation.event(name, p)
        "session.message" -> conversation.written(p)
        "sessions.changed" -> conversation.rewritten(p)
        "plugin.clawcharm.message" -> conversation.told(p)
        "talk.event" -> if (!EspCall.active) ears.event(p, callEngine)
        "model-run-output" -> fastVoice.alive()
        "node.invoke.request" -> requests.asked(p)
    }
}
