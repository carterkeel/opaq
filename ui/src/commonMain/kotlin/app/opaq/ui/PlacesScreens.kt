package app.opaq.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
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
import androidx.compose.runtime.saveable.rememberSaveable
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
        } else {
            Caption("You have ${PlaceAlerts.MAX_PLACES} places, the most Opaq can watch. Delete one to add another.", Gutter.padding(top = 8.dp))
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
 * Adding or changing one alert area (#151), one step at a time: name, location (map, radius and
 * "Move to someone"), which circles (only with two or more) and when to alert. Editing goes through
 * the same steps already filled in, and any step can be opened from the bar at the top.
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
    var at by rememberSaveable { mutableStateOf(start) }
    // Nobody's location is known yet: the map shows the world, and there's no place until it's tapped.
    var placed by rememberSaveable { mutableStateOf(start != (0.0 to 0.0)) }
    // The person the place was last put on, and the name that filled in for them (replaced if you
    // pick someone else, kept once you've typed your own).
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var autoName by rememberSaveable { mutableStateOf<String?>(null) }
    var jump by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var radius by rememberSaveable { mutableDoubleStateOf(existing?.radius ?: PlaceAlerts.DEFAULT_RADIUS) }
    var circleId by rememberSaveable { mutableStateOf(existing?.circleId) }
    var onArrive by rememberSaveable { mutableStateOf(existing?.onArrive ?: true) }
    var onLeave by rememberSaveable { mutableStateOf(existing?.onLeave ?: false) }
    var enabled by rememberSaveable { mutableStateOf(existing?.enabled ?: true) }
    var confirmDelete by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var showAll by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val platform = LocalPlatform.current
    // What the screen opened with, so leaving with changes can ask first.
    val initialAt = rememberSaveable { start }
    val initial = remember {
        existing ?: Place("", "", initialAt.first, initialAt.second, PlaceAlerts.DEFAULT_RADIUS, null, onArrive = true, onLeave = false, enabled = true)
    }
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
        placed = true
        picked = s.info.pubkey
        jump++
        // Name it after them, unless you've typed a name of your own.
        if (name.isBlank() || name == autoName) {
            val auto = placeName(s, me)
            name = auto.orEmpty()
            autoName = auto
        }
    }

    // The Location step's map can grow to full screen, like the history map.
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var mapSlot by remember { mutableStateOf<Rect?>(null) }
    // The square's whole width. [mapSlot] is only the part on screen, which is nothing as the step slides in.
    var mapWidth by remember { mutableIntStateOf(0) }
    var fullMap by rememberSaveable { mutableStateOf(false) }
    val canStartAny = starts.any { !it.approximate }
    val grow by animateFloatAsState(
        if (fullMap && mapSlot != null) 1f else 0f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "full screen",
    )

    // The steps, in order. With one circle there's nothing to pick, so that step is left out.
    val steps = remember(state.circles.size) {
        PlaceStep.entries.filter { it != PlaceStep.CIRCLE || state.circles.size > 1 }
    }
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    val step = steps[stepIndex.coerceIn(0, steps.lastIndex)]
    val last = stepIndex >= steps.lastIndex
    val stepDone = when (step) {
        PlaceStep.NAME -> name.isNotBlank()
        PlaceStep.LOCATION -> placed
        PlaceStep.ALERTS -> onArrive || onLeave
        else -> true
    }
    val focus = LocalFocusManager.current
    fun next() {
        focus.clearFocus()
        if (stepDone && !last) stepIndex++
    }
    fun back() {
        focus.clearFocus()
        if (stepIndex > 0) stepIndex-- else leave()
    }
    // Back (the arrow or the phone's own) goes a step back first, then leaves.
    PlatformBackHandler(enabled = stepIndex > 0 && !saving) { back() }
    PlatformBackHandler(enabled = fullMap) { fullMap = false }
    fun save() {
        saving = true
        actions.savePlace(current, done = onBack, failed = { saving = false })
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { root = it }) {
    Column(Modifier.fillMaxSize()) {
        TopBar(if (existing == null) "New place" else "Edit place", { back() }) {
            if (existing != null) {
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(AppIcons.Delete, contentDescription = "Delete place", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
        // Editing, every step is already filled in, so any of them can be opened straight away.
        StepBar(steps, stepIndex, onJump = if (existing != null) { i -> focus.clearFocus(); if (name.isNotBlank()) stepIndex = i } else null)
        AnimatedContent(
            targetState = stepIndex,
            transitionSpec = {
                val forward = targetState > initialState
                slideInHorizontally(tween(250)) { if (forward) it else -it } togetherWith
                    slideOutHorizontally(tween(250)) { if (forward) -it else it }
            },
            modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
            label = "place step",
        ) { index ->
            when (steps[index.coerceIn(0, steps.lastIndex)]) {
                PlaceStep.NAME -> Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
                    StepTitle("What's this place called?")
                    val field = remember { FocusRequester() }
                    // A new place starts with the keyboard up; an existing one just shows its name.
                    LaunchedEffect(Unit) { if (existing == null) runCatching { field.requestFocus() } }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(40) },
                        label = { Text("Name") },
                        placeholder = { Text("Home") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { next() }),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Gutter.fillMaxWidth().padding(top = 8.dp).focusRequester(field),
                    )
                }
                PlaceStep.LOCATION -> Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
                    StepTitle("Where is it?")
                    // A square place for the map, which is drawn over it from the screen's root so
                    // it can grow to full screen and back without reloading. Square, unless the
                    // screen is too short for that.
                    Box(
                        Modifier.weight(1f, fill = false).then(Gutter).fillMaxWidth().aspectRatio(1f)
                            .clip(RoundedCornerShape(MAP_CORNER)).background(MaterialTheme.colorScheme.surfaceVariant)
                            .onGloballyPositioned { here ->
                                mapWidth = here.size.width
                                root?.let { if (it.isAttached && here.isAttached) mapSlot = it.localBoundingBoxOf(here) }
                            },
                    )
                    DisposableEffect(Unit) { onDispose { mapSlot = null } }
                    Spacer(Modifier.height(8.dp))
                    CenteredHeading(if (placed) "Radius · ${Format.radius(radius)}" else "Tap the map to set the place")
                    if (placed) RadiusSlider(sliderOf(radius)) { radius = radiusOf(it) }
                }
                PlaceStep.CIRCLE -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
                    StepTitle("Who should it watch?")
                    ChoiceRow("Everyone in all your circles", icon = AppIcons.People, selected = circleId == null, onClick = { circleId = null })
                    state.circles.forEach { c ->
                        ChoiceRow("Only ${c.name}", icon = AppIcons.Circles, selected = circleId == c.id, onClick = { circleId = c.id })
                    }
                }
                PlaceStep.ALERTS -> Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
                    StepTitle("Alert me when someone")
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
            }
        }
        // Back and Next (Save on the last step), side by side, the gap below them the same as at
        // the sides and concentric with rounded screen corners.
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).bottomButtons(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (stepIndex > 0) TonalButton("Back", { back() }, Modifier.weight(1f))
            PrimaryButton(
                when { !last -> "Next"; existing == null -> "Add place"; else -> "Save" },
                onClick = { if (last) save() else next() },
                modifier = Modifier.weight(1f),
                enabled = !saving && stepDone && (!last || (name.isNotBlank() && (onArrive || onLeave))),
            )
        }
    }

        // The map, over its square on the Location step or, as it grows, the whole screen (like
        // the history map). It follows its square as the steps slide.
        val from = mapSlot
        val whole = root
        if (from != null && whole != null && mapWidth > 0) {
            // Full screen means the whole window, under the status bar and home indicator too. The
            // screen's root sits inside them, so the map is placed by where the window's corners are.
            val density = LocalDensity.current
            val window = LocalWindowInfo.current.containerSize
            val origin = whole.positionInWindow()
            val w = lerp(from.width, window.width.toFloat(), grow)
            val h = lerp(from.height, window.height.toFloat(), grow)
            val x = lerp(from.left, -origin.x, grow)
            val y = lerp(from.top, -origin.y, grow)
            val barTop = origin.y
            val canStart = starts.any { !it.approximate }
            Box(
                Modifier
                    // Unbounded, so the screen's own size (inside the bars) doesn't cap the map's.
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                    .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                    .clip(RoundedCornerShape(MAP_CORNER * (1f - grow)))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                PlacePickerMap(
                    at.first, at.second, radius, LocalMapDark.current,
                    frame = with(density) { mapWidth.toDp() },
                    onPick = { lat, lon -> at = lat to lon; picked = null; placed = true },
                    placed = placed,
                    modifier = Modifier.fillMaxSize(),
                    jump = jump,
                )
                if (grow > 0.01f) StatusBarFade(with(density) { barTop.toDp() }, Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = grow })
                if (canStart && grow < 0.99f) {
                    MoveToSomeone(Modifier.align(Alignment.BottomStart).padding(MAP_PILL_INSET).graphicsLayer { alpha = 1f - grow }) { showAll = true }
                }
                MapRoundButton(
                    if (fullMap) AppIcons.FullscreenExit else AppIcons.Fullscreen,
                    if (fullMap) "Exit full screen" else "Full screen",
                    Modifier.align(if (fullMap) Alignment.TopEnd else Alignment.BottomEnd).padding(top = with(density) { (barTop * grow).toDp() }).padding(MAP_PILL_INSET),
                ) { fullMap = !fullMap }
            }
        }
        // Full screen: the way back, and the radius on a card at the bottom, fading in as the map grows.
        if (grow > 0.01f) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                shadowElevation = 2.dp,
                modifier = Modifier.align(Alignment.TopStart).padding(12.dp).graphicsLayer { alpha = grow },
            ) {
                IconButton(onClick = { fullMap = false }) { Icon(AppIcons.ArrowBack, contentDescription = "Exit full screen") }
            }
            Surface(
                shape = RoundedCornerShape(MAP_CORNER),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                shadowElevation = 3.dp,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp).graphicsLayer { alpha = grow },
            ) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    if (canStartAny) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.Center) {
                            MoveToSomeone(Modifier.padding(top = 8.dp)) { showAll = true }
                        }
                    }
                    CenteredHeading(if (placed) "Radius · ${Format.radius(radius)}" else "Tap the map to set the place")
                    if (placed) RadiusSlider(sliderOf(radius)) { radius = radiusOf(it) }
                }
            }
        }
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

