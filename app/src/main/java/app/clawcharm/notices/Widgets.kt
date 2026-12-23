package app.clawcharm.notices

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import app.clawcharm.BigWidget
import app.clawcharm.MainActivity
import app.clawcharm.R
import app.clawcharm.SmallWidget
import app.clawcharm.calls
import app.clawcharm.calls.ui.CallActivity
import app.clawcharm.chat.ChatActivity
import app.clawcharm.conversation
import app.clawcharm.petLook
import app.clawcharm.pets.Presence
import app.clawcharm.pets.adapters.Art
import app.clawcharm.pets.adapters.PetService
import app.clawcharm.shared.language.tr
import app.clawcharm.shared.openclaw.OpenClaw

/** Lo que enseñan los widgets de la pantalla de inicio. */
object Widgets {
    private var drawn = ""
    /** Los pinta de nuevo solo si ha cambiado algo de lo que se ve en ellos. */
    fun refreshIfChanged(c: Context) {
        val key = "${Presence.mood}${Presence.status}${conversation.unread}${calls.on}${if (conversation.busy) "" else conversation.messages.lastOrNull()?.text}"
        if (key != drawn) { drawn = key; refresh(c) }
    }
    fun refresh(c: Context) {
        val m = c.getSystemService(AppWidgetManager::class.java) ?: return
        val mood = Presence.mood
        val line = when {
            calls.on -> tr("En llamada")
            conversation.unread && petLook.widgetText() -> conversation.messages.lastOrNull()?.text.orEmpty()
            conversation.unread -> tr("Respuesta nueva. Toca para leerla.")
            else -> Presence.status
        }
        val chat = if (OpenClaw.paired) Notif.activity(c, ChatActivity.intent(c), 10) else Notif.activity(c, MainActivity.intent(c), 9)
        val small = RemoteViews(c.packageName, R.layout.widget_small).apply {
            setImageViewBitmap(R.id.face, Art.mini(c, mood))
            setTextViewText(R.id.state, if (conversation.unread) tr("Hay respuesta") else mood.label)
            setOnClickPendingIntent(R.id.root, chat)
        }
        val big = RemoteViews(c.packageName, R.layout.widget_big).apply {
            setImageViewBitmap(R.id.face, Art.mini(c, mood))
            setTextViewText(R.id.state, mood.label); setTextViewText(R.id.line, line)
            setTextViewText(R.id.write_t, tr("Escribir")); setTextViewText(R.id.call_t, tr("Llamar")); setTextViewText(R.id.summary_t, tr("Resumen"))
            setContentDescription(R.id.write, tr("Escribir")); setContentDescription(R.id.call, tr("Llamar")); setContentDescription(R.id.summary, tr("Resumen"))
            setOnClickPendingIntent(R.id.root, chat); setOnClickPendingIntent(R.id.write, chat)
            setOnClickPendingIntent(R.id.call, if (!OpenClaw.paired) chat else Notif.activity(c, if (calls.on) CallActivity.resume(c) else CallActivity.start(c), if (calls.on) 11 else 14))
            setOnClickPendingIntent(R.id.summary, if (!OpenClaw.paired) chat else android.app.PendingIntent.getForegroundService(c, 15, android.content.Intent(c, PetService::class.java).setAction("summary"), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT))
        }
        m.updateAppWidget(ComponentName(c, BigWidget::class.java), big)
        m.updateAppWidget(ComponentName(c, SmallWidget::class.java), small)
    }
}
