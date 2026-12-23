package app.clawcharm.shared.language

import java.util.Locale

/** Un texto de la app en el idioma elegido. La clave es el propio texto en español; los demás idiomas están en assets/textos.tsv. */
fun tr(s: String, vararg a: Any?): String = Language.text(s).let { if (a.isEmpty()) it else it.format(*a) }

/** El idioma de la app y el de la conversación, que pueden ser distintos. */
object Language {
    val CODES = listOf("es", "en", "fr", "de", "it", "pt")
    var ui = "es"; private set
    var talk = "es"; private set
    /** Lo ha elegido la persona: entonces también se le dice a quien escucha y a quien habla. */
    var chosen = false; private set
    var pack = PACKS.getValue("es"); private set
    private var table = emptyMap<String, String>()
    /** Los idiomas del móvil, con su región. */
    private var phone = emptyList<Locale>()

    /** [ui] y [talk]: los elegidos, o vacío. [read]: los textos de un idioma. */
    fun use(ui: String, talk: String, phone: List<Locale>, read: (String) -> Map<String, String>) {
        this.phone = phone
        this.ui = ui.takeIf { it in CODES } ?: phone.map { it.language }.firstOrNull { it in CODES } ?: "en"
        chosen = talk in CODES; this.talk = if (chosen) talk else this.ui; pack = PACKS.getValue(this.talk)
        table = if (this.ui == "es") emptyMap() else read(this.ui)
    }
    fun text(s: String) = if (ui == "es") s else table[s] ?: s
    fun name(code: String, inside: String = code): String { val l = Locale(inside); return Locale(code).getDisplayLanguage(l).replaceFirstChar { it.titlecase(l) } }
    /** Con la región del móvil si es su idioma: así el reconocimiento acierta con el acento. */
    fun tagOf(code: String): String = phone.firstOrNull { it.language == code && it.country.isNotEmpty() }?.toLanguageTag() ?: PACKS.getValue(code).tag
    val tag: String get() = tagOf(talk)
    val locale: Locale get() = Locale.forLanguageTag(tagOf(ui))
}
