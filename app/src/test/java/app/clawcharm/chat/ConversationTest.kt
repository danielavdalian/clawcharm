package app.clawcharm.chat

import app.clawcharm.FakeTimer
import app.clawcharm.FakeWires
import app.clawcharm.Pets
import app.clawcharm.agents.domain.Agent
import app.clawcharm.agents.domain.AgentBook
import app.clawcharm.agents.domain.AgentNotes
import app.clawcharm.pets.domain.Mood
import app.clawcharm.pets.domain.To
import app.clawcharm.shared.openclaw.Channel
import app.clawcharm.shared.openclaw.GwError
import app.clawcharm.shared.openclaw.LinkSettings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Qué entra en el chat y qué solo avisa, con los eventos tal como llegan de OpenClaw. */
class ConversationTest {
    private val pets = Pets()
    private val book = AgentBook(pets.settings, AgentNotes(pets.store)).also { it.arrived(listOf(Agent("main", "Marina", "")), "main", "") }
    private val told = ArrayList<Triple<String, String, Boolean>>()
    private val timer = FakeTimer(); private val net = FakeWires()
    private val channel = Channel(LinkSettings(pets.store), net, timer, { "Resumen" }, { "b" }, { talk.moved() }, { talk.fill() })
    private val talk: Conversation = Conversation(pets.settings, book, ChatSettings(pets.store) { false }, net, channel, timer, { false }, { it() }, {}, { from, text, mine -> told += Triple(from, text, mine) }).also {
        it.watcher = object : AgentWatcher {
            override fun mood(m: Mood) {}
            override fun heard(run: String, text: String, done: Boolean) {}
            override fun failed(why: String, mine: Boolean) {}
        }
    }
    private fun chat(from: String, run: String, seq: Int, state: String, text: String) = talk.event("chat", JSONObject().put("sessionKey", from).put("runId", run).put("seq", seq).put("state", state)
        .put("message", JSONObject().put("role", "assistant").put("content", text)))

    @Test fun `lo de este chat entra en él y avisa una vez, aunque llegue por dos conexiones`() {
        repeat(2) { chat("main", "r1", 1, "delta", "Ho") }
        assertTrue(told.isEmpty())
        repeat(2) { chat("main", "r1", 2, "final", "Hola") }
        assertEquals(listOf(Triple("main", "Hola", false)), told); assertEquals(listOf("Hola"), talk.messages.map { it.text }); assertTrue(talk.unread)
    }
    @Test fun `lo que hablas con tu agente en otro sitio ni entra en este chat ni avisa`() {
        val others = listOf("agent:main:telegram:direct:123", "agent:main:whatsapp:direct:+34", "agent:main:dashboard:abc", "agent:main:telegram:group:-1", "agent:main:cron:diario", "agent:otro:telegram:direct:1")
        for ((i, k) in others.withIndex()) { chat(k, "r$i", 1, "delta", "Ho"); chat(k, "r$i", 2, "final", "Hola"); final(k, "a$i", audio("a$i")) }
        assertTrue(told.isEmpty()); assertTrue(talk.messages.isEmpty()); assertFalse(talk.unread); assertFalse(talk.busy)
        // Tampoco con el canal puesto: la conversación de la web es otra.
        line(); talk.follow(); chat("agent:main:main", "w1", 1, "final", "Hola"); chat(others[0], "w2", 1, "final", "Hola"); assertTrue(told.isEmpty())
        chat(K, "w3", 1, "final", "Hola"); assertEquals(listOf(Triple(K, "Hola", false)), told)
    }
    @Test fun `callan las respuestas vacías`() { chat("main", "s1", 1, "final", "NO_REPLY"); chat("main", "s2", 1, "final", "HEARTBEAT_OK"); assertTrue(told.isEmpty()); assertTrue(talk.messages.isEmpty()) }

    private fun audio(id: String, ms: Int = 0) = JSONObject().put("type", "audio").put("artifactId", id).put("url", "/api/chat/media/outgoing/x/y/full").put("mimeType", "audio/mpeg").apply { if (ms > 0) put("durationMs", ms) }
    private fun final(from: String, run: String, vararg blocks: JSONObject) = talk.event("chat", JSONObject().put("sessionKey", from).put("runId", run).put("seq", 9).put("state", "final")
        .put("message", JSONObject().put("role", "assistant").put("content", JSONArray(blocks.toList()))))
    private fun words(s: String) = JSONObject().put("type", "text").put("text", s)

    @Test fun `una respuesta que es solo un audio se queda y avisa`() {
        chat("main", "r1", 1, "status", ""); final("main", "r1", words("Audio reply"), audio("a1", 65_000))
        val m = talk.messages.single(); assertEquals("", m.text); assertEquals("a1", m.clips.single().id); assertEquals(65_000L, m.clips.single().ms)
        assertEquals(1, told.size); assertTrue(told[0].second.endsWith("1:05")); assertTrue(talk.unread); assertFalse(talk.busy)
    }
    @Test fun `el texto que se estaba escribiendo recibe su audio`() {
        chat("main", "r1", 1, "delta", "Ho"); final("main", "r1", words("Hola"), audio("a1"), audio("a2"))
        val m = talk.messages.single(); assertEquals("Hola", m.text); assertEquals(listOf("a1", "a2"), m.clips.map { it.id }); assertEquals("Hola", told.single().second)
    }
    @Test fun `el historial enseña los audios de tu agente y no inventa los que no se pueden pedir`() {
        fun say(vararg b: JSONObject) = JSONObject().put("role", "assistant").put("content", JSONArray(b.toList()))
        val file = JSONObject().put("type", "attachment").put("attachment", JSONObject().put("kind", "audio").put("artifactId", "a2").put("url", "/x"))
        val local = JSONObject().put("type", "attachment").put("attachment", JSONObject().put("kind", "audio").put("url", "/home/x/voz.mp3"))
        val image = JSONObject().put("type", "image").put("artifactId", "i1")
        val r = History.read(JSONArray().put(say(words("Hola"), audio("a1"))).put(say(file)).put(say(words("Mira"), local, image)).put(say(image))).messages
        assertEquals(listOf("Hola", "", "Mira"), r.map { it.text }); assertEquals(listOf(listOf("a1"), listOf("a2"), emptyList()), r.map { m -> m.clips.map { it.id } })
    }

