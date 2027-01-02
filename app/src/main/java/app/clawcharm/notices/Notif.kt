package app.clawcharm.notices

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.SystemClock
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.calls
import app.clawcharm.calls.ui.CallActivity
import app.clawcharm.esp.ui.EspCallActivity
import app.clawcharm.chat.ChatActivity
import app.clawcharm.petLook
import app.clawcharm.petRoster
import app.clawcharm.pets.Presence
import app.clawcharm.pets.adapters.Art
import app.clawcharm.pets.domain.Mood
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw

object Notif {
    const val PET = 1
    private const val RING = 2
    private const val RING_MS = 35_000L
    private const val MISSED = 3
    private const val MESSAGE = 4
    private const val BOARD = 5
    private var infoId = 100
    var ringReason: String? = null; private set
    private var ringAt = 0L
    /** Está sonando. Si Android no llegó a enseñar el aviso, tampoco cuenta cuándo se va: por eso caduca. */
    val ringing get() = ringReason != null && SystemClock.elapsedRealtime() - ringAt < RING_MS + 3000
    var onRingEnd: (() -> Unit)? = null
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)
    fun activity(c: Context, i: Intent, id: Int): PendingIntent = PendingIntent.getActivity(c, id, i, FLAGS)
    fun action(c: Context, a: String): PendingIntent = PendingIntent.getBroadcast(c, 0, Intent(c, ActionReceiver::class.java).setAction(a), FLAGS)

    fun channels(c: Context) {
        nm(c).createNotificationChannel(NotificationChannel("pet", tr("Mascota activa"), NotificationManager.IMPORTANCE_LOW))
        nm(c).createNotificationChannel(NotificationChannel("ring", tr("Llamadas de %s", petRoster.name()), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
            enableVibration(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        nm(c).createNotificationChannel(NotificationChannel("info", tr("Avisos de %s", petRoster.name()), NotificationManager.IMPORTANCE_HIGH))
        nm(c).createNotificationChannel(NotificationChannel("msg", tr("Mensajes de %s", petRoster.name()), NotificationManager.IMPORTANCE_HIGH))
    }

    fun allowed(c: Context) = nm(c).areNotificationsEnabled()
    fun canRing(c: Context) = nm(c).getNotificationChannel("ring")?.importance != NotificationManager.IMPORTANCE_NONE

    fun info(c: Context, title: String, body: String, id: Int = ++infoId) {
        nm(c).notify(id, Notification.Builder(c, "info").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral))
            .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(activity(c, ChatActivity.intent(c), 10)).build())
    }
    fun cancelMissed(c: Context) = nm(c).cancel(MISSED)
    /** Un mensaje de tu agente; el último sustituye al anterior de su conversación, [from]. [place]: dónde está, si no es en este chat. Sin [withText] solo dice que hay uno nuevo; en la pantalla de bloqueo también, si Android está puesto para ocultar allí lo privado. */
    fun message(c: Context, from: String, place: String, text: String, withText: Boolean) {
        if (!allowed(c)) return
        val shown = if (withText) text.take(2000) else tr("Nuevo mensaje")
        fun base() = Notification.Builder(c, "msg").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral))
            .setContentTitle(if (place.isEmpty()) petRoster.name() else "${petRoster.name()} · $place").setCategory(Notification.CATEGORY_MESSAGE).setAutoCancel(true)
            .setContentIntent(activity(c, ChatActivity.intent(c), 10))
        val hidden = base().setContentText(tr("Nuevo mensaje")).build()
        nm(c).notify(from, MESSAGE, base().setContentText(shown).setStyle(Notification.BigTextStyle().bigText(shown))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(hidden).build())
    }
    fun cancelMessage(c: Context, from: String) = nm(c).cancel(from, MESSAGE)
    fun missed(c: Context, reason: String) = info(c, tr("Llamada perdida"), reason.ifBlank { tr("Tu agente quería hablar contigo.") }, MISSED)

    fun ongoing(c: Context): Notification {
        val inCall = calls.on; val pet = petLook.shown(); val off = Presence.mood == Mood.OFF
        val icon = Icon.createWithResource(c, R.drawable.ic_stat)
        val b = Notification.Builder(c, "pet").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral)).setOngoing(true)
            .setContentTitle(if (calls.onBoard) tr("Llamada desde la placa") else if (inCall) tr("En llamada con %s", petRoster.name()) else if (pet) tr("%s está en pantalla", petRoster.name()) else tr("%s puede avisarte", petRoster.name()))
            .setContentText(if (inCall) tr("Toca para volver") else if (off) tr("Sin conexión con tu equipo") else tr("Toca para abrir el chat"))
            .setContentIntent(activity(c, if (inCall) CallActivity.resume(c) else if (OpenClaw.paired) ChatActivity.intent(c) else MainActivity.intent(c), if (inCall) 11 else if (OpenClaw.paired) 10 else 9))
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (inCall && !calls.onBoard) b.addAction(Notification.Action.Builder(icon, tr("Colgar"), action(c, "hangup")).build())
        else if (!inCall && pet) b.addAction(Notification.Action.Builder(icon, tr("Ocultar"), action(c, "hide")).build())
        return b.build()
    }

    fun ring(c: Context, reason: String) {
        ringReason = reason; ringAt = SystemClock.elapsedRealtime()
        val answer = activity(c, CallActivity.answer(c), 12); val full = activity(c, CallActivity.ring(c), 13); val no = action(c, "decline")
        val b = Notification.Builder(c, "ring").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral))
            .setContentTitle(petRoster.name()).setContentText(tr("Te está llamando")).setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setTimeoutAfter(RING_MS)
            .setContentIntent(full).setFullScreenIntent(full, true).setDeleteIntent(action(c, "ringend"))
        if (Build.VERSION.SDK_INT >= 31) {
            val who = Person.Builder().setName(petRoster.name()).setIcon(if (petRoster.current().isEmpty() && petLook.skin().isEmpty()) Icon.createWithResource(c, R.mipmap.ic_launcher) else Icon.createWithBitmap(Art.mini(c, Mood.IDLE))).setImportant(true).build()
            b.setStyle(Notification.CallStyle.forIncomingCall(who, no, answer))
        } else {
            val icon = Icon.createWithResource(c, R.drawable.ic_stat)
            b.addAction(Notification.Action.Builder(icon, tr("Rechazar"), no).build()).addAction(Notification.Action.Builder(icon, tr("Contestar"), answer).build())
        }
        nm(c).notify(RING, b.build().apply { flags = flags or Notification.FLAG_INSISTENT })
    }
    /** Solo abre la autenticación del sistema para la petición actual de la placa. */
    fun board(c: Context, ms: Long, id: Int) {
        val open = activity(c, EspCallActivity.auth(c, id), 15)
        nm(c).notify(BOARD, Notification.Builder(c, "info").setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.coral))
            .setContentTitle(tr("Llamada desde la placa"))
            .setContentText(tr("Pon la huella para empezar")).setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setAutoCancel(true).setTimeoutAfter(ms).setContentIntent(open).setFullScreenIntent(open, true).build())
    }
    fun cancelBoard(c: Context) = nm(c).cancel(BOARD)
    fun stopRing(c: Context, end: Boolean = true, unanswered: Boolean = false) {
        nm(c).cancel(RING); if (unanswered) ringReason?.let { missed(c, it) }; if (end) { ringReason = null; onRingEnd?.invoke() }
    }
    fun takeReason(): String? = ringReason.also { ringReason = null }
    fun locked(c: Context) = c.getSystemService(KeyguardManager::class.java).isKeyguardLocked
}
