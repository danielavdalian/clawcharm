package app.clawcharm.notices

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.clawcharm.calls
import app.clawcharm.linkSettings
import app.clawcharm.petLook
import app.clawcharm.pets.adapters.PetService
import app.clawcharm.shared.Changes
import app.clawcharm.shared.openclaw.Gw
import app.clawcharm.shared.openclaw.OpenClaw

/** Los botones de los avisos y los avisos del propio móvil. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            "hide" -> { petLook.setShown(false); PetService.sync(c); Changes.tell() }
            "hangup" -> calls.end()
            "decline" -> Notif.stopRing(c)
            "ringend" -> Notif.stopRing(c, unanswered = true)
            "poke" -> { Gw.awake(c, 12_000); OpenClaw.poke(); PetService.sync(c) }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> if (petLook.shown() || linkSettings.alerts()) PetService.sync(c)
        }
    }
}
