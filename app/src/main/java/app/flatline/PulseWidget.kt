package app.flatline

import android.appwidget.*
import android.content.*
import android.widget.RemoteViews

class PulseWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        refresh(context,RunService.live.value)
    }

    companion object {
        fun refresh(ctx: Context, live: Live?) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx,PulseWidget::class.java))
            if (ids.isEmpty()) return
            val view = RemoteViews(ctx.packageName, R.layout.pulse)
            val text = if(live == null) "Open Flatline" else if(live.config.startC>0)
                "Precision in progress" else "${live.phase?.label ?: live.mode.label}  /  ${live.sample.level}%  ·  ${live.sample.batC}°"
            view.setTextViewText(R.id.status,text)
            view.setOnClickPendingIntent(R.id.pulse,RunService.openApp(ctx))
            mgr.updateAppWidget(ids,view)
        }
    }
}
