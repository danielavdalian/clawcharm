package app.clawcharm.chat

import android.annotation.SuppressLint
import android.content.Context
import android.content.DialogInterface
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.NestedScrollView
import app.clawcharm.R
import app.clawcharm.conversation
import app.clawcharm.shared.design.MATCH
import app.clawcharm.shared.design.WRAP
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.round
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.toast
import app.clawcharm.shared.language.tr
import java.io.ByteArrayInputStream
import kotlin.math.abs

/**
 * Lo que un gráfico quiere enviar en tu nombre, tal como lo verás y tal como saldrá: sin nada invisible y sin huecos que escondan una parte.
 * Null si no se puede enviar: vacío, demasiado largo o una orden de OpenClaw.
 */
internal fun wish(raw: String): String? {
    val s = StringBuilder()
    raw.codePoints().forEach { c -> when (Character.getType(c).toByte()) {
        Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> s.append('\n')
        Character.CONTROL -> if (c == '\n'.code) s.append('\n') else if (Character.isWhitespace(c)) s.append(' ')
        // El que une emojis se ve; los demás de su clase cambian el orden de las letras o esconden texto.
        Character.FORMAT -> if (c == 0x200D) s.appendCodePoint(c)
        Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> {}
        Character.SPACE_SEPARATOR -> s.append(' ')
        else -> s.appendCodePoint(c)
    } }
    val t = s.toString().replace(Regex(" {2,}"), " ").replace(Regex(" ?\n ?"), "\n").replace(Regex("\n{3,}"), "\n\n").trim { it.isWhitespace() || it == '\u200D' }
    return t.takeIf { it.isNotEmpty() && it.length <= 4000 && it[0] != '/' && it[0] != '!' }
}

/**
 * Lo único que se le permite: ejecutar y pintar lo que trae escrito dentro. Se suma a lo que ya pide OpenClaw, y manda lo más estricto.
 * «sandbox» deja la página, y cada marco que cree, en un origen propio: así no puede sacar de un marco vacío lo que se le quita en [BRIDGE].
 */
internal const val RULES = "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; font-src data:; media-src data: blob:; connect-src 'none'; frame-src 'none'; child-src 'none'; worker-src 'none'; form-action 'none'; base-uri 'none'; webrtc 'block'"
/**
 * Lo que OpenClaw ofrece a los gráficos y aquí se puede hacer: pedir que envíes algo. Lo demás contesta que no. También dice cuánto ocupa.
 * WebRTC se salta las reglas de conexión, y bastaría para saber desde dónde te conectas. Se le quita, y con él los marcos, que lo traerían de nuevo: el que aparece se borra antes de que cargue, y no hay dónde esconderlo.
 */
private const val BRIDGE = """(()=>{const app=window.clawcharmApp,W=window,set=(k,v)=>Object.defineProperty(W,k,{value:v,writable:false,configurable:false});
const say=t=>{app.say(String(t));return Promise.resolve(true)},no=()=>Promise.reject(new Error('Not available in Clawcharm')),f=Object.freeze;
for(const k of ['RTCPeerConnection','webkitRTCPeerConnection','RTCDataChannel'])try{set(k,undefined)}catch{}
const first=document.querySelector.bind(document),drop=Function.prototype.call.bind(Element.prototype.remove);
new MutationObserver(()=>{let e;while(e=first('iframe,frame,object,embed,fencedframe'))drop(e)}).observe(document,{childList:true,subtree:true});
const cut=(o,l)=>{for(const k of l)if(o&&k in o)Object.defineProperty(o,k,{value:()=>{throw new Error('Not available in Clawcharm')},writable:false,configurable:false})};
cut(Element.prototype,['attachShadow','setHTMLUnsafe']);cut(W.ShadowRoot&&ShadowRoot.prototype,['setHTMLUnsafe']);cut(Document,['parseHTMLUnsafe']);cut(Document.prototype,['open','write','writeln']);
set('sendPrompt',t=>{say(t)});set('openclaw',f({host:f({}),prompt:f({send:say}),state:f({emit:no}),data:f({read:no,query:no}),action:f({run:no}),cron:f({trigger:no})}));
let last=0;const tall=()=>{const h=document.body?Math.ceil(document.body.getBoundingClientRect().height):0;if(h&&h!==last){last=h;app.tall(h)}};
addEventListener('DOMContentLoaded',()=>{new ResizeObserver(tall).observe(document.body);tall()});addEventListener('load',tall)})()"""

/** La página que se pinta: primero los colores de la app y lo que puede pedir, y detrás lo que ha montado OpenClaw. [colors]: los nombres que usa OpenClaw, con los colores de Clawcharm. */
internal fun page(html: String, dark: Boolean, colors: Map<String, Int>) = "<!doctype html><meta charset=\"utf-8\"><style>html:root{color-scheme:${if (dark) "dark" else "light"};${colors.entries.joinToString("") { "--${it.key}:#%06x;".format(it.value and 0xffffff) }}}</style><script>$BRIDGE</script>" + html.replace(Regex("shadowrootmode", RegexOption.IGNORE_CASE), "data-shadow")

