package com.life.app.reminders

import android.content.Context
import com.life.app.data.AppData

object LifeAlarms {
    fun schedule(context: Context, data: AppData) {
        WantScheduler.scheduleAll(context, data)
        GlanceScheduler.schedule(context, data)
    }
}
