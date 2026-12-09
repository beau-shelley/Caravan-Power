package com.caravan.monitor.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/** Android Auto entry point: the caravan's vitals (same as the home-screen widget) on the car screen. */
class CaravanCarAppService : CarAppService() {
    // Sideloaded (not from the Play Store), so accept any Android Auto host.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = VitalsCarScreen(carContext)
    }
}
