package app.opaq.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/** One open screen. [id] is its own for as long as it's open, so what was typed there stays with it. */
internal class Screen(val id: Int, val route: Route)

/**
 * The screens open over the map, the map itself first. Saved when the system stops the app in the
 * background (Android), so it comes back where you were.
 *
 * Invites being opened aren't saved: [Route.Join] holds the invite's secret, which mustn't be in
 * the saved state the system keeps outside Opaq's encryption. The screen they were opened from shows.
 * Nor is anything typed or read that's secret: see what each screen uses `rememberSaveable` for.
 */
internal class ScreenStack(saved: List<Screen> = emptyList()) {
    private val screens = mutableStateListOf<Screen>().apply { addAll(saved.ifEmpty { listOf(Screen(0, Route.Home)) }) }

    val size: Int get() = screens.size
    fun toList(): List<Screen> = screens.toList()

    fun push(r: Route) {
        screens.add(Screen(screens.maxOf { it.id } + 1, r))
    }

    /** Closes the top screen. Returns what closed, so its state can be forgotten. */
    fun pop(): List<Screen> = if (screens.size > 1) listOf(screens.removeAt(screens.lastIndex)) else emptyList()

    /** Closes every screen over the map. */
    fun home(): List<Screen> = buildList { while (screens.size > 1) add(screens.removeAt(screens.lastIndex)) }

    companion object {
        val Saver: Saver<ScreenStack, Any> = listSaver(
            save = { stack -> stack.toList().mapNotNull { s -> encode(s.route)?.let { "${s.id}|$it" } } },
            restore = { saved ->
                ScreenStack(saved.mapNotNull { text -> decode(text.substringAfter('|'))?.let { Screen(text.substringBefore('|').toInt(), it) } })
            },
        )

        /** A route as text (ids have no '|' in them), or null for one that mustn't be saved. */
        internal fun encode(r: Route): String? = when (r) {
            Route.Home -> "home"
            is Route.Profile -> "profile|${r.circleId}|${r.pubkey}"
            is Route.Add -> "add|${r.circleId}"
            is Route.Join -> null
            Route.Settings -> "settings"
            is Route.SettingsPage -> "section|${r.section.name}"
            Route.EditProfile -> "edit"
            Route.JoinOptions -> "join"
            Route.Backup -> "backup"
            Route.Restore -> "restore"
            Route.SecurityLog -> "log"
            is Route.CircleInfo -> "circle|${r.circleId}"
            is Route.History -> "history|${r.circleId}|${r.pubkey}"
            Route.Places -> "places"
            Route.Diagnostics -> "diagnostics"
            is Route.Place -> if (r.id == null) "place" else "place|${r.id}"
        }

        internal fun decode(text: String): Route? {
            val p = text.split('|')
            fun arg(i: Int) = p.getOrNull(i).orEmpty()
            return when (p[0]) {
                "home" -> Route.Home
                "profile" -> Route.Profile(arg(1), arg(2))
                "add" -> Route.Add(arg(1))
                "settings" -> Route.Settings
                "section" -> SettingsSection.entries.firstOrNull { it.name == arg(1) }?.let { Route.SettingsPage(it) }
                "edit" -> Route.EditProfile
                "join" -> Route.JoinOptions
                "backup" -> Route.Backup
                "restore" -> Route.Restore
                "log" -> Route.SecurityLog
                "circle" -> Route.CircleInfo(arg(1))
                "history" -> Route.History(arg(1), arg(2))
                "places" -> Route.Places
                "diagnostics" -> Route.Diagnostics
                "place" -> Route.Place(p.getOrNull(1))
                else -> null
            }
        }
    }
}