    private fun file(name: String, field: String = "url", type: String = "audio/ogg") = JSONObject().put(field, name).put("contentType", type).put("durationMs", 5761)
    private fun you(text: String, key: String, vararg files: JSONObject) = JSONObject().put("role", "user").put("content", text)
        .put("__openclaw", JSONObject().put("media", JSONArray(files.toList())).apply { if (key.isNotEmpty()) put("idempotencyKey", key) })
    private fun read(vararg m: JSONObject) = History.read(JSONArray(m.toList())).messages

    @Test fun `un audio tuyo se puede volver a pedir y conserva el nombre con el que salió`() {
        val m = read(you("", "k1:user", file("media://inbound/nota---1.ogg"))).single(); val c = m.clips.single()
        assertTrue(m.mine); assertEquals("", m.text); assertEquals(Clip.sent("k1"), c.id); assertEquals("media://inbound/nota---1.ogg", c.at); assertEquals(5761L, c.ms); assertTrue(c.mine)
        // De otro chat puede venir sin nombre de envío, o con más de uno.
        assertEquals(1, read(you("", "", file("media://inbound/x.ogg", "path"))).single().clips.size)
        assertEquals(2, read(you("Dos", "k2:user", file("media://inbound/a.ogg"), file("media://inbound/b.ogg"))).single().clips.map { it.id }.toSet().size)
    }
    @Test fun `de lo tuyo solo se piden audios guardados en tu OpenClaw`() {
        assertTrue(read(you("Mira", "k1:user", file("media://inbound/foto.jpg", type = "image/jpeg"))).single().clips.isEmpty())
        val m = read(you("", "k2:user", file("/home/x/nota.ogg", "path"))).single(); assertTrue(m.clips.isEmpty()); assertTrue(m.text.endsWith("0:05"))
    }
    @Test fun `el audio y lo que ha entendido tu OpenClaw son un solo mensaje, y se puede escuchar`() {
        val heard = "[Audio]\nTranscript:\nHola"
        for (l in listOf(read(you("", "k1:user", file("media://inbound/a.ogg")), you(heard, "k3")), read(you("", "k1:user", file("media://inbound/a.ogg")), you(heard, "k3", file("media://inbound/a.ogg"))))) {
            val m = l.single(); assertTrue(m.text.endsWith("Hola")); assertEquals("media://inbound/a.ogg", m.clips.single().at) }
        // Dos audios seguidos no se confunden.
        assertEquals(2, read(you("", "k1:user", file("media://inbound/a.ogg")), you(heard, "k3", file("media://inbound/b.ogg"))).size)
    }

    // ---- Por el canal ----
    private val K = "agent:main:clawcharm:direct:owner"
    /** Ya apuntado y con las dos conexiones abiertas. */
    private fun line() { LinkSettings(pets.store).setChannel("agent:{agent}:clawcharm:direct:owner", "main"); net.owner.answers["clawcharm.send"] = { JSONObject().put("runId", it.getString("idempotencyKey")).put("sessionKey", K) }
        talk.linked(net.owner); talk.linked(net.limited); assertEquals(K, talk.key) }
    private fun card(id: String, vararg l: String, own: Boolean = true) = JSONObject().put("id", id).put("sessionKey", K).put("at", 5L).put("text", "¿Sigo?").put("own", own)
        .put("blocks", JSONArray().put(JSONObject().put("type", "buttons").put("buttons", JSONArray(l.mapIndexed { i, s -> JSONObject().put("n", i).put("label", s) }))))

