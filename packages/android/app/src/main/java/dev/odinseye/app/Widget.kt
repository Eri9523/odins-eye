package dev.odinseye.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** An eye on the home screen that opens the app. */
class Widget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget)
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        views.setOnClickPendingIntent(
            android.R.id.background, PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        )
        manager.updateAppWidget(ids, views)
    }

    companion object {
        /** Android asks the user where to put it. False if the home screen does not support it. */
        fun add(context: Context): Boolean =
            AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, Widget::class.java), null, null)
    }
}
