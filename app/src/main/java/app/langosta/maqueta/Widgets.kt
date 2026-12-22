package app.langosta.maqueta

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews

class BigWidget : AppWidgetProvider() { override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.refresh(c) }
class SmallWidget : AppWidgetProvider() { override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.refresh(c) }

object Widgets {
    fun refresh(c: Context) {
        val m = c.getSystemService(AppWidgetManager::class.java) ?: return
        val mood = Claw.mood
        val line = when {
            Claw.call != null -> tr("En llamada")
            Claw.unread && Prefs.widgetText(c) -> Claw.messages.lastOrNull()?.text.orEmpty()
            Claw.unread -> tr("Respuesta nueva. Toca para leerla.")
            else -> Claw.status
        }
        val chat = if (Claw.paired) Notif.activity(c, ChatActivity.intent(c), 10) else Notif.activity(c, MainActivity.intent(c), 9)
        val small = RemoteViews(c.packageName, R.layout.widget_small).apply {
            setImageViewBitmap(R.id.face, Art.mini(c, mood))
            setTextViewText(R.id.state, if (Claw.unread) tr("Hay respuesta") else mood.label)
            setOnClickPendingIntent(R.id.root, chat)
        }
        val big = RemoteViews(c.packageName, R.layout.widget_big).apply {
            setImageViewBitmap(R.id.face, Art.mini(c, mood))
            setTextViewText(R.id.state, mood.label); setTextViewText(R.id.line, line)
            setTextViewText(R.id.write_t, tr("Escribir")); setTextViewText(R.id.call_t, tr("Llamar")); setTextViewText(R.id.summary_t, tr("Resumen"))
            setContentDescription(R.id.write, tr("Escribir")); setContentDescription(R.id.call, tr("Llamar")); setContentDescription(R.id.summary, tr("Resumen"))
            setOnClickPendingIntent(R.id.root, chat); setOnClickPendingIntent(R.id.write, chat)
            setOnClickPendingIntent(R.id.call, if (!Claw.paired) chat else Notif.activity(c, if (Claw.call != null) CallActivity.resume(c) else CallActivity.start(c), if (Claw.call != null) 11 else 14))
            setOnClickPendingIntent(R.id.summary, if (!Claw.paired) chat else android.app.PendingIntent.getForegroundService(c, 15, android.content.Intent(c, PetService::class.java).setAction("summary"), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT))
        }
        m.updateAppWidget(ComponentName(c, BigWidget::class.java), big)
        m.updateAppWidget(ComponentName(c, SmallWidget::class.java), small)
    }
}
