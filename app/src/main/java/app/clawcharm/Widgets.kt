package app.clawcharm

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import app.clawcharm.notices.Widgets

// Android reconoce los widgets que ya tienes puestos por el nombre de estas dos clases: no se pueden mover ni renombrar.
class BigWidget : AppWidgetProvider() { override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.refresh(c) }
class SmallWidget : AppWidgetProvider() { override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.refresh(c) }
