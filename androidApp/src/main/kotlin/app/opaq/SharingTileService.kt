package app.opaq

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The "Share my location" Quick Settings tile, like the iOS Control Center toggle (see
 * [QuickControls]). Works only on an unlocked phone: on the lock screen it asks to unlock first.
 */
class SharingTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        show()
    }

    override fun onClick() {
        super.onClick()
        val app = OpaqApp.from(this)
        unlockAndRun {
            if (!app.engine.state.value.sharing) {
                // Newer Android only lets an app start its location service while it's on screen, so
                // turning sharing on goes through a see-through screen that closes itself.
                val intent = Intent(this, QuickActionActivity::class.java)
                    .setAction(QuickControls.ACTION_START)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startActivityAndCollapse(PendingIntent.getActivity(this, 3, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
            } else {
                app.scope.launch {
                    QuickControls.run(app, QuickControls.ACTION_PAUSE, null)
                    withContext(Dispatchers.Main) { show() }
                }
            }
        }
    }

    private fun show() {
        val tile = qsTile ?: return
        val s = OpaqApp.from(this).engine.state.value
        val hasCircle = s.circles.any { it.confirmed }
        tile.label = "Share my location"
        tile.state = when {
            !hasCircle -> Tile.STATE_UNAVAILABLE
            s.sharing -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !hasCircle -> "No circle yet"
                s.sharing -> "On"
                else -> "Paused"
            }
        }
        tile.updateTile()
    }
}
