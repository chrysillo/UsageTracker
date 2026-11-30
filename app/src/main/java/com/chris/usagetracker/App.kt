package com.chris.usagetracker

import android.app.Application
import com.chris.usagetracker.work.Scheduler

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Scheduler.ensure(this)
    }
}
