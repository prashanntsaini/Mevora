package com.myassistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.myassistant.MainActivity
import com.myassistant.R
import com.myassistant.data.SettingsStore
import com.myassistant.wake.WakeService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Home-screen button: one tap opens the app and starts listening (the same as the mic button). */
class AssistantWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val name = runCatching { runBlocking { SettingsStore(context).settings.first().assistantName } }
            .getOrNull()?.takeIf { it.isNotBlank() }
        val tap = PendingIntent.getActivity(
            context,
            3,
            Intent(context, MainActivity::class.java).setAction(WakeService.ACTION_LISTEN),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        appWidgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget)
            views.setOnClickPendingIntent(R.id.widget_root, tap)
            if (name != null) views.setTextViewText(R.id.widget_label, name)
            manager.updateAppWidget(id, views)
        }
    }
}
