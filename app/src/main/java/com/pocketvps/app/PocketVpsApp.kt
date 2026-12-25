package com.pocketvps.app

import android.app.Application
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.service.VpsForegroundService

class PocketVpsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        VpsForegroundService.ensureChannels(this)
        VpsController.get(this)
    }
}
