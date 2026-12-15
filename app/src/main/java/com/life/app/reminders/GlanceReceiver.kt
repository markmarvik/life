package com.life.app.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.life.app.data.AndroidLifeRepository
import com.life.app.data.DayGlance
import com.life.app.data.GlancePlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

class GlanceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val kind = intent.getStringExtra(GlancePlan.EXTRA_KIND) ?: return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val data = AndroidLifeRepository(app).appDataFlow.first()
                val zone = ZoneId.systemDefault()
                val now = System.currentTimeMillis()
                val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                val lines = DayGlance.openLines(data, today, zone)
                when (kind) {
                    GlancePlan.KIND_MORNING -> {
                        if (lines.isNotEmpty()) {
                            GlanceNotifications.show(
                                app,
                                "Today",
                                lines.joinToString("\n"),
                                GlancePlan.CODE_MORNING,
                                openReview = false
                            )
                        }
                    }
                    GlancePlan.KIND_EVENING -> {
                        if (lines.isNotEmpty()) {
                            GlanceNotifications.show(
                                app,
                                "Review",
                                lines.joinToString("\n"),
                                GlancePlan.CODE_EVENING,
                                openReview = true
                            )
                        }
                    }
                }
                LifeAlarms.schedule(app, data)
            } finally {
                pending.finish()
            }
        }
    }
}
