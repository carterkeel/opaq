package app.opaq.ui

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.border
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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

/** Settings → Place alerts: the alert areas on this phone (#151). What they do and how they stay private is behind the info button by the title. */
@Composable
fun PlacesScreen(state: AppState, onBack: () -> Unit, onOpen: (placeId: String?) -> Unit) {
    var info by remember { mutableStateOf(false) }
    ScreenScaffold("Place alerts", onBack, onInfo = { info = true }) {
        state.places.forEach { p ->
            SettingsRow(p.name, placeSummary(state, p), AppIcons.Radius, onClick = { onOpen(p.id) })
        }
        if (state.places.size < PlaceAlerts.MAX_PLACES) {
            SettingsRow("Add a place", icon = AppIcons.Add, titleColor = MaterialTheme.colorScheme.primary, onClick = { onOpen(null) })
        }
    }
    if (info) {
        InfoSheet(
            title = "Place alerts",
            text = "Get a notification when someone in your circles arrives at or leaves a place, like home or school.",
            points = listOf(
                "Only you can see your places.",
                "Alerts are worked out on this phone from updates it already gets, and aren't sent to anyone.",
                "They arrive while Opaq is running and connected, usually within a minute.",
            ),
            onDismiss = { info = false },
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
    var confirmLeave by remember { mutableStateOf(false) }
    val platform = LocalPlatform.current
    // What the screen opened with, so leaving with changes can ask first.
    val initial = remember { Place(existing?.id.orEmpty(), name, at.first, at.second, radius, circleId, onArrive, onLeave, enabled) }
    val current = Place(existing?.id.orEmpty(), name, at.first, at.second, radius, circleId, onArrive, onLeave, enabled)
    val changed = current != initial
    val leave: () -> Unit = { if (changed && !saving) { confirmLeave = true } else { onBack() } }
    PlatformBackHandler(enabled = changed && !saving) { confirmLeave = true }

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
        TopBar(if (existing == null) "New place" else "Edit place", leave) {
            if (existing != null) {
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(AppIcons.Delete, contentDescription = "Delete place", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
        val canStart = starts.any { !it.approximate }
        // While the keyboard is open (typing the name), the map slides up under the top bar, so the
        // name field and the button stay in sight above the keyboard. It stays on the screen while
        // hidden, so the map doesn't reload or lose its place.
        val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val shown by animateFloatAsState(if (keyboardOpen) 0f else 1f, tween(250), label = "map shown")
        Box(
            Modifier.fillMaxWidth().foldUp { shown }.then(if (keyboardOpen) Modifier.clearAndSetSemantics {} else Modifier)
                .height(300.dp).then(Gutter).clip(RoundedCornerShape(MAP_CORNER)),
        ) {
            PlacePickerMap(
                at.first, at.second, radius, state.darkMap,
                onPick = { lat, lon -> at = lat to lon; picked = null },
                modifier = Modifier.fillMaxSize(),
                jump = jump,
            )
            // Tapping the map sets the place; this puts it where someone in your circles is.
            if (canStart) MoveToSomeone(Modifier.align(Alignment.BottomStart).padding(MAP_PILL_INSET)) { showAll = true }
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
                // offering "Select All" once the keyboard has gone.
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                shape = RoundedCornerShape(14.dp),
                modifier = Gutter.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            CenteredHeading("Radius · ${Format.radius(radius)}")
            RadiusSlider(sliderOf(radius)) { radius = radiusOf(it) }

            // With one circle, "all your circles" and that circle are the same people, so there's
            // nothing to pick.
            if (state.circles.size > 1) {
                Spacer(Modifier.height(8.dp))
                val choices = listOf<Pair<String?, String>>(null to "Everyone in all your circles") + state.circles.map { it.id to "Only ${it.name}" }
                WatchDropdown(choices, circleId) { circleId = it }
            }

            Spacer(Modifier.height(8.dp))
            CenteredHeading("Alert me when someone")
            val choice = when {
                !enabled -> AlertWhen.OFF
                onArrive && onLeave -> AlertWhen.BOTH
                onLeave -> AlertWhen.LEAVES
                else -> AlertWhen.ARRIVES
            }
            // Off (kept, but no alerts and hidden from the map) only for a place that's already saved.
            val options = if (existing != null) AlertWhen.entries else AlertWhen.entries - AlertWhen.OFF
            AlertWhenPicker(choice, options) { pick ->
                when (pick) {
                    AlertWhen.ARRIVES -> { onArrive = true; onLeave = false; enabled = true }
                    AlertWhen.LEAVES -> { onArrive = false; onLeave = true; enabled = true }
                    AlertWhen.BOTH -> { onArrive = true; onLeave = true; enabled = true }
                    AlertWhen.OFF -> enabled = false
                }
            }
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

    if (confirmLeave) {
        ConfirmSheet(
            title = "Discard changes?",
            text = "Your changes to this place won't be saved.",
            confirm = "Discard",
            destructive = true,
            dismiss = "Keep editing",
            onConfirm = { confirmLeave = false; onBack() },
            onDismiss = { confirmLeave = false },
        )
    }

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

/** A heading centred over the place screen's controls. */
@Composable
private fun CenteredHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        modifier = Gutter.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
    )
}

/** The round thumb on the radius slider. */
private val THUMB_SIZE = 22.dp

/**
 * The radius slider: a round thumb on a rounded track. The slider is widened by half a thumb on
 * each side, so the track itself lines up with the 24 dp gutter and the thumb's centre reaches its
 * ends. The phone's edge back gesture is kept off it, so drags near either end aren't taken as Back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RadiusSlider(value: Float, onChange: (Float) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.surfaceVariant
    Slider(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.padding(horizontal = 24.dp - THUMB_SIZE / 2).fillMaxWidth().keepClearOfBackGesture(),
        thumb = {
            Box(Modifier.size(THUMB_SIZE).shadow(2.dp, CircleShape).background(accent, CircleShape))
        },
        track = { state ->
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(rest)) {
                Box(Modifier.fillMaxWidth(state.value.coerceIn(0f, 1f)).fillMaxHeight().background(accent))
            }
        },
    )
}

/**
 * Which circles a place watches, as one field that opens into the list of choices: the chevron
 * turns, the list grows in under the current choice, and picking one closes it.
 */
@Composable
private fun WatchDropdown(choices: List<Pair<String?, String>>, selected: String?, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, choiceSpring(), label = "watch chevron")
    val shape = RoundedCornerShape(14.dp)
    val current = choices.firstOrNull { it.first == selected }?.second ?: choices.first().second
    Column(
        Gutter.fillMaxWidth().clip(shape)
            .border(1.dp, if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, shape),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { open = !open }
                .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Watch", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(current, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(
                AppIcons.ChevronDown,
                contentDescription = if (open) "Close" else "Choose circles",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.graphicsLayer { rotationZ = turn },
            )
        }
        AnimatedVisibility(
            open,
            enter = expandVertically(choiceSpring()) + fadeIn(),
            exit = shrinkVertically(choiceSpring()) + fadeOut(),
        ) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                choices.forEach { (id, label) ->
                    val on = id == selected
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = on, role = Role.RadioButton) { onPick(id); open = false }
                            .padding(start = 16.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (id == null) AppIcons.People else AppIcons.Circles, contentDescription = null, tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(start = 12.dp),
                        )
                        SelectedCheck(on)
                    }
                }
            }
        }
    }
}