/** The radius slider's handle: a tall rounded bar, as in Material You's sliders. */
private val HANDLE_WIDTH = 4.dp
private val HANDLE_PRESSED_WIDTH = 2.dp
private val HANDLE_HEIGHT = 44.dp
/** The track: thick, with fully rounded outer ends and tighter corners next to the handle. */
private val TRACK_HEIGHT = 16.dp
private val TRACK_INNER_CORNER = 2.dp
/** The gap left either side of the handle. */
private val HANDLE_GAP = 6.dp
private val STOP_DOT = 4.dp

/**
 * The radius slider, drawn like Material You's: a thick rounded track, filled in the accent up to
 * the handle and a quieter tone after it, split by a gap round a tall bar handle that narrows while
 * it's held, and a small dot marking the end. The slider is widened by half a handle each side, so the track lines up with the 24 dp gutter. The phone's
 * edge back gesture is kept off it, so drags near either end aren't taken as Back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RadiusSlider(value: Float, onChange: (Float) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.secondaryContainer
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val dragged by interaction.collectIsDraggedAsState()
    val handle by animateDpAsState(if (pressed || dragged) HANDLE_PRESSED_WIDTH else HANDLE_WIDTH, choiceSpring(), label = "handle")
    Slider(
        value = value,
        onValueChange = onChange,
        interactionSource = interaction,
        modifier = Modifier.padding(horizontal = 24.dp - HANDLE_WIDTH / 2).fillMaxWidth().keepClearOfBackGesture(),
        thumb = {
            Box(Modifier.size(HANDLE_WIDTH, HANDLE_HEIGHT), contentAlignment = Alignment.Center) {
                Box(Modifier.width(handle).fillMaxHeight().background(accent, CircleShape))
            }
        },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(TRACK_HEIGHT)) {
                // The slider lays the track out between the handle's centre at either end.
                val range = state.valueRange
                val fraction = ((state.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
                val gap = HANDLE_GAP.toPx() + (HANDLE_WIDTH - handle).toPx() / 2
                val centre = fraction * size.width
                val outer = CornerRadius(size.height / 2)
                val inner = CornerRadius(TRACK_INNER_CORNER.toPx())
                val activeEnd = centre - handle.toPx() / 2 - gap
                if (activeEnd > 0f) {
                    drawPath(Path().apply {
                        addRoundRect(RoundRect(0f, 0f, activeEnd, size.height, outer, inner, inner, outer))
                    }, accent)
                }
                val restStart = centre + handle.toPx() / 2 + gap
                if (restStart < size.width) {
                    drawPath(Path().apply {
                        addRoundRect(RoundRect(restStart, 0f, size.width, size.height, inner, outer, outer, inner))
                    }, rest)
                    val dot = size.width - size.height / 2
                    if (dot - restStart > STOP_DOT.toPx()) drawCircle(accent, STOP_DOT.toPx() / 2, Offset(dot, size.height / 2))
                }
            }
        },
    )
}

/** The place editor's steps, in order. */
private enum class PlaceStep(val label: String) { NAME("Name"), LOCATION("Location"), CIRCLE("Circles"), ALERTS("Alerts") }

