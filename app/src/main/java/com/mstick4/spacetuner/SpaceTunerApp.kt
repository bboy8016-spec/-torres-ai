package com.mstick4.spacetuner

import android.app.Application

class SpaceTunerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AudioEngine.init(this)
    }
}