/** When a place alerts: the one choice on the place screen, in place of separate switches. */
private enum class AlertWhen(val label: String) { ARRIVES("Arrives"), LEAVES("Leaves"), BOTH("Both"), OFF("Off") }

/** A row of pill segments, one picked: when a place alerts. */
@Composable
private fun AlertWhenPicker(selected: AlertWhen, options: List<AlertWhen>, onPick: (AlertWhen) -> Unit) {
    Row(
        // No inner padding: the picked segment reaches the row's own edges, which are the same 24 dp
        // gutter as the text above, so Arrives lines up on the left and Off on the right.
        Gutter.padding(top = 4.dp).fillMaxWidth().height(48.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        options.forEach { option ->
            val on = option == selected
            val fill by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else Color.Transparent, choiceSpring(), label = "alert when")
            val text by animateColorAsState(if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, choiceSpring(), label = "alert when text")
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(fill)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(option) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(option.label, style = MaterialTheme.typography.labelLarge, color = text, maxLines = 1)
            }
        }
    }
}

/** The place map's corner radius, and how far in from its corner the "Move to someone" button sits. */
private val MAP_CORNER = 20.dp
private val MAP_PILL_INSET = 10.dp

/**
 * A small button in the place map's corner that opens everyone, to put the place where one of them
 * is. Its corners are concentric with the map's: the map's radius less the inset.
 */
@Composable
private fun MoveToSomeone(modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(MAP_CORNER - MAP_PILL_INSET)
    Row(
        modifier.shadow(4.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surface)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.LocationArrow, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Move to someone", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * Everyone a place can be put on, when there are more than fit in the row: each with their ring
 * and how exactly this phone knows where they are, and the same search bar as the people sheet on
 * the map ([SearchBar]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlacePeopleSheet(starts: List<PlaceStart>, me: String, picked: String?, onPick: (PlaceStart) -> Unit, onDismiss: () -> Unit) {
    val now = rememberNow()
    val search = remember { PeopleSearch() }
    val filter = search.filter
    val shown = remember(starts, filter) {
        if (filter == null) starts else starts.filter { matchesSearch(it.info.name, it.info.pubkey == me, filter) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth()) {
            Text("Put it where someone is", style = MaterialTheme.typography.titleLarge, modifier = Gutter)
            Caption(
                "Blue means their exact location. Green means they share only roughly where they are, so a place can't be put on them. Grey means they haven't shared lately: the place goes where they last were.",
                Gutter.then(Modifier.padding(top = 4.dp, bottom = 8.dp)),
            )
            SearchBar(starts.size, search, Modifier.padding(bottom = 8.dp))
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(shown, key = { it.info.pubkey }) { s ->
                    PlacePersonRow(s, s.info.pubkey == me, s.info.pubkey == picked, now, Modifier.animateItem()) { onPick(s) }
                }
                if (shown.isEmpty()) item(key = "none") { Caption("No one here is called \"${filter.orEmpty()}\".", Gutter.then(Modifier.padding(vertical = 16.dp)).animateItem()) }
            }
        }
    }
}

/** One person in the list of everyone: face and ring, name, and how exactly their spot is known. */
@Composable
private fun PlacePersonRow(s: PlaceStart, isMe: Boolean, selected: Boolean, now: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val loc = s.loc
    val status = when {
        loc == null -> if (s.offline(now)) "Offline · approximate location only" else "Approximate location only"
        s.latest.status == MemberLocation.PAUSED -> "Paused · last shared ${Format.ago(now - loc.time)}"
        s.offline(now) -> "Offline · last shared ${Format.ago(now - loc.time)}"
        else -> "Exact location · ${Format.ago(now - loc.time)}"
    }
    Row(
        modifier.fillMaxWidth()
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