/**
 * Los gráficos de tu agente, dentro del chat. Cada uno es una página con su propio código: se pinta sin conexión, sin acceso a tus archivos y sin guardar nada, y no puede enviar nada sin que lo aceptes.
 * Se conservan mientras el chat está abierto: al llegar un mensaje se vuelve a dibujar la conversación, y perderías lo que hubieras tocado.
 */
class Charts(private val c: Context, private val wide: Int) {
    private val all = LinkedHashMap<String, Chart>()
    /** Los que están vivos, del más antiguo al más reciente. Cada uno gasta memoria. */
    private val awake = ArrayList<Chart>()
    private val h = Handler(Looper.getMainLooper())
    private var ask: AlertDialog? = null

    fun of(f: Attached): View = all.getOrPut(f.id) { Chart(f) }.also { (it.parent as? ViewGroup)?.removeView(it) }
    fun close() { ask?.dismiss(); ask = null; h.removeCallbacksAndMessages(null); all.values.forEach { it.closed = true; it.sleep() }; all.clear() }

    /** Pregunta antes de enviar. Uno cada vez, y enseñando el texto exacto. */
    private fun propose(from: Attached, raw: String) {
        if (ask != null) return
        val t = wish(raw) ?: return c.toast(tr("El gráfico quería enviar algo que no se puede mandar desde aquí."))
        val said = NestedScrollView(c).apply { background = c.round(R.color.lowest, 16); isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(c.dp(32)); addView(c.text(t, 16f, R.color.on).apply { setPadding(c.dp(16), c.dp(12), c.dp(16), c.dp(12)) }) }
        val box = c.column(c.text(tr("El gráfico «%s» quiere enviar esto en tu nombre:", from.name), 14f), said, gap = 12).apply { setPadding(c.dp(24), c.dp(12), c.dp(24), 0) }
        val d = c.dialog(tr("¿Se lo envías a tu agente?")).setView(box).setNegativeButton(tr("Cancelar"), null).setPositiveButton(tr("Enviar")) { _, _ -> conversation.send(t) }.create()
        // Es otra ventana: hay que protegerla de las capturas igual que el chat.
        if (c.resources.getBoolean(R.bool.secure)) d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        d.setOnDismissListener { ask = null }; ask = d; d.show()
        // Si estabas tocando el gráfico deprisa, que el siguiente toque no acepte sin querer.
        d.getButton(DialogInterface.BUTTON_POSITIVE).let { b -> b.isEnabled = false; h.postDelayed({ b.isEnabled = true }, 700) }
    }

    /** A qué altura de la conversación está. Al subir llegan otros más antiguos, y esos no deben cerrar los de abajo. */
    private fun place(v: View) = IntArray(2).also(v::getLocationInWindow)[1]

    private inner class Chart(private val f: Attached) : LinearLayout(c) {
        var closed = false
        private var web: Page? = null
        private val say = c.text("", 14f).apply { gravity = android.view.Gravity.CENTER; minHeight = c.dp(96); setPadding(c.dp(16), c.dp(12), c.dp(16), c.dp(12)); background = c.round(R.color.container, 16) }
        private val room = FrameLayout(c)
        init {
            orientation = VERTICAL; layoutParams = LayoutParams(wide, WRAP)
            addView(c.text(f.name, 14f, R.color.on, true), LayoutParams(MATCH, WRAP).apply { bottomMargin = c.dp(8) }); addView(room, LayoutParams(MATCH, WRAP))
            tell(tr("Abriendo el gráfico"), false, TALLS[f.id] ?: c.dp(96))
            // Solo los últimos se abren solos: se mira cuando ya está dibujada toda la conversación.
            h.post { if (all.values.sortedBy(::place).takeLast(LIVE).contains(this)) wake() else if (web == null && say.isEnabled) tell(tr("Toca para ver el gráfico"), true) }
        }
        private fun tell(s: String, tap: Boolean, room: Int = c.dp(96)) {
            say.minHeight = room; say.text = s; say.setOnClickListener(if (tap) View.OnClickListener { wake() } else null); say.isClickable = tap
            if (say.parent == null) { this.room.removeAllViews(); this.room.addView(say, FrameLayout.LayoutParams(MATCH, WRAP)) }
        }
        private fun wake() {
            if (closed || web != null || !say.isEnabled) return
            tell(tr("Abriendo el gráfico"), false, TALLS[f.id] ?: c.dp(96)); say.isEnabled = false
            conversation.fetchFile(f.id) { b, why ->
                say.isEnabled = true; if (closed) return@fetchFile
                if (b == null) tell(if (why == NO_FILE) tr("Este gráfico ya no está en tu OpenClaw.") else FAILED(), why != NO_FILE) else show(String(b))
            }
        }
        private fun show(html: String) {
            // Hay móviles sin el componente de Android que pinta páginas, o que lo están actualizando.
            val w = try { Page(this) } catch (e: Exception) { return tell(FAILED(), true) }
            web = w; awake += this; while (awake.size > LIVE) awake.first().sleep()
            w.contentDescription = tr("Gráfico: %s", f.name)
            val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            w.open(page(html, dark, COLORS.mapValues { c.getColor(it.value) }))
            room.removeAllViews(); room.addView(w, FrameLayout.LayoutParams(MATCH, TALLS[f.id] ?: c.dp(120)))
        }
        /** Lo cierra, y se queda para abrirlo al tocarlo. */
        fun sleep(why: String = tr("Toca para ver el gráfico")) { awake -= this; val w = web ?: return; web = null; tell(why, true); w.stopLoading(); w.destroy() }
        fun lost(w: WebView) { if (w === web) sleep(FAILED()) }
        fun tall(w: WebView, dp: Int) { if (w !== web) return; val px = c.dp(dp.coerceIn(24, TALL)); TALLS[f.id] = px; w.layoutParams.let { if (it.height != px) { it.height = px; w.requestLayout() } } }
        fun wants(w: Page, t: String) { if (w === web && !closed && isShown && w.used) propose(f, t) }
    }

