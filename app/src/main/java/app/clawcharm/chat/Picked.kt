package app.clawcharm.chat

/** Un archivo que has elegido para mandarlo. Solo está en memoria. [kind]: «image», «video», «audio» o «file». */
class Picked(val name: String, val mime: String, val bytes: ByteArray) {
    val kind = kindOf(mime)
    companion object { fun kindOf(mime: String) = listOf("image", "video", "audio").firstOrNull { mime.startsWith("$it/") } ?: "file" }
}

/** Lo que cabe en un mensaje: cuántos archivos, lo que puede pesar cada uno y todos juntos. [parts]: suben a trozos por el canal; si no, van dentro del mensaje. */
class Room(val files: Int, val file: Long, val all: Long, val parts: Boolean) {
    companion object {
        /** Sin el canal, o con uno que aún no sabe recibirlos a trozos: lo que la conexión aguanta de una vez. */
        val SMALL = Room(10, 6L * 1024 * 1024, 6L * 1024 * 1024, false)
    }
}
