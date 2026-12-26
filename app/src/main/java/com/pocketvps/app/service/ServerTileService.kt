package com.pocketvps.app.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile allowing one-tap PocketVPS server toggle directly from
 * the Android notification shade.
 */
class ServerTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val controller = VpsController.get(applicationContext)
        val running = controller.state.value.serviceRunning
        if (running) {
            controller.stopServerService()
        } else {
            controller.startServerService()
        }
        val tile = qsTile ?: return
        val nextRunning = !running
        tile.state = if (nextRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "PocketVPS"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (nextRunning) "Menyalakan..." else "Menghentikan..."
        }
        tile.updateTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val s = VpsController.get(applicationContext).state.value
        tile.state = if (s.serviceRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "PocketVPS"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (s.serviceRunning) "ON :${s.webPort}" else "OFF"
        }
        tile.updateTile()
    }
}
