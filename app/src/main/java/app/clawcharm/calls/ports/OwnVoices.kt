package app.clawcharm.calls.ports

import app.clawcharm.calls.domain.OwnVoice

/** La voz que cada agente tiene puesta en tu OpenClaw, según la última vez que se miró. */
interface OwnVoices {
    /** Ya se ha mirado alguna vez. */
    fun known(agent: String): Boolean
    fun of(agent: String): OwnVoice?
    fun save(agent: String, voice: OwnVoice?)
}
