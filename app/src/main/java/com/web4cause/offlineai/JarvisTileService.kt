package com.web4cause.offlineai

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Android Quick Settings tile letting the user toggle Jarvis WhatsApp Business
 * auto-reply ON/OFF with one swipe from the notification shade.
 */
class JarvisTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val settings = AppSettings(this)
        settings.jarvisEnabled = !settings.jarvisEnabled
        syncTileState()
        OfflineAiWidgetProvider.refreshAll(this)
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val enabled = AppSettings(this).jarvisEnabled
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Jarvis AI"
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            tile.subtitle = if (enabled) "ON • WA Biz" else "OFF"
        }
        tile.updateTile()
    }
}
