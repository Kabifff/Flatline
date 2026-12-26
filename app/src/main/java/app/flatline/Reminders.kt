package app.flatline

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Reminds you to repeat a drain test, so the history shows how the phone ages. */
class Reminders : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        RunService.channel(ctx, "reminder", "Test reminders", NotificationManager.IMPORTANCE_DEFAULT)
        ctx.getSystemService(NotificationManager::class.java).notify(7, Notification.Builder(ctx, "reminder").setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(if (i.action=="app.flatline.SCHEDULE") "Your scheduled benchmark" else "Time to repeat your drain test").setContentText("See how the battery and speed have changed").setAutoCancel(true).setContentIntent(RunService.openApp(ctx)).build())
        if (i.action == "app.flatline.SCHEDULE") return
        Store(ctx).prefs.edit().putLong("remindedAt", System.currentTimeMillis()).apply()
    }

    companion object {
        private const val DAY = 86_400_000L
        /** When to remind next, or null when there is nothing to remind about. */
        fun due(months: Int, lastDrain: Long?, reminded: Long, now: Long): Long? {
            if (months <= 0 || lastDrain == null) return null
            val t = lastDrain + months * 30 * DAY
            return if (reminded >= t) null else maxOf(t, now + 60_000)
        }
        fun schedule(ctx: Context) {
            val store = Store(ctx); val am = ctx.getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(ctx, 1, Intent(ctx, Reminders::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val last = store.all().filter { it.mode == Mode.DRAIN }.maxOfOrNull { it.wall }
            val at = due(store.prefs.getInt("remindMonths", 0), last, store.prefs.getLong("remindedAt", 0), System.currentTimeMillis())
            if (at == null) am.cancel(pi) else am.set(AlarmManager.RTC, at, pi)
        }
    }
}
