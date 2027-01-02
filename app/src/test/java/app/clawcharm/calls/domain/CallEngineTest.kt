package app.clawcharm.calls.domain

import app.clawcharm.calls.ports.Tone
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.language.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallEngineTest {
    @Test fun `una llamada restringida se corta sin usar el micrófono del móvil si falta la escucha remota`() {
        val b = CallBench(allowPhoneEars = false, service = null)
        assertFalse(b.phoneListens); assertNotNull(b.ended)
    }

    @Test fun `en la placa ni el audio ni una transcripción tardía interrumpen la respuesta`() {
        val b = CallBench(allowPhoneEars = false, reason = "Esta respuesta es larga para que puedas intentar interrumpirla mientras está sonando.")
        assertTrue(b.speaking)
        b.wait(600, 7000)
        b.final("Para ahora.")
        assertTrue(b.speaking); assertFalse(b.held); assertEquals(0, b.agent.orders.size)
        b.until { !b.speaking }
        assertEquals(1, b.finished.size)
    }

    @Test fun `una acción de colgar del móvil no puede colgar la placa`() {
        val b = CallBench()
        b.stop()
        val calls = app.clawcharm.calls.Calls(b.engine, b.fast, b.timer, { emptyList() }, {}, {}, {}, { _, _ -> }, {}, {})
        calls.start(boardOnly = true); assertTrue(calls.onBoard)
        calls.endPhone(); assertTrue(calls.on)
        calls.end(); assertFalse(calls.on)
        calls.start(); assertFalse(calls.onBoard)
        calls.endPhone(); assertFalse(calls.on)
    }

    // ---- Tu turno ----
    @Test fun `al callar, lo que has dicho llega una vez a tu agente`() {
        val b = CallBench(); assertTrue(b.call.ready); b.say("¿Qué tengo mañana por la tarde?")
        assertEquals(listOf("¿Qué tengo mañana por la tarde?"), b.agent.orders.map { it.text }); assertEquals(Mood.THINK, b.call.phase); assertTrue("Llamada de voz" in b.agent.orders[0].hint)
        b.wait(3000); assertEquals(1, b.agent.orders.size)
    }
    @Test fun `el aviso de que es una llamada va solo la primera vez`() { val b = CallBench(); b.say("Hola, buenas tardes."); b.answers("Hola."); b.wait(3000); b.say("Cuéntame algo bonito."); assertEquals("", b.agent.orders[1].hint) }
    @Test fun `una pausa a media frase no la parte`() {
        val b = CallBench(); b.wait(900, 5000); b.partial("Apunta que mañana"); b.wait(900); assertEquals(0, b.agent.orders.size)
        b.wait(900, 5000); b.final("Apunta que mañana voy al médico."); b.wait(1200); assertEquals(listOf("Apunta que mañana voy al médico."), b.agent.orders.map { it.text })
    }
    @Test fun `si el final llega tarde no se manda dos veces`() {
        val b = CallBench(); b.wait(1200, 5000); b.partial("¿Qué hora es?"); b.wait(2600); assertEquals(1, b.agent.orders.size)
        b.final("¿Qué hora es?"); b.wait(2000); assertEquals(1, b.agent.orders.size)
    }
    @Test fun `las frases que nadie ha dicho se ignoran`() {
        val b = CallBench(); b.say("Hola, buenas tardes."); b.answers("Hola."); b.wait(9000); val n = b.agent.orders.size
        b.final("Gracias por ver el vídeo."); b.wait(3000); assertEquals(n, b.agent.orders.size)
    }
    @Test fun `en silencio no se manda nada`() { val b = CallBench(); b.call.muted = true; b.engine.muteChanged(); b.say("Esto no lo oye nadie."); assertEquals(0, b.agent.orders.size) }

    // ---- Lo que contesta ----
    @Test fun `dice la respuesta entera, en orden y sin repetir, aunque llegue a trozos`() {
        val b = CallBench(); b.say("¿Qué tengo mañana?"); val all = "Mañana tienes dos cosas. A las diez, una reunión con Ana. Por la tarde, el dentista."
        b.answers("Mañana tienes", "Mañana tienes dos cosas. A las diez, una", "Mañana tienes dos cosas. A las diez, una reunión con Ana. Por la", all); b.wait(12000)
        assertEquals(all, b.finished.joinToString(" ")); assertEquals(Mood.IDLE, b.call.phase)
    }
    @Test fun `si usa una herramienta a mitad, no vuelve a empezar`() {
        val b = CallBench(); b.say("Mira mi agenda, por favor."); b.answers("Voy a mirar tu agenda ahora mismo.", "Voy a mirar tu agenda ahora mismo.\n\nMañana tienes una reunión a las diez."); b.wait(9000)
        assertEquals("Voy a mirar tu agenda ahora mismo. Mañana tienes una reunión a las diez.", b.finished.joinToString(" "))
    }
    @Test fun `si tarda, dice una vez que está en ello`() { val b = CallBench(); b.say("Busca un vuelo a Roma."); b.wait(12000); assertEquals(1, b.sounded.size); assertEquals(1, b.agent.orders.size) }
    @Test fun `si te ha llamado ella, empieza ella`() { val b = CallBench(reason = "Te llamo porque ha llegado tu paquete."); b.wait(4000); assertEquals("Te llamo porque ha llegado tu paquete.", b.finished.joinToString(" "))
        b.say("Vale, muchas gracias."); assertTrue("ha llegado tu paquete" in b.agent.orders[0].hint) }

    // ---- El tono de llamada y el saludo ----
    private val hi = "Dime, te escucho."
    @Test fun `da tono hasta que se la oye saludar`() {
        val b = CallBench(patient = false, settings = arrayOf("greet" to "")); assertEquals(Tone.RING, b.tone); assertTrue(b.call.ringing); b.wait(200); assertEquals(Tone.RING, b.tone)
        b.wait(400); assertNull(b.tone); assertFalse(b.call.ringing); assertTrue(b.speaking); assertEquals(hi, b.call.caption); b.wait(3000); assertEquals(listOf(hi), b.finished); assertEquals(Mood.IDLE, b.call.phase); assertNull(b.tone); assertEquals(listOf(Tone.RING), b.tones)
        b.say("Hola, buenas tardes."); val o = b.agent.orders.single(); assertTrue(hi.trimEnd('.') in o.hint); assertTrue("llamada nueva" in o.hint); b.answers("Hola."); b.wait(2000); b.say("Cuéntame algo."); assertEquals("", b.agent.orders[1].hint)
    }
    @Test fun `sigue dando tono mientras no hay conexión`() { val b = CallBench(online = false, settings = arrayOf("greet" to "")); b.wait(5000); assertEquals(Tone.RING, b.tone); b.agent.connected = true; b.engine.linkChanged(); b.wait(800); assertNull(b.tone); assertTrue(b.speaking) }
    @Test fun `si no llega a contestar, el tono acaba con la llamada`() { val b = CallBench(online = false); b.wait(26_000); assertNotNull(b.ended); assertNull(b.tone) }
    @Test fun `si su voz no llega, el tono no se queda sonando`() { val b = CallBench(patient = false, settings = arrayOf("greet" to "")); b.mute = true; b.wait(7000); assertEquals(Tone.RING, b.tone); b.wait(1500); assertNull(b.tone); assertFalse(b.call.ringing) }
    @Test fun `sin saludo, deja de dar tono en cuanto te oye`() { val b = CallBench(patient = false); assertNull(b.tone); assertTrue(b.call.ready); b.wait(2000); assertTrue(b.sounded.isEmpty()); b.say("Hola, buenas tardes."); assertFalse("diciendo" in b.agent.orders[0].hint) }
    @Test fun `si contestas y cuelgas sin decir nada, no hay nada que resumir`() {
        val b = CallBench(light = true, reason = "Ha llegado tu paquete."); b.wait(4000); assertEquals("", b.fast.untold())
        b.quick = { "De nada." }; b.say("Vale, gracias."); b.wait(3000); assertTrue("Ha llegado tu paquete" in b.fast.untold() && "Vale, gracias" in b.fast.untold())
        // Si se lo dices a tu agente, el motivo de la llamada sigue siendo cosa del resumen.
        val c = CallBench(reason = "Ha llegado tu paquete."); c.wait(4000); c.say("Recógelo."); c.wait(3000); assertTrue("Ha llegado tu paquete" in c.fast.untold())
    }
    @Test fun `si te ha llamado ella, no da tono ni saluda`() { val b = CallBench(reason = "Ha llegado tu paquete.", patient = false, settings = arrayOf("greet" to "")); assertNull(b.tone); b.wait(4000); assertEquals(listOf("Ha llegado tu paquete."), b.finished); assertTrue(b.tones.isEmpty())
        b.say("Vale, muchas gracias."); assertFalse("llamada nueva" in b.agent.orders[0].hint) }
    @Test fun `lo que se oye mientras da tono no cuenta`() { val b = CallBench(online = false, settings = arrayOf("greet" to "")); b.wait(1000, 6000); assertEquals(0f, b.engine.level); b.agent.connected = true; b.engine.linkChanged(); b.partial("Piiii"); b.wait(200, 6000); b.final("Piiii."); b.wait(5000); assertEquals(0, b.agent.orders.size) }
    @Test fun `el saludo se puede cortar`() { val b = CallBench(settings = arrayOf("greet" to "Hola, soy {agente}, qué alegría que me llames, cuéntame todo lo que necesites hoy.")); b.wait(600); assertTrue(b.speaking); assertTrue("Marina" in b.sounded[0]); b.say("¿Qué hora es?", 6000); assertFalse(b.speaking); assertEquals("¿Qué hora es?", b.agent.orders.single().text) }
    @Test fun `con la cancelación de ruido, te oye desde que saluda`() {
        val greet = "greet" to "Hola, soy {agente}, qué alegría que me llames, cuéntame todo lo que necesites hoy."; fun quiet() = CallBench(settings = arrayOf(greet, "hush" to true))
        quiet().let { b -> b.until { b.speaking }; b.wait(400); assertFalse(b.held); b.wait(400, 5000); assertTrue("se calla", b.held) }
        // Y si contestas justo al acabar el saludo.
        quiet().let { b -> b.until { b.finished.isNotEmpty() }; b.wait(60); val n = b.clear; b.wait(1200, 5000); assertTrue("llegan ${b.clear - n}", b.clear - n >= 10) }
        // También si la enciendes mientras da tono.
        CallBench(online = false, settings = arrayOf(greet)).let { b -> b.engine.hush(true); b.wait(3000); b.agent.connected = true; b.engine.linkChanged(); b.until { b.speaking }; b.wait(400); b.wait(400, 5000); assertTrue("encendida al llamar", b.held) }
    }
    @Test fun `con la cancelación de ruido, la tele se aprende antes de que conteste`() {
        val b = CallBench(online = false, patient = false, settings = arrayOf("greet" to "", "hush" to true)); assertNull(b.tone); b.wait(900, 6000); assertNull(b.tone); b.wait(200, 6000); assertEquals(Tone.RING, b.tone); b.wait(4000, 6000)
        b.agent.connected = true; b.engine.linkChanged(); b.until { b.speaking }; b.until { !b.speaking }; b.wait(3000, 6000); assertEquals("la tele no pasa", 0, b.clear); b.wait(1200, 12000); assertTrue("tú sí", b.clear >= 10)
    }
    @Test fun `colgar mientras da tono lo para`() { val b = CallBench(online = false); assertEquals(Tone.RING, b.tone); b.stop(); assertNull(b.tone); b.wait(30_000); assertNull(b.tone) }

    // ---- Mientras piensa ----
    @Test fun `al callar suena que está pensando, hasta que contesta`() {
        val b = CallBench(); b.say("¿Qué tengo mañana?"); assertEquals(Tone.THINK, b.tone); b.wait(1500); assertEquals(Tone.THINK, b.tone); b.answers("Mañana no tienes nada."); b.wait(300); assertTrue(b.speaking); assertNull(b.tone)
        b.wait(4000); assertNull(b.tone); assertEquals(Mood.IDLE, b.call.phase); assertEquals(listOf(Tone.THINK), b.tones.filter { it != Tone.RING })
    }
    @Test fun `si tarda, suena más espaciado, y calla mientras dice que está en ello`() { val b = CallBench(); b.say("Busca un vuelo a Roma."); assertEquals(Tone.THINK, b.tone); b.until { b.speaking }; assertNull(b.tone); b.wait(2500); assertEquals(Tone.THINK, b.tone); b.wait(6000); assertEquals(Tone.WAIT, b.tone)
        b.answers("Hay uno a las nueve."); b.wait(500); assertNull(b.tone) }
    @Test fun `mientras hablas no suena`() { val b = CallBench(); b.say("Busca un vuelo a Roma."); assertEquals(Tone.THINK, b.tone); b.wait(600, 5000); b.partial("Mejor"); assertNull(b.tone); b.wait(300, 5000); b.partial("Mejor un tren"); b.wait(300, 5000); assertNull(b.tone); b.wait(200); b.final("Mejor un tren."); b.wait(1200); assertEquals(Tone.THINK, b.tone) }
    @Test fun `si la callas, si la tocas, si falla o si se corta, deja de sonar`() {
        fun thinking() = CallBench().also { it.say("Busca un vuelo a Roma."); assertEquals(Tone.THINK, it.tone) }
        thinking().let { it.wait(400, 5000); it.final("Para."); it.wait(1200); assertNull(it.tone) }; thinking().let { it.engine.interrupt(); assertNull(it.tone) }; thinking().let { it.engine.failed("roto", true); assertNull(it.tone) }
        thinking().let { it.agent.connected = false; it.engine.linkChanged(); assertNull(it.tone); it.agent.connected = true; it.engine.linkChanged(); it.wait(100); assertEquals(Tone.THINK, it.tone) }; thinking().let { it.stop(); assertNull(it.tone) }
    }
    @Test fun `se puede elegir que diga que te ha oído, o silencio`() {
        val b = CallBench(settings = arrayOf("thinking" to CallSettings.SAID)); b.say("Busca un vuelo a Roma."); b.wait(200); assertEquals(1, b.sounded.size); assertTrue(b.sounded[0] in Language.pack.heard); b.wait(1500); assertEquals(Tone.THINK, b.tone); assertEquals(Mood.THINK, b.call.phase)
        b.answers("Hay uno a las nueve."); b.wait(3000); assertEquals("Hay uno a las nueve.", b.finished.last()); assertEquals(Mood.IDLE, b.call.phase)
        val c = CallBench(settings = arrayOf("thinking" to CallSettings.SILENT)); c.say("Busca un vuelo a Roma."); c.wait(3000); assertTrue(c.tones.all { it == Tone.RING })
    }
    @Test fun `con el modelo rápido también suena mientras piensa`() { val b = CallBench(light = true, settings = arrayOf("thinking" to CallSettings.SAID)); b.quick = { "Muy bien, ¿y tú?" }; b.say("Hola, ¿qué tal estás?"); b.wait(3000); assertEquals("Muy bien, ¿y tú?", b.finished.last()); assertEquals(2, b.finished.size); assertNull(b.tone); assertEquals(Mood.IDLE, b.call.phase) }
    @Test fun `los sonidos al pensar, colados por el micrófono, no parecen una voz`() {
        for (t in listOf(Tone.THINK, Tone.WAIT)) for (gain in listOf(0.3, 1.0)) { var at = 0L; val v = Vad { at }; val pcm = Tones.of(t); val r = kotlin.random.Random(1)
            repeat(600) { n -> val f = ShortArray(320) { i -> (pcm[(n * 320 + i) % pcm.size] * gain + r.nextInt(-40, 41)).toInt().toShort() }; at += 20; v.feed(f, false); assertFalse("$t $gain ${n * 20} ms", v.on) } }
    }
    @Test fun `con eco, el sonido al pensar no da por buena una frase inventada, y a ti te sigue oyendo`() {
        val b = CallBench(); b.leak = 1.0; b.say("Busca un vuelo a Roma."); b.wait(9000); assertNotNull(b.tone); b.final("Gracias por ver el vídeo."); b.wait(1500); assertTrue(b.journal.any { "fantasma" in it }); assertEquals(1, b.agent.orders.size)
        b.wait(260, 5000); b.wait(200); b.final("Sí."); b.wait(1500); assertEquals(listOf("Busca un vuelo a Roma.", "Sí."), b.agent.orders.map { it.text })
        b.say("Que sea por la mañana."); assertEquals("Que sea por la mañana.", b.agent.orders.last().text); assertEquals(3, b.agent.orders.size)
    }
    @Test fun `los tonos empiezan y acaban en silencio, para que no se note la junta`() { for (t in Tone.entries) { val p = Tones.of(t); assertEquals(0, p.first().toInt()); assertTrue(p.takeLast(1600).all { it.toInt() == 0 }); assertTrue(p.maxOf { kotlin.math.abs(it.toInt()) } in 1000..9000) } }
    @Test fun `al resumen llega todo lo hablado con el rápido, y nada de lo que tu agente ya sabe`() {
        val b = CallBench(light = true); b.quick = { "Muy bien, ¿y tú?" }; repeat(9) { b.say("Frase número $it, sin más."); b.wait(3000) }; assertEquals(18, Regex("Yo:|Tú:").findAll(b.fast.untold()).count())
        b.quick = { "[[PASAR]]" }; b.say("Apunta que quiero pan."); b.wait(1500); val u = b.fast.untold(); assertFalse("pan" in u); assertTrue("número 0" in u); assertFalse("número 8" in u); b.answers("Apuntado."); assertFalse("Apuntado" in b.fast.untold())
    }

    // ---- Interrumpirla ----
    private fun talking(light: Boolean = false) = CallBench(light).also { b -> b.say("Cuéntame un cuento largo."); if (light) b.wait(1500)
        b.answers("Había una vez un castillo enorme en lo alto de una montaña nevada. Dentro vivía un dragón muy viejo y bastante cansado."); b.wait(1500); assertTrue(b.speaking); assertEquals(Mood.TALK, b.call.phase) }
    @Test fun `si hablas, se calla enseguida y te escucha`() {
        val b = talking(); b.wait(300, 6000); assertTrue("callada", b.held); b.wait(500, 6000); b.partial("Oye, mejor"); b.wait(40, 6000); assertFalse(b.speaking); assertEquals(Mood.IDLE, b.call.phase)
        b.wait(400, 6000); b.final("Oye, mejor otro cuento."); b.wait(1000); assertEquals("Oye, mejor otro cuento.", b.agent.orders.last().text); assertEquals(2, b.agent.orders.size)
    }
    @Test fun `un ruido solo la para un momento y sigue por donde iba`() { val b = talking(); b.wait(260, 6000); assertTrue(b.held); b.wait(2500); assertFalse(b.held); b.wait(9000)
        assertEquals("Había una vez un castillo enorme en lo alto de una montaña nevada. Dentro vivía un dragón muy viejo y bastante cansado.", b.finished.joinToString(" ")); assertEquals(1, b.agent.orders.size) }
    @Test fun `su propia voz por el altavoz no la corta`() { val b = talking(); b.partial("Había una vez un castillo"); b.wait(400); b.final("Había una vez un castillo enorme."); b.wait(400); assertTrue(b.speaking); assertEquals(1, b.agent.orders.size) }
    @Test fun `para la calla sin darle conversación`() { val b = talking(); b.agent.busy = true; b.agent.ours = true; b.wait(500, 6000); b.partial("Para"); b.wait(200); b.final("Para."); b.wait(1500)
        assertFalse(b.speaking); assertEquals(1, b.agent.orders.size); assertEquals(1, b.agent.aborted); assertEquals(Mood.IDLE, b.call.phase) }
    @Test fun `para la calla también durante un encargo del rápido`() { val b = CallBench(light = true); b.say("Apunta que quiero un cuento."); b.wait(1500)
        b.answers("Había una vez un castillo enorme en lo alto de una montaña nevada. Dentro vivía un dragón muy viejo y bastante cansado de volar."); b.wait(2500); assertTrue(b.speaking)
        b.wait(300, 6000); b.wait(200); b.partial("Para."); b.wait(300); b.final("Para."); b.wait(1500); assertFalse(b.speaking); assertEquals(Mood.IDLE, b.call.phase) }
    /** Ella va diciendo [text]; a los [ms] se la oye por el altavoz y dices una sola palabra, corta. */
    private fun shortWord(text: String, ms: Int, word: String): CallBench { val b = CallBench(); b.say("Cuéntame un cuento largo."); b.answers(text); b.wait(ms); assertTrue(b.speaking)
        b.wait(280, 6000); b.partial(word); b.wait(300); b.final("$word."); b.wait(1500); return b }
    @Test fun `para la calla aunque ella haya dicho para en otra frase`() { val b = shortWord("Esto es para ti. Había una vez un castillo enorme en lo alto de una montaña nevada y muy lejana. Dentro vivía un dragón muy viejo.", 5000, "Para")
        assertFalse(b.speaking); assertEquals(1, b.agent.orders.size); assertEquals(Mood.IDLE, b.call.phase) }
    @Test fun `para la calla aunque ella vaya a decir para más tarde`() { val b = shortWord("Había una vez un castillo enorme en lo alto de una montaña nevada y muy lejana que servía para esconder un tesoro.", 1000, "Para")
        assertFalse(b.speaking); assertEquals(1, b.agent.orders.size) }
    @Test fun `para la calla aunque acabe de decir paraguas`() { val b = shortWord("Coge el paraguas porque mañana va a llover bastante por la tarde en toda la ciudad y también en la costa.", 500, "Para")
        assertFalse(b.speaking); assertEquals(1, b.agent.orders.size) }
    @Test fun `insistir la calla aunque acabe de decir para`() { val b = shortWord("Un regalo para Ana que le va a gustar mucho porque es de su color favorito y lo ha hecho Luis a mano.", 500, "Para, para")
        assertFalse(b.speaking); assertEquals(1, b.agent.orders.size) }
    @Test fun `su propio para por el altavoz no la corta`() { val b = CallBench(); b.say("Cuéntame un cuento largo."); b.answers("Un regalo para Ana que le va a gustar mucho porque es de su color favorito y lo ha hecho Luis a mano."); b.wait(900)
        b.partial("Para"); b.wait(300); b.final("Para."); b.wait(1500); assertTrue(b.speaking); assertEquals(1, b.agent.orders.size) }
    @Test fun `tras una pausa por un ruido sigue sabiendo por dónde va`() { val b = CallBench(); b.say("Cuéntame un cuento largo.")
        b.answers("Hoy hace calor y luego sales para comprar pan y leche en la tienda de abajo, que está abierta hasta las nueve de la noche todos los días menos los domingos."); b.wait(1000)
        b.wait(260, 6000); assertTrue(b.held); b.wait(2500); assertFalse(b.held); b.wait(1700) // sin contar la pausa parecería que lo dijo hace demasiado
        b.partial("Para"); b.wait(300); b.final("Para."); b.wait(500); assertTrue(b.speaking); assertEquals(1, b.agent.orders.size) }
    @Test fun `su propio paraguas a medio oír tampoco`() { val b = CallBench(); b.say("Cuéntame un cuento largo."); b.answers("Coge el paraguas porque mañana va a llover bastante por la tarde en toda la ciudad y también en la costa."); b.wait(700)
        b.partial("Para"); b.wait(300); b.final("Paraguas."); b.wait(1500); assertTrue(b.speaking); assertEquals(1, b.agent.orders.size) }
    @Test fun `lo que quedaba de la respuesta cortada no se dice luego`() { val b = CallBench(); b.say("Cuéntame un cuento largo."); val r = b.agent.run!!; b.agent.answering = true
        b.engine.heard(r, "Había una vez un castillo enorme en lo alto de una montaña. Y", false); b.wait(1000); assertTrue(b.speaking); b.say("Oye, dime mejor la hora.", 6000); assertFalse(b.speaking); val n = b.sounded.size
        b.engine.heard(r, "Había una vez un castillo enorme en lo alto de una montaña. Y dentro un dragón.", true); b.wait(2000); assertEquals(n, b.sounded.size) }
    @Test fun `tocar su dibujo también la corta`() { val b = talking(); b.engine.interrupt(); assertFalse(b.speaking); assertEquals(Mood.IDLE, b.call.phase) }
    @Test fun `mientras trabaja, lo que dices se suma al encargo`() { val b = CallBench(); b.say("Busca un vuelo a Roma."); b.agent.working = true; b.engine.mood(Mood.WORK); assertEquals(Mood.WORK, b.call.phase); b.say("Que sea por la mañana."); assertEquals("steer", b.agent.orders[1].mode) }

    @Test fun `con dos frases seguidas, el aviso de que está en ello cuenta desde la última`() { val b = CallBench(); b.say("Busca un vuelo a Roma."); b.wait(2500); b.say("Mejor busca un tren."); assertEquals(2, b.agent.orders.size)
        b.wait(4500); assertEquals(0, b.sounded.size); b.wait(3000); assertEquals(1, b.sounded.size); b.wait(12000); assertEquals(1, b.sounded.size) }
    @Test fun `si se calla y vuelves a hablar, el aviso anterior no se cuela`() { val b = CallBench(); b.say("Busca un vuelo a Roma."); b.wait(1500); b.engine.interrupt(); b.say("Mejor busca un tren."); b.wait(3500); assertEquals(0, b.sounded.size); b.wait(4000); assertEquals(1, b.sounded.size) }

    // ---- Con modelo rápido ----
    @Test fun `el rápido sabe que lo hablado en el chat lo recuerda tu agente`() { val b = CallBench(light = true); var seen = ""; b.quick = { seen = it; "[[PASAR]]" }; b.say("¿Y lo que te dije antes?"); b.wait(1500)
        assertTrue("fue en el chat o en otra llamada y solo lo recuerda Marina" in seen); assertEquals(listOf("¿Y lo que te dije antes?"), b.agent.orders.map { it.text }) }
    @Test fun `la charla la contesta el rápido y tu agente no se entera`() { val b = CallBench(light = true); b.quick = { "Muy bien, ¿y tú?" }; assertTrue(b.fast.on); b.say("Hola, ¿qué tal estás?"); b.wait(3000); assertEquals(0, b.agent.orders.size); assertEquals("Muy bien, ¿y tú?", b.finished.joinToString(" ")) }
    @Test fun `un encargo pasa tal cual y la frase del traspaso solo se dice la primera vez`() {
        val b = CallBench(light = true); b.say("Mándale un correo a Ana."); b.wait(3000); assertEquals("Mándale un correo a Ana.", b.agent.orders[0].text); assertEquals("Se lo paso a Marina.", b.sounded[0])
        b.answers("Hecho."); b.wait(3000); b.say("Y otro correo a Luis."); b.wait(3000); assertEquals(2, b.agent.orders.size); assertEquals(1, b.sounded.count { it == "Se lo paso a Marina." })
    }
    @Test fun `si el rápido promete algo, el encargo llega a tu agente`() { val b = CallBench(light = true); b.quick = { "Vale, se lo digo ahora." }; b.say("Dile a Marta que gracias."); b.wait(2000); assertEquals(1, b.agent.orders.size); assertFalse(b.sounded.any { "se lo digo" in it }) }
    @Test fun `si el rápido no contesta, contesta tu agente`() { val b = CallBench(light = true); b.quick = { null }; b.say("Hola, ¿qué tal estás?"); b.wait(2000); assertEquals(1, b.agent.orders.size) }
    @Test fun `tu agente recibe lo hablado antes con el rápido`() { val b = CallBench(light = true); b.quick = { "Qué bien, Roma es preciosa." }; b.say("Me voy a Roma en mayo."); b.wait(3000); b.quick = { "[[PASAR]]" }; b.say("Búscame un vuelo."); b.wait(1500); assertTrue("Me voy a Roma en mayo." in b.agent.orders[0].hint) }

    // ---- Cuando algo falla ----
    @Test fun `si tu OpenClaw no puede escuchar, escucha el móvil`() { val b = CallBench(); b.refuses = true; b.engine.earsFailed("e1", "roto"); b.wait(8000); assertTrue(b.phoneListens); assertTrue(b.call.ready) }
    @Test fun `sin conexión espera medio minuto y cuelga`() { val b = CallBench(); b.wait(26000); b.agent.connected = false; b.engine.linkChanged(); assertFalse(b.call.ready); b.wait(29000); assertEquals(null, b.ended); b.wait(2000); assertTrue(b.ended != null) }
    @Test fun `si se corta nada más empezar también espera medio minuto`() { val b = CallBench(); b.wait(2000); b.agent.connected = false; b.engine.linkChanged(); b.wait(29000); assertEquals(null, b.ended); b.agent.connected = true; b.engine.linkChanged(); assertTrue(b.call.ready); b.wait(60000); assertEquals(null, b.ended) }
    @Test fun `si no vuelve, cuelga aunque avise varias veces`() { val b = CallBench(); b.agent.connected = false; b.engine.linkChanged(); b.wait(10000); b.engine.linkChanged(); b.wait(19000); assertEquals(null, b.ended); b.wait(2000); assertTrue(b.ended != null) }
    @Test fun `si vuelve pero no consigue escuchar, no espera para siempre`() { val b = CallBench(); b.agent.connected = false; b.engine.linkChanged(); b.wait(3000); b.silentEars = true; b.agent.connected = true; b.engine.linkChanged(); assertFalse(b.call.ready); b.wait(90000); assertTrue(b.ended != null || b.phoneListens) }
    @Test fun `si nunca llega a conectar, cuelga a los 25 segundos`() { val b = CallBench(online = false); b.wait(23000); assertEquals(null, b.ended); b.wait(2000); assertTrue(b.ended != null) }
    @Test fun `si vuelve antes, sigue`() { val b = CallBench(); b.agent.connected = false; b.engine.linkChanged(); b.wait(5000); b.agent.connected = true; b.engine.linkChanged(); assertTrue(b.call.ready); b.wait(40000); assertEquals(null, b.ended) }
    @Test fun `otra app se queda el sonido y luego lo devuelve`() { val b = CallBench(); b.lose(); assertTrue(b.call.muted); b.recover(); assertFalse(b.call.muted) }
    @Test fun `tras colgar no pasa nada más`() { val b = CallBench(); b.wait(600, 5000); b.partial("Hola"); b.stop(); b.wait(5000); assertEquals(0, b.agent.orders.size); assertEquals(0, b.sounded.size) }

    // ---- Quien transcribe cree oír otro idioma ----
    /** Cuántas veces ha pedido que lo repitas. Lo dice en dos frases, y cada una suena por su lado. */
    private fun CallBench.asked() = sounded.count { it == "Perdona, no te he entendido." }
    @Test fun `lo que llega en otro alfabeto no se contesta, y se pide que lo repitas`() {
        val b = CallBench(); b.say("Привет, как дела?"); assertEquals(0, b.agent.orders.size); assertEquals(b.sounded.toString(), 1, b.asked()); assertFalse(b.phoneListens); assertFalse("Привет" in b.call.caption)
        b.wait(4000); b.say("Apunta que mañana voy al médico."); assertEquals(listOf("Apunta que mañana voy al médico."), b.agent.orders.map { it.text })
    }
    @Test fun `si vuelve a pasar, te escucha el móvil`() {
        val b = CallBench(); b.say("Привет, как дела?"); b.wait(5000); b.say("Привет, как дела?"); assertTrue(b.phoneListens); assertTrue(b.call.ready); assertEquals(0, b.agent.orders.size); assertEquals(b.sounded.toString(), 2, b.asked())
        // Sin reconocedor en el móvil, mejor alguien que falla a veces que nadie.
        val c = CallBench(); c.phoneAble = false; repeat(3) { c.say("Привет, как дела?"); c.wait(5000) }; assertFalse(c.phoneListens); c.say("Busca un vuelo a Roma."); assertEquals(1, c.agent.orders.size)
    }
    @Test fun `un nombre en otras letras no estropea la frase, y lo que ya iba bien no se pierde`() {
        val b = CallBench(); b.say("Mándale un mensaje a Иван ahora."); assertEquals(1, b.agent.orders.size); assertEquals(0, b.asked())
        val c = CallBench(); c.wait(900, 5000); c.partial("Busca un vuelo a Roma."); c.wait(300, 5000); c.final("Буска ун вуэло"); c.wait(3000); assertEquals(listOf("Busca un vuelo a Roma."), c.agent.orders.map { it.text }); assertEquals(0, c.asked())
    }
    @Test fun `si en tu OpenClaw han puesto otro idioma, lo que llega vale`() { val b = CallBench(); b.earsApart = true; b.say("Привет, как дела?"); assertEquals(listOf("Привет, как дела?"), b.agent.orders.map { it.text }); assertEquals(0, b.asked()) }
    @Test fun `con el micro silenciado, o si era su propia voz, no dice nada`() {
        val b = CallBench(); b.call.muted = true; b.engine.muteChanged(); b.final("Привет, как дела?"); b.wait(2000); assertEquals(0, b.asked())
        val c = CallBench(); c.say("Busca un vuelo a Roma."); c.agent.busy = false; c.engine.heard("r1", "Ya lo tengo mirado y sale a las ocho de la tarde.", true); c.until { c.speaking }; repeat(3) { c.final("Привет, как дела?"); c.wait(200) }; assertTrue(c.speaking); assertEquals(0, c.asked()); assertFalse(c.phoneListens)
    }
}