    @Test fun `por el canal se escribe con su método, y cada mascota con su agente`() {
        line(); talk.send("Hola"); val p = net.owner.last("clawcharm.send").params
        assertEquals("Hola", p.getString("message")); assertEquals("main", p.getString("agentId")); assertEquals(3, p.length()); assertTrue(net.owner.all("chat.send").isEmpty())
        assertEquals(p.getString("idempotencyKey"), talk.run); assertTrue(talk.isMine(talk.run!!))
        pets.settings.setAgent("luna"); talk.follow(); assertEquals("agent:luna:clawcharm:direct:owner", talk.key); talk.send("Hola"); assertEquals("luna", net.owner.last("clawcharm.send").params.getString("agentId"))
    }
    @Test fun `sin el canal se escribe como siempre`() {
        talk.linked(net.owner); assertEquals("agent:main:main", talk.key); talk.send("Hola"); assertEquals("agent:main:main", net.owner.last("chat.send").params.getString("sessionKey")); assertTrue(net.owner.all("clawcharm.send").isEmpty()); assertTrue(net.owner.all("clawcharm.outbox").isEmpty())
    }
    @Test fun `la conexión sin huella solo pide el resumen, sin mandar texto`() {
        line(); talk.summary {}; val a = net.limited.last("clawcharm.summary"); assertEquals(setOf("agentId", "idempotencyKey"), a.params.keys().asSequence().toSet())
        a.cb(null, GwError("FORBIDDEN", "no", null, null)); timer.run(300_000); assertTrue(net.limited.all("chat.send").isEmpty()); assertTrue(net.owner.all("chat.send").isEmpty()); assertTrue(talk.messages.last().local)
    }
    @Test fun `si el canal falla no se escribe como la web, y lo que se repite lleva la misma clave`() {
        line(); net.owner.answers.remove("clawcharm.send"); talk.send("Hola")
        net.owner.last("clawcharm.send").cb(null, GwError("INVALID_REQUEST", "unknown method: clawcharm.send", null, null)); timer.run(5000); net.owner.last("clawcharm.send").cb(null, GwError("TIMEOUT", "", null, null)); timer.run(5000); net.owner.last("clawcharm.send").cb(null, GwError("CLOSED", "", null, null)); timer.run(5000)
        assertEquals(4, net.owner.all("clawcharm.send").size); assertEquals(1, net.owner.all("clawcharm.send").map { it.params.getString("idempotencyKey") }.toSet().size)
        net.owner.last("clawcharm.send").cb(null, GwError("FORBIDDEN", "no", null, null)); timer.run(60_000); assertEquals(4, net.owner.all("clawcharm.send").size); assertTrue(net.owner.all("chat.send").isEmpty()); assertFalse(talk.sending)
    }
    @Test fun `un mensaje enviado mientras OpenClaw arranca espera a que esté listo`() {
        line(); val ok = net.owner.answers.getValue("clawcharm.send"); net.owner.answers["clawcharm.send"] = { GwError("UNAVAILABLE", "unavailable during gateway startup", JSONObject().put("reason", "startup-sidecars"), 500) }
        talk.send("Hola"); timer.run(35_000); assertTrue(talk.sending); assertTrue(talk.messages.none { it.local }); net.owner.answers["clawcharm.send"] = ok; timer.run(5000)
        assertFalse(talk.sending); assertTrue(talk.messages.none { it.local }); assertEquals(1, net.owner.all("clawcharm.send").map { it.params.getString("idempotencyKey") }.toSet().size); assertTrue(net.owner.all("chat.send").isEmpty())
    }
    @Test fun `si desinstalas el complemento, lo dice, y lo siguiente va como la web`() {
        line(); val gone = GwError("INVALID_REQUEST", "unknown method", null, null); net.owner.answers["clawcharm.send"] = { gone }; net.owner.answers[Channel.WHO] = { gone }
        talk.send("Hola"); timer.run(120_000); assertTrue(net.owner.all("chat.send").isEmpty()); assertEquals("agent:main:main", talk.key); assertFalse(talk.sending); assertTrue(talk.messages.last().local); assertTrue(talk.error.isNotEmpty())
        assertEquals(listOf("Hola"), talk.messages.filter { it.mine }.map { it.text })
        talk.send("Otra"); assertEquals("Otra", net.owner.last("chat.send").params.getString("message")); assertEquals("agent:main:main", net.owner.last("chat.send").params.getString("sessionKey"))
    }
    @Test fun `la respuesta a un mensaje en cola se ve y se avisa una vez, llegue antes el texto o lo del canal`() {
        fun part(id: String, run: String) = JSONObject().put("id", id).put("sessionKey", K).put("at", 5L).put("text", "Hola").put("runId", run)
        line(); chat(K, "r1", 1, "delta", "Ho"); chat(K, "r1", 2, "final", "Hola"); talk.told(part("a", "r1")); assertEquals("Hola", talk.messages.single().text); assertEquals(1, told.size)
        chat(K, "r2", 1, "delta", "Ho"); talk.told(part("b", "r2")); chat(K, "r2", 2, "final", "Hola"); assertEquals(listOf("Hola", "Hola"), talk.messages.map { it.text }); assertEquals(2, told.size)
        talk.told(part("c", "r3")); chat(K, "r3", 1, "delta", "Ho"); chat(K, "r3", 2, "final", "Hola"); assertEquals(3, talk.messages.size); assertEquals("Hola", talk.messages.last().text)
    }
    @Test fun `las llamadas siguen en la misma conversación`() {
        line(); talk.send("Hola", voice = true); val p = net.owner.last("chat.send").params; assertEquals(K, p.getString("sessionKey")); assertTrue(p.getBoolean("useTalkSettings"))
    }
    @Test fun `las dos conexiones piden que se les cuente lo del canal, y solo la de propietario lo de siempre`() {
        fun subs(w: app.clawcharm.FakeWire) = w.all("sessions.messages.subscribe").map { it.params.getString("key") }
        talk.linked(net.limited); talk.linked(net.owner); assertTrue(subs(net.limited).isEmpty()); assertEquals(listOf("agent:main:main"), subs(net.owner))
        line(); assertEquals(listOf(K), subs(net.limited)); LinkSettings(pets.store).setChannel("", ""); talk.follow(); assertEquals(K, net.limited.last("sessions.messages.unsubscribe").params.getString("key")); assertEquals(1, subs(net.limited).size)
    }
    @Test fun `un mensaje con botones entra una vez, avisa y se contesta una sola vez`() {
        line(); repeat(2) { talk.told(card("m1", "Sí", "No")) }; assertEquals(1, talk.messages.size); assertEquals(listOf(Triple(K, "¿Sigo?", false)), told); assertTrue(talk.unread)
        val k = talk.messages.single().kept.single(); val b = k.blocks[0].buttons; talk.press(k, b[0]); talk.press(k, b[0]); talk.press(k, b[1]); assertEquals(1, net.owner.all("clawcharm.press").size); assertEquals(0, talk.chosen(k)); assertTrue(talk.sendingAsOwner)
        // Se corta la red: se repite con la misma clave.
        net.owner.last("clawcharm.press").cb(null, GwError("CLOSED", "", null, null)); timer.run(3000); assertEquals(2, net.owner.all("clawcharm.press").size); assertEquals(1, net.owner.all("clawcharm.press").map { it.params.getString("idempotencyKey") }.toSet().size)
        net.owner.last("clawcharm.press").cb(JSONObject().put("runId", "press:m1").put("answer", JSONObject().put("n", 0).put("label", "Sí")), null)
        assertEquals("Sí", k.answer!!.label); assertEquals("press:m1", talk.run); talk.press(k, b[1]); assertEquals(2, net.owner.all("clawcharm.press").size); assertTrue(net.limited.all("clawcharm.press").isEmpty())
    }
    @Test fun `contestado desde otro móvil, aquí también queda contestado`() {
        line(); talk.told(card("m1", "Sí", "No")); talk.told(JSONObject().put("id", "m1").put("sessionKey", K).put("answer", JSONObject().put("n", 1).put("label", "No"))); val k = talk.messages.single().kept.single(); assertEquals(1, talk.chosen(k)); talk.press(k, k.blocks[0].buttons[0]); assertTrue(net.owner.all("clawcharm.press").isEmpty())
    }
    @Test fun `si la respuesta no llega se puede volver a pulsar`() {
        line(); talk.told(card("m1", "Sí")); val k = talk.messages.single().kept.single(); talk.press(k, k.blocks[0].buttons[0]); net.owner.last("clawcharm.press").cb(null, GwError("UNAVAILABLE", "x", null, null)); assertEquals(null, talk.chosen(k)); assertFalse(talk.sending); talk.press(k, k.blocks[0].buttons[0]); assertEquals(2, net.owner.all("clawcharm.press").size)
    }
    @Test fun `una orden contesta y no deja a tu agente pensando`() {
        line(); talk.send("/status"); val run = talk.run!!; talk.told(JSONObject().put("id", "s1").put("sessionKey", K).put("at", 5L).put("text", "Todo bien").put("runId", run).put("said", "/status")); talk.told(JSONObject().put("runId", run).put("sessionKey", K).put("settled", true)); timer.run(2000)
        assertEquals(listOf("/status", "Todo bien"), talk.messages.map { it.text }); assertFalse(talk.busy)
        // Aunque lo cuente antes de confirmar que ha llegado.
        net.owner.answers.remove("clawcharm.send"); talk.send("/think high"); val a = net.owner.last("clawcharm.send"); val r = a.params.getString("idempotencyKey"); talk.told(JSONObject().put("runId", r).put("sessionKey", K).put("settled", true)); a.cb(JSONObject().put("runId", r).put("sessionKey", K), null); timer.run(2000); assertFalse(talk.busy)
    }
    @Test fun `la voz de una respuesta se une a ella y no avisa dos veces`() {
        line(); val voice = JSONObject().put("id", "v1").put("sessionKey", K).put("at", 5L).put("text", "Hola").put("runId", "r1").put("files", JSONArray().put(JSONObject().put("id", "f1").put("name", "voz.mp3").put("kind", "audio")))
        chat(K, "r1", 1, "delta", "Ho"); talk.told(voice); chat(K, "r1", 2, "final", "Hola"); val m = talk.messages.single(); assertEquals("Hola", m.text); assertEquals("f1", m.sounds.single().file); assertEquals(1, told.size)
    }
    @Test fun `un mensaje de otro de tus agentes avisa sin entrar en este chat`() {
        line(); talk.told(card("m1", "Sí").put("sessionKey", "agent:luna:clawcharm:direct:owner")); assertEquals("agent:luna:clawcharm:direct:owner", told.single().first); assertTrue(talk.messages.isEmpty())
    }
    @Test fun `al abrir el chat, los botones siguen ahí`() {
        line(); net.owner.answers["clawcharm.outbox"] = { JSONObject().put("messages", JSONArray().put(card("m1", "Sí", "No").put("answer", JSONObject().put("n", 1).put("label", "No")))) }
        net.owner.answers["chat.history"] = { JSONObject().put("messages", JSONArray().put(JSONObject().put("role", "assistant").put("provider", "openclaw").put("model", "delivery-mirror").put("content", "¿Sigo?").put("timestamp", 40L))) }
        talk.loadHistory(); val k = talk.messages.single().kept.single(); assertEquals(1, talk.chosen(k)); assertEquals("¿Sigo?", talk.messages.single().text)
    }
    @Test fun `solo se sabe que el chat está vacío cuando llega el historial`() {
        line(); assertFalse(talk.loaded)
        net.owner.answers["clawcharm.outbox"] = { JSONObject().put("messages", JSONArray()) }
        // Si se corta, se vuelve a pedir al conectar: todavía no se sabe nada.
        net.owner.answers["chat.history"] = { GwError("CLOSED", "sin conexión", null, null) }; talk.loadHistory(); assertFalse(talk.loaded)
        net.owner.answers["chat.history"] = { JSONObject().put("messages", JSONArray()) }; talk.loadHistory(); assertTrue(talk.loaded); assertTrue(talk.messages.isEmpty())
        // Con otro agente, la conversación es otra.
        pets.settings.setAgent("luna", To.HERE); net.owner.answers.remove("chat.history"); talk.follow(); assertFalse(talk.loaded)
        // Un OpenClaw que no sabe contestar no deja el chat abriéndose para siempre.
        net.owner.answers["chat.history"] = { GwError("INVALID_REQUEST", "no", null, null) }; talk.loadHistory(); assertTrue(talk.loaded)
    }

