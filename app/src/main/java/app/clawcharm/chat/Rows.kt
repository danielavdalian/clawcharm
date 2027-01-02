package app.clawcharm.chat

/** Es el mismo mensaje, aunque se haya vuelto a leer del historial. Lo que acabas de mandar o recibir todavía no tiene hora. */
internal fun Msg.like(m: Msg): Boolean {
    if (this === m) return true
    if (call != null || m.call != null) return call != null && m.call != null && call.key == m.call.key && call.id == m.call.id
    if (mine != m.mine || local != m.local) return false
    if (at > 0 && m.at > 0) return at == m.at
    return text == m.text && (text.isNotEmpty() || sounds.map { it.id } == m.sounds.map { it.id } && kept.map { it.id } == m.kept.map { it.id })
}

/** Para cada mensaje de [new], cuál de [old] es, o -1 si no estaba. Sin cruzarse: lo que no se ha tocado sigue igual, y el resto se busca desde el final, que es donde llega lo nuevo. */
internal fun pair(old: List<Msg>, new: List<Msg>): IntArray {
    val out = IntArray(new.size) { -1 }; var top = old.lastIndex
    // Si no, un «Vale» recién escrito se tomaría por otro de hace días.
    val same = old.zip(new).takeWhile { (a, b) -> a === b }.size; for (i in 0 until same) out[i] = i
    for (i in new.lastIndex downTo same) { val k = (top downTo same).firstOrNull { old[it].like(new[i]) } ?: continue; out[i] = k; top = k - 1 }
    return out
}

/** Una conversación por estrenar: no hay nada o solo está la orden con la que la empezaste y el aviso de OpenClaw, que lleva un «✅». Si tu agente te saluda con sus palabras, eso ya es un mensaje. */
internal fun untouched(l: List<Msg>) = l.isEmpty() || l.size <= 2 && l[0].mine && l[0].text.trim() in setOf("/new", "/reset") && l.drop(1).all { !it.mine && !it.local && it.call == null && it.kept.all { k -> k.blocks.isEmpty() && k.files.isEmpty() } && it.clips.isEmpty() && it.text.length < 80 && it.text.startsWith("✅") }
