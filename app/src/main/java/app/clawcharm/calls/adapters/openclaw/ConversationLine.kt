package app.clawcharm.calls.adapters.openclaw

import app.clawcharm.calls.domain.Voices
import app.clawcharm.calls.ports.AgentLine
import app.clawcharm.chat.Conversation
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.openclaw.OpenClaw

/** La llamada habla con tu agente en la misma conversación que el chat, con permiso de propietario. */
class ConversationLine(private val talk: Conversation, private val voices: Voices, private val desk: OpenClawVoices) : AgentLine {
    override val connected get() = OpenClaw.owner.on
    override val why get() = OpenClaw.owner.reason
    override val busy get() = talk.busy
    override val ours get() = talk.ours
    override val working get() = talk.mood == Mood.WORK
    override val answering get() = talk.mood == Mood.TALK
    override val run get() = talk.run
    override fun isMine(run: String) = talk.isMine(run)
    override fun ready(then: () -> Unit) = if (voices.known) then() else desk.load(OpenClaw.owner, 5, then)
    override fun say(text: String, hint: String, mode: String?) = talk.send(text, voice = true, hint = hint, queueMode = mode)
    override fun abort() = talk.abort()
}
