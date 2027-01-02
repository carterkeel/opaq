package app.opaq.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp

/** What a list of people is filtered by, typed into its search bar. */
@Stable
class PeopleSearch {
    var query by mutableStateOf("")

    /** The search bar has the keyboard. */
    var focused by mutableStateOf(false)

    /** Someone is searching: typing, or something is typed. */
    val active: Boolean get() = focused || query.isNotEmpty()

    /** The text to match names against, or null while nothing is typed. */
    val filter: String? get() = query.trim().takeIf { it.isNotEmpty() }
}

/**
 * Whether [name] (or "You", for yourself) matches the search: a word starting with what was typed,
 * or, from two letters on, anywhere in the name.
 */
fun matchesSearch(name: String, isMe: Boolean, filter: String): Boolean {
    val f = filter.lowercase()
    val shown = (if (isMe) "you $name" else name).lowercase()
    return shown.split(' ', '-', '.').any { it.startsWith(f) } || (f.length > 1 && f in shown)
}

/** "Search 4 people", or "Search 1 person". */
fun searchPeopleLabel(count: Int) = "Search $count ${if (count == 1) "person" else "people"}"

/** The search bar's height. Its ends are half this, so the bar is a pill. */
private val SEARCH_BAR_HEIGHT = 44.dp

/** The bar's corner radius. */
val SEARCH_BAR_RADIUS = SEARCH_BAR_HEIGHT / 2

/**
 * The gap between the search bar and the people sheet's edges, the same at the top and the sides.
 * The faces in the list start, and the info buttons' circles end, this far in too.
 */
val PEOPLE_GUTTER = 24.dp

/**
 * The people sheet's corner radius: concentric with the search bar's ends, which sit [PEOPLE_GUTTER]
 * inside it (sheet radius = bar radius + gap).
 */
val PEOPLE_SHEET_RADIUS = SEARCH_BAR_RADIUS + PEOPLE_GUTTER

/**
 * How far the close button's pressed circle sits in from the bar's edge, the same all round, so the
 * circle shares the bar's corner centre ([concentricRadius]).
 */
private val SEARCH_CLOSE_INSET = 2.dp

/**
 * A search bar at the top of a list of people, always there: a magnifying glass and "Search N
 * people" in a pill lined up with the rows below it. Tapping it brings up the keyboard
 * ([onFocus] is told, so the list can make room); a close button fades in while searching, and
 * clears the search and puts the keyboard away.
 *
 * The glass and the close button each sit in a square as tall as the bar, so their centres are the
 * centres of the pill's round ends, and the close button's pressed circle keeps an even gap to the
 * bar all the way round (radius = bar radius minus that gap).
 */
@Composable
fun SearchBar(
    count: Int,
    search: PeopleSearch,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    val label = searchPeopleLabel(count)
    val closeAlpha by animateFloatAsState(if (search.active) 1f else 0f, tween(160), label = "searchClose")
    val closeInteraction = remember { MutableInteractionSource() }
    val closeShape = RoundedCornerShape(concentricRadius(SEARCH_BAR_RADIUS, SEARCH_CLOSE_INSET))
    Row(
        modifier
            .fillMaxWidth()
            // In from both sides by the gutter, lined up with the faces and the info buttons' circles below.
            .padding(horizontal = PEOPLE_GUTTER)
            .height(SEARCH_BAR_HEIGHT)
            .clip(RoundedCornerShape(SEARCH_BAR_RADIUS))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(SEARCH_BAR_HEIGHT), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        }
        // Keeps the text where it was (48 dp in) now the glass sits on the corner centre.
        Spacer(Modifier.width(4.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (search.query.isEmpty()) Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            BasicTextField(
                value = search.query,
                onValueChange = { search.query = it.take(40) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged {
                        if (it.isFocused && !search.focused) onFocus()
                        search.focused = it.isFocused
                    }
                    .semantics { contentDescription = label },
            )
        }
        Box(
            Modifier
                .size(SEARCH_BAR_HEIGHT)
                .graphicsLayer { alpha = closeAlpha }
                .clickable(
                    interactionSource = closeInteraction,
                    indication = null,
                    enabled = search.active,
                    role = Role.Button,
                ) { search.query = ""; focusManager.clearFocus() },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .padding(SEARCH_CLOSE_INSET)
                    .fillMaxSize()
                    .clip(closeShape)
                    .indication(closeInteraction, ripple()),
            )
            Icon(AppIcons.Close, contentDescription = if (search.active) "Close search" else null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}
