package app.clawcharm.esp.ui

import android.app.Activity
import android.view.View
import app.clawcharm.R
import app.clawcharm.esp.adapters.EspOta
import app.clawcharm.esp.adapters.EspSession
import app.clawcharm.esp.domain.BoardVolume
import app.clawcharm.esp.ports.LinkState
import app.clawcharm.shared.design.column
import app.clawcharm.shared.design.check
import app.clawcharm.shared.design.dialog
import app.clawcharm.shared.design.dp
import app.clawcharm.shared.design.item
import app.clawcharm.shared.design.row
import app.clawcharm.shared.design.text
import app.clawcharm.shared.design.weight
import app.clawcharm.shared.language.tr
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider

/** Los ajustes de la placa: tenerla siempre conectada y su volumen, que también se cambia con su botón lateral. SIN PROBAR EN UN MÓVIL. */
class EspRows(private val a: Activity) {
    init { EspSession.attach(a) }
    private val volume get() = EspSession.volume(a)!!
    private var dragging = false
    private val link = a.check(tr("Mantener la placa conectada"), tr("Así su botón llama y cuelga sin tocar el móvil. Gasta algo más de batería."), R.drawable.i_phone, { EspSession.stays(a) }) { EspSession.setStays(a, it) }
    private val state = a.text("", 14f)
    private val number = a.text("", 15f, R.color.on, true)
    private val slider = Slider(a).apply {
        valueFrom = 0f; valueTo = BoardVolume.MAX.toFloat(); labelBehavior = LabelFormatter.LABEL_GONE; contentDescription = tr("Volumen de la placa"); value = volume.now.toFloat()
        addOnChangeListener { _, v, me -> if (me) { volume.set(v.toInt()); say() } }
        // Mientras arrastras, lo que conteste la placa no te mueve el dedo.
        addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(s: Slider) { dragging = true }
            override fun onStopTrackingTouch(s: Slider) { dragging = false; refresh() }
        })
    }

    private val linked = a.text("", 14f)
    private val firmware = a.text("", 14f)
    private fun pair() {
        a.dialog(tr("Vincular la placa")).setMessage(tr("La placa enseñará un código de 6 cifras y el móvil te lo pedirá. Si el móvil no te pide ningún código, cancela: no es tu placa.") + "\n\n" + tr("Si ya estaba vinculada, a este móvil o a otro, mantén antes pulsado su botón lateral 5 segundos para que lo olvide."))
            .setPositiveButton(tr("Vincular")) { _, _ -> a.startActivity(EspTalkActivity.pair(a)) }.setNegativeButton(tr("Cancelar"), null).show()
    }

    fun all(): Array<View> { refresh(); return arrayOf(link.view,
        a.item(tr("Vincular la placa"), linked, R.drawable.i_phone) { pair() },
        a.item(tr("Actualizar la placa"), firmware, R.drawable.i_phone) { a.startActivity(EspUpdateActivity.intent(a)) },
        a.column(a.row(a.column(a.text(tr("Volumen de la placa"), 16f, R.color.on, true), state, gap = 2).weight(), number), slider).apply { setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(4)) }) }

    private fun say() {
        linked.text = if (EspSession.peer(a) == null) tr("Sin vincular") else if (EspSession.state == LinkState.READY) tr("Conectada") else EspSession.detail
        firmware.text = EspOta.sender.info?.version?.let { tr("Lleva la versión %s", it) } ?: tr("Su firmware, por Bluetooth")
        number.text = "${volume.now} / ${BoardVolume.MAX}"
        state.text = if (EspSession.state == LinkState.READY) tr("También con su botón lateral.") else if (volume.waiting) tr("Se aplicará cuando la placa se conecte.") else tr("La placa no está conectada.")
    }
    fun refresh() { link.refresh(); if (!dragging && slider.value.toInt() != volume.now) slider.value = volume.now.toFloat(); say() }
}
