package com.clipear.plus

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class ClipEarTileService : TileService() {
    override fun onTileAdded() {
        super.onTileAdded()
        refresh()
    }

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        Prefs.setServiceEnabled(this, !Prefs.serviceEnabled(this))
        ClipAccessibilityService.syncControls(this)
        refresh()
        requestRefresh(this)
    }

    override fun onStopListening() {
        super.onStopListening()
        ClipAccessibilityService.restoreActiveWindow()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val enabled = Prefs.serviceEnabled(this)
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(if (enabled) R.string.tile_on else R.string.tile_off)
        }
        tile.updateTile()
    }

    companion object {
        fun requestRefresh(context: Context) {
            val component = ComponentName(context, ClipEarTileService::class.java)
            TileService.requestListeningState(context, component)
        }
    }
}
