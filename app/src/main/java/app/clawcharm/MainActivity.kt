package app.clawcharm

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.clawcharm.agents.domain.Models
import app.clawcharm.calls.domain.CallSettings
import app.clawcharm.calls.ui.CallActivity
import app.clawcharm.chat.ChatPage
import app.clawcharm.lock.Gate
import app.clawcharm.lock.Sit
import app.clawcharm.notices.AgentRequests
import app.clawcharm.notices.Notif
import app.clawcharm.pairing.Pairing
import app.clawcharm.pairing.PairingCard
import app.clawcharm.pets.Presence
import app.clawcharm.pets.adapters.Art
import app.clawcharm.pets.adapters.PetService
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.To
import app.clawcharm.pets.ui.PetScreen
import app.clawcharm.settings.AloudCard
import app.clawcharm.settings.ChannelCard
import app.clawcharm.settings.HearCard
import app.clawcharm.settings.Permissions
import app.clawcharm.settings.SettingsRows
import app.clawcharm.shared.Changes
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.badge
import app.clawcharm.shared.design.button
import app.clawcharm.shared.design.card
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.field
import app.clawcharm.shared.design.group
import app.clawcharm.shared.design.icon
import app.clawcharm.shared.design.iconButton
import app.clawcharm.shared.design.item
import app.clawcharm.shared.design.main
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.section
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.design.tonal
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.navigation.NavigationBarView

/** La app entera, en cuatro pestañas. Sin conectar, solo la pantalla para conectarla. */
class MainActivity : Activity() {
    private lateinit var face: ImageView
    private lateinit var state: TextView
    private lateinit var chip: TextView
    private lateinit var title: TextView
    private lateinit var callBtn: MaterialButton
    private lateinit var tools: LinearLayout
    private lateinit var voice: TextView
    private lateinit var speed: TextView
    private lateinit var set: SettingsRows
    private val board by lazy { app.clawcharm.esp.ui.EspRows(this) }
    private lateinit var pairing: PairingCard
    private lateinit var perms: Permissions
    private lateinit var aloud: AloudCard
    private lateinit var line: ChannelCard
    private lateinit var hear: HearCard
    private lateinit var pet: PetScreen
    private lateinit var wish: EditText
    private lateinit var nav: BottomNavigationView
    private lateinit var panes: List<View>
    private val h = Handler(Looper.getMainLooper())
    private val onClaw: () -> Unit = { render() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        set = SettingsRows(this); pet = PetScreen(this, set); pairing = PairingCard(this) { set.language() }; perms = Permissions(this); aloud = AloudCard(this, set); line = ChannelCard(this, set); hear = HearCard(this, set)
        voice = text("", 14f); speed = text("", 14f)
        val list = listOf(home(), calls(), pet.view(), prefs()); panes = list
        nav = BottomNavigationView(this).apply { labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
            listOf(tr("Inicio") to R.drawable.i_home, tr("Llamada") to R.drawable.i_call, tr("Mascota") to R.drawable.i_paw, tr("Ajustes") to R.drawable.i_gear).forEachIndexed { i, (n, d) -> menu.add(0, i + 1, i, n).setIcon(d) }
            setOnItemSelectedListener { pane(it.itemId - 1); true }; setOnItemReselectedListener { (panes[it.itemId - 1] as ScrollView).smoothScrollTo(0, 0) } }
        val box = FrameLayout(this); list.forEach { box.addView(it, FrameLayout.LayoutParams(MATCH, MATCH)) }
        val root = object : LinearLayout(this) {
            // Con el teclado abierto, las pestañas se apartan.
            override fun onMeasure(w: Int, hh: Int) { nav.visibility = if (OpenClaw.paired && MeasureSpec.getSize(hh) > resources.displayMetrics.heightPixels * .75f) View.VISIBLE else View.GONE; super.onMeasure(w, hh) }
        }
        root.orientation = LinearLayout.VERTICAL; root.fitsSystemWindows = true
        root.addView(box, LinearLayout.LayoutParams(MATCH, 0, 1f)); root.addView(nav, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root); b?.let(pet::restore)
        go(if (OpenClaw.paired) b?.getInt("tab") ?: 0 else 0)
    }

