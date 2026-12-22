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
        val mood = Sim.mood
        val line = when {
            Sim.call != null -> "En llamada"
            Sim.unread && Prefs.widgetText(c) -> Sim.messages.last().text
            Sim.unread -> "Respuesta nueva. Toca para leerla."
            else -> mood.detail
        }
        val chat = Notif.activity(c, ChatActivity.intent(c), 10)
        val small = RemoteViews(c.packageName, R.layout.widget_small).apply {
            setImageViewResource(R.id.face, mood.face)
            setTextViewText(R.id.state, if (Sim.unread) "Hay respuesta" else mood.label)
            setOnClickPendingIntent(R.id.root, chat)
        }
        val big = RemoteViews(c.packageName, R.layout.widget_big).apply {
            setImageViewResource(R.id.face, mood.face)
            setTextViewText(R.id.state, mood.label); setTextViewText(R.id.line, line)
            setOnClickPendingIntent(R.id.root, chat); setOnClickPendingIntent(R.id.write, chat)
            setOnClickPendingIntent(R.id.call, Notif.activity(c, if (Sim.call != null) CallActivity.resume(c) else CallActivity.start(c), if (Sim.call != null) 11 else 14))
            setOnClickPendingIntent(R.id.summary, Notif.action(c, "summary"))
        }
        m.updateAppWidget(ComponentName(c, BigWidget::class.java), big)
        m.updateAppWidget(ComponentName(c, SmallWidget::class.java), small)
    }
}
