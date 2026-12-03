package app.opaq

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.opaq.core.model.AppState

/**
 * Android's quick controls, like the iOS Control Center controls and Shortcuts (OpaqShortcuts.swift):
 * the "Share my location" Quick Settings tile ([SharingTileService]) and the shortcuts in the app
 * icon's long-press menu (start or pause sharing, update my location, pause or resume a circle).
 *
 * They only change what this phone shares; none of them shows anyone's location. Each needs the
 * phone unlocked: the tile asks to unlock first, and launchers only open shortcuts once it is.
 * Starting sharing this way shows the usual "Sharing your location" notification, so it's never
 * turned on unnoticed.
 */
object QuickControls {
    const val ACTION_START = "app.opaq.action.START_SHARING"
    const val ACTION_PAUSE = "app.opaq.action.PAUSE_SHARING"
    const val ACTION_UPDATE = "app.opaq.action.UPDATE_LOCATION"
    const val ACTION_TOGGLE_CIRCLE = "app.opaq.action.TOGGLE_CIRCLE"
    const val EXTRA_CIRCLE = "circle"

    /** At most this many in the long-press menu: launchers show about four. */
    private const val MAX_SHORTCUTS = 4
    private const val CIRCLE_PREFIX = "circle:"

    /** What the shortcuts and tile show, so they're only rebuilt when it changes. */
    data class Summary(val sharing: Boolean, val circles: List<Triple<String, String, Boolean>>)

    fun summary(s: AppState) = Summary(s.sharing, s.circles.filter { it.confirmed }.map { Triple(it.id, it.name, it.paused) })

    /** Does [action] and returns the sentence to show (a toast), like the iOS Shortcuts dialog. */
    suspend fun run(app: OpaqApp, action: String?, circleId: String?): String {
        val engine = app.engine
        if (engine.recovery.value != null) return "Open Opaq first. It can't read its saved data right now."
        val s = engine.state.value
        if (s.circles.none { it.confirmed }) return "You're not sharing with any circle yet. Open Opaq to create or join one."
        return when (action) {
            ACTION_START -> {
                if (s.sharing) return "You're already sharing your location."
                engine.setSharing(true)
                app.ensureSharingService()
                when {
                    !hasLocationPermission(app) -> "Sharing is on, but Opaq doesn't have location access. Open Opaq to allow it."
                    !app.canShowSharingNotification() -> "Sharing is on, but Opaq's notifications are off, so nothing is sent. Open Opaq to fix it."
                    else -> "Sharing your location again."
                }
            }
            ACTION_PAUSE -> {
                if (!s.sharing) return "Sharing is already paused."
                engine.setSharing(false)
                "Sharing paused until you turn it back on."
            }
            ACTION_UPDATE -> {
                if (!s.sharing) return "Sharing is paused, so nothing was sent."
                if (!hasLocationPermission(app)) return "Opaq doesn't have location access. Open Opaq to allow it."
                app.refreshMyLocation()
                "Checking where you are. If you've moved, your circles see it straight away."
            }
            ACTION_TOGGLE_CIRCLE -> {
                val c = s.circles.firstOrNull { it.id == circleId && it.confirmed }
                    ?: return "That circle isn't on this phone any more."
                if (c.paused) {
                    engine.setCirclePaused(c.id, false)
                    if (s.sharing) "Sharing with ${c.name} again." else "${c.name} is no longer paused, but all sharing is paused. Start sharing to send your location."
                } else {
                    engine.setCirclePaused(c.id, true)
                    "Sharing with ${c.name} paused until you turn it back on."
                }
            }
            else -> "Opaq didn't recognise that shortcut."
        }
    }

    /** Brings the long-press shortcuts and the Quick Settings tile up to date with [summary]. */
    fun refresh(context: Context, summary: Summary) {
        TileService.requestListeningState(context, ComponentName(context, SharingTileService::class.java))
        try {
            val shortcuts = shortcuts(context, summary)
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
            // A circle that's gone: a copy pinned to the home screen says so instead of doing nothing.
            val kept = shortcuts.map { it.id }.toSet()
            val gone = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                .map { it.id }
                .filter { it.startsWith(CIRCLE_PREFIX) && it !in kept && summary.circles.none { c -> CIRCLE_PREFIX + c.first == it } }
            if (gone.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(context, gone, "That circle isn't on this phone any more.")
        } catch (t: Throwable) {
            // Rate-limited or refused by the launcher: the next change tries again.
            Log.w("Opaq", "could not update shortcuts: ${t.message}")
        }
    }

    private fun shortcuts(context: Context, summary: Summary): List<ShortcutInfoCompat> {
        if (summary.circles.isEmpty()) return emptyList()
        // Shortcuts belong to the launcher entry: whichever app icon is chosen (activity-aliases).
        val entry = launcherEntry(context)
        val max = minOf(MAX_SHORTCUTS, ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).takeIf { it > 0 } ?: MAX_SHORTCUTS)
        val list = mutableListOf<ShortcutInfoCompat>()
        fun add(id: String, short: String, long: String, icon: Int, action: String, circle: String? = null) {
            if (list.size >= max) return
            val intent = Intent(context, QuickActionActivity::class.java).setAction(action)
            if (circle != null) intent.putExtra(EXTRA_CIRCLE, circle)
            list += ShortcutInfoCompat.Builder(context, id)
                .setShortLabel(short)
                .setLongLabel(long)
                .setIcon(IconCompat.createWithResource(context, icon))
                .setIntent(intent)
                .setRank(list.size)
                .apply { if (entry != null) setActivity(entry) }
                .build()
        }
        if (summary.sharing) {
            add("sharing", "Pause sharing", "Pause sharing with everyone", R.drawable.ic_shortcut_pause, ACTION_PAUSE)
            add("update", "Update location", "Update my location", R.drawable.ic_shortcut_locate, ACTION_UPDATE)
        } else {
            add("sharing", "Start sharing", "Start sharing my location", R.drawable.ic_shortcut_share, ACTION_START)
        }
        for ((id, name, paused) in summary.circles) {
            add(
                CIRCLE_PREFIX + id,
                if (paused) "Resume $name" else "Pause $name",
                if (paused) "Start sharing with $name again" else "Pause sharing with $name",
                R.drawable.ic_shortcut_circle,
                ACTION_TOGGLE_CIRCLE,
                id,
            )
        }
        return list
    }

    private fun launcherEntry(context: Context): ComponentName? {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        return context.packageManager.queryIntentActivities(launcher, 0).firstOrNull()?.activityInfo?.let { ComponentName(it.packageName, it.name) }
    }

    private fun hasLocationPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
}