    var tab = 0; private set

    /** Cambia de pestaña desde el código; tocarla llega a [pane] por su aviso. */
    private fun go(i: Int) { if (nav.selectedItemId == i + 1) pane(i) else nav.selectedItemId = i + 1 }

    private fun pane(i: Int) { tab = i; panes.forEachIndexed { k, v -> v.visibility = if (k == i) View.VISIBLE else View.GONE }
        currentFocus?.let { it.clearFocus(); getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) } }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("tab", tab); pet.save(o) }

    /** Atrás vuelve a Inicio antes de salir. */
    @Deprecated("Basta para esto")
    override fun onBackPressed() { if (tab != 0) go(0) else @Suppress("DEPRECATION") super.onBackPressed() }

    /** El armazón de cada pestaña: título grande y contenido que se desplaza. */
    fun pane(name: String, vararg v: View): ScrollView {
        val body = column(*listOfNotNull(if (name.isEmpty()) null else text(name, 28f, R.color.on, true).apply { setPadding(dp(4), dp(4), dp(4), 0); isAccessibilityHeading = true }).toTypedArray(), *v, gap = 16)
        body.setPadding(dp(16), dp(16), dp(16), dp(24)); body.isFocusableInTouchMode = true; body.defaultFocusHighlightEnabled = false
        return ScrollView(this).apply { addView(body); isFillViewport = true }
    }

    private fun home(): View {
        title = text("", 28f, R.color.onpc, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1f) }
        face = ImageView(this); state = text("", 15f, R.color.onpc)
        chip = text("", 13f, R.color.on, true).apply { background = round(R.color.surface, 14); setPadding(dp(12), dp(5), dp(12), dp(6)); layoutParams = LinearLayout.LayoutParams(WRAP, WRAP) }
        val hero = row(badge(face, 140, 92, R.color.surface), column(title, state, chip, gap = 6).weight(), gap = 16).apply { background = round(R.color.pc, 36); setPadding(dp(16), dp(18), dp(18), dp(18)) }
        // Con tus palabras: el modelo solo propone; la app comprueba cada cambio y lo enseña antes de aplicarlo.
        wish = field(tr("Por ejemplo: háblame de usted y con frases cortas"), InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 0).apply { maxLines = 6; minLines = 2; setPadding(dp(16), dp(12), dp(4), dp(12)) }
        val go = button(tr("Ver cambios")) {}
        go.setOnClickListener { val t = wish.text.toString().trim(); if (t.isEmpty()) toast(tr("Escribe qué quieres cambiar.")) else set.words.tell(t, { on -> go.isEnabled = !on; go.text = if (on) tr("Pensando") else tr("Ver cambios") }) { wish.setText("") } }
        val ask = row(wish.weight(), iconButton(R.drawable.i_mic, tr("Dictar"), R.color.sc, R.color.onsc, r = 16) { dictate() }).apply { background = round(R.color.surface, 20); setPadding(0, 0, dp(8), 0) }
        callBtn = main("", R.drawable.i_call, 88) { startActivity(CallActivity.start(this)) }
        // Solo si hay una placa ESP conocida (o con -Pesp=true, o en compilaciones de prueba): sin placa la pantalla es la de siempre.
        val talk = if (app.clawcharm.esp.ui.EspTalkActivity.visible(this)) arrayOf<View>(tonal(tr("Hablar con la placa"), R.drawable.i_phone, 64, 28) { startActivity(app.clawcharm.esp.ui.EspTalkActivity.intent(this)) }) else emptyArray()
        tools = column(
            row(callBtn.weight(1.35f, dp(88)), tonal(tr("Chat"), R.drawable.i_chat, 88, 28) { startActivity(ChatPage.intent(this)) }.apply { contentDescription = tr("Abrir el chat") }.weight(1f, dp(88)), gap = 8),
            *talk,
            card(tr("Configúrala con tus palabras"), tr("Di qué quieres cambiar de la app o qué quieres conectar a tu OpenClaw. Verás los cambios antes de aplicarlos."), ask, go),
            group(set.alerts(true)), gap = 16)
        // Solo en compilaciones de prueba: la pantalla BLE se abre sin emparejar con OpenClaw.
        val esp = if (BuildConfig.PRUEBA) arrayOf<View>(button("Prueba BLE con la placa ESP") { startActivity(app.clawcharm.esp.ui.EspActivity.intent(this)) }) else emptyArray()
        return pane("", hero, pairing.view, perms.view, line.view, hear.view, aloud.view, tools, *esp)
    }

    private fun calls() = pane(tr("Así va una llamada"), set.call.whose().apply { setPadding(dp(4), 0, dp(4), 0) },
        set.call.waits(), set.call.steps(), column(voice, speed, set.call.times(), set.call.outside(), gap = 6).apply { setPadding(dp(4), 0, dp(4), 0) }, group(*set.call.manner(hear)))

    private fun prefs() = pane(tr("Ajustes"),
        section(tr("Conexión"), *set.connection(pairing::editHost, pairing::forget, aloud::ask, line)),
        column(section(tr("General para tus mascotas"), *set.everyPet()), text(tr("Cada mascota puede tener lo suyo: cámbialo en la pestaña Mascota. Lo que no cambies ahí sale de aquí."), 14f).apply { setPadding(dp(4), 0, dp(4), 0) }, gap = 8),
        column(section(tr("Huella, cara o PIN"), *set.lock.all()), text(tr("Protege el acceso a tu agente. Con el móvil bloqueado se pide siempre. El botón Resumen del widget no la pide."), 14f).apply { setPadding(dp(4), 0, dp(4), 0) }, gap = 8),
        section(tr("Cuando te llama tu agente"), set.alerts(false), set.noticeText(), set.nights(), set.hourly(), item(tr("Explicarle a mi agente cómo llamarme"), icon = R.drawable.i_chat) { teach() },
            item(tr("Probar cómo suena su llamada"), icon = R.drawable.i_call) {
                h.postDelayed({ if (!calls.on) Notif.ring(applicationContext, tr("Es solo una prueba. ¿Me oyes bien?")) }, 8000)
                toast(tr("Sonará en 8 segundos. Puedes salir o bloquear el móvil.")) }),
        section("Widget", item(tr("Añadir grande"), icon = R.drawable.i_grid, end = icon(R.drawable.i_add)) { pin(BigWidget::class.java) }, item(tr("Añadir pequeño"), icon = R.drawable.i_grid, end = icon(R.drawable.i_add)) { pin(SmallWidget::class.java) }, *set.widgetRows()),
        *(if (app.clawcharm.esp.ui.EspTalkActivity.visible(this)) arrayOf<View>(section(tr("Placa de Clawcharm"), *board.all())) else emptyArray()),
        section(tr("Idioma"), set.language()))

    override fun onResume() {
        super.onResume(); front = true; pairing.redraw(); Screens.main = true; OpenClaw.poke(); channel.look(); voiceDesk.refresh { conversation.loadSession() }; refresh(); Changes.listen(onClaw); PetService.sync(this); app.clawcharm.esp.adapters.EspService.sync(this)
    }

    var front = false; private set
    override fun onPause() { super.onPause(); front = false; pet.leave(); Changes.unlisten(onClaw); Screens.main = false }
    override fun onDestroy() { set.leave(); super.onDestroy() }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { refresh(); PetService.sync(this) }

    private fun render() {
        val bad = !OpenClaw.paired || Presence.mood == Mood.OFF || Presence.mood == Mood.ERR
        Art.show(face, if (!OpenClaw.paired) Mood.IDLE else Presence.mood); title.text = if (OpenClaw.paired) petRoster.name() else getString(R.string.app_name)
        state.text = if (bad || agentBook.all.isEmpty()) Presence.headline else tr("Conectada con %s", agentBook.label)
        chip.text = Presence.mood.label; chip.visibility = if (!OpenClaw.paired || state.text.toString() == chip.text.toString()) View.GONE else View.VISIBLE
        voice.text = when {
            !voices.known -> tr("Comprobaré la voz al conectar.")
            voices.ears() != null -> ""
            callSettings.ears() == CallSettings.PHONE -> ""
            voices.hearer != null -> tr("Te escucha el propio móvil, porque %s espera que hables en otro idioma.", voices.hearer?.label)
            else -> tr("De momento te escucha el propio móvil. Si añades a tu OpenClaw un servicio que transcriba en directo, por ejemplo ElevenLabs, lo usará él solo.")
        }
        voice.visibility = if (voice.text.isEmpty()) View.GONE else View.VISIBLE
        callBtn.text = if (calls.on) tr("Volver a la llamada") else tr("Llamar"); set.refresh(); pet.refresh(); if (app.clawcharm.esp.ui.EspTalkActivity.visible(this)) board.refresh()
        speed.text = modelRace.status.ifEmpty { if (models.known && fastVoice.model == null && petSettings.light() != Models.NONE) tr("No veo ningún modelo rápido en tu OpenClaw, así que te contesta %s. Puedes elegir otro a mano.", agentBook.label) else "" }; speed.visibility = if (speed.text.isEmpty()) View.GONE else View.VISIBLE
        tools.visibility = if (OpenClaw.paired) View.VISIBLE else View.GONE
        if (!OpenClaw.paired && tab != 0) go(0)
        if ((nav.visibility == View.VISIBLE) != OpenClaw.paired) nav.requestLayout()
        line.refresh(); hear.refresh(); aloud.refresh(); if (pairing.refresh()) refresh()
        // Primera conexión: el canal ya funciona, así que se abre el chat.
        if (front && joined) { joined = false; startActivity(ChatPage.intent(this, Pairing.fresh)) }
    }

    /** Vuelve a pintar tras un cambio de ajustes. */
    fun again() { pairing.redraw(); if (!isDestroyed) render() }

    private fun dictate() {
        val i = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, Language.tagOf(Language.ui))
        try { @Suppress("DEPRECATION") startActivityForResult(i, 7) } catch (e: Exception) { toast(tr("Este móvil no tiene dictado. Escríbelo.")) }
    }

    @Deprecated("Basta para el dictado")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); if (q == 8) pet.picked(r, d)
        if (q == 7) d?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { wish.setText("${wish.text} $it".trim()); wish.setSelection(wish.text.length) } }

    fun race(to: To) = Gate.open(this, tr("Buscar el modelo más rápido"), Sit.SET, ok = {
        val e = OpenClaw.unlock(); if (e != null) toast(e) else modelRace.run(to) { render() } }, no = {})

    private fun teach() = Gate.open(this, tr("Enseñarle a llamarte"), Sit.SET, ok = {
        val e = OpenClaw.unlock(); if (e != null) toast(e) else { conversation.send(AgentRequests.lesson(if (channel.on) channel.caller else "")); startActivity(ChatPage.intent(this, true)) } }, no = {})
    fun refresh() { perms.refresh(); line.refresh(); hear.refresh(); aloud.refresh(); set.refresh(); pet.refresh() }

    fun togglePet() {
        if (!Settings.canDrawOverlays(this)) { toast(tr("Primero permite que se muestre sobre otras apps.")); return }
        petLook.setShown(!petLook.shown()); if (petLook.shown()) toast(tr("La verás al salir de la app.")); PetService.sync(this); Changes.tell(); refresh()
    }

    private fun pin(c: Class<*>) {
        val m = getSystemService(AppWidgetManager::class.java)
        if (!m.isRequestPinAppWidgetSupported || !m.requestPinAppWidget(ComponentName(this, c), null, null))
            toast(tr("Tu pantalla de inicio no lo permite desde aquí. Añádelo manteniéndola pulsada."))
    }

    companion object {
        /** Si la app ya está abierta, vuelve a ella tal como la dejaste, en la misma pestaña. Solo con NEW_TASK, Android apilaría otra pantalla encima. */
        fun intent(c: Context) = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
