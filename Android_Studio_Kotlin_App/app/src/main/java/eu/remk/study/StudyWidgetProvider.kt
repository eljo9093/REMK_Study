package eu.remk.study

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class StudyWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        const val EXTRA_WIDGET_ACTION = "remk_widget_action"
        const val ACTION_START_DAILY = "START_DAILY"

        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, StudyWidgetProvider::class.java))
            for (id in ids) {
                updateSingleWidget(context, mgr, id)
            }
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val prefs = context.getSharedPreferences("remk_study_prefs", Context.MODE_PRIVATE)
            val course = prefs.getString("widget_course", "Fitnesstrainer B-Lizenz") ?: "RE:MK Study"
            val due = prefs.getInt("widget_due", 18)
            val unsure = prefs.getInt("widget_unsure", 0)
            val countdown = prefs.getString("widget_countdown", "Tages-Fokus bereit") ?: "Tages-Fokus bereit"

            val views = RemoteViews(context.packageName, R.layout.widget_study)
            views.setTextViewText(R.id.widget_course_txt, "RE:MK STUDY · $course")
            val dueLabel = if (unsure > 0) "$due fällig · $unsure unsicher" else "$due Karten fällig"
            views.setTextViewText(R.id.widget_due_txt, dueLabel)
            views.setTextViewText(R.id.widget_countdown_txt, countdown)

            val openIntent = PendingIntent.getActivity(
                context,
                501,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openIntent)

            val startIntent = PendingIntent.getActivity(
                context,
                502,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_WIDGET_ACTION, ACTION_START_DAILY)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_start_btn, startIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
