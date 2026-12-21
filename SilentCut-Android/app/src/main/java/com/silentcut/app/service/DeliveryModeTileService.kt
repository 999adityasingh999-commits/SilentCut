package com.silentcut.app.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.silentcut.app.data.FilterPreferences

/**
 * iQOO Control Center / Quick Settings tile ("Delivery Pass").
 * Tap cycles cleanly:
 *   OFF -> 30 min (Blinkit / Zepto) -> 1 hour (Swiggy / Zomato / Amazon) -> OFF
 */
class DeliveryModeTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val prefs = FilterPreferences(applicationContext)
        if (!prefs.isDeliveryPassActive()) {
            prefs.enableDeliveryPassMinutes(30)
        } else if (prefs.getDeliveryPassSelectedMinutes() <= 30) {
            prefs.enableDeliveryPassMinutes(60)
        } else {
            prefs.disableDeliveryPass()
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val prefs = FilterPreferences(applicationContext)
        if (prefs.isDeliveryPassActive()) {
            val mins = prefs.deliveryPassRemainingMinutes()
            tile.state = Tile.STATE_ACTIVE
            tile.label = "Delivery Pass"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "${mins}m left"
            }
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.label = "Delivery Pass"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "Off (30m / 1h)"
            }
        }
        tile.updateTile()
    }
}
