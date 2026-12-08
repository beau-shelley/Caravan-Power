package com.caravan.monitor.auto

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/**
 * Android Auto entry point: shows the Level screen on the car display.
 * Only the trailer dongle's Bluetooth link and a 2 Hz screen refresh run, and
 * only while the screen is open on the car; nothing else in the app changes.
 */
class LevelCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        // Sideloaded app (not from Play): accept any Android Auto host.
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(applicationContext)
            .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
            .build()

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = LevelCarScreen(carContext)
    }
}
