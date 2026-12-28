package dev.jasper.ishav2.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import dev.jasper.ishav2.IshaApp
import dev.jasper.ishav2.MainActivity
import dev.jasper.ishav2.R
import java.time.ZonedDateTime

/**
 * Home-screen widget: the next deadline, what's left of this month's budget, and
 * buttons to talk to isha or start a typed chat. Everything comes from data on the
 * phone, so it works offline. It refreshes when deadlines or budget
 * change (see AppContainer) and every 30 minutes so "Today"/"Tomorrow" stay right.
 */
class IshaWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        update(context)
    }

    companion object {
        fun update(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(app, IshaWidget::class.java))
            if (ids.isEmpty()) return
            val container = (app as IshaApp).container
            val summary = widgetSummary(
                deadlines = container.deadlines.data.value.items,
                budget = container.budget.data.value,
                now = ZonedDateTime.now()
            )
            manager.updateAppWidget(ids, render(app, summary))
        }

        private fun render(context: Context, s: WidgetSummary): RemoteViews {
            return RemoteViews(context.packageName, R.layout.widget_isha).apply {
                setInt(R.id.widget_ask_icon, "setColorFilter", INK)
                setInt(R.id.widget_talk_icon, "setColorFilter", ON_ACCENT)

                setTextViewText(
                    R.id.widget_due_label,
                    if (s.overdue > 0) context.getString(R.string.widget_due_next) + " · ${s.overdue} overdue"
                    else context.getString(R.string.widget_due_next)
                )
                setTextColor(R.id.widget_due_label, if (s.overdue > 0) DANGER else MUTED)
                setTextViewText(R.id.widget_due_title, s.dueTitle)
                setTextColor(R.id.widget_due_title, INK)
                setTextViewText(R.id.widget_due_detail, s.dueDetail)
                setTextColor(R.id.widget_due_detail, MUTED)

                setTextColor(R.id.widget_budget_label, MUTED)
                setTextViewText(R.id.widget_budget_value, s.budgetValue)
                setTextColor(R.id.widget_budget_value, if (s.overBudget) DANGER else INK)
                setTextViewText(R.id.widget_budget_detail, s.budgetDetail)
                setTextColor(R.id.widget_budget_detail, if (s.overBudget) DANGER else MUTED)

                setOnClickPendingIntent(R.id.widget_header, open(context, null, 0))
                setOnClickPendingIntent(R.id.widget_ask, open(context, MainActivity.ACTION_NEW_CHAT, 1))
                setOnClickPendingIntent(R.id.widget_talk, open(context, MainActivity.ACTION_TALK, 2))
                setOnClickPendingIntent(R.id.widget_due, open(context, MainActivity.ACTION_OPEN_DUE, 3))
                setOnClickPendingIntent(R.id.widget_budget, open(context, MainActivity.ACTION_OPEN_BUDGET, 4))
            }
        }

        private fun open(context: Context, action: String?, requestCode: Int): PendingIntent =
            PendingIntent.getActivity(
                context,
                requestCode,
                MainActivity.actionIntent(context, action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        // Same values as the app theme (ui/theme/Color.kt).
        private const val INK = 0xFFEDEDEF.toInt()
        private const val MUTED = 0xFF9C9CA5.toInt()
        private const val DANGER = 0xFFFF6F61.toInt()
        private const val ON_ACCENT = 0xFF1B1108.toInt()
    }
}
