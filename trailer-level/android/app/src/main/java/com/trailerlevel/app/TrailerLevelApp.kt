package com.trailerlevel.app

import android.app.Application

class TrailerLevelApp : Application() {
    lateinit var ble: LevelBle
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        ble = LevelBle(this)
    }

    companion object {
        lateinit var instance: TrailerLevelApp
            private set
    }
}
