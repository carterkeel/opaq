package app.opaq.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.opaq.core.PlaceAlerts
import app.opaq.core.model.AppState
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.Place
import app.opaq.core.model.Precision
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/** What every alert area screen says about where alerts are worked out (#151). */
private const val PLACES_PRIVATE = "Only you can see your places. Alerts are worked out on this phone from updates it already gets, and aren't sent to anyone."

/** Settings → Place alerts: the alert areas on this phone (#151). */
@Composable
fun PlacesScreen(state: AppState, onBack: () -> Unit, onOpen: (placeId: String?) -> Unit) {
    ScreenScaffold("Place alerts", onBack) {
        Caption("Get a notification when someone in your circles arrives at or leaves a place, like home or school.", Gutter.padding(bottom = 8.dp))
        state.places.forEach { p ->
            SettingsRow(p.name, placeSummary(state, p), AppIcons.Radius, onClick = { onOpen(p.id) })
        }
        if (state.places.size < PlaceAlerts.MAX_PLACES) {
            SettingsRow("Add a place", icon = AppIcons.Add, titleColor = MaterialTheme.colorScheme.primary, onClick = { onOpen(null) })
        }
        Caption(
            "$PLACES_PRIVATE They arrive while Opaq is running and connected, usually within a minute.",
            Gutter.padding(top = 16.dp),
        )
    }
}

private fun placeSummary(state: AppState, p: Place): String {
    val who = p.circleId?.let { id -> state.circles.firstOrNull { it.id == id }?.name } ?: "All circles"
    val alerts = when {
        !p.enabled -> "Off"
        p.onArrive && p.onLeave -> "Arrivals and departures"
        p.onArrive -> "Arrivals"
        p.onLeave -> "Departures"
        else -> "No alerts"
    }
    return "${Format.radius(p.radius)} · $who · $alerts"
}

/** Slider position (0..1) for a radius, on a log scale from 100 ft to 3 miles. */
private fun sliderOf(radius: Double): Float =
    ((ln(radius) - ln(PlaceAlerts.MIN_RADIUS)) / (ln(PlaceAlerts.MAX_RADIUS) - ln(PlaceAlerts.MIN_RADIUS))).toFloat().coerceIn(0f, 1f)

private fun radiusOf(slider: Float): Double {
    val r = exp(ln(PlaceAlerts.MIN_RADIUS) + slider * (ln(PlaceAlerts.MAX_RADIUS) - ln(PlaceAlerts.MIN_RADIUS)))
    // Round to steps that read well: 5 m under 200 m, 25 m under 1 km, then 100 m.
    val step = when { r < 200 -> 5.0; r < 1000 -> 25.0; else -> 100.0 }
    return (kotlin.math.round(r / step) * step).coerceIn(PlaceAlerts.MIN_RADIUS, PlaceAlerts.MAX_RADIUS)
}

/**
 * Adding or changing one alert area (#151). The map stays put at the top while the settings
 * scroll under it, so moving the map never scrolls the screen. While the keyboard is open it
 * slides away, leaving the name field and the button above the keyboard.
 */
