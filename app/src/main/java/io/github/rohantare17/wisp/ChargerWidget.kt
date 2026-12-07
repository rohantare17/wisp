package io.github.rohantare17.wisp

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews

/** Home-screen widget for your main charger. Tap = start monitoring / check now. */
class ChargerWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
        Scheduler.ensurePeriodic(context)
    }

    companion object {
        fun updateAll(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, ChargerWidget::class.java))
            if (ids.isNotEmpty()) render(c, m, ids)
        }

        private fun render(c: Context, m: AppWidgetManager, ids: IntArray) {
            val main = Store.mainFav(c)
            val s = main?.let { Store.status(c, it.id) }
            val live = main != null && Store.isWatched(c, main.id)
            val v = RemoteViews(c.packageName, R.layout.widget_charger)

            v.setTextViewText(R.id.count, if (main == null) "No charger" else UiText.short(s))
            val detail = buildString {
                append(main?.name ?: "Open the app")
                if (s != null) append(" · ${UiText.time(s.fetchedAt)}")
                if (live) append(" · live")
            }
            v.setTextViewText(R.id.detail, detail)
            val bg = when {
                s == null || s.available < 0 || UiText.isStale(s) -> R.drawable.bg_unknown
                s.available > 0 -> R.drawable.bg_free
                else -> R.drawable.bg_busy
            }
            v.setInt(R.id.root, "setBackgroundResource", bg)
            val ink = if (bg == R.drawable.bg_free) 0xFF0E1E14.toInt() else 0xFFFFFFFF.toInt()
            v.setTextColor(R.id.count, ink)
            v.setTextColor(R.id.detail, ink)
            v.setInt(R.id.widget_icon, "setColorFilter", ink)
            v.setOnClickPendingIntent(R.id.root, MonitorService.startMainIntent(c))
            m.updateAppWidget(ids, v)
        }
    }
}
