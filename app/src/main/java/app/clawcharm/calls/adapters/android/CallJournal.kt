package app.clawcharm.calls.adapters.android

import android.content.Context
import android.util.Log
import app.clawcharm.calls.ports.Journal
import java.io.File
import java.util.Date

/** Solo tiempos y motivos, nunca lo que se dice. */
object CallJournal : Journal {
    private var file: File? = null
    fun init(c: Context) { file = File(c.getExternalFilesDir(null), "tiempos.txt") }
    override fun log(s: String) { Log.i("ClawcharmVoz", s) }
    override fun save(lines: List<String>) { runCatching {
        val f = file ?: return; val old = if (f.exists()) f.readLines().takeLast(300) else emptyList()
        f.writeText((old + "--- ${Date()}" + lines).joinToString("\n") + "\n")
    } }
}