@Composable
fun PlaceScreen(state: AppState, me: String, placeId: String?, actions: Actions, onBack: () -> Unit) {
    val existing = state.places.firstOrNull { it.id == placeId }
    val starts = placeStarts(state, me)
    // A new place starts where you are, or where anyone in your circles is.
    val start = remember {
        existing?.let { it.lat to it.lon }
            ?: state.locations.values.firstNotNullOfOrNull { it[me] }?.let { it.lat to it.lon }
            ?: state.locations.values.flatMap { it.values }.firstOrNull()?.let { it.lat to it.lon }
            ?: (0.0 to 0.0)
    }
    var at by remember { mutableStateOf(start) }
    // The person the place was last put on, and the name that filled in for them (replaced if you
    // pick someone else, kept once you've typed your own).
    var picked by remember { mutableStateOf<String?>(null) }
    var autoName by remember { mutableStateOf<String?>(null) }
    var jump by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var radius by remember { mutableDoubleStateOf(existing?.radius ?: PlaceAlerts.DEFAULT_RADIUS) }
    var circleId by remember { mutableStateOf(existing?.circleId) }
    var onArrive by remember { mutableStateOf(existing?.onArrive ?: true) }
    var onLeave by remember { mutableStateOf(existing?.onLeave ?: false) }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    var confirmDelete by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var showAll by remember { mutableStateOf(false) }
    val platform = LocalPlatform.current

    /** Puts the place where [s] is (or says why not) and names it after them. */
    fun pick(s: PlaceStart) {
        val loc = s.loc
        if (loc == null) {
            platform.showMessage("${s.info.name} shares only an approximate location. Move the map and tap the spot instead.")
            return
        }
        at = loc.lat to loc.lon
        picked = s.info.pubkey
        jump++
        // Name it after them, unless you've typed a name of your own.
        if (name.isBlank() || name == autoName) {
            val auto = placeName(s, me)
            name = auto.orEmpty()
            autoName = auto
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(if (existing == null) "New place" else "Edit place", onBack) {
            if (existing != null) {
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(AppIcons.Delete, contentDescription = "Delete place", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
        val canStart = starts.any { !it.approximate }
        // While the keyboard is open (typing the name), the map, the hint and the people slide up
        // under the top bar, so the name field and the button stay in sight above the keyboard:
        // with them in place, the keyboard left the settings no room at all. They stay on the
        // screen while hidden, so the map doesn't reload or lose its place.
        val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val shown by animateFloatAsState(if (keyboardOpen) 0f else 1f, tween(250), label = "map shown")
        Column(Modifier.fillMaxWidth().foldUp { shown }.then(if (keyboardOpen) Modifier.clearAndSetSemantics {} else Modifier)) {
        // A little shorter with the row of people under it, to leave room for the settings.
        Box(Modifier.fillMaxWidth().height(if (canStart) 230.dp else 260.dp).padding(horizontal = 16.dp).clip(RoundedCornerShape(20.dp))) {
            PlacePickerMap(
                at.first, at.second, radius, state.darkMap,
                onPick = { lat, lon -> at = lat to lon; picked = null },
                modifier = Modifier.fillMaxSize(),
                jump = jump,
            )
        }
        // The hint and the people stay put under the map. What scrolls up behind them fades into
        // the background just below, rather than running into the text.
        val now = rememberNow()
        val on = starts.firstOrNull { it.info.pubkey == picked }?.loc
        val hint = when {
            on != null && picked == me -> if (now - on.time < 60) "Where you are now. Tap the map to move it." else "Where you were ${Format.ago(now - on.time)}. Tap the map to move it."
            on != null -> starts.first { it.info.pubkey == picked }.info.name.let { n ->
                if (now - on.time < 60) "Where $n is now. Tap the map to move it." else "Where $n was ${Format.ago(now - on.time)}. Tap the map to move it."
            }
            canStart -> "Tap someone to go to them, or tap a spot on the map."
            else -> "Move the map and tap where the place should be."
        }
        Caption(hint, Gutter.padding(top = 8.dp, bottom = 4.dp))
        if (canStart) PlaceStartRow(starts, me, picked, onPick = { pick(it) }, onAll = { showAll = true })
        }
        val scroll = rememberScrollState()
        val ground = MaterialTheme.colorScheme.background
        val focus = LocalFocusManager.current
        // Once the map has slid away, show the settings from the top, the name field's label
        // included: keeping the field in sight while the gap was still small leaves them scrolled.
        LaunchedEffect(keyboardOpen) {
            if (keyboardOpen) {
                snapshotFlow { shown }.first { it == 0f }
                scroll.animateScrollTo(0)
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
        Column(
            // Room above the name field for its label, which sits on the field's top edge.
            Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 18.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text("Name") },
                placeholder = { Text("Home") },
                singleLine = true,
                // Done closes the keyboard, bringing the map back. Clearing focus as well stops iOS
                // offering "Select All" over the people once the keyboard has gone.
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                shape = RoundedCornerShape(14.dp),
                modifier = Gutter.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text("Radius: ${Format.radius(radius)}", style = MaterialTheme.typography.bodyLarge, modifier = Gutter)
            Slider(value = sliderOf(radius), onValueChange = { radius = radiusOf(it) }, modifier = Gutter.fillMaxWidth())

            SectionHeader("Watch")
            ChoiceRow("Everyone in all your circles", icon = AppIcons.People, selected = circleId == null, onClick = { circleId = null })
            state.circles.forEach { c ->
                ChoiceRow("Only ${c.name}", icon = AppIcons.Circles, selected = circleId == c.id, onClick = { circleId = c.id })
            }

            SectionHeader("Tell me when someone")
            SwitchRow("Arrives", null, onArrive, AppIcons.Arrive) { onArrive = it }
            SwitchRow("Leaves", null, onLeave, AppIcons.Depart) { onLeave = it }
            if (existing != null) SwitchRow("Alerts for this place", if (enabled) "On" else "Off, and hidden from the map", enabled) { enabled = it }

            Spacer(Modifier.height(16.dp))
            Caption(PLACES_PRIVATE, Gutter.padding(top = 8.dp))
        }
        Box(
            Modifier.fillMaxWidth().height(20.dp)
                .graphicsLayer { alpha = (scroll.value / 40f).coerceIn(0f, 1f) }
                .background(Brush.verticalGradient(listOf(ground, ground.copy(alpha = 0f)))),
        )
        // The same fade at the bottom, above the button, while there's more to scroll to.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(20.dp)
                .graphicsLayer { alpha = ((scroll.maxValue - scroll.value) / 40f).coerceIn(0f, 1f) }
                .background(Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground))),
        )
        }
        // Always in reach, however far the settings are scrolled.
        PrimaryButton(
            if (existing == null) "Add place" else "Save",
            onClick = {
                saving = true
                actions.savePlace(
                    Place(existing?.id.orEmpty(), name, at.first, at.second, radius, circleId, onArrive, onLeave, enabled),
                    done = onBack,
                    failed = { saving = false },
                )
            },
            modifier = Gutter.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
            enabled = !saving && name.isNotBlank() && (onArrive || onLeave),
        )
    }

    if (showAll) PlacePeopleSheet(starts, me, picked, onPick = { showAll = false; pick(it) }, onDismiss = { showAll = false })

    if (confirmDelete && existing != null) {
        ConfirmSheet(
            title = "Delete ${existing.name}?",
            text = "You'll stop getting alerts for it.",
            confirm = "Delete",
            destructive = true,
            onConfirm = { confirmDelete = false; actions.deletePlace(existing.id, done = onBack) },
            onDismiss = { confirmDelete = false },
        )
    }
}

/**
 * Shows the bottom [fraction] of what it wraps (1 all of it, 0 none), the rest slid up out of
 * sight and clipped. What's inside keeps its size, so a map in it isn't resized at every step.
 */
private fun Modifier.foldUp(fraction: () -> Float): Modifier = clipToBounds().layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(minHeight = 0))
    val height = (content.height * fraction().coerceIn(0f, 1f)).roundToInt()
    layout(content.width, height) { content.place(0, height - content.height) }
}

