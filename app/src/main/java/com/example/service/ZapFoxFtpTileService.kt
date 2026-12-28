package com.example.service

import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.BeamBridgeApplication
import com.example.R

class ZapFoxFtpTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val app = application as? BeamBridgeApplication ?: return
        renderTile(isRunning = app.ftpServer.state.value.isRunning)
    }

    override fun onClick() {
        super.onClick()
        val app = application as? BeamBridgeApplication ?: return
        val currentlyRunning = app.ftpServer.state.value.isRunning
        if (currentlyRunning) {
            BeamBridgeForegroundService.stopFtpServer(this)
            renderTile(isRunning = false)
        } else {
            runCatching { BeamBridgeForegroundService.startFtpServer(this) }
                .onSuccess { renderTile(isRunning = true) }
                .onFailure { renderTile(isRunning = false) }
        }
    }

    private fun renderTile(isRunning: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.qs_tile_ftp_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_ftp)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(
                if (isRunning) R.string.qs_tile_state_active else R.string.qs_tile_state_off
            )
        }
        tile.updateTile()
    }
}
