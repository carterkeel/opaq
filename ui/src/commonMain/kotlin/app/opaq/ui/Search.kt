package app.opaq.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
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

/**
 * A search bar at the top of a list of people, always there: a magnifying glass and "Search N
 * people" in a pill lined up with the rows below it. Tapping it brings up the keyboard
 * ([onFocus] is told, so the list can make room); a close button fades in while searching, and
 * clears the search and puts the keyboard away.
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
    Row(
        modifier
            .fillMaxWidth()
            // Its right end lines up with the info buttons' circles in the rows below (the icon's
            // drawing stops 22 dp from the edge); its left with the faces, 24 dp in.
            .padding(start = 24.dp, end = 22.dp)
            .height(44.dp)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp, 44.dp), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        }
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
        IconButton(
            onClick = { search.query = ""; focusManager.clearFocus() },
            enabled = search.active,
            modifier = Modifier.graphicsLayer { alpha = closeAlpha },
        ) {
            Icon(AppIcons.Close, contentDescription = if (search.active) "Close search" else null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}