/**
 * Someone a place can be put on: [loc] is their newest exact location, null if they share only
 * roughly, and [latest] the newest update this phone has from them, exactly or not.
 */
private class PlaceStart(val info: AvatarInfo, val loc: MemberLocation?, val latest: MemberLocation) {
    val approximate get() = loc == null
    val time get() = latest.time

    /** Whether they've paused or not been heard from for a while, as the map shows it. */
    fun offline(now: Long) = latest.status == MemberLocation.PAUSED || Format.isOffline(latest, now)

    /**
     * The same ring as on the map: grey for someone paused or offline, otherwise blue where this
     * phone knows exactly where they are and green where it knows only roughly.
     */
    fun ring(now: Long) = when {
        offline(now) -> Format.Ring.OFFLINE
        approximate -> Format.Ring.APPROXIMATE
        else -> Format.Ring.EXACT
    }
}

/**
 * The people a place can be put on: you first, then everyone in your circles who has shared a
 * location, the most recently heard from first, each at their newest exact location from any
 * circle. Someone who shares only roughly (#157) comes last and can't be picked: their dot can be
 * a mile off. Only locations this phone already has are used; nothing is asked for or sent.
 */
private fun placeStarts(state: AppState, me: String): List<PlaceStart> {
    val names = state.circles.flatMap { it.members }.associate { it.pubkey to it.name }
    val people = (listOf(me) + state.circles.flatMap { c -> c.members.map { it.pubkey } }).distinct()
    return people.mapNotNull { pubkey ->
        val shared = state.circles.mapNotNull { state.locations[it.id]?.get(pubkey) }
        if (shared.isEmpty()) return@mapNotNull null
        val exact = shared.filter { it.precision == null || it.precision == Precision.EXACT }.maxByOrNull { it.time }
        PlaceStart(avatarFor(state, pubkey, me, names[pubkey].orEmpty()), exact, shared.maxBy { it.time })
    }.sortedWith(compareBy({ it.info.pubkey != me }, { it.approximate }, { -it.time }))
}

/** The name a place gets when it's put on someone: "Sam's". None for your own spot. */
private fun placeName(s: PlaceStart, me: String): String? =
    if (s.info.pubkey == me) null else "${s.info.name}'s".take(40)

/**
 * What the row under the map calls each person: "You", otherwise their first name, or their whole
 * name where two people share a first name.
 */
private fun shortNames(starts: List<PlaceStart>, me: String): Map<String, String> {
    val first = starts.associate { s -> s.info.pubkey to s.info.name.trim().substringBefore(' ').ifBlank { s.info.name } }
    val shared = first.filterKeys { it != me }.values.groupingBy { it.lowercase() }.eachCount()
    return starts.associate { s ->
        val key = s.info.pubkey
        key to when {
            key == me -> "You"
            (shared[first.getValue(key).lowercase()] ?: 0) > 1 -> s.info.name
            else -> first.getValue(key)
        }
    }
}