    // ---- Lo que solo se oye ----
    private val aloud = "[[tts:text]]¡Hola, Ana! ¿Qué necesitas?[[/tts:text]]"
    /** Lo que guarda OpenClaw: lo tuyo, con el nombre con el que salió, y lo de tu agente. */
    private fun stored(vararg rows: JSONObject) { net.owner.answers["chat.history"] = { JSONObject().put("messages", JSONArray(rows.toList())) }; net.owner.answers["clawcharm.outbox"] = { JSONObject().put("messages", JSONArray()) } }
    private fun yours(text: String, id: String, at: Long) = JSONObject().put("role", "user").put("content", text).put("timestamp", at).put("__openclaw", JSONObject().put("transport", JSONObject().put("messageId", id)))
    private fun theirs(at: Long, vararg b: JSONObject) = JSONObject().put("role", "assistant").put("content", JSONArray(b.toList())).put("timestamp", at)
    /** El audio que OpenClaw añade después. De qué respuesta es solo lo dice su clave. */
    private fun voiced(at: Long, run: String, id: String) = theirs(at, audio(id)).put("__openclaw", JSONObject().put("idempotencyKey", "$run:assistant-media:1"))
    private fun delta(run: String, seq: Int, more: String, whole: String? = null) = talk.event("chat", JSONObject().put("sessionKey", K).put("runId", run).put("seq", seq).put("state", "delta").put("deltaText", more).apply { if (whole != null) put("message", JSONObject().put("role", "assistant").put("content", whole)) })
    private fun texts() = talk.messages.map { it.text }
    /** Mandas un mensaje y tu agente contesta solo con la voz. */
    private fun asked(text: String, id: String, run: String) {
        net.owner.answers["clawcharm.send"] = { JSONObject().put("runId", run) }; talk.send(text, id = id)
        delta(run, 1, "[[tts:te", "[[tts:te"); delta(run, 2, "xt]]¡Hola, Ana!"); assertEquals(text, texts().last()); delta(run, 3, " ¿Qué necesitas?[[/tts:text]]"); assertEquals(text, texts().last()); assertTrue(talk.busy)
        chat(K, run, 4, "final", aloud); assertFalse(talk.busy)
    }

