package com.myassistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.myassistant.R
import com.myassistant.assist.AssistOverlayActivity
import com.myassistant.data.SettingsStore
import com.myassistant.wake.WakeService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Home-screen button: one tap shows the see-through assistant over the current screen and starts listening. The app itself does not open. */
class AssistantWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val name = runCatching { runBlocking { SettingsStore(context).settings.first().assistantName } }
            .getOrNull()?.takeIf { it.isNotBlank() }
        val tap = PendingIntent.getActivity(
            context,
            3,
            Intent(context, AssistOverlayActivity::class.java)
                .setAction(WakeService.ACTION_LISTEN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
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
