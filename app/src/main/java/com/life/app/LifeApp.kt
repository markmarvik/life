package com.life.app

import android.app.Application
import com.life.app.watch.WatchCompanion

class LifeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        WatchCompanion.bindIfEnabled(this)
    }
}
