package app.clawcharm.esp.adapters

import android.os.Handler
import android.os.Looper
import app.clawcharm.esp.domain.BoardNote
import app.clawcharm.esp.domain.PetPicture
import app.clawcharm.esp.domain.PetPixels
import app.clawcharm.esp.domain.PetTransfer
import app.clawcharm.esp.ports.EspLink
import app.clawcharm.petRoster
import app.clawcharm.pets.adapters.Art
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.time.AndroidTimer

/**
 * La mascota que tienes puesta ([Art], sea la langosta con su color o una tuya), en la pantalla de la placa. La prepara una vez y solo la
 * vuelve a hacer si cambia el dibujo; [PetTransfer] decide qué hay que mandar. Con una llamada o una medida en marcha, espera.
 * SIN PROBAR EN UN MÓVIL.
 */
object EspPictures {
    private val h = Handler(Looper.getMainLooper())
    private var fast = false
    private val transfer = PetTransfer(AndroidTimer, free = { !EspCall.active && !EspOta.busy && EspSession.running.isEmpty() }, changed = ::moved)
    val busy get() = transfer.busy
    /** La mascota y el dibujo con los que se hicieron las imágenes de ahora. */
    private var made = ""
    private fun key() = "${petRoster.current()}|${Art.stamp}"
    private fun moved() { if (transferReady && busy != fast) { fast = busy; EspSession.pace() } }
    private val transferReady get() = EspSession.ready() != null

    fun linked(l: EspLink?) { fast = false; transfer.linked(l) }
    fun heard(n: BoardNote) = transfer.heard(n)

    /** Se llama a menudo con el enlace listo: si te has cambiado de mascota, prepara la nueva. */
    fun look() { val k = key(); if (k == made || EspCall.active) return; made = k; gather(k, 0, ArrayList()) }

    /** Una imagen por vuelta, para no parar la pantalla; reducirlas va en otro hilo. */
    private fun gather(k: String, m: Int, got: ArrayList<Triple<IntArray, Int, Int>?>) {
        if (k != key()) { made = ""; return }   // ha cambiado a mitad: la próxima vez, entera
        if (m < Mood.entries.size) {
            val c = EspSession.app ?: run { made = ""; return }
            got += runCatching { Art.of(c, Mood.entries[m]).let { b -> Triple(IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }, b.width, b.height) } }.getOrNull()
            h.post { gather(k, m + 1, got) }; return
        }
        Thread({
            val faces: List<PetPicture?> = got.map { p -> p?.let { (px, w, hh) -> runCatching { PetPixels.shrink(px, w, hh) }.getOrNull() } }
            // Sin la tranquila no hay mascota que enseñar: la placa se queda con lo que tenía, o con su cara de serie.
            h.post { if (k != key()) made = "" else if (faces[Mood.IDLE.ordinal] != null) transfer.wear(faces) }
        }, "esp-mascota").start()
    }
}
