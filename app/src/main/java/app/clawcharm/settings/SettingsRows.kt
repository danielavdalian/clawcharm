package app.clawcharm.settings

import android.view.View
import app.clawcharm.App
import app.clawcharm.BuildConfig
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.agentNotes
import app.clawcharm.agents.ui.AgentRows
import app.clawcharm.appSettings
import app.clawcharm.callRules
import app.clawcharm.calls.ui.CallRows
import app.clawcharm.calls.ui.VoiceRows
import app.clawcharm.channel
import app.clawcharm.chatSettings
import app.clawcharm.consults
import app.clawcharm.esp.ui.EspActivity
import app.clawcharm.conversation
import app.clawcharm.linkSettings
import app.clawcharm.lock.Gate
import app.clawcharm.lock.LockRows
import app.clawcharm.lockSettings
import app.clawcharm.notices.Widgets
import app.clawcharm.notices.domain.CallRules
import app.clawcharm.petLook
import app.clawcharm.petSettings
import app.clawcharm.pets.adapters.PetService
import app.clawcharm.pets.domain.Part
import app.clawcharm.shared.design.item
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.text
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import app.clawcharm.voices
import app.clawcharm.works

/** Los ajustes de la app, juntados de cada función: los de la mascota que llevas, los generales y los del móvil. */
class SettingsRows(private val a: MainActivity) {
    private val r = Rows(a)
    private val connectors = Connectors(r)
    private val voice = VoiceRows(r, connectors::request)
    val agents = AgentRows(r)
    val call = CallRows(r, voice)
    val lock = LockRows(r)
    val words = OwnWords(r, agents, call, voice, connectors, this)
    init {
        r.canSwitch = agents::free
        // Al cambiar de idioma la pantalla se rehace: lo que quedaba para tu agente se pregunta en la nueva.
        if (later.isNotEmpty()) r.h.postDelayed({ val t = later; later = ""; if (t.isNotEmpty() && !a.isDestroyed) connectors.request(t) }, 600)
    }
    fun refresh() = r.refresh()
    fun redraw() = r.redraw()
    fun later(task: String) { later = task }
    /** Lo que esta mascota tiene a su manera. A quién consulta es de su agente, en tu OpenClaw. */
    fun petRows(): Array<View> = arrayOf(
        r.petRow(Part.AGENT, tr("Agente"), agents::agentName, R.drawable.i_chat) { agents.agent() },
        r.line(tr("A quién puede consultar"), { agentNotes.asks(conversation.agentId).let { if (it.isEmpty()) tr("Toca para verlo") else consults.name(it) } }, R.drawable.i_speak) { agents.asks() },
        r.petRow(Part.VOICE, tr("Voz"), voice::voiceName, R.drawable.i_vol) { voice.voice() },
        r.petRow(Part.LIGHT, tr("Quién contesta en las llamadas"), { call.modelName(petSettings.light()) }, R.drawable.i_call) { call.model() },
        r.petRow(Part.HOW, tr("Instrucciones para las llamadas"), { call.brief(petSettings.how()) }, R.drawable.i_list) { call.how() },
        r.petRow(Part.FAST, tr("Instrucciones para el modelo rápido"), { call.brief(petSettings.lightHow()) }, R.drawable.i_list) { call.lightHow() },
        r.petRow(Part.TALK, tr("Idioma de la llamada"), { call.spoken(petSettings.talkLang()) }, R.drawable.i_globe) { call.talk() },
        r.petRow(Part.GREET, tr("Saludo al contestar"), { call.greets(petSettings.greet()) }, R.drawable.i_call) { call.greet() })

    fun everyPet(): Array<View> = arrayOf(
        r.allRow(tr("Agente"), agents::agentName, R.drawable.i_chat) { agents.agent() },
        r.allRow(tr("Voz"), voice::voiceName, R.drawable.i_vol) { voice.voice() },
        r.allRow(tr("Quién contesta en las llamadas"), { call.modelName(petSettings.light()) }, R.drawable.i_call) { call.model() },
        r.allRow(tr("Instrucciones para las llamadas"), { call.brief(petSettings.how()) }, R.drawable.i_list) { call.how() },
        r.allRow(tr("Instrucciones para el modelo rápido"), { call.brief(petSettings.lightHow()) }, R.drawable.i_list) { call.lightHow() },
        r.allRow(tr("Idioma de la llamada"), { call.spoken(petSettings.talkLang()) }, R.drawable.i_globe) { call.talk() },
        r.allRow(tr("Saludo al contestar"), { call.greets(petSettings.greet()) }, R.drawable.i_call) { call.greet() })

