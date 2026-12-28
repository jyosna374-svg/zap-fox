package com.example.service

import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.BeamBridgeApplication
import com.example.R

class ZapFoxBridgeTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val app = application as? BeamBridgeApplication ?: return
        renderTile(isActive = app.bridgeServer.state.value.isPcBridgeActive)
    }

    override fun onClick() {
        super.onClick()
        val app = application as? BeamBridgeApplication ?: return
        val currentlyActive = app.bridgeServer.state.value.isPcBridgeActive
        if (currentlyActive) {
            BeamBridgeForegroundService.stop(this)
            renderTile(isActive = false)
        } else {
            runCatching { BeamBridgeForegroundService.startPcBridge(this) }
                .onSuccess { renderTile(isActive = true) }
                .onFailure { renderTile(isActive = false) }
        }
    }

    private fun renderTile(isActive: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.qs_tile_bridge_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_bridge)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(
                if (isActive) R.string.qs_tile_state_active else R.string.qs_tile_state_off
            )
        }
        tile.updateTile()
    }
}
