package app.clawcharm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.KeyguardManager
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
    private const val RING_MS = 35_000L
    private const val MISSED = 3
    private var infoId = 100
    var ringReason: String? = null; private set
    var onRingEnd: (() -> Unit)? = null
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)
    fun activity(c: Context, i: Intent, id: Int): PendingIntent = PendingIntent.getActivity(c, id, i, FLAGS)
    fun action(c: Context, a: String): PendingIntent = PendingIntent.getBroadcast(c, 0, Intent(c, ActionReceiver::class.java).setAction(a), FLAGS)

    fun channels(c: Context) {
        nm(c).createNotificationChannel(NotificationChannel("pet", tr("Mascota activa"), NotificationManager.IMPORTANCE_LOW))
        nm(c).createNotificationChannel(NotificationChannel("ring", tr("Llamadas de %s", Prefs.petName(c)), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
            enableVibration(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        nm(c).createNotificationChannel(NotificationChannel("info", tr("Avisos de %s", Prefs.petName(c)), NotificationManager.IMPORTANCE_HIGH))
    }

    fun allowed(c: Context) = nm(c).areNotificationsEnabled()

    fun info(c: Context, title: String, body: String, id: Int = ++infoId) {
        nm(c).notify(id, Notification.Builder(c, "info").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral))
            .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(activity(c, ChatActivity.intent(c), 10)).build())
    }
    fun cancelMissed(c: Context) = nm(c).cancel(MISSED)
    private fun missed(c: Context) { ringReason?.let { info(c, tr("Llamada perdida"), it.ifBlank { tr("Tu agente quería hablar contigo.") }, MISSED) }
    }

    fun ongoing(c: Context): Notification {
        val inCall = Claw.call != null; val pet = Prefs.pet(c); val off = Claw.mood == Mood.OFF
        val icon = Icon.createWithResource(c, R.drawable.ic_stat)
        val b = Notification.Builder(c, "pet").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral)).setOngoing(true)
            .setContentTitle(if (inCall) tr("En llamada con %s", Prefs.petName(c)) else if (pet) tr("%s está en pantalla", Prefs.petName(c)) else tr("%s puede avisarte", Prefs.petName(c)))
            .setContentText(if (inCall) tr("Toca para volver") else if (off) tr("Sin conexión con tu equipo") else tr("Toca para abrir el chat"))
            .setContentIntent(activity(c, if (inCall) CallActivity.resume(c) else if (Claw.paired) ChatActivity.intent(c) else MainActivity.intent(c), if (inCall) 11 else if (Claw.paired) 10 else 9))
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (inCall) b.addAction(Notification.Action.Builder(icon, tr("Colgar"), action(c, "hangup")).build())
        else if (pet) b.addAction(Notification.Action.Builder(icon, tr("Ocultar"), action(c, "hide")).build())
        return b.build()
    }

    fun ring(c: Context, reason: String) {
        ringReason = reason
        val answer = activity(c, CallActivity.answer(c), 12); val full = activity(c, CallActivity.ring(c), 13); val no = action(c, "decline")
        val b = Notification.Builder(c, "ring").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral))
            .setContentTitle(Prefs.petName(c)).setContentText(tr("Te está llamando")).setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setTimeoutAfter(RING_MS)
            .setContentIntent(full).setFullScreenIntent(full, true).setDeleteIntent(action(c, "ringend"))
        if (Build.VERSION.SDK_INT >= 31) {
            val who = Person.Builder().setName(Prefs.petName(c)).setIcon(if (Prefs.petId(c).isEmpty() && Prefs.skin(c).isEmpty()) Icon.createWithResource(c, R.mipmap.ic_launcher) else Icon.createWithBitmap(Art.mini(c, Mood.IDLE))).setImportant(true).build()
            b.setStyle(Notification.CallStyle.forIncomingCall(who, no, answer))
        } else {
            val icon = Icon.createWithResource(c, R.drawable.ic_stat)
            b.addAction(Notification.Action.Builder(icon, tr("Rechazar"), no).build()).addAction(Notification.Action.Builder(icon, tr("Contestar"), answer).build())
        }
        nm(c).notify(RING, b.build().apply { flags = flags or Notification.FLAG_INSISTENT })
    }
    fun stopRing(c: Context, end: Boolean = true, unanswered: Boolean = false) {
        nm(c).cancel(RING); if (unanswered) missed(c); if (end) { ringReason = null; onRingEnd?.invoke() }
    }
    fun takeReason(): String? = ringReason.also { ringReason = null }
    fun locked(c: Context) = c.getSystemService(KeyguardManager::class.java).isKeyguardLocked
}

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            "hide" -> { Prefs.setPet(c, false); PetService.sync(c); Claw.changed() }
            "hangup" -> Claw.endCall()
            "decline" -> Notif.stopRing(c)
            "ringend" -> Notif.stopRing(c, unanswered = true)
            "poke" -> { Gw.awake(c, 12_000); Claw.poke(); PetService.sync(c) }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> if (Prefs.pet(c) || Prefs.alerts(c)) PetService.sync(c)
        }
    }
}
