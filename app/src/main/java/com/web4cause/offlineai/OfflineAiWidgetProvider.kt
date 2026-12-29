package com.web4cause.offlineai

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * Lightweight dark-glass Home-Screen widget with one-tap Ask AI, Voice Mic,
 * and PicoClaw/Jarvis status shortcut. Zero background polling.
 */
class OfflineAiWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            updateWidget(context, appWidgetManager, id)
        }
    }

    companion object {
        const val EXTRA_START_VOICE = "extra_start_voice"

        fun refreshAll(context: Context) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, OfflineAiWidgetProvider::class.java))
                for (id in ids) {
                    updateWidget(context, mgr, id)
                }
            }
        }

        private fun updateWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_offline_ai)
            val settings = AppSettings(context)
            views.setTextViewText(
                R.id.widgetJarvisBtn,
                if (settings.jarvisEnabled) "Jarvis: ON" else "Jarvis: OFF"
            )

            val askIntent = PendingIntent.getActivity(
                context,
                10,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val micIntent = PendingIntent.getActivity(
                context,
                11,
                Intent(context, MainActivity::class.java).apply { putExtra(EXTRA_START_VOICE, true) },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val jarvisIntent = PendingIntent.getActivity(
                context,
                12,
                Intent(context, PicoClawActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            views.setOnClickPendingIntent(R.id.widgetAskBtn, askIntent)
            views.setOnClickPendingIntent(R.id.widgetMicBtn, micIntent)
            views.setOnClickPendingIntent(R.id.widgetJarvisBtn, jarvisIntent)
            mgr.updateAppWidget(widgetId, views)
        }
    }
}
