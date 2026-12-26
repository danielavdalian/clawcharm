package app.clawcharm.shared.openclaw

import org.json.JSONObject

/** Una conexión con tu OpenClaw, vista por quien pide cosas. En el móvil es [Gw]; en las pruebas, una de mentira. */
interface Wire {
    val on: Boolean
    /** Por qué no está. */
    val reason: String
    /** La conversación principal que ofrece, o vacío. */
    val main: String
    /** Si tu OpenClaw dijo al conectar que sabe hacer eso. */
    fun has(method: String): Boolean
    fun request(method: String, params: JSONObject = JSONObject(), timeout: Long = 30_000, cb: Reply = { _, _ -> })
    /** Baja un archivo del mismo equipo. [path]: el que ha dado él, con su pase temporal. [signed]: no lleva pase; se enseña la misma llave que al conectar. Devuelve el archivo o por qué no se puede. */
    fun download(path: String, signed: Boolean = false, cb: (ByteArray?, String?) -> Unit)
}
/** Las dos conexiones por las que se habla. */
interface Wires {
    val owner: Wire
    val limited: Wire
    /** La que haya: la de propietario si está abierta. */
    val best: Wire
    /** Lo que hace falta ha cambiado: abre o cierra conexiones. */
    fun tidy()
}
