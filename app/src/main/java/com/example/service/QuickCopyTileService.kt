package com.example.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.R

/**
 * Quick Settings tile: opens VaultPass's search to copy a username or password (the clipboard clears itself after the
 * user's delay). The backup for apps and browsers where autofill can't work.
 */
class QuickCopyTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.tile_quick_copy)
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        // On a locked device, the device is unlocked first.
        if (isLocked) unlockAndRun { openQuickCopy() } else openQuickCopy()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openQuickCopy() {
        val intent = AutofillPick.createQuickCopyIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14+ only accepts a PendingIntent here.
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
