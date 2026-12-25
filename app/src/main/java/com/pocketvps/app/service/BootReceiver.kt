package com.pocketvps.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pocketvps.app.data.VpsPrefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val prefs = VpsPrefs(context)
            if (prefs.autoStartBoot) {
                VpsController.get(context).startServerService()
            }
        }
    }
}
