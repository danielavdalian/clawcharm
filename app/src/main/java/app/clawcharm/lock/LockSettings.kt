package app.clawcharm.lock

import app.clawcharm.shared.storage.Store

class LockSettings(private val s: Store) {
    /** Situaciones en las que has quitado la huella. */
    fun off() = s.set("lockoff")
    /** Cada cuántos segundos se vuelve a pedir en las demás. */
    fun after() = s.number("lockafter", 0)
    fun set(off: Set<String>, after: Int) = s.put("lockoff" to off, "lockafter" to after)
    /** Abrir el chat pide la huella. */
    fun chatAsks() = Sit.CHAT.key !in off()
    /** Los avisos enseñan el mensaje aunque el chat pida la huella. */
    fun noticeText() = s.yes("noticetext")
    fun setNoticeText(v: Boolean) = s.put("noticetext" to v)
}
