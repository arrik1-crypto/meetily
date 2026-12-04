package com.meetily.mobile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile: one tap from anywhere to open the recording screen
 * (which enforces the consent gate and mic permission itself). While a
 * recording is running the tile shows active and reopens that session.
 *
 * Tapped on a locked phone, it asks for the unlock first: the recording
 * screen starts recording as it opens, and that is not for whoever picks
 * the phone up.
 */
class RecordTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let { tile ->
            tile.state =
                if (RecordingService.isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.updateTile()
        }
    }

    override fun onClick() {
        // During a recording this reaches the screen showing it rather than
        // stacking a second one (see RecordingActivity in the manifest).
        val intent = Intent(this, RecordingActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14 and later open the screen only once the lock
            // screen is out of the way.
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this, 0, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        } else if (unlocksFirst(Build.VERSION.SDK_INT, isLocked)) {
            // Earlier versions would open it under the lock screen, where
            // it starts recording unseen. Nothing runs if the unlock is
            // cancelled.
            unlockAndRun { launchBefore14(intent) }
        } else {
            launchBefore14(intent)
        }
    }

    @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
    private fun launchBefore14(intent: Intent) {
        startActivityAndCollapse(intent)
    }

    companion object {
        /**
         * Whether a tap on the tile has to wait for the phone to be
         * unlocked: before Android 14, whenever the lock screen is up
         * ([locked], TileService.isLocked). From Android 14 the system does
         * the waiting itself.
         */
        internal fun unlocksFirst(sdkInt: Int, locked: Boolean): Boolean = sdkInt < 34 && locked
    }
}