    @Test fun `una respuesta que solo se oye no enseña sus marcas, y espera a su audio`() {
        line(); stored(); talk.follow(); talk.open = true; asked("Hola", "m1", "r1")
        assertEquals(listOf("Hola", "Preparando el audio"), texts()); assertTrue(talk.messages.last().waiting); assertTrue(talk.recent(9).none { it.waiting }); assertEquals(1, told.size); assertFalse("tts" in told[0].second || "Ana" in told[0].second)
        // Al principio OpenClaw solo guarda lo tuyo.
        stored(yours("Hola", "m1", 10)); talk.loadHistory(); assertEquals(listOf("Hola", "Preparando el audio"), texts())
        stored(yours("Hola", "m1", 10), voiced(20, "r1", "a1")); talk.loadHistory(); assertEquals(listOf("Hola", ""), texts()); assertEquals("a1", talk.messages.last().clips.single().id)
        timer.run(60_000); assertEquals(listOf("Hola", ""), texts())
    }
    @Test fun `por el canal, el audio se pone donde se esperaba`() {
        line(); stored(); talk.follow(); talk.open = true; asked("Hola", "m1", "r1")
        val k = JSONObject().put("id", "k1").put("sessionKey", K).put("at", 20L).put("text", "").put("runId", "r1").put("files", JSONArray().put(JSONObject().put("id", "f1").put("name", "voz.mp3").put("kind", "audio").put("mime", "audio/mpeg").put("size", 9)))
        talk.told(k); assertEquals(listOf("Hola", ""), texts()); assertEquals(1, talk.messages.last().sounds.size); assertFalse(talk.messages.last().waiting); assertEquals(1, told.size)
        stored(yours("Hola", "m1", 10)); net.owner.answers["clawcharm.outbox"] = { JSONObject().put("messages", JSONArray().put(k)) }; talk.loadHistory(); timer.run(60_000); assertEquals(listOf("Hola", ""), texts())
    }
    @Test fun `si su audio no llega, se lee lo que decía, y se queda en su sitio`() {
        line(); stored(); talk.follow(); talk.open = true; asked("Hola", "m1", "r1"); stored(yours("Hola", "m1", 10)); talk.loadHistory()
        timer.run(20_000); assertEquals(listOf("Hola", "¡Hola, Ana! ¿Qué necesitas?"), texts()); assertFalse(talk.messages.last().waiting)
        // El audio de otra respuesta no es el suyo.
        stored(yours("Hola", "m1", 10), yours("Otra", "m2", 30), voiced(40, "r2", "a2")); talk.loadHistory(); assertEquals(listOf("Hola", "¡Hola, Ana! ¿Qué necesitas?", "Otra", ""), texts())
        stored(yours("Otra", "m2", 30)); talk.loadHistory(); assertEquals(listOf("Otra"), texts())
    }
    @Test fun `lo que pides desde otro sitio también espera, detrás de tu mensaje`() {
        line(); stored(yours("Antes", "m0", 1), theirs(2, words("Buenas"))); talk.loadHistory(); chat(K, "r1", 1, "final", aloud); assertEquals(listOf("Antes", "Buenas", "Preparando el audio"), texts())
        val web = JSONObject().put("role", "user").put("content", "Desde la web").put("timestamp", 10L); val old = arrayOf(yours("Antes", "m0", 1), theirs(2, words("Buenas")), web)
        stored(*old); timer.run(1000); assertEquals(listOf("Antes", "Buenas", "Desde la web", "Preparando el audio"), texts())
        stored(*old, yours("Otra", "m2", 30)); talk.loadHistory(); assertEquals(listOf("Antes", "Buenas", "Desde la web", "Preparando el audio", "Otra"), texts())
        stored(*old, voiced(20, "r1", "a1"), yours("Otra", "m2", 30)); talk.loadHistory(); assertEquals(listOf("Antes", "Buenas", "Desde la web", "", "Otra"), texts())
        // «Otra» se quedó sin respuesta: lo siguiente que pides fuera no contesta a ella.
        chat(K, "r3", 1, "final", aloud); stored(*old, voiced(20, "r1", "a1"), yours("Otra", "m2", 30), JSONObject().put("role", "user").put("content", "Y otra").put("timestamp", 50L)); timer.run(1000)
        assertEquals(listOf("Antes", "Buenas", "Desde la web", "", "Otra", "Y otra", "Preparando el audio"), texts())
    }
    @Test fun `la respuesta hablada a tu nota de voz espera, aunque tu nota se guarde en dos mensajes`() {
        fun note() = JSONObject().put("role", "user").put("content", "").put("timestamp", 10L).put("__openclaw", JSONObject().put("idempotencyKey", talk.messages.first { it.mine }.id + ":user").put("media", JSONArray().put(file("media://inbound/a.ogg"))))
        val heard = JSONObject().put("role", "user").put("content", "[Audio]\nTranscript:\nHola").put("timestamp", 12L).put("__openclaw", JSONObject().put("idempotencyKey", "otra"))
        line(); stored(); talk.follow(); talk.open = true; net.owner.answers["clawcharm.send"] = { JSONObject().put("runId", "r1") }; talk.sendNote(ByteArray(9), 1500); chat(K, "r1", 1, "final", aloud); assertEquals("Preparando el audio", texts().last())
        val file = note(); stored(file); talk.loadHistory(); assertEquals("Preparando el audio", texts().last()); assertEquals(2, talk.messages.size)
        stored(file, heard); talk.loadHistory(); assertEquals("Preparando el audio", texts().last()); assertEquals(2, talk.messages.size)
        timer.run(20_000); talk.loadHistory(); assertEquals("¡Hola, Ana! ¿Qué necesitas?", texts().last())
        stored(file, heard, voiced(20, "r1", "a1")); talk.loadHistory(); assertEquals(2, talk.messages.size); assertEquals("a1", talk.messages.last().clips.single().id)
    }
    @Test fun `con la voz apagada, OpenClaw dice que no hay respuesta, pero se lee`() {
        line(); stored(); talk.follow(); talk.open = true; asked("Hola", "m1", "r1")
        repeat(2) { talk.event("chat", JSONObject().put("sessionKey", K).put("runId", "r1").put("seq", 1).put("state", "final").put("message", theirs(20, words("No answer was returned. Ask again if you still need one.").put("openclawStatusNotice", true)))) }
        assertFalse(talk.messages.last().waiting); assertEquals(listOf("Hola", "¡Hola, Ana! ¿Qué necesitas?"), texts()); assertEquals(1, told.size)
    }
    @Test fun `de lo que además se lee solo se ve eso, y luego trae su audio`() {
        line(); stored(); talk.follow(); talk.open = true; delta("r1", 1, "Aquí va.", "Aquí va."); delta("r1", 2, "\n[[tts:text]]Lo leo"); assertEquals(listOf("Aquí va."), texts())
        chat(K, "r1", 3, "final", "Aquí va.\n[[tts:text]]Lo leo.[[/tts:text]]"); assertEquals(listOf("Aquí va."), texts()); assertEquals("Aquí va.", told.single().second)
        stored(theirs(20, words("Aquí va."), audio("a1"))); talk.loadHistory(); assertEquals("a1", talk.messages.single().clips.single().id); assertEquals("Aquí va.", texts().single())
    }
    @Test fun `una que manda por su cuenta también espera a su audio`() {
        line(); stored(theirs(5, words("Buenas"))); talk.loadHistory(); chat(K, "r1", 1, "final", aloud); assertEquals(listOf("Buenas", "Preparando el audio"), texts())
        talk.loadHistory(); assertEquals(listOf("Buenas", "Preparando el audio"), texts())
        stored(theirs(5, words("Buenas")), voiced(20, "r1", "a1")); talk.loadHistory(); assertEquals(listOf("Buenas", ""), texts())
    }