    @SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
    private inner class Page(private val chart: Chart) : WebView(c) {
        private val slop = ViewConfiguration.get(c).scaledTouchSlop
        private var x = 0f; private var y = 0f; private var at = -USED
        /** Cuántas veces ha cambiado de tamaño sin que lo toques: una página puede crecer sin parar. */
        private var grown = 0
        @Volatile private var body = ByteArray(0)
        /** No está en ningún sitio de internet: la contesta la propia app, que así puede poner [RULES] por delante. */
        fun open(html: String) { body = html.toByteArray(); loadUrl(HOME) }
        /** Lo acabas de tocar. Sin esto podría sacar la pregunta él solo. Un lector de pantalla no toca: pulsa por ti. */
        val used get() = SystemClock.uptimeMillis() - at < USED || c.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        init {
            setBackgroundColor(0); isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER
            revealOnFocusHint = false; importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            settings.apply {
                javaScriptEnabled = true; blockNetworkLoads = true; cacheMode = WebSettings.LOAD_NO_CACHE; allowFileAccess = false; allowContentAccess = false; domStorageEnabled = false
                javaScriptCanOpenWindowsAutomatically = false; setSupportMultipleWindows(false); setSupportZoom(false); setGeolocationEnabled(false); mediaPlaybackRequiresUserGesture = true
            }
            // No se le concede nada más: sin responder a sus permisos no hay cámara, micrófono, ubicación ni archivos. Y lo que escriba en su consola no acaba en el registro del móvil.
            webChromeClient = object : WebChromeClient() { override fun onConsoleMessage(m: ConsoleMessage) = true }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                    if (r.isForMainFrame && r.method == "GET" && r.url.toString() == HOME) WebResourceResponse("text/html", "utf-8", 200, "OK", mapOf("Content-Security-Policy" to RULES, "Referrer-Policy" to "no-referrer"), ByteArrayInputStream(body))
                    else if (r.url.scheme in listOf("data", "blob", "about")) null else WebResourceResponse("text/plain", "utf-8", 403, "Offline", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                // Si no se contesta que sí, Android cierra la app entera.
                override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { chart.lost(v); return true }
            }
            webViewRenderProcessClient = object : WebViewRenderProcessClient() {
                override fun onRenderProcessUnresponsive(v: WebView, p: WebViewRenderProcess?) { p?.terminate() }
                override fun onRenderProcessResponsive(v: WebView, p: WebViewRenderProcess?) {}
            }
            addJavascriptInterface(object {
                @JavascriptInterface fun say(t: String?) { if (t != null && t.length <= 20_000) h.post { chart.wants(this@Page, t) } }
                @JavascriptInterface fun tall(dp: Int) { h.post { if (++grown <= 40) chart.tall(this@Page, dp) } }
            }, "clawcharmApp")
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = e.x; y = e.y; use() }
                // Al mover un control hacia los lados, que la conversación no se lleve el dedo.
                MotionEvent.ACTION_MOVE -> if (abs(e.x - x) > slop && abs(e.x - x) > abs(e.y - y)) parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP -> use()
            }
            return super.onTouchEvent(e)
        }
        override fun dispatchKeyEvent(e: KeyEvent): Boolean { use(); return super.dispatchKeyEvent(e) }
        private fun use() { at = SystemClock.uptimeMillis(); grown = 0 }
    }

    private companion object {
        /** Lo alto que ha acabado siendo cada uno: al volver a abrirlo ocupa ya su sitio. */
        val TALLS = object : LinkedHashMap<String, Int>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Int>?) = size > 200 }
        const val HOME = "https://clawcharm.invalid/"; const val LIVE = 3; const val TALL = 2000; const val USED = 5000L
        fun FAILED() = tr("No se ha podido abrir el gráfico. Toca para probar otra vez.")
        val COLORS = mapOf("surface" to R.color.surface, "card" to R.color.container, "elevated" to R.color.high, "text" to R.color.on, "text-strong" to R.color.on, "muted" to R.color.onv,
            "border" to R.color.line, "border-strong" to R.color.outline, "accent" to R.color.primary, "accent-fill" to R.color.primary, "accent-fg" to R.color.onprimary)
    }
}
