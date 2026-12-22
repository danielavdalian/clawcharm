package app.langosta.maqueta

import android.content.Context
import android.content.res.Resources
import java.util.Locale

/** Un texto de la app en el idioma elegido. La clave es el propio texto en español; los demás idiomas están en assets/textos.tsv. */
fun tr(s: String, vararg a: Any?): String = L.text(s).let { if (a.isEmpty()) it else it.format(*a) }

/** El idioma de la app y el de la conversación, que pueden ser distintos. */
object L {
    val CODES = listOf("es", "en", "fr", "de", "it", "pt")
    var ui = "es"; private set
    var talk = "es"; private set
    /** Lo ha elegido la persona: entonces también se le dice a quien escucha y a quien habla. */
    var chosen = false; private set
    var pack = PACKS.getValue("es"); private set
    private var table = emptyMap<String, String>()

    private fun phone(): String { val l = Resources.getSystem().configuration.locales
        return (0 until l.size()).map { l[it].language }.firstOrNull { it in CODES } ?: "en" }
    fun load(c: Context) {
        ui = Prefs.uiLang(c).takeIf { it in CODES } ?: phone()
        val w = Prefs.talkLang(c).takeIf { it in CODES }; chosen = w != null; talk = w ?: ui; pack = PACKS.getValue(talk)
        table = if (ui == "es") emptyMap() else read(c, ui)
    }
    private fun read(c: Context, code: String): Map<String, String> = c.assets.open("textos.tsv").bufferedReader().useLines { all ->
        val it = all.iterator(); val col = it.next().split('\t').indexOf(code); val m = HashMap<String, String>()
        while (it.hasNext()) { val f = it.next().split('\t'); if (f.size > col) m[f[0].replace("\\n", "\n")] = f[col].replace("\\n", "\n") }
        m }
    /** ¿Es este texto de la app, en cualquiera de sus idiomas? */
    fun isText(c: Context, s: String, value: String) = c.assets.open("textos.tsv").bufferedReader().useLines { l -> l.map { it.split('\t') }.firstOrNull { it[0] == s }?.contains(value) ?: false }
    fun text(s: String) = if (ui == "es") s else table[s] ?: s
    fun name(code: String, inside: String = code): String { val l = Locale(inside); return Locale(code).getDisplayLanguage(l).replaceFirstChar { it.titlecase(l) } }
    /** Con la región del móvil si es su idioma: así el reconocimiento acierta con el acento. */
    val tag: String get() = tagOf(talk)
    fun tagOf(code: String): String { val l = Resources.getSystem().configuration.locales
        return (0 until l.size()).map { l[it] }.firstOrNull { it.language == code && it.country.isNotEmpty() }?.toLanguageTag() ?: PACKS.getValue(code).tag }
    val locale: Locale get() = Locale.forLanguageTag(tagOf(ui))
}

/** Lo que depende del idioma en que se habla, no del de la pantalla. */
class Pack(
    val tag: String, val english: String,
    /** Palabras sueltas que la callan. */
    stop: String, soft: String,
    val yours: String, val pass: String, val wait: List<String>, val written: String, val link: String,
    val errand: String, val hello: String, promise: String, offer: String,
) {
    val stop = stop.split(' ').toSet(); val soft = soft.split(' ').toSet()
    /** No puede hacer nada: si aun así promete hacerlo, es un encargo que se le ha escapado y le toca a tu agente. */
    private val promise = Regex("(?<![\\p{L}])($promise)(?![\\p{L}])", RegexOption.IGNORE_CASE)
    /** Ofrecerse no es prometer: «si quieres, lo miro» espera tu sí, y ese sí ya es el encargo. */
    private val offer = Regex("(?<![\\p{L}])($offer)(?![\\p{L}])|\\?", RegexOption.IGNORE_CASE)
    fun promises(s: String) = s.replace('’', '\'').split(Regex("(?<=[.!?])\\s+")).any { promise.containsMatchIn(it) && !offer.containsMatchIn(it) }
}