/**
 * Where you are in the place editor: one rounded bar per step, filled up to this one, and "Step 2
 * of 4 · Location" under it. [onJump], when given, lets a step be opened by tapping its bar.
 */
@Composable
private fun StepBar(steps: List<PlaceStep>, current: Int, onJump: ((Int) -> Unit)?) {
    Column(Gutter.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            steps.forEachIndexed { i, s ->
                val fill by animateColorAsState(
                    if (i <= current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    tween(250),
                    label = "step bar",
                )
                Box(
                    // Tall enough to tap easily when it opens a step; only a thin bar is drawn.
                    Modifier.weight(1f)
                        .then(if (onJump != null) Modifier.height(48.dp).selectable(i == current, role = Role.Tab) { onJump(i) }.semantics { contentDescription = s.label } else Modifier.padding(vertical = 8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(fill))
                }
            }
        }
        Text(
            "Step ${current + 1} of ${steps.size} · ${steps[current].label}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The question a step asks, at the top of it. */
@Composable
private fun StepTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Gutter.padding(top = 8.dp, bottom = 12.dp))
}

/** When a place alerts: the one choice on the place screen, in place of separate switches. */
private enum class AlertWhen(val label: String) { ARRIVES("Arrives"), LEAVES("Leaves"), BOTH("Both"), OFF("Off") }

/**
 * A row of pill segments, one picked: when a place alerts. The highlight is one pill that slides
 * from the old choice to the new one, rather than fading between them.
 */
@Composable
private fun AlertWhenPicker(selected: AlertWhen, options: List<AlertWhen>, onPick: (AlertWhen) -> Unit) {
    // With very large text the words don't fit side by side, so they're a list instead.
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    var fits by remember { mutableStateOf(true) }
    val widest = remember(options, style, density) { options.maxOf { measurer.measure(it.label, style, maxLines = 1).size.width } }
    Box(Gutter.fillMaxWidth().onSizeChanged { fits = it.width / options.size >= widest + with(density) { 16.dp.roundToPx() } })
    if (!fits) {
        Column { options.forEach { option -> ChoiceRow(option.label, selected = option == selected, onClick = { onPick(option) }) } }
        return
    }
    // No inner padding: the picked segment reaches the row's own edges, which are the same 24 dp
    // gutter as the text above, so the first choice lines up on the left and the last on the right.
    BoxWithConstraints(
        Gutter.padding(top = 4.dp).fillMaxWidth().height(48.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val segment = maxWidth / options.size
        val index = options.indexOf(selected).coerceAtLeast(0)
        val x by animateDpAsState(segment * index, choiceSpring(), label = "alert when")
        Box(Modifier.offset(x = x).width(segment).fillMaxHeight().clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        Row(Modifier.fillMaxSize()) {
            options.forEach { option ->
                val on = option == selected
                val text by animateColorAsState(if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, choiceSpring(), label = "alert when text")
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(option) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(option.label, style = MaterialTheme.typography.labelLarge, color = text, maxLines = 1)
                }
            }
        }
    }
}

/** A round button over the place or history map, in the app's surface colour. */
@Composable
internal fun MapRoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        shadowElevation = 2.dp,
        modifier = modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp)) }
    }
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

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
