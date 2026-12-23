package app.clawcharm

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
    private lateinit var perms: LinearLayout
    private lateinit var link: LinearLayout
    private lateinit var tools: LinearLayout
    private lateinit var voice: TextView
    private lateinit var speed: TextView
    private lateinit var host: EditText
    private lateinit var token: EditText
    private var shown = ""
    private lateinit var set: Ajustes
    private lateinit var pet: Mascota
    private lateinit var wish: EditText
    private lateinit var nav: BottomNavigationView
    private lateinit var panes: List<View>
    private val h = Handler(Looper.getMainLooper())
    private val onClaw: () -> Unit = { render() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        set = Ajustes(this); pet = Mascota(this, set)
        host = field("192.168.1.20", InputType.TYPE_TEXT_VARIATION_URI); host.setText(Prefs.host(this))
        token = field(tr("Pégala aquí"), InputType.TYPE_TEXT_VARIATION_PASSWORD)
        voice = text("", 14f); speed = text("", 14f)
        val list = listOf(home(), calls(), pet.view(), prefs()); panes = list
        nav = BottomNavigationView(this).apply { labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
            listOf(tr("Inicio") to R.drawable.i_home, tr("Llamada") to R.drawable.i_call, tr("Mascota") to R.drawable.i_paw, tr("Ajustes") to R.drawable.i_gear).forEachIndexed { i, (n, d) -> menu.add(0, i + 1, i, n).setIcon(d) }
            setOnItemSelectedListener { pane(it.itemId - 1); true }; setOnItemReselectedListener { (panes[it.itemId - 1] as ScrollView).smoothScrollTo(0, 0) } }
        val box = FrameLayout(this); list.forEach { box.addView(it, FrameLayout.LayoutParams(MATCH, MATCH)) }
        val root = object : LinearLayout(this) {
            // Con el teclado abierto, las pestañas se apartan.
            override fun onMeasure(w: Int, hh: Int) { nav.visibility = if (Claw.paired && MeasureSpec.getSize(hh) > resources.displayMetrics.heightPixels * .75f) View.VISIBLE else View.GONE; super.onMeasure(w, hh) }
        }
        root.orientation = LinearLayout.VERTICAL; root.fitsSystemWindows = true
        root.addView(box, LinearLayout.LayoutParams(MATCH, 0, 1f)); root.addView(nav, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root); b?.let(pet::restore)
        go(if (Claw.paired) b?.getInt("tab") ?: 0 else 0)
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
        go.setOnClickListener { val t = wish.text.toString().trim(); if (t.isEmpty()) toast(tr("Escribe qué quieres cambiar.")) else set.tell(t, { on -> go.isEnabled = !on; go.text = if (on) tr("Pensando") else tr("Ver cambios") }) { wish.setText("") } }
        val ask = row(wish.weight(), iconButton(R.drawable.i_mic, tr("Dictar"), R.color.sc, R.color.onsc, r = 16) { dictate() }).apply { background = round(R.color.surface, 20); setPadding(0, 0, dp(8), 0) }
        callBtn = main("", R.drawable.i_call, 88) { startActivity(CallActivity.start(this)) }
        link = column(); perms = column()
        tools = column(
            row(callBtn.weight(1.35f, dp(88)), tonal(tr("Chat"), R.drawable.i_chat, 88, 28) { startActivity(ChatActivity.intent(this)) }.apply { contentDescription = tr("Abrir el chat") }.weight(1f, dp(88)), gap = 8),
            card(tr("Configúrala con tus palabras"), tr("Di qué quieres cambiar de la app o qué quieres conectar a tu OpenClaw. Verás los cambios antes de aplicarlos."), ask, go),
            group(set.alerts(true)), gap = 16)
        return pane("", hero, link, perms, tools)
    }
    private fun calls() = pane(tr("Así va una llamada"), set.whose().apply { setPadding(dp(4), 0, dp(4), 0) },
        set.waits(), set.steps(), column(voice, speed, set.times(), set.outside(), gap = 6).apply { setPadding(dp(4), 0, dp(4), 0) }, group(*set.manner()))
    private fun prefs() = pane(tr("Ajustes"),
        section(tr("Conexión"), *set.connection(::editHost, ::forget)),
        column(section(tr("General para tus mascotas"), *set.everyPet()), text(tr("Cada mascota puede tener lo suyo: cámbialo en la pestaña Mascota. Lo que no cambies ahí sale de aquí."), 14f).apply { setPadding(dp(4), 0, dp(4), 0) }, gap = 8),
        column(section(tr("Huella, cara o PIN"), *set.lockRows()), text(tr("Protege el acceso a tu agente. Con el móvil bloqueado se pide siempre. El botón Resumen del widget no la pide."), 14f).apply { setPadding(dp(4), 0, dp(4), 0) }, gap = 8),
        section(tr("Cuando te llama tu agente"), set.alerts(false), item(tr("Explicarle a mi agente cómo llamarme"), icon = R.drawable.i_chat) { teach() },
            item(tr("Probar cómo suena su llamada"), icon = R.drawable.i_call) {
                h.postDelayed({ if (Claw.call == null) Notif.ring(applicationContext, tr("Es solo una prueba. ¿Me oyes bien?")) }, 8000)
                toast(tr("Sonará en 8 segundos. Puedes salir o bloquear el móvil.")) }),
        section("Widget", item(tr("Añadir grande"), icon = R.drawable.i_grid, end = icon(R.drawable.i_add)) { pin(BigWidget::class.java) }, item(tr("Añadir pequeño"), icon = R.drawable.i_grid, end = icon(R.drawable.i_add)) { pin(SmallWidget::class.java) }, *set.widgetRows()),
        section(tr("Idioma"), set.language()))

    override fun onResume() {
        super.onResume(); front = true; shown = ""; Claw.screenOpen = true; Claw.poke(); Claw.refresh(); refresh(); Claw.listen(onClaw); PetService.sync(this)
    }
    var front = false; private set
    override fun onPause() { super.onPause(); front = false; pet.leave(); Claw.unlisten(onClaw); Claw.screenOpen = false }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { refresh(); PetService.sync(this) }

    private fun render() {
        val bad = !Claw.paired || Claw.mood == Mood.OFF || Claw.mood == Mood.ERR
        Art.show(face, if (!Claw.paired) Mood.IDLE else Claw.mood); title.text = if (Claw.paired) Prefs.petName(this) else getString(R.string.app_name)
        state.text = if (bad || Ligera.agents.isEmpty()) Claw.headline else tr("Conectada con %s", Ligera.agent)
        chip.text = Claw.mood.label; chip.visibility = if (!Claw.paired || state.text.toString() == chip.text.toString()) View.GONE else View.VISIBLE
        voice.text = when {
            Claw.catalog == null -> tr("Comprobaré la voz al conectar.")
            Claw.ears() != null -> ""
            Prefs.ears(this) == "phone" -> ""
            else -> tr("De momento te escucha el propio móvil. Si añades a tu OpenClaw un servicio que transcriba en directo, por ejemplo ElevenLabs, lo usará él solo.")
        }
        voice.visibility = if (voice.text.isEmpty()) View.GONE else View.VISIBLE
        callBtn.text = if (Claw.call != null) tr("Volver a la llamada") else tr("Llamar"); set.refresh(); pet.refresh()
        speed.text = Ligera.race.ifEmpty { if (Ligera.asked && Ligera.model == null && Prefs.light(this) != Ligera.NONE) Ligera.summary(this) else "" }; speed.visibility = if (speed.text.isEmpty()) View.GONE else View.VISIBLE
        tools.visibility = if (Claw.paired) View.VISIBLE else View.GONE
        if (!Claw.paired && tab != 0) go(0)
        if ((nav.visibility == View.VISIBLE) != Claw.paired) nav.requestLayout()
        val key = "${Claw.paired}${Pairing.active}${Pairing.requestId}${Pairing.message}"
        if (key == shown) return
        shown = key; link.removeAllViews(); link.visibility = if (Claw.paired && !Pairing.active) View.GONE else View.VISIBLE
        // La clave del Gateway no debe salir en capturas ni en la lista de apps recientes.
        if (resources.getBoolean(R.bool.secure) && !Claw.paired) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        for (v in listOf(host, token)) (v.parent as? LinearLayout)?.removeView(v)
        val id = Pairing.requestId
        if (!Claw.paired || Pairing.active) link.addView(when {
            Pairing.active && id != null -> {
                val cmd = "openclaw devices approve $id"
                card(tr("Falta un paso en tu equipo"), tr("En el equipo de tu OpenClaw, abre un terminal y escribe:"),
                    text(cmd, 14f, R.color.on).apply { typeface = Typeface.MONOSPACE; background = round(R.color.surface, 16); setPadding(dp(12), dp(10), dp(12), dp(10)); setTextIsSelectable(true) },
                    text(tr("Es la única aprobación que hace falta. Da permiso de propietario a este móvil, protegido por tu huella. La app se encarga del resto."), 14f),
                    main(tr("Copiar la orden")) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("orden", cmd)) },
                    tonal(tr("Cancelar")) { Pairing.cancel() })
            }
            Pairing.active -> card(tr("Conectando"), Pairing.message, tonal(tr("¿Cómo lo preparo?")) { help() }, tonal(tr("Cancelar")) { Pairing.cancel() })
            else -> card(tr("Conéctala con tu OpenClaw"), tr("La clave se usa una vez y no se guarda."), group(set.language(), color = R.color.surface),
                column(text(tr("Dirección"), 14f, R.color.on, true), host, gap = 6), column(text(tr("Clave o contraseña del Gateway"), 14f, R.color.on, true), token, gap = 6),
                *listOfNotNull(Pairing.message.takeIf { it.isNotEmpty() }?.let { text(it, 15f, R.color.primary, true) }).toTypedArray(),
                main(tr("Conectar")) { connect() }, tonal(tr("¿Cómo lo preparo?")) { help() })
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        refresh()
    }

    private fun checked(s: String): String? {
        val u = Address.parse(s)
        if (u == null) { toast(tr("Esa dirección no es válida.")); return null }
        if (!Address.safe(u)) { toast(tr("Fuera de tu red solo me conecto con wss:// o por Tailscale.")); return null }
        return s.trim()
    }
    private fun connect() {
        val a = checked(host.text.toString()) ?: return; val t = token.text.toString().trim()
        if (t.isEmpty()) { toast(tr("Pega la clave del Gateway.")); return }
        Gate.open(this, tr("Proteger la llave de propietario"), ok = {
            Prefs.setHost(this, a); token.setText("")
            Pairing.start(this, t)?.let(::toast)
        }, no = {})
    }
    private fun editHost() {
        val f = field("", InputType.TYPE_TEXT_VARIATION_URI, R.color.highest); f.setText(Prefs.host(this))
        val box = column(f); box.setPadding(dp(20), dp(12), dp(20), 0)
        dialog(tr("Dirección de tu OpenClaw")).setView(box)
            .setPositiveButton(tr("Guardar")) { _, _ -> checked(f.text.toString())?.let { Prefs.setHost(this, it); Claw.limited.stop(); Claw.node.stop(); Claw.tidy(); shown = ""; render() } }
            .setNegativeButton(tr("Cancelar"), null).show()
    }
    private fun forget() {
        dialog(tr("¿Desconectar este móvil?")).setMessage(tr("Dejará de tener acceso a tu OpenClaw. Para volver, necesitarás la clave de tu OpenClaw y aprobar el móvil allí."))
            .setPositiveButton(tr("Desconectar")) { _, _ -> Gate.open(this, tr("Desconectar"), ok = {
                Claw.unlock(); Claw.forget { ok -> shown = ""; PetService.sync(this); if (!isDestroyed) render()
                    if (!ok) toast(tr("Aquí ya no quedan llaves. En tu OpenClaw no he podido borrarlas: mira «openclaw devices list».")) }
            }, no = {}) }.setNegativeButton(tr("Cancelar"), null).show()
    }
    /** Vuelve a pintar tras un cambio de ajustes. */
    fun again() { shown = ""; if (!isDestroyed) render() }
    private fun help() { dialog(tr("¿Cómo lo preparo?")).setMessage(listOf(
            tr("1. Tu OpenClaw suele aceptar solo conexiones de su propio equipo. Para que llegue este móvil, escribe allí, en un terminal:"), "openclaw config set gateway.bind lan\nopenclaw gateway restart",
            tr("Hazlo solo en una red de confianza. Si usas Tailscale, también vale su dirección."),
            tr("2. La dirección es la de ese equipo en tu red, por ejemplo 192.168.1.20."),
            tr("3. La clave está en ese equipo, en el archivo ~/.openclaw/openclaw.json, dentro de gateway.auth: es «token» o «password»."),
            tr("4. Al conectar verás aquí una orden para aprobar este móvil en tu equipo. Es solo la primera vez.")).joinToString("\n\n"))
        .setPositiveButton(tr("Entendido"), null).show().findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true) }
    private fun dictate() {
        val i = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, L.tagOf(L.ui))
        try { @Suppress("DEPRECATION") startActivityForResult(i, 7) } catch (e: Exception) { toast(tr("Este móvil no tiene dictado. Escríbelo.")) }
    }
    @Deprecated("Basta para el dictado")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); if (q == 8) pet.picked(r, d)
        if (q == 7) d?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { wish.setText("${wish.text} $it".trim()); wish.setSelection(wish.text.length) } }
    fun race(to: To) = Gate.open(this, tr("Buscar el modelo más rápido"), Sit.SET, ok = {
        val e = Claw.unlock(); if (e != null) toast(e) else Ligera.race(applicationContext, to) { render() } }, no = {})
    private fun teach() = Gate.open(this, tr("Enseñarle a llamarte"), Sit.SET, ok = {
        val e = Claw.unlock(); if (e != null) toast(e) else { Claw.teach(); startActivity(ChatActivity.intent(this, true)) } }, no = {})

    fun refresh() {
        perms.removeAllViews()
        val missing = mutableListOf<View>()
        fun ask(t: String, why: String, go: () -> Unit) {
            missing += row(column(text(t, 16f, R.color.on, true), text(why, 14f)).weight(), main(tr("Permitir")) { go() }, gap = 12).apply { setPadding(dp(4), 0, 0, 0) }
        }
        val pkg = Uri.parse("package:$packageName")
        fun runtime(p: String, asked: Boolean, mark: () -> Unit, settings: Intent) {
            if (asked && !shouldShowRequestPermissionRationale(p)) startActivity(settings) else { mark(); requestPermissions(arrayOf(p), 1) }
        }
        if (!Settings.canDrawOverlays(this)) ask(tr("Mostrarse sobre otras apps"), tr("Para que flote. Busca Clawcharm en la lista y actívala.")) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            ask(tr("Notificaciones"), tr("Para que pueda avisarte y llamarte.")) {
                runtime(Manifest.permission.POST_NOTIFICATIONS, Prefs.askedNotif(this), { Prefs.setAskedNotif(this) },
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            ask(tr("Micrófono"), tr("Solo se usa en las llamadas y mientras grabas un audio.")) {
                runtime(Manifest.permission.RECORD_AUDIO, Prefs.askedMic(this), { Prefs.setAskedMic(this) }, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
        if (Build.VERSION.SDK_INT >= 34 && !getSystemService(NotificationManager::class.java).canUseFullScreenIntent())
            ask(tr("Llamada a pantalla completa"), tr("Para verla con el móvil bloqueado.")) {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg)) }
        if (Prefs.alerts(this) && !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
            ask(tr("Funcionar en segundo plano"), tr("Para que pueda llamarte con el móvil en reposo.")) {
                @Suppress("BatteryLife") startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)) }
        val show = Claw.paired && missing.isNotEmpty()
        perms.visibility = if (show) View.VISIBLE else View.GONE
        if (show) perms.addView(card(tr("Permisos"), tr("Hacen falta para que todo funcione."), *missing.toTypedArray()))
        set.refresh(); pet.refresh()
    }

    fun togglePet() {
        if (!Settings.canDrawOverlays(this)) { toast(tr("Primero permite que se muestre sobre otras apps.")); return }
        Prefs.setPet(this, !Prefs.pet(this)); if (Prefs.pet(this)) toast(tr("La verás al salir de la app.")); PetService.sync(this); Claw.changed(); refresh()
    }
    private fun pin(c: Class<*>) {
        val m = getSystemService(AppWidgetManager::class.java)
        if (!m.isRequestPinAppWidgetSupported || !m.requestPinAppWidget(ComponentName(this, c), null, null))
            toast(tr("Tu pantalla de inicio no lo permite desde aquí. Añádelo manteniéndola pulsada."))
    }
    companion object { fun intent(c: Context) = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
}