val PACKS: Map<String, Pack> = mapOf(
    "es" to Pack("es-ES", "Spanish",
        "para parate calla callate silencio stop basta espera esperate cancela cancelalo dejalo wait",
        "vale ya por favor un momento segundo ok no eh oye langosta please a moment poco de hablar",
        "tu agente", "Se lo paso a %s.", listOf("Un momento.", "Vale, un segundo.", "Voy con ello."), "Te lo dejo escrito en el chat.", "un enlace",
        "Mándale un correo a Ana y dile que llego tarde.", "Hola, ¿qué tal estás hoy?",
        "se lo (digo|diré|paso|pasaré|mando|mandaré|envío|enviaré|comento|comentaré|recuerdo|recordaré)|(lo|la|los|las|te lo) (apunto|apuntaré|miro|miraré|busco|buscaré|envío|enviaré|mando|mandaré|cambio|cambiaré|reviso|revisaré|compruebo|comprobaré|anoto|anotaré)|" +
            "les? (doy|daré|digo|diré|aviso|avisaré|mando|mandaré|envío|enviaré|escribo|escribiré|transmito|transmitiré)|de tu parte|(se lo |lo |la |le )?he (enviado|mandado|apuntado|anotado|avisado)|" +
            "me encargo|me encargaré|(voy a|déjame) (mirar|buscar|enviar|mandar|apuntar|cambiar|comprobar|revisar|avisar)(lo|la|le)?|(apuntado|enviado|anotado|avisado) queda|queda (apuntado|anotado)|ya (lo|la|le) he",
        "si|cuando|en cuanto"),
    "en" to Pack("en-US", "English",
        "stop quiet silence wait shush hush cancel enough pause",
        "ok okay please now a moment second minute hey no oh just that it be hold on talking",
        "your agent", "I'll pass that to %s.", listOf("One moment.", "Okay, one second.", "On it."), "I've left it written in the chat.", "a link",
        "Send Anna an email and tell her I'm running late.", "Hi, how are you today?",
        "i('ll| will|'m going to| am going to|'m gonna) (just )?(send|check|look|find|search|tell|let (him|her|them|\\p{L}+) know|add|set|book|remind|note|write|update|change|handle|pass|forward|cancel|order|schedule|make (sure|a note)|do (it|that|this)|get (it|that|this|on)|take care)|" +
            "let me (check|look|see if|find|pull|send|get)|i('ve| have) (just )?(sent|added|noted|told|booked|updated|checked|set|cancelled|canceled|scheduled|let)|on your behalf|on it",
        "if|when|once|want me to"),
    "fr" to Pack("fr-FR", "French",
        "stop arrete arreter silence attends attend attendez chut tais annule assez pause",
        "ok daccord sil te plait vous un une moment seconde non oh toi de parler minute",
        "ton agent", "Je le transmets à %s.", listOf("Un instant.", "D'accord, une seconde.", "Je m'y mets."), "Je te l'ai laissé écrit dans le chat.", "un lien",
        "Envoie un mail à Anna et dis-lui que je suis en retard.", "Salut, comment vas-tu aujourd'hui ?",
        "j'ai (déjà |bien )?(envoyé|noté|vérifié|prévenu|ajouté|réservé)|je l'(envoie|appelle|ajoute|enregistre|annule|écris)|je (le|la|les|lui|leur|te le|vais|m'en|m'y) ?(lui |leur |le |la |les )?(envoie|envoyer|dis|dire|note|noter|regarde|regarder|cherche|chercher|vérifie|vérifier|transmets|transmettre|préviens|prévenir|occupe|occuper|ajoute|ajouter|change|changer|rappelle|rappeler|réserve|réserver|mets|mettre|fais|faire|écris|écrire)|" +
            "je m'en (occupe|charge)|je (l'enverrai|le ferai|lui dirai|vérifierai|regarderai)|je (l'ai|lui ai|les ai) (envoyé|noté|dit|ajouté|prévenu|transmis)|c'est (noté|envoyé|fait)|de ta part|de votre part|laisse-moi (vérifier|regarder|chercher)",
        "si|quand|dès que"),
    "de" to Pack("de-DE", "German",
        "stopp stop halt warte warten ruhe still leise schluss abbrechen genug pause",
        "ok okay bitte mal kurz moment ein einen sekunde nein he auf zu reden jetzt sei",
        "deinen Agenten", "Ich gebe das an %s weiter.", listOf("Einen Moment.", "Okay, eine Sekunde.", "Ich kümmere mich darum."), "Ich habe es dir in den Chat geschrieben.", "ein Link",
        "Schick Anna eine E-Mail und sag ihr, dass ich mich verspäte.", "Hallo, wie geht es dir heute?",
        "ich (schicke|sende|schreibe|sage|schaue|sehe|suche|prüfe|notiere|merke|trage|gebe|leite|erinnere|buche|ändere|kümmere|richte|informiere|erledige|mache) (ihm|ihr|ihnen|es|das|dir|mir|mich|dich|ihn|sie|nach|kurz|gleich|mal)( \\p{L}+)*|" +
            "ich werde (\\p{L}+ )*(schicken|senden|schreiben|sagen|nachsehen|suchen|prüfen|notieren|eintragen|weitergeben|erinnern|erledigen|machen)|(ist|habe ich|hab ich|ich habe|ich hab)( \\p{L}+)* (notiert|geschickt|gesendet|eingetragen|gesagt|ausgerichtet|erledigt)|lass mich (kurz |mal )*(nachsehen|schauen|prüfen)|in deinem namen",
        "wenn|falls|sobald"),
    "it" to Pack("it-IT", "Italian",
        "stop ferma fermati basta zitto zitta silenzio aspetta annulla pausa",
        "ok va bene per favore un attimo momento secondo no ehi di parlare adesso ora",
        "il tuo agente", "Ci pensa %s.", listOf("Un momento.", "Va bene, un secondo.", "Ci penso subito."), "Te l'ho lasciato scritto in chat.", "un link",
        "Manda un'email ad Anna e dille che arrivo in ritardo.", "Ciao, come stai oggi?",
        "(controllo|verifico|cerco|guardo|mando|invio) (subito|ora|la|il|le|i|gli|nella|nel|un|una|(nel)?l'\\p{L}+)|(glielo|gliela|lo|la|li|le|gli|te lo) (dico|dirò|mando|manderò|invio|invierò|scrivo|scriverò|segno|segnerò|cerco|cercherò|controllo|controllerò|cambio|cambierò|passo|passerò|avviso|avviserò|ricordo|ricorderò|faccio|farò|aggiungo|aggiungerò)|" +
            "me ne occupo|ci penso io|(vado a|fammi|lasciami) (controllare|cercare|vedere|guardare)|(gliel'ho|l'ho|le ho|gli ho|ho) (mandato|mandata|inviato|inviata|segnato|scritto|detto|aggiunto|avvisato)|da parte tua",
        "se|quando|appena"),
    "pt" to Pack("pt-PT", "Portuguese",
        "para pare parar stop chega silencio espera espere cala calate cancela cancele pausa",
        "ok ta esta bem por favor um momento segundo nao ei de falar agora so",
        "o teu agente", "Vou passar isso para %s.", listOf("Um momento.", "Está bem, um segundo.", "Vou tratar disso."), "Deixei-to escrito no chat.", "uma ligação",
        "Manda um email à Ana e diz-lhe que vou chegar atrasado.", "Olá, como estás hoje?",
        "(eu )?(digo|mando|envio|escrevo|anoto|aviso|transmito|passo|verifico|procuro|vejo)-?(lhe|lhes|o|a|os|as|te)( isso)?|(eu )?(mando|envio|escrevo|anoto|aviso|verifico|procuro) (já|agora|isso|o|a|um|uma)|(vou|deixa-me|deixe-me) (já )?(ver|verificar|procurar|enviar|mandar|anotar|mudar|avisar|dizer|escrever|tratar|marcar|adicionar|passar)(-lhe|-o|-a)?|" +
            "eu trato disso|trato disso|já (lhe )?(enviei|mandei|anotei|disse|avisei|marquei)|(está|fica) (anotado|enviado|marcado)|da tua parte|da sua parte",
        "se|quando|assim que"),
)
