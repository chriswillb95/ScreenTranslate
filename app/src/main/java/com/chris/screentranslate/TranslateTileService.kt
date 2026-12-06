package com.chris.screentranslate

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** The "Translate screen" tile in the pull-down Quick Settings panel. */
class TranslateTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val service = TranslateAccessibilityService.instance
        if (service == null) {
            // Not set up yet: open the app so the user can switch the service on.
            openApp()
            return
        }
        service.onTileTapped()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val ready = TranslateAccessibilityService.instance != null
        // Always clickable: when not set up, a tap opens the app instead.
        tile.state = Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        tile.subtitle = if (ready) "Tap to translate" else "Tap to set up"
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(
                this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
