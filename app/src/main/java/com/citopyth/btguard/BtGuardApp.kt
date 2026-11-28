package com.citopyth.btguard

import android.app.Application
import com.citopyth.btguard.data.DeviceStore
import com.citopyth.btguard.guard.Alarm

class BtGuardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DeviceStore.init(this)
        Alarm.ensureChannels(this)
    }
}
