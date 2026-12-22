package app.langosta.maqueta

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build

object Notif {
    const val PET = 1
    private const val RING = 2
    private const val RING_MS = 30_000L
    var onRingEnd: (() -> Unit)? = null
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)
    fun activity(c: Context, i: Intent, id: Int): PendingIntent = PendingIntent.getActivity(c, id, i, FLAGS)
    fun action(c: Context, a: String): PendingIntent = PendingIntent.getBroadcast(c, 0, Intent(c, ActionReceiver::class.java).setAction(a), FLAGS)

    fun channels(c: Context) {
        nm(c).createNotificationChannel(NotificationChannel("pet", "Mascota activa", NotificationManager.IMPORTANCE_LOW))
        nm(c).createNotificationChannel(NotificationChannel("ring", "Llamadas de la langosta", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
            enableVibration(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
    }

    fun ongoing(c: Context): Notification {
        val inCall = Sim.call != null
        val icon = Icon.createWithResource(c, R.drawable.ic_stat)
        val b = Notification.Builder(c, "pet").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral)).setOngoing(true)
            .setContentTitle(if (inCall) "En llamada con la langosta" else "La langosta está en pantalla")
            .setContentText(if (inCall) "Toca para volver. Es una llamada simulada." else "Toca para abrir el chat")
            .setContentIntent(activity(c, if (inCall) CallActivity.resume(c) else ChatActivity.intent(c), if (inCall) 11 else 10))
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        b.addAction(if (inCall) Notification.Action.Builder(icon, "Colgar", action(c, "hangup")).build()
            else Notification.Action.Builder(icon, "Ocultar", action(c, "hide")).build())
        return b.build()
    }

    fun ring(c: Context) {
        val answer = activity(c, CallActivity.answer(c), 12); val full = activity(c, CallActivity.ring(c), 13); val no = action(c, "decline")
        val b = Notification.Builder(c, "ring").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral))
            .setContentTitle("Langosta").setContentText("Te está llamando (simulado)").setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setTimeoutAfter(RING_MS)
            .setContentIntent(full).setFullScreenIntent(full, true).setDeleteIntent(action(c, "ringend"))
        if (Build.VERSION.SDK_INT >= 31) {
            val who = Person.Builder().setName("Langosta").setIcon(Icon.createWithResource(c, R.mipmap.ic_launcher)).setImportant(true).build()
            b.setStyle(Notification.CallStyle.forIncomingCall(who, no, answer))
        } else {
            val icon = Icon.createWithResource(c, R.drawable.ic_stat)
            b.addAction(Notification.Action.Builder(icon, "Rechazar", no).build()).addAction(Notification.Action.Builder(icon, "Contestar", answer).build())
        }
        nm(c).notify(RING, b.build().apply { flags = flags or Notification.FLAG_INSISTENT })
    }
    fun stopRing(c: Context, end: Boolean = true) { nm(c).cancel(RING); if (end) onRingEnd?.invoke() }
}

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            "hide" -> { Prefs.setPet(c, false); c.stopService(Intent(c, PetService::class.java)) }
            "hangup" -> Sim.endCall()
            "decline", "ringend" -> Notif.stopRing(c)
            "summary" -> { val p = goAsync(); Sim.send("Resumen del día") { p.finish() } }
        }
    }
}
