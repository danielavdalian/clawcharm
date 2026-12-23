package app.clawcharm.notices

import android.content.Context
import app.clawcharm.linkSettings

/** Un repaso cada cuarto de hora, por si la conexión murió con el móvil en reposo. */
object Alarm {
    fun set(c: Context) {
        val a = c.getSystemService(android.app.AlarmManager::class.java); val i = Notif.action(c, "poke")
        if (linkSettings.alerts()) a.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, android.os.SystemClock.elapsedRealtime() + 15 * 60_000L, i) else a.cancel(i)
    }
}