    // ---- Lo de antes ----
    /** Una conversación entera como la guarda OpenClaw: [windows], cada una de las que ha habido, y [kept], cuántos mensajes conserva al empezar otra. Solo enseña la última, salvo que se le diga junto a qué mensaje de otra: entonces va sin lo que conservó, y con la marca al final. */
    private inner class Server(private val windows: List<List<String>>, private val kept: Int, private val hidden: Set<String> = emptySet(), private val size: Int = 40) {
        private fun row(id: String) = JSONObject().put("role", if (id[0] == 'u') "user" else "assistant").put("content", "di $id").put("timestamp", id.drop(1).toLong() * 100_000).put("__openclaw", JSONObject().put("id", id))
        private fun mark(w: Int) = JSONObject().put("role", "system").put("timestamp", windows[w].firstOrNull()?.drop(1)?.toLong()?.times(100_000)?.minus(1) ?: 9_999_999_999).put("__openclaw", JSONObject().put("id", "reset$w").put("kind", "reset"))
        private fun own(w: Int) = windows[w].filter { it !in hidden }.map(::row)
        private fun shown(w: Int) = if (w < windows.size - 1) own(w) + mark(w + 1) else if (w == 0) own(w) else windows[w - 1].takeLast(kept).filter { it !in hidden }.map(::row) + mark(w) + own(w)
        private fun page(l: List<JSONObject>, end: Int, w: Int) = JSONObject().put("messages", JSONArray(l.subList(maxOf(0, end - size), end))).apply { if (end > size) put("olderCursor", "$w/${end - size}") }
        var broken = false
        init {
            net.owner.answers["clawcharm.outbox"] = { JSONObject().put("messages", JSONArray()) }
            net.owner.answers["clawcharm.who"] = { JSONObject().put("role", "owner").put("owner", true).put("session", "agent:{agent}:clawcharm:direct:owner").put("agent", "main").put("earlier", true) }
            net.owner.answers["clawcharm.earlier"] = { p -> val all = windows.flatten(); assertEquals("main", p.getString("agentId")); val i = if (p.has("before")) all.indexOf(p.getString("before")) else all.size
                if (broken) GwError("UNAVAILABLE", "no", null, null) else if (i <= 0) JSONObject() else JSONObject().put("sessionId", "s").put("messageId", all[i - 1]) }
            net.owner.answers["chat.history"] = { p -> val last = windows.size - 1
                if (p.has("cursor")) p.getString("cursor").split('/').let { (w, e) -> page(shown(w.toInt()), e.toInt(), w.toInt()) }
                else if (p.has("messageId")) { assertEquals("s", p.getString("sessionId")); val id = p.getString("messageId"); val w = windows.indexOfFirst { id in it }; val l = shown(w); val i = l.indexOfFirst { Past.name(it) == id }; if (i < 0) JSONObject().put("messages", JSONArray()) else page(l, minOf(l.size, i + 3), w) }
                else shown(last).let { page(it, it.size, last) } }
        }
        fun open() { line(); channel.linked(net.owner, true); talk.loadHistory() }
    }
    private fun ids(from: Int, to: Int) = (from..to).map { (if (it % 2 == 1) "u" else "a") + it }
    private val texts get() = talk.messages.map { it.text.removePrefix("di ") }
    private fun climb(): Int { var n = 0; while (talk.flows && n < 50) { talk.older(); n++ }; return n }

