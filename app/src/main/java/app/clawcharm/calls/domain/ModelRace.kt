package app.clawcharm.calls.domain

import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.domain.Models
import app.clawcharm.calls.ports.ModelRunner
import app.clawcharm.pets.domain.PetSettings
import app.clawcharm.pets.domain.To
import app.clawcharm.shared.language.Language
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.time.Timer

/** A cada modelo ligero, un encargo y un saludo: se queda con el que antes contesta de los que saben pasar el encargo y charlar. */
class ModelRace(
    private val runner: ModelRunner, private val fast: FastVoice, private val book: AgentBook, private val models: Models,
    private val pets: PetSettings, private val settings: CallSettings, private val timer: Timer, private val changed: () -> Unit,
) {
    var running = false; private set
    /** Cómo va o cómo ha acabado. */
    var status = ""; private set
    private val prompt = HandoverPrompt(book)

    fun run(to: To, done: () -> Unit) {
        if (running) return
        running = true; status = tr("Conectando con tu OpenClaw."); changed()
        fast.shut.clear(); val times = ArrayList<Pair<String, Long>>(); val out = ArrayList<String>()
        fun end(why: String) { running = false; status = why; changed(); done() }
        fun finish() {
            val best = times.minByOrNull { it.second } ?: return end(tr("Ninguno sirve; te contesta %s. %s", book.label, out.joinToString(" ")).trim())
            pets.setLight(best.first, to); settings.setLightOk(best.first)
            end(out.joinToString(" ") + tr(" Me quedo con %s.", Models.nice(best.first)))
        }
        fun ask(m: String, words: String, then: (String?, String, Long) -> Unit) = runner.run(book.id, m, prompt.of(listOf(Line(Line.YOU, words))), 20_000, then)
        fun next(i: Int) {
            val m = models.fast.getOrNull(i) ?: return finish(); val name = Models.nice(m)
            if (m.substringBefore('/') in fast.shut) { out += tr("%s: sin acceso.", name); return next(i + 1) }
            status = tr("Probando %s, %s de %s.", name, i + 1, models.fast.size); changed()
            ask(m, Language.pack.errand) { a, e, _ ->
                if (a == null) {
                    if (fast.denied(e)) fast.shut += m.substringBefore('/')
                    out += "$name: ${if (fast.denied(e)) tr("sin acceso") else tr("no contesta")}."; fast.write("carrera $m: ${e.take(80)}"); next(i + 1)
                } else if (!prompt.passes(a)) { out += tr("%s: descartado, no sabe pasar los encargos.", name); fast.write("carrera $m: no pasa el encargo"); next(i + 1) }
                else ask(m, Language.pack.hello) { b, _, ms ->
                    out += if (b == null) tr("%s: falla a ratos.", name) else if (prompt.passes(b)) tr("%s: descartado, no sabe charlar.", name)
                        else { times += m to ms; "$name: ${"%.1f".format(Language.locale, ms / 1000f)} s." }
                    fast.write("carrera $m: $ms ms"); next(i + 1)
                }
            }
        }
        fun wait(n: Int) {
            if (runner.connected) runner.reload { if (models.fast.isEmpty()) end(tr("No veo ningún modelo ligero en tu OpenClaw.")) else next(0) }
            else if (n == 0) end(tr("No llego a tu OpenClaw. %s", runner.why).trim()) else timer.after(300) { wait(n - 1) }
        }
        wait(40)
    }
}