/**
 * A row of faces under the place map: tapping one moves the place to where they are. It shows as
 * many people as fit without scrolling; when there are more, the last place says "+N" and opens
 * everyone in a list ([onAll]). Whoever was picked from that list takes a place in the row.
 */
@Composable
private fun PlaceStartRow(starts: List<PlaceStart>, me: String, picked: String?, onPick: (PlaceStart) -> Unit, onAll: () -> Unit) {
    val names = remember(starts) { shortNames(starts, me) }
    val now = rememberNow()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val slots = (maxWidth / 68.dp).toInt().coerceAtLeast(2)
        val slot = maxWidth / slots
        val shown = if (starts.size <= slots) starts else {
            val first = starts.take(slots - 1)
            val chosen = starts.firstOrNull { it.info.pubkey == picked }
            if (chosen == null || chosen in first) first else first.take(slots - 2) + chosen
        }
        Row {
            shown.forEach { s ->
                PlaceFace(s, s.ring(now), names.getValue(s.info.pubkey), s.info.pubkey == me, s.info.pubkey == picked, Modifier.width(slot)) { onPick(s) }
            }
            if (shown.size < starts.size) MoreFace(starts.size - shown.size, Modifier.width(slot), onAll)
        }
    }
}

/** One person in the row under the place map: their face in its ring, and a short name. */
@Composable
private fun PlaceFace(s: PlaceStart, ring: Format.Ring, label: String, isMe: Boolean, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tint by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
        label = "place start",
    )
    val who = if (isMe) "you" else s.info.name
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(tint)
            .selectable(selected = selected, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = if (s.approximate) "${s.info.name}, approximate location only" else "Put the place where $who ${if (isMe) "are" else "is"}"
            }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Avatar(s.info, size = FACE_SIZE, dimmed = s.approximate, showVerified = false, ring = ring)
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** The last place in the row when not everyone fits: how many more, opening the whole list. */
@Composable
private fun MoreFace(more: Int, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "Show everyone, $more more" }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The same size as a face inside its ring, so the row lines up.
        Box(Modifier.size(FACE_SIZE), contentAlignment = Alignment.Center) {
            Box(Modifier.size(FACE_SIZE - 10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Text("+$more", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("See all", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
    }
}

/** A face in the row under the place map, ring included. */
private val FACE_SIZE = 50.dp

/**
 * Everyone a place can be put on, when there are more than fit in the row: each with their ring
 * and how exactly this phone knows where they are, and a search box for a long list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlacePeopleSheet(starts: List<PlaceStart>, me: String, picked: String?, onPick: (PlaceStart) -> Unit, onDismiss: () -> Unit) {
    val now = rememberNow()
    var query by remember { mutableStateOf("") }
    val shown = remember(starts, query) {
        val q = query.trim()
        if (q.isEmpty()) starts else starts.filter { it.info.name.contains(q, ignoreCase = true) || (it.info.pubkey == me && "you".startsWith(q.lowercase())) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth()) {
            Text("Put it where someone is", style = MaterialTheme.typography.titleLarge, modifier = Gutter)
            Caption(
                "Blue means their exact location. Green means they share only roughly where they are, so a place can't be put on them. Grey means they haven't shared lately: the place goes where they last were.",
                Gutter.then(Modifier.padding(top = 4.dp, bottom = 8.dp)),
            )
            if (starts.size > SEARCH_FROM) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(40) },
                    label = { Text("Search") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Gutter.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(shown, key = { it.info.pubkey }) { s ->
                    PlacePersonRow(s, s.info.pubkey == me, s.info.pubkey == picked, now) { onPick(s) }
                }
                if (shown.isEmpty()) item { Caption("Nobody here is called \"${query.trim()}\".", Gutter.then(Modifier.padding(vertical = 16.dp))) }
            }
        }
    }
}

/** More people than this get a search box in the list. */
private const val SEARCH_FROM = 8

/** One person in the list of everyone: face and ring, name, and how exactly their spot is known. */
@Composable
private fun PlacePersonRow(s: PlaceStart, isMe: Boolean, selected: Boolean, now: Long, onClick: () -> Unit) {
    val loc = s.loc
    val status = when {
        loc == null -> if (s.offline(now)) "Offline · approximate location only" else "Approximate location only"
        s.latest.status == MemberLocation.PAUSED -> "Paused · last shared ${Format.ago(now - loc.time)}"
        s.offline(now) -> "Offline · last shared ${Format.ago(now - loc.time)}"
        else -> "Exact location · ${Format.ago(now - loc.time)}"
    }
    Row(
        Modifier.fillMaxWidth()
            // Someone sharing only roughly can't be picked; the line under their name says why.
            .then(if (loc != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 64.dp)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(s.info, size = 44.dp, dimmed = s.approximate, showVerified = false, ring = s.ring(now))
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(if (isMe) "You" else s.info.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(AppIcons.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
    }
}