    @Test fun `al subir sale todo lo hablado, una vez cada cosa y en orden`() {
        Server(listOf(ids(1, 90), ids(91, 94), ids(95, 96), ids(97, 160), ids(161, 162)), 6).open()
        // Nada más abrir ya hay bastante para que no parezca vacío, sin enseñarlo a medias.
        assertTrue(talk.loaded); assertTrue("$texts", texts.size >= 16); assertTrue(talk.flows); assertEquals("a162", texts.last())
        climb(); assertEquals(ids(1, 162), texts); assertFalse(talk.more); assertFalse(talk.digging); assertFalse(talk.stuck)
        assertEquals(listOf("u91", "u95", "u97", "u161"), talk.messages.filter { it.begins }.map { it.text.removePrefix("di ") })
        // Llega algo nuevo: lo leído sigue ahí, y no se vuelve a preguntar si hay más.
        val n = net.owner.all("clawcharm.earlier").size; talk.loadHistory(); assertEquals(ids(1, 162), texts); assertFalse(talk.more); assertEquals(n, net.owner.all("clawcharm.earlier").size)
    }
    @Test fun `un mensaje que OpenClaw no enseña no corta el camino`() {
        Server(listOf(ids(1, 30), ids(31, 40), ids(41, 42)), 3, hidden = setOf("a40", "u39", "a30")).open(); climb(); assertEquals(ids(1, 42) - setOf("a40", "u39", "a30"), texts)
    }
    @Test fun `si se corta al subir no insiste solo, y al pedirlo sigue`() {
        val s = Server(listOf(ids(1, 60), ids(61, 90)), 6); s.open(); s.broken = true; climb(); assertTrue(talk.more); assertFalse(talk.flows); assertFalse(talk.digging); val had = texts
        s.broken = false; talk.older(); assertTrue(texts.size > had.size); climb(); assertEquals(ids(1, 90), texts)
    }
    @Test fun `lo que está llegando no se pierde al traer lo de antes`() {
        Server(listOf(ids(1, 60), ids(61, 100)), 6).open(); chat(K, "r1", 1, "delta", "Voy"); climb(); assertEquals(ids(1, 100) + "Voy", texts)
        chat(K, "r1", 2, "delta", "Voy ya"); assertEquals("Voy ya", talk.messages.last().text); chat(K, "r1", 3, "final", "Voy ya."); assertEquals("Voy ya.", talk.messages.last().text); assertEquals(101, talk.messages.size)
    }
    @Test fun `si has empezado de cero, el chat sigue limpio hasta que lo pidas`() {
        Server(listOf(ids(1, 20), emptyList()), 0).open(); assertTrue(talk.loaded); assertEquals(emptyList<String>(), texts); assertTrue(talk.more); assertFalse(talk.flows)
        talk.older(); assertEquals(ids(1, 20), texts); climb(); assertEquals(ids(1, 20), texts); assertFalse(talk.more)
    }
    @Test fun `sin nada antes no se ofrece`() { Server(listOf(emptyList()), 0).open(); assertTrue(talk.loaded); assertFalse(talk.more); assertFalse(talk.stuck) }
    @Test fun `con un complemento de antes se sube hasta donde se puede, y se dice`() {
        val s = Server(listOf(ids(1, 60), ids(61, 160)), 6); val who = net.owner.answers.getValue("clawcharm.who"); net.owner.answers["clawcharm.who"] = { p -> (who(p) as JSONObject).also { it.remove("earlier") } }
        s.open(); climb(); assertEquals(ids(55, 160), texts); assertFalse(talk.more); assertTrue(talk.stuck); assertTrue(net.owner.all("clawcharm.earlier").isEmpty())
    }
    @Test fun `al cerrar el chat se queda con lo último, y al volver se puede subir otra vez`() {
        Server(listOf(ids(1, 150), ids(151, 200)), 6).open(); talk.open = true; climb(); assertEquals(200, texts.size)
        talk.open = false; talk.open = true; assertTrue(texts.size in 40..100); assertEquals("a200", texts.last()); climb(); assertEquals(ids(1, 200), texts)
    }
    @Test fun `lo de antes trae sus botones y fotos`() {
        Server(listOf(ids(1, 40), ids(41, 60)), 6); var since = -1L; val old = card("k1", "Sí").put("at", 500_500L).put("text", "¿Riego?")
        net.owner.answers["clawcharm.outbox"] = { p -> since = p.optLong("since", -1); JSONObject().put("messages", if (since in 0..500_500) JSONArray().put(old) else JSONArray()) }
        line(); channel.linked(net.owner, true); talk.loadHistory(); climb(); assertEquals(40_000L, since); assertEquals("k1", talk.messages.single { it.kept.isNotEmpty() }.kept.single().id); assertEquals(5, talk.messages.indexOfFirst { it.kept.isNotEmpty() })
    }
    @Test fun `si empiezas de cero mientras se lee lo de antes, no se mezcla`() {
        Server(listOf(ids(1, 60), ids(61, 90)), 6).open(); val go = net.owner.answers.getValue("chat.history"); net.owner.answers.remove("chat.history"); talk.older(); assertTrue(talk.digging); val late = net.owner.last("chat.history")
        net.owner.answers["chat.history"] = { JSONObject().put("messages", JSONArray().put(JSONObject().put("role", "system").put("timestamp", 9_500_000L).put("__openclaw", JSONObject().put("id", "nueva").put("kind", "reset")))) }
        talk.loadHistory(); assertFalse(talk.digging); assertEquals(emptyList<String>(), texts); late.cb(go(late.params) as JSONObject, null); assertEquals(emptyList<String>(), texts); assertTrue(talk.more); assertFalse(talk.flows)
    }
    @Test fun `al cambiar de agente no se mezcla lo de uno con lo de otro`() {
        Server(listOf(ids(1, 60), ids(61, 90)), 6).open(); val go = net.owner.answers.remove("chat.history")!!; talk.older(); assertTrue(talk.digging); val late = net.owner.last("chat.history")
        pets.settings.setAgent("luna", To.HERE); talk.follow(); assertFalse(talk.digging); late.cb(go(late.params) as JSONObject, null); assertTrue(talk.messages.isEmpty())
    }
    @Test fun `un archivo llega a trozos`() {
        line(); val all = ByteArray(1000) { it.toByte() }; net.owner.answers["clawcharm.file"] = { p -> val o = p.getInt("offset"); JSONObject().put("size", all.size).put("data", java.util.Base64.getEncoder().encodeToString(all.copyOfRange(o, minOf(o + 300, all.size)))) }
        var got: ByteArray? = null; talk.fetch(Clip(Clip.kept("f1"), 0)) { b, _ -> got = b }; assertTrue(all.contentEquals(got)); assertEquals(4, net.owner.all("clawcharm.file").size)
    }

    @Test fun `la ruta de un archivo que acompaña a la respuesta no se ve, tampoco mientras llega`() {
        line(); chat(K, "m1", 1, "delta", "Aquí va\nMEDIA:./informe.txt"); assertEquals("Aquí va", talk.messages.single().text)
        chat(K, "m1", 2, "final", "Aquí va\nMEDIA:./informe.txt"); assertEquals("Aquí va", talk.messages.single().text); assertEquals("Aquí va", told.single().second)
    }

    // ---- Tus archivos ----
    private val nota = Picked("lista ñ.txt", "text/plain", ByteArray(900_000) { (it % 251).toByte() })
    private val foto = Picked("foto.jpg", "image/jpeg", ByteArray(10) { 7 })
    /** Un canal que los recibe a trozos, como el de verdad: dice cuánto tiene y no se salta nada. */
    private fun upload(): Map<String, java.io.ByteArrayOutputStream> {
        val got = LinkedHashMap<String, java.io.ByteArrayOutputStream>(); net.owner.answers["clawcharm.who"] = { JSONObject().put("role", "owner").put("owner", true).put("session", "agent:{agent}:clawcharm:direct:owner").put("agent", "main").put("uploads", JSONObject().put("files", 10).put("file", 25_000_000L).put("all", 50_000_000L)) }
        net.owner.answers["clawcharm.upload"] = { p -> val o = got.getOrPut(p.getString("id")) { java.io.ByteArrayOutputStream() }; if (p.getInt("offset") == o.size()) o.write(java.util.Base64.getDecoder().decode(p.getString("data"))); JSONObject().put("got", o.size()) }
        line(); channel.linked(net.owner, true); return got
    }
    private fun sent() = net.owner.last("clawcharm.send").params.getJSONArray("attachments").let { l -> (0 until l.length()).map(l::getJSONObject) }

