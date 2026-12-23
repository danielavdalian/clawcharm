package app.clawcharm.calls.domain

import app.clawcharm.pets.domain.Mood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallEngineTest {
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
}
