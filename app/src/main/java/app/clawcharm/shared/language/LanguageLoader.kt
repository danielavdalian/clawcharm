package app.clawcharm.shared.language

import android.content.Context
import android.content.res.Resources
import android.icu.util.ULocale
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.shared.AppSettings
import app.clawcharm.shared.design.size

/** Lee los textos del paquete de la app y los idiomas del móvil. */
class LanguageLoader(private val c: Context, private val app: AppSettings, private val pets: PetSettings) {
    fun load() {
        val l = Resources.getSystem().configuration.locales
        val phone = (0 until l.size()).map { l[it] }
        Language.use(app.uiLang(), pets.talkLang(), phone, phone.map { ULocale.addLikelySubtags(ULocale.forLocale(it)).script }.toSet(), ::read)
    }
    private fun <T> lines(f: (Sequence<List<String>>) -> T): T = c.assets.open("textos.tsv").bufferedReader().useLines { l -> f(l.map { it.split('\t') }) }
    private fun read(code: String): Map<String, String> = lines { all ->
        val it = all.iterator(); val col = it.next().indexOf(code); val m = HashMap<String, String>()
        while (it.hasNext()) { val f = it.next(); if (f.size > col) m[f[0].replace("\\n", "\n")] = f[col].replace("\\n", "\n") }
        m
    }
    /** ¿Es [value] este texto de la app, en cualquiera de sus idiomas? */
    fun isText(s: String, value: String) = lines { l -> l.firstOrNull { it[0] == s }?.contains(value) ?: false }
}