    @Test fun `los archivos suben a trozos y el mensaje solo dice cuáles son`() {
        val got = upload(); assertTrue(talk.room.parts); talk.send("Mira", files = listOf(nota, foto), id = "envio-01")
        assertEquals(listOf("envio-01-0", "envio-01-1"), got.keys.toList()); assertTrue(nota.bytes.contentEquals(got.getValue("envio-01-0").toByteArray())); assertTrue(net.owner.all("clawcharm.upload").size >= 4)
        assertEquals(listOf("envio-01-0", "envio-01-1"), sent().map { it.getString("upload") }); assertEquals(listOf("file", "image"), sent().map { it.getString("type") }); assertFalse(sent().any { it.has("content") }); assertEquals("lista ñ.txt", sent()[0].getString("fileName"))
        val l = talk.messages.single().kept.single().files; assertEquals(listOf("file", "image"), l.map { it.kind }); assertTrue(l.all { it.mine }); assertNull(talk.uploading); assertFalse(talk.sending)
        // Recién mandado, el móvil todavía lo tiene: no hace falta que tu OpenClaw lo haya guardado.
        var b: ByteArray? = null; val n = net.owner.all("chat.history").size; talk.fetchFile(l[0]) { r, _ -> b = r }; assertTrue(nota.bytes.contentEquals(b)); assertEquals(n, net.owner.all("chat.history").size)
    }
    @Test fun `si se corta mientras suben, sigue desde donde iba y no los manda dos veces`() {
        val got = upload(); val go = net.owner.answers.getValue("clawcharm.upload"); var n = 0
        net.owner.answers["clawcharm.upload"] = { p -> if (++n == 2) GwError("CLOSED", "se cortó", null, null) else go(p) }
        talk.send("Mira", files = listOf(nota), id = "envio-02"); assertTrue(talk.sending); assertEquals(43, talk.uploading); assertTrue(net.owner.all("clawcharm.send").isEmpty())
        timer.run(5000); assertTrue(nota.bytes.contentEquals(got.getValue("envio-02-0").toByteArray())); assertEquals(1, net.owner.all("clawcharm.send").size); assertEquals(393_216, net.owner.all("clawcharm.upload")[2].params.getInt("offset"))
    }
    @Test fun `si tu OpenClaw se reinicia y los pierde, suben otra vez`() {
        val got = upload() as MutableMap; val ok = net.owner.answers.getValue("clawcharm.send"); var n = 0
        net.owner.answers["clawcharm.send"] = { p -> if (++n == 1) { got.clear(); GwError("INVALID_REQUEST", "unknown upload", null, null) } else ok(p) }
        talk.send("", files = listOf(foto), id = "envio-03"); assertEquals(2, n); assertEquals(2, net.owner.all("clawcharm.upload").size); assertFalse(talk.messages.any { it.local })
    }
    @Test fun `parar mientras suben lo quita, y no llega nada`() {
        upload(); net.owner.answers["clawcharm.upload"] = { null }; talk.send("Mira", files = listOf(foto), id = "envio-04"); assertEquals(0, talk.uploading)
        talk.abort(); assertTrue(talk.messages.isEmpty()); assertFalse(talk.sending); net.owner.last("clawcharm.upload").cb(JSONObject().put("got", 10), null); assertTrue(net.owner.all("clawcharm.send").isEmpty())
    }
    @Test fun `sin el canal, o con uno de antes, van dentro del mensaje y caben menos`() {
        line(); assertFalse(talk.room.parts); assertTrue(talk.room.all < 10_000_000); talk.send("Mira", files = listOf(foto), id = "envio-05")
        assertEquals(java.util.Base64.getEncoder().encodeToString(foto.bytes), sent().single().getString("content")); assertTrue(net.owner.all("clawcharm.upload").isEmpty())
    }
    @Test fun `lo que mandaste sigue en el historial, sin el texto que OpenClaw copia para tu agente`() {
        fun at(name: String, type: String, kind: String) = JSONObject().put("url", "media://inbound/$name").put("contentType", type).put("kind", kind)
        val doc = "compra_ñ---08d6e077-f707-4a9a-8a4b-1648589a7113.txt"; val both = arrayOf(at(doc, "text/plain", "document"), at("foto---1fabc5f2-1579-4c9f-833c-6757dd41c6d6.png", "image/png", "image"))
        val m = read(you("Mira\n\n<file name=\"$doc\" mime=\"text/plain\">\npan y leche\n...(truncated)...", "envio-06:user", *both)).single(); val l = m.kept.single().files
        assertEquals("Mira", m.text); assertEquals(listOf("compra_ñ.txt", "foto.png"), l.map { it.name }); assertEquals(listOf("file", "image"), l.map { it.kind }); assertEquals("media://inbound/$doc", l[0].at)
        // El mismo nombre que al mandarlo: así no se trae otra vez.
        assertEquals(Attached.sent("envio-06", 1), l[1].id); assertEquals("", read(you("<file name=\"$doc\" mime=\"text/plain\">\npan\n</file>", "envio-07:user", both[0])).single().text)
        assertEquals("<file name=\"a\" mime=\"b\"> es mío", read(you("<file name=\"a\" mime=\"b\"> es mío", "envio-08:user")).single().text)
    }

    @Test fun `el resumen de una llamada avisa una vez y se lee de la conversación`() {
        line(); val p = JSONObject().put("id", "n1").put("sessionKey", K).put("note", "Llamada de 3:05\n\nHemos hablado del pan."); val n = net.owner.all("clawcharm.outbox").size
        repeat(2) { talk.told(p) }; assertEquals(listOf(Triple(K, "Llamada de 3:05\n\nHemos hablado del pan.", true)), told); assertTrue(talk.unread); assertTrue(net.owner.all("clawcharm.outbox").size > n)
        talk.told(p.put("id", "n2").put("sessionKey", "agent:luna:clawcharm:direct:owner")); assertEquals(2, told.size)
    }
    @Test fun `lo que se le recuerda a tu agente de las llamadas no se ve en tu mensaje`() {
        val m = History.read(JSONArray().put(JSONObject().put("role", "user").put("content", "<call_notes note=\"x. y\">\nLlamada de 3:05\n\nPan [y] leche.\n</call_notes>\n\nHola"))
            .put(JSONObject().put("role", "assistant").put("content", JSONArray().put(words("**Llamada de 3:05**\n\nHemos hablado del pan."))).put("provider", "openclaw").put("model", "delivery-mirror"))).messages
        assertEquals(listOf("Hola", "**Llamada de 3:05**\n\nHemos hablado del pan."), m.map { it.text })
    }
}
