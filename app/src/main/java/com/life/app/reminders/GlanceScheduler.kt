package com.life.app.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.life.app.data.AppData
import com.life.app.data.GlancePlan
import java.time.ZoneId

object GlanceScheduler {
    fun schedule(
        context: Context,
        data: AppData,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (edit in GlancePlan.edits(data, nowMs, zone)) {
            val pi = pending(context, edit.code)
            if (edit.cancel || edit.at == null) {
                am.cancel(pi)
            } else {
                val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
                if (exact) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, edit.at, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, edit.at, pi)
                }
            }
        }
    }

    private fun pending(context: Context, code: Int): PendingIntent {
        val kind = if (code == GlancePlan.CODE_EVENING) GlancePlan.KIND_EVENING else GlancePlan.KIND_MORNING
        val intent = Intent(context, GlanceReceiver::class.java).apply {
            putExtra(GlancePlan.EXTRA_KIND, kind)
        }
        return PendingIntent.getBroadcast(
            context,
            code,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
