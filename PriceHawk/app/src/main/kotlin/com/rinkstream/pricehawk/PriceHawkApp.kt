package com.rinkstream.pricehawk

import android.app.Application
import com.rinkstream.pricehawk.data.Repository
import com.rinkstream.pricehawk.work.Notifier
import com.rinkstream.pricehawk.work.Scheduler

class PriceHawkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.createChannel(this)
        Scheduler.schedule(this, Repository.get(this).state.value.settings.checkIntervalHours)
    }
}