    /** [aloud]: que tu agente conteste con audios. La fila sobra si ya lo hace. [line]: el canal de la app. */
    fun connection(host: () -> Unit, forget: () -> Unit, aloud: () -> Unit, line: ChannelCard): Array<View> = arrayOf(
        r.line(tr("Dirección de tu OpenClaw"), { linkSettings.host() }, R.drawable.i_home) { host() },
        r.onlyIf({ works.on }, r.line(tr("Trabajando en tu OpenClaw"), { tr("%s. Toca para verlo.", works.title) }, R.drawable.i_gear) { showWork() }),
        r.line(tr("Canal de Clawcharm"), line::now, R.drawable.i_chat) { line.open() },
        r.onlyIf({ channel.on }, r.line(tr("Conversación nueva automática"), line::renewal, R.drawable.i_add) { line.openRenewal() }),
        r.line(tr("Conectores"), { if (asking) tr("Preguntando a tu OpenClaw") else tr("Canales, habilidades y complementos de tu OpenClaw.") }, R.drawable.i_grid) { if (!asking) connectors.open { asking = it; r.refresh() } },
        r.onlyIf({ OpenClaw.paired && voices.mute }, a.item(tr("Audios de tu agente"), a.text(tr("Apagados en tu OpenClaw. Toca para activarlos."), 14f), R.drawable.i_vol) { aloud() }),
        a.item(tr("Desconectar este móvil"), icon = R.drawable.i_unlink) { forget() },
        // Solo en compilaciones de prueba (-Psecure=false): herramienta de medida del hito 2 de docs/esp-voz.md.
        *(if (BuildConfig.PRUEBA) arrayOf<View>(a.item("Prueba BLE con la placa ESP", icon = R.drawable.i_phone) { a.startActivity(EspActivity.intent(a)) }) else emptyArray<View>()))
    fun withOwner(title: String, go: (end: () -> Unit) -> Unit) = r.withOwner(title, go)
    fun work(title: String, go: (end: Rows.End) -> Unit) = r.work(title, go = go)
    /** Vuelve a enseñar el cambio que está en segundo plano. */
    fun showWork() = r.window.open()
    fun leave() = r.window.drop()
    fun request(text: String) = connectors.request(text)
    private var asking = false
    fun alerts(home: Boolean) = r.switch(tr("Mi agente puede avisarme y llamarme"), if (home) tr("Puede avisarte o llamarte cuando tenga algo que decirte.") else "", if (home) 0 else R.drawable.i_bell, { linkSettings.alerts() }) { linkSettings.setAlerts(it); OpenClaw.tidy(); PetService.sync(a); a.refresh() }
    /** Encenderlo destapa lo que guarda la huella, así que la pide. Si el chat no la pide, el texto ya se ve y la fila sobra. */
    fun noticeText() = r.onlyIf({ lockSettings.chatAsks() }, r.switch(tr("Mostrar el mensaje en los avisos"), tr("Se podrá leer sin poner la huella y, según tu móvil, también con la pantalla bloqueada."), R.drawable.i_chat, { lockSettings.noticeText() }) { on ->
        if (!on) lockSettings.setNoticeText(false) else Gate.open(a, tr("Mostrar el mensaje en los avisos"), ok = { lockSettings.setNoticeText(true); r.refresh() }, no = {}) })

    /** Cuándo puede sonar una llamada suya. */
    fun nights() = r.onlyIf({ linkSettings.alerts() }, r.line(tr("Llamadas de noche"), { nightName(callRules.night()) }, R.drawable.i_call) { r.pick(tr("Llamadas de noche"), CallRules.NIGHTS, callRules.night(), ::nightName) { callRules.setNight(it); r.refresh() } })
    fun hourly() = r.onlyIf({ linkSettings.alerts() }, r.line(tr("Llamadas en una hora"), { hourlyName(callRules.hourly()) }, R.drawable.i_call) { r.pick(tr("Llamadas en una hora"), CallRules.LIMITS, callRules.hourly(), ::hourlyName) { callRules.setHourly(it); r.refresh() } })
    fun nightName(n: CallRules.Night?) = if (n == null) tr("Suena a cualquier hora") else tr("De %s a %s solo suena lo urgente", "${n.from}:00", "${n.to}:00")
    fun hourlyName(n: Int) = when (n) { 0 -> tr("Sin límite"); 1 -> tr("Una como mucho"); else -> tr("%s como mucho", n) }

    fun widgetRows(): Array<View> = arrayOf(
        r.switch(tr("Mostrar el texto de la respuesta en el widget"), icon = R.drawable.i_chat, now = { petLook.widgetText() }) { petLook.setWidgetText(it); Widgets.refresh(a) },
        r.line(tr("Mensaje que envía el botón Resumen"), { chatSettings.quick() }, R.drawable.i_list) { r.write(tr("Mensaje que envía el botón Resumen"), "", chatSettings.quick(), tr("Guardar"), 3) { chatSettings.setQuick(it); r.refresh(); keepSummary() } })
    /** Con el canal, el resumen se pide sin huella pero su texto lo guarda tu OpenClaw: cambiarlo sí la necesita. */
    private fun keepSummary() { if (!channel.on) return
        r.work(tr("Mensaje que envía el botón Resumen")) { end -> channel.saveSummary { why -> if (why == null) end() else end.with(tr("Tu OpenClaw no lo ha cambiado: %s", why), false) } } }
    fun language() = r.line(tr("Idioma de la app"), { langName(appSettings.uiLang()) }, R.drawable.i_globe) { langs(tr("Idioma de la app"), appSettings.uiLang()) { appSettings.setUiLang(it); changedLanguage() } }
    fun langName(c: String) = if (c.isEmpty()) tr("El del móvil") else Language.name(c)
    private fun langs(title: String, now: String, set: (String) -> Unit) = r.pick(title, listOf("") + Language.CODES, now, ::langName, set = set)
    fun changedLanguage() { (a.application as App).language(); a.recreate() }
    private companion object { var later = "" }
}
