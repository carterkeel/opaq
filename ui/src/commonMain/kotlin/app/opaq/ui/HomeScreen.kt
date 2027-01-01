package app.opaq.ui

import androidx.compose.ui.semantics.stateDescription
import app.opaq.core.model.sharingButton
import app.opaq.core.model.SharingButton
import app.opaq.core.model.canInvite
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.opaq.core.MotionPolicy
import app.opaq.core.ShareStatus
import app.opaq.core.model.AppState
import app.opaq.core.model.Precision
import app.opaq.core.model.Circle
import app.opaq.core.model.JoinRequest
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.PendingJoin
import app.opaq.core.protocol.DeviceCode
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow

@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(epochSeconds()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = epochSeconds()
        }
    }
    return now
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: AppState,
    me: String,
    selectedCircleId: String?,
    hasLocationPermission: Boolean,
    actions: Actions,
    onSelectCircle: (String) -> Unit,
    onOpenProfile: (circleId: String, pubkey: String) -> Unit,
    onAdd: (circleId: String) -> Unit,
    onJoin: () -> Unit,
    onSettings: () -> Unit,
    onRequestLocation: () -> Unit,
    sharingBlocked: String? = null,
    onFixSharing: () -> Unit = {},
    /** No relay can be reached, so nothing is sent or received. */
    offline: Boolean = false,
) {
    val gate = LocalPinGate.current
    val haptics = rememberHaptics()
    // "Everyone" (#147) is offered once there are two circles to combine.
    val everyone = remember(state.circles) { if (state.circles.size >= 2) everyoneCircle(state) else null }
    val circle = everyone?.takeIf { selectedCircleId == EVERYONE }
        ?: state.circles.firstOrNull { it.id == selectedCircleId }
        ?: state.circles.firstOrNull { it.id == state.lastCircleId }
        ?: state.circles.firstOrNull()
    val isEveryone = circle?.id == EVERYONE

    var showCreate by rememberSaveable { mutableStateOf(false) }
    var showCircles by remember { mutableStateOf(false) }
    // How far the circle menu is open, 0 (just the button) to 1 (the whole list). The button hides
    // while the menu is out, and the buttons to its right slide off the screen ahead of it and back
    // once it has gone.
    // Eased at both ends, so it neither starts nor stops with a jolt.
    val circleGrow = remember { Animatable(0f) }
    LaunchedEffect(showCircles) {
        circleGrow.animateTo(
            if (showCircles) 1f else 0f,
            tween(if (showCircles) 340 else 280, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
        )
    }
    // The buttons the menu pushed away come back once it has nearly shrunk into its button: together,
    // sliding in from the right, quick at first and easing gently into place, with no overshoot.
    // Until then they wait where they are; the menu's own edge still keeps them clear of it
    // (slideAway). Reopening part way just holds them until the menu catches up, so they never jump.
    val slideBack = remember { Animatable(0f) }
    LaunchedEffect(showCircles) {
        if (!showCircles) {
            slideBack.snapTo(maxOf(circleGrow.value, slideBack.value))
            snapshotFlow { circleGrow.value }.first { it <= SLIDE_BACK_AT }
            slideBack.animateTo(0f, tween(360, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)))
        }
    }
    val slideLevel = { if (showCircles) maxOf(circleGrow.value, slideBack.value) else slideBack.value }
    // Off the screen (even partly), the buttons can't be tapped and screen readers skip them.
    val buttonsAway by remember { derivedStateOf { slideLevel() > 0f } }
    // Where the circle button is, and the map's box, both on the whole screen, to grow the menu from.
    var circleButton by remember { mutableStateOf(Rect.Zero) }
    // Where the buttons the menu can cover are, and the far edge of the bar they slide out past (all
    // on the whole screen), so they can slide out of the menu's way.
    var toggleBounds by remember { mutableStateOf(Rect.Zero) }
    var settingsBounds by remember { mutableStateOf(Rect.Zero) }
    var barBounds by remember { mutableStateOf(Rect.Zero) }
    // How tall the open circle menu is, so it can push the people sheet down out of its way.
    var menuHeightPx by remember { mutableIntStateOf(0) }
    var mapOrigin by remember { mutableStateOf(Offset.Zero) }
    var reviewing by remember { mutableStateOf<JoinRequest?>(null) }
    // A join we're waiting on, while asking whether to stop waiting.
    var stopWaiting by remember { mutableStateOf<PendingJoin?>(null) }
    stopWaiting?.let { p ->
        ConfirmSheet(
            title = "Stop waiting to join ${p.circleName}?",
            text = "If ${p.inviterName.ifBlank { "the inviter" }} lets you in after this, you won't join. To ask again, open the invite again while it still works.",
            confirm = "Stop waiting",
            dismiss = "Keep waiting",
            onConfirm = { stopWaiting = null; actions.cancelJoin(p.circleId) },
            onDismiss = { stopWaiting = null },
        )
    }
    val platform = LocalPlatform.current

    if (circle == null) {
        NoCircles(state, onCreate = { showCreate = true }, onJoin = onJoin, onSettings = onSettings, onStopWaiting = { stopWaiting = it }, onDismissRefusal = { actions.dismissJoinRefusal(it) })
    } else {
        val now = rememberNow()
        var focus by remember { mutableStateOf<MapFocus?>(null) }
        var focusSeq by remember { mutableIntStateOf(0) }
        // People in one spot, tapped on the map (#146), and where their faces are on the map.
        var together by remember { mutableStateOf<Pair<List<String>, DpRect>?>(null) }
        // How far down the list of a tapped stack reaches, so the people sheet can make way for it.
        val groupReach = remember { GroupReach() }
        // How much the sheet makes way for it: eased in as it pops up, and the sheet glides back up
        // to where it was once it closes, a little slower than the list shrinks away.
        val groupRoom = remember { Animatable(0f) }
        val groupOpen = together != null
        LaunchedEffect(groupOpen) {
            if (groupOpen) groupRoom.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow))
            else groupRoom.animateTo(0f, tween(320, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)))
        }
        val locs = remember(state.locations, state.circles, circle.id) { locationsFor(state, circle.id) }
        // Each circle's list starts at its top, rather than being lined up with the last one's rows.
        val peopleListState = remember(circle.id) { LazyListState() }
        // In Everyone, a profile opens in the circle where the person was seen most recently.
        val openProfile: (String) -> Unit = { pubkey -> onOpenProfile(profileCircleFor(state, circle.id, pubkey), pubkey) }
        // A long press on someone in a list: quick actions in the circle their profile would open in.
        val personMenu: @Composable (String, Offset?, () -> Unit) -> Unit = { pubkey, at, dismiss ->
            PersonMenu(state, me, profileCircleFor(state, circle.id, pubkey), pubkey, actions, at, dismiss)
        }
        // Everything a face is drawn from, so a new photo, name or colour shows on the map at once,
        // stacked or not.
        val markers = remember(circle.members, locs, state.profiles, state.contacts, state.myColor, state.myPhoto, state.myName, state.showPhotos, now, state.sharing, state.circles) {
            circle.members.mapNotNull { m ->
                val l = locs[m.pubkey] ?: return@mapNotNull null
                val info = avatarFor(state, m.pubkey, me, m.name)
                val kind = when {
                    m.pubkey == me -> MapMarker.Kind.ME
                    Format.isOffline(l, now) -> MapMarker.Kind.OFFLINE
                    else -> MapMarker.Kind.ONLINE
                }
                val ring = if (m.pubkey == me) myRing(state, circle) else Format.ring(l, now)
                MapMarker(m.pubkey, l.lat, l.lon, Format.initial(info.name), markerColorHex(info), kind, location = l, photo = info.photo, ring = ring)
            }
        }
        fun flyTo(pubkey: String): Boolean {
            val l = locs[pubkey] ?: return false
            focusSeq++
            focus = MapFocus(l.lat, l.lon, focusSeq)
            return true
        }

        BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { mapOrigin = it.positionInRoot() }) {
            val density = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            val fullH = constraints.maxHeight.toFloat()
            // The map and the sheet's background reach the screen edges; controls and text stay clear
            // of the status bar, notch, side cutouts and home indicator.
            val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
            val insetTop = bars.getTop(density).toFloat()
            val insetBottom = bars.getBottom(density).toFloat()
            val insetLeft = bars.getLeft(density, layoutDirection).toFloat()
            val insetRight = bars.getRight(density, layoutDirection).toFloat()
            // Sheet top positions (y from the top of the screen): handle only, a third of the screen, full.
            val topGap = insetTop + with(density) { 76.dp.toPx() }
            val collapsedY = fullH - insetBottom - with(density) { 96.dp.toPx() }
            val defaultY = fullH * (2f / 3f)
            val anchors = remember(fullH, topGap, collapsedY) { listOf(topGap, defaultY, collapsedY) }
            val landscape = usesSidePanel(maxWidth, maxHeight)
            // Back to a third of the screen whenever the phone turns: positions don't carry over.
            var sheetY by remember(landscape) { mutableFloatStateOf(defaultY) }
            if (!landscape && (sheetY > collapsedY || sheetY < topGap)) sheetY = sheetY.coerceIn(topGap, collapsedY)
            val scope = rememberCoroutineScope()
            var settleJob by remember { mutableStateOf<Job?>(null) }
            val peopleSearch = remember(circle.id) { PeopleSearch() }
            val focusManager = LocalFocusManager.current

            fun dragBy(dy: Float): Float {
                settleJob?.cancel()
                // Pulling the sheet down (or sliding it away) puts the keyboard away.
                if (dy > 0f && peopleSearch.focused) focusManager.clearFocus()
                val next = (sheetY + dy).coerceIn(topGap, collapsedY)
                val used = next - sheetY
                sheetY = next
                return used
            }
            fun settle(velocity: Float, target: Float? = null) {
                settleJob?.cancel()
                val goal = target ?: when {
                    velocity < -1200f -> anchors.filter { it < sheetY - 1f }.maxOrNull() ?: topGap
                    velocity > 1200f -> anchors.filter { it > sheetY + 1f }.minOrNull() ?: collapsedY
                    else -> anchors.minBy { abs(it - sheetY) }
                }
                if (goal > topGap + 1f && peopleSearch.focused) focusManager.clearFocus()
                settleJob = scope.launch {
                    animate(sheetY, goal, velocity, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)) { v, _ ->
                        sheetY = v
                    }
                }
            }
            // Wide screens (a phone sideways, an unfolded foldable, a tablet): the people list is a panel at
            // the end side, about a phone's width (sidePanelWidth), and slides away to give the map the whole screen.
            val rtl = layoutDirection == LayoutDirection.Rtl
            val insetEnd = if (rtl) insetLeft else insetRight
            val insetStart = if (rtl) insetRight else insetLeft
            val panelW = with(density) { sidePanelWidth(maxWidth, maxHeight).toPx() } + insetEnd
            var panelOffset by remember(panelW) { mutableFloatStateOf(if (state.peoplePanelHidden) panelW else 0f) }
            val panelShown = panelW - panelOffset
            // Drags are in screen pixels; the panel slides towards the end edge, which is left in RTL.
            val toEnd = if (rtl) -1f else 1f
            fun slidePanel(hide: Boolean, velocity: Float = 0f) {
                settleJob?.cancel()
                if (hide && peopleSearch.focused) focusManager.clearFocus()
                actions.setPeoplePanelHidden(hide)
                settleJob = scope.launch {
                    animate(panelOffset, if (hide) panelW else 0f, velocity, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)) { v, _ ->
                        panelOffset = v
                    }
                }
            }
            val panelDrag = rememberDraggableState { dx ->
                settleJob?.cancel()
                if (dx * toEnd > 0f && peopleSearch.focused) focusManager.clearFocus()
                panelOffset = (panelOffset + dx * toEnd).coerceIn(0f, panelW)
            }
            fun panelDragStopped(velocity: Float) {
                val v = velocity * toEnd
                slidePanel(hide = if (abs(v) > 1000f) v > 0 else panelOffset > panelW / 2, velocity = v)
            }

            // The list scrolls only once the sheet is fully open; before that, swipes move the sheet.
            // Pulling down on a list that's at its top moves the sheet too. That's taken before the
            // list sees it: left for afterwards, it went into the list's overscroll, which on some
            // phones slid every row off the screen and back while the sheet stayed put. The
            // connection reads the sheet through the latest functions, never a stale copy.
            val sheetDrag by rememberUpdatedState<(Float) -> Float> { dy -> dragBy(dy) }
            val sheetSettle by rememberUpdatedState<(Float) -> Unit> { v -> settle(v) }
            val sheetAtAnchor by rememberUpdatedState<() -> Boolean> { anchors.any { abs(it - sheetY) < 1f } }
            val sheetOpen by rememberUpdatedState<() -> Boolean> { sheetY <= topGap + 0.5f }
            val nested = remember(peopleListState) {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset = when {
                        available.y < 0 && !sheetOpen() -> Offset(0f, sheetDrag(available.y))
                        available.y > 0 && source == NestedScrollSource.UserInput && !peopleListState.canScrollBackward ->
                            Offset(0f, sheetDrag(available.y))
                        else -> Offset.Zero
                    }

                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                        if (available.y > 0 && source == NestedScrollSource.UserInput) Offset(0f, sheetDrag(available.y)) else Offset.Zero

                    override suspend fun onPreFling(available: Velocity): Velocity {
                        if (!sheetAtAnchor()) {
                            sheetSettle(available.y)
                            return available
                        }
                        return Velocity.Zero
                    }
                }
            }

            // Light or dark, it's the same map: it fades between the two in place (MapNight.kt).
            MapPane(
                markers = markers,
                focusKey = circle.id,
                focus = focus,
                bottomInset = if (landscape) 0.dp else with(density) { (fullH - defaultY).toDp() },
                endInset = if (landscape) with(density) { panelW.toDp() } else 0.dp,
                modifier = Modifier.fillMaxSize(),
                darkMap = LocalMapDark.current,
                onPersonClick = openProfile,
                onGroupClick = { ids, faces -> together = ids to faces },
                // Alert areas (#151) watching this circle, only on this phone.
                places = state.places.filter { isEveryone || it.circleId == null || it.circleId == circle.id },
            )
            // The people in a tapped stack, popping up from it over the map (#146).
            GroupBubble(
                state = state,
                me = me,
                ids = together?.first.orEmpty(),
                faces = together?.second,
                now = now,
                location = { locs[it] },
                name = { id -> circle.members.firstOrNull { it.pubkey == id }?.name.orEmpty() },
                ring = { id -> if (id == me) myRing(state, circle) else Format.ring(locs[id], now) },
                onPerson = { pubkey -> together = null; if (!flyTo(pubkey)) openProfile(pubkey) },
                onProfile = { together = null; openProfile(it) },
                personMenu = personMenu,
                onDismiss = { together = null },
                reach = groupReach,
            )

            // A soft fade behind the status bar keeps the clock, signal and battery readable over the map.
            // The icons follow the app theme, so a dark theme over the light map (white icons on pale
            // streets) needs a stronger fade than when the theme and the map match.
            val scrim = MaterialTheme.colorScheme.background
            val clash = statusBarClash()
            val top = 0.72f + 0.2f * clash
            val mid = 0.35f + 0.25f * clash
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(with(density) { insetTop.toDp() } + 28.dp + 8.dp * clash)
                    .background(Brush.verticalGradient(listOf(scrim.copy(alpha = top), scrim.copy(alpha = mid), scrim.copy(alpha = 0f)))),
            )

            // The open menu spans the screen with the same gutter either side (the circle button's left
            // gap), so it sits evenly; on a wide screen it stops at a comfortable width.
            val menuLeft = circleButton.left - mapOrigin.x
            val menuWidthPx = with(density) {
                minOf(maxWidth.toPx() - 2 * menuLeft, (if (landscape) 340.dp else 420.dp).toPx()).coerceAtLeast(280.dp.toPx())
            }
            // The sharing and settings buttons slide out past the bar's far edge as the menu opens, in
            // step with it (the same eased curve, read while drawing, so each frame is just a redraw),
            // and never let its edge catch up with them; see slideAway.
            val slideGap = with(density) { 8.dp.toPx() }
            val menuW by rememberUpdatedState(menuWidthPx)

            // Floating controls over the map.
            Row(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(bars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    // In landscape, stay over the map, clear of the people panel.
                    .padding(end = if (landscape) with(density) { (panelShown - insetEnd).coerceAtLeast(0f).toDp() } else 0.dp)
                    // The buttons that slide away disappear at this edge (the screen's, or the side
                    // panel's in landscape) rather than going over the panel.
                    .onGloballyPositioned { barBounds = it.boundsInRoot() }
                    .clipToBounds()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = { showCircles = true },
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    modifier = Modifier
                        .height(MAP_BUTTON_SIZE)
                        .onGloballyPositioned { circleButton = it.boundsInRoot() }
                        // The menu takes its place while it's out (it starts and ends looking just like it).
                        .graphicsLayer { alpha = if (showCircles || circleGrow.value > 0f || circleGrow.isRunning) 0f else 1f },
                ) {
                    Row(Modifier.height(MAP_BUTTON_SIZE).padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(circle.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(AppIcons.ChevronDown, contentDescription = "Switch circle")
                    }
                }
                Spacer(Modifier.weight(1f))
                // Blue only while the circle on the map really gets your location; otherwise a tap does
                // what's missing, rather than pausing everything.
                val sharingNow = state.sharingButton(if (isEveryone) null else circle, hasLocationPermission, sharingBlocked != null)
                // Sliding off ahead of the circle menu, and back once it has gone.
                Box(
                    Modifier
                        .onGloballyPositioned { toggleBounds = it.boundsInRoot() }
                        .graphicsLayer { translationX = slideAway(slideLevel(), circleGrow.value, toggleBounds, circleButton, menuW, barBounds, slideGap, rtl) }
                        .then(if (buttonsAway) Modifier.untouchable() else Modifier),
                ) {
                SharingToggle(
                    sharingNow,
                    action = when (sharingNow) {
                        SharingButton.ON -> "Pause sharing"
                        SharingButton.PAUSED, SharingButton.CIRCLES_PAUSED -> "Start sharing"
                        SharingButton.THIS_CIRCLE_PAUSED -> "Share with ${circle.name}"
                        SharingButton.NOT_STARTED -> "How to share with ${circle.name}"
                        SharingButton.NO_LOCATION -> "Allow location access"
                        SharingButton.BLOCKED -> "Turn on Opaq's notification"
                    },
                ) {
                    // Turned on, but still missing something: ask for that, instead of saying it's sharing.
                    fun started(message: String) = when {
                        !hasLocationPermission -> onRequestLocation()
                        sharingBlocked != null -> onFixSharing()
                        else -> platform.showMessage(message)
                    }
                    when (sharingNow) {
                        SharingButton.ON -> {
                            haptics.toggle(false)
                            actions.setSharing(false)
                            platform.showMessage("Sharing paused")
                        }
                        SharingButton.PAUSED -> {
                            haptics.toggle(true)
                            actions.setSharing(true)
                            started("Sharing your location")
                        }
                        SharingButton.CIRCLES_PAUSED -> {
                            haptics.toggle(true)
                            state.circles.filter { it.confirmed && it.paused }.forEach { actions.setCirclePaused(it.id, false) }
                            started("Sharing your location")
                        }
                        SharingButton.THIS_CIRCLE_PAUSED -> {
                            haptics.toggle(true)
                            actions.setCirclePaused(circle.id, false)
                            platform.showMessage("Sharing with ${circle.name}")
                        }
                        SharingButton.NOT_STARTED -> platform.showMessage("To share with ${circle.name}, tap Start sharing below")
                        SharingButton.NO_LOCATION -> onRequestLocation()
                        SharingButton.BLOCKED -> onFixSharing()
                    }
                }
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .onGloballyPositioned { settingsBounds = it.boundsInRoot() }
                        .graphicsLayer { translationX = slideAway(slideLevel(), circleGrow.value, settingsBounds, circleButton, menuW, barBounds, slideGap, rtl) }
                        .then(if (buttonsAway) Modifier.untouchable() else Modifier),
                ) { MapButton(AppIcons.Settings, "Settings", onSettings) }
            }

            val people: @Composable (onPerson: (String) -> Unit) -> Unit = { onPerson ->
                PeopleList(
                    listState = peopleListState,
                    filter = peopleSearch.filter,
                    searching = peopleSearch.active,
                    state = state,
                    me = me,
                    circle = circle,
                    now = now,
                    shareStatus = if (isEveryone) ShareStatus.OK else actions.shareStatus(circle),
                    sharingBlocked = sharingBlocked,
                    onFixSharing = onFixSharing,
                    noConnection = offline,
                    onStartSharing = { gate.require { haptics.confirm(); actions.confirmCircle(circle.id) } },
                    onResumeCircle = { haptics.confirm(); actions.setCirclePaused(circle.id, false) },
                    hasLocationPermission = hasLocationPermission,
                    onRequestLocation = onRequestLocation,
                    onReview = { reviewing = it },
                    onOpenCircle = onSelectCircle,
                    onStopWaiting = { stopWaiting = it },
                    onDismissRefusal = { actions.dismissJoinRefusal(it) },
                    // Picking someone found by searching puts the keyboard away so the map shows.
                    onPerson = { focusManager.clearFocus(); onPerson(it) },
                    onProfile = openProfile,
                    personMenu = personMenu,
                )
            }
            // Tapping yourself in the people list also checks where you are (#115): the phone takes a fresh
            // GPS fix and sends it if the shared one was off, and the map follows you there when it arrives.
            var followMeUntil by remember { mutableLongStateOf(0L) }
            val myLoc = locs[me]
            LaunchedEffect(myLoc?.lat, myLoc?.lon) {
                if (myLoc != null && epochSeconds() < followMeUntil) flyTo(me)
            }
            val centerOnMe = {
                platform.refreshMyLocation()
                followMeUntil = epochSeconds() + MotionPolicy.REFRESH_SECONDS + 10
                flyTo(me) || run { platform.showMessage("Finding your location"); true }
            }

            if (landscape) {
                val gap = with(density) { 16.dp.toPx() }
                // A button that brings the panel back, in the map's bottom corner.
                val hiddenFraction = (panelOffset / panelW).coerceIn(0f, 1f)
                Row(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .offset { IntOffset(-(maxOf(panelShown, insetEnd) + gap).roundToInt(), -(insetBottom + gap).roundToInt()) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hiddenFraction > 0.01f) {
                        Surface(
                            onClick = { slidePanel(false) },
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 3.dp,
                            modifier = Modifier.alpha(hiddenFraction),
                        ) {
                            Row(Modifier.height(MAP_BUTTON_SIZE).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(AppIcons.People, contentDescription = "Show people")
                                Spacer(Modifier.width(6.dp))
                                Text("${circle.members.size}", style = MaterialTheme.typography.titleSmall)
                            }
                        }
                    }
                }
                Text(
                    MAP_ATTRIBUTION,
                    fontSize = 10.sp,
                    color = mapCreditColor(),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset { IntOffset((gap + insetStart).roundToInt(), -(insetBottom + with(density) { 4.dp.toPx() }).roundToInt()) },
                )

                // The people panel. Drag or tap its handle to slide it away.
                Surface(
                    shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset { IntOffset(panelOffset.roundToInt(), 0) }
                        .width(with(density) { panelW.toDp() })
                        .fillMaxHeight(),
                ) {
                    Row(Modifier.fillMaxSize().windowInsetsPadding(bars.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))) {
                        Box(
                            Modifier
                                .width(22.dp)
                                .fillMaxHeight()
                                .draggable(panelDrag, Orientation.Horizontal, onDragStopped = { v -> panelDragStopped(v) })
                                .clickable(onClickLabel = "Hide the people list") { slidePanel(true) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.outline, modifier = Modifier.width(4.dp).height(36.dp)) {}
                        }
                        Column(Modifier.weight(1f).padding(top = 8.dp)) {
                            SearchBar(circle.members.size, peopleSearch, Modifier.padding(top = 4.dp, bottom = SEARCH_GAP))
                            people { pubkey -> if (pubkey == me) centerOnMe() else if (!flyTo(pubkey)) openProfile(pubkey) }
                        }
                    }
                }
                // With the panel away, a swipe in from the end edge brings it back.
                if (panelOffset > 0f) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .width(with(density) { insetEnd.toDp() } + 20.dp)
                            .fillMaxHeight()
                            .draggable(panelDrag, Orientation.Horizontal, onDragStopped = { v -> panelDragStopped(v) }),
                    )
                }
            } else {
            // The map credits ride just above the sheet, centred between the side insets, and fade out as it nears the top.
            // While the circle menu is out, the people sheet is pushed down to just below the menu's
            // bottom edge (as drawn, so it moves with the menu, frame by frame, on the same curve) when
            // the menu would otherwise cover its top rows; closing, it rises back with the menu. Only
            // what's drawn moves: sheetY, the sheet's own place, stays put.
            val menuGap = with(density) { 12.dp.toPx() }
            // The same goes for the list of a tapped stack of people (#146): only when it would cover the
            // sheet, the sheet slides down to just below it as it pops up, and back up as it closes.
            val shownSheetY = {
                val b = circleButton
                val g = circleGrow.value.coerceIn(0f, 1f)
                val forMenu = if (b == Rect.Zero || menuHeightPx <= 0 || g <= 0f) sheetY else {
                    val menuBottom = b.top - mapOrigin.y + b.height + g * (menuHeightPx - b.height).coerceAtLeast(0f)
                    maxOf(sheetY, menuBottom + menuGap)
                }
                val r = groupReach
                val rg = groupRoom.value.coerceIn(0f, 1f)
                if (r.bottom <= 0f || rg <= 0f) forMenu else {
                    val clear = maxOf(sheetY, r.bottom + menuGap)
                    maxOf(forMenu, sheetY + (clear - sheetY) * rg)
                }
            }
            val floatAlpha = ((sheetY - topGap) / (defaultY - topGap) * 1.6f - 0.3f).coerceIn(0f, 1f)
            // Just above the sheet however tall it is: with large text it can take two lines.
            var creditHeight by remember { mutableIntStateOf(0) }
            Text(
                MAP_ATTRIBUTION,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                textAlign = TextAlign.Center,
                color = mapCreditColor(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(((insetLeft - insetRight) / 2).roundToInt(), (shownSheetY() - creditHeight - with(density) { 4.dp.toPx() }).roundToInt()) }
                    .onSizeChanged { creditHeight = it.height }
                    .padding(horizontal = 16.dp)
                    .alpha(floatAlpha),
            )

            // The people sheet.
            Surface(
                // Concentric with the search bar: its ends sit PEOPLE_GUTTER in from the top and sides.
                shape = RoundedCornerShape(topStart = PEOPLE_SHEET_RADIUS, topEnd = PEOPLE_SHEET_RADIUS),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .offset { IntOffset(0, shownSheetY().roundToInt()) }
                    .fillMaxWidth()
                    .height(with(density) { (fullH - topGap).toDp() }),
            ) {
                Column(Modifier.windowInsetsPadding(bars.only(WindowInsetsSides.Horizontal)).nestedScroll(nested)) {
                    // Drag handle and header: dragging here always moves the sheet; tapping cycles it.
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .draggable(
                                orientation = Orientation.Vertical,
                                state = rememberDraggableState { dragBy(it) },
                                onDragStopped = { v -> settle(v) },
                            )
                            .clickable(onClickLabel = "Resize the people list") {
                                settle(0f, if (abs(sheetY - defaultY) < 2f) topGap else defaultY)
                            },
                    ) {
                        // The handle sits in the gap above the search bar, which is as tall as the gap at its sides.
                        Box(Modifier.fillMaxWidth().height(PEOPLE_GUTTER), contentAlignment = Alignment.Center) {
                            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.outline, modifier = Modifier.width(36.dp).height(4.dp)) {}
                        }
                        // Searching opens the sheet all the way, so the results sit above the keyboard.
                        SearchBar(circle.members.size, peopleSearch, Modifier.padding(bottom = SEARCH_GAP), onFocus = { settle(0f, topGap) })
                    }
                    people { pubkey ->
                        if (pubkey == me) {
                            centerOnMe()
                            if (sheetY < defaultY - 2f) settle(0f, defaultY)
                        } else if (flyTo(pubkey)) {
                            if (sheetY < defaultY - 2f) settle(0f, defaultY)
                        } else {
                            openProfile(pubkey)
                        }
                    }
                }
            }

            // The same fade at the bottom edge of the screen, so a person's row that runs off the
            // screen fades out rather than being cut off. It goes away as the sheet closes to its handle.
            val sheetScrim = MaterialTheme.colorScheme.surface
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(with(density) { insetBottom.toDp() } + 48.dp)
                    .alpha(((collapsedY - sheetY) / (collapsedY - defaultY)).coerceIn(0f, 1f))
                    .background(Brush.verticalGradient(listOf(sheetScrim.copy(alpha = 0f), sheetScrim.copy(alpha = 0.5f), sheetScrim.copy(alpha = 0.9f)))),
            )
            }

            // The list of circles, grown out of the circle button (#185). Drawn here over everything
            // rather than in a pop-up window, so it and the button it replaces change in the same frame.
            CircleMenu(
                visible = showCircles,
                grow = circleGrow,
                button = circleButton.translate(-mapOrigin),
                state = state,
                name = circle.name,
                selected = circle.id,
                // Down to the people sheet (or the bottom, sideways), less the button's place. With the
                // sheet pulled up it goes over it, as far as the sheet's usual place, so it's never squeezed.
                width = with(density) { menuWidthPx.toDp() },
                onHeight = { menuHeightPx = it },
                maxHeight = with(density) { ((if (landscape) fullH - bars.getBottom(density) else maxOf(sheetY, defaultY)) - insetTop).toDp() } - 22.dp,
                // Stays open after a pick, so the next step (inviting someone to this circle) is right there.
                onSelect = { onSelectCircle(it) },
                onNew = { showCircles = false; showCreate = true },
                onJoin = { showCircles = false; onJoin() },
                // Anyone in the circle invites from here; Everyone (#147) has no invite of its own.
                onInvite = if (!isEveryone && circle.canInvite(me)) {
                    { showCircles = false; onAdd(circle.id) }
                } else {
                    null
                },
                onDismiss = { showCircles = false },
            )
        }
    }

    if (showCreate) {
        TextSheet(
            title = "New circle",
            label = "Circle name",
            initial = if (state.circles.isEmpty()) "Family" else "",
            confirm = "Create",
            onDismiss = { showCreate = false },
            onConfirm = { name ->
                // A second tap before the sheet has gone would make a second circle.
                if (showCreate) {
                    showCreate = false
                    actions.createCircle(name) { onSelectCircle(it) }
                }
            },
        )
    }

    reviewing?.let { req ->
        val info = AvatarInfo(req.pubkey, req.name.ifBlank { "?" }, null, null, false)
        val known = state.contacts[req.pubkey]?.verified == true
        var matches by remember(req.id) { mutableStateOf(known) }
        ConfirmSheet(
            title = "Let ${req.name.ifBlank { "this person" }} join?",
            text = "They used your invite. If you approve, they'll see everyone in ${state.circles.firstOrNull { it.id == req.circleId }?.name ?: "this circle"} and everyone there will see them.",
            confirm = "Approve",
            confirmEnabled = matches,
            dismiss = "Deny",
            onConfirm = { reviewing = null; gate.require { if (!known) actions.setVerified(req.pubkey, true); haptics.confirm(); actions.approve(req.id) } },
            // Swiping the sheet away, back or tapping outside only closes it; the request stays pending.
            onDismiss = { reviewing = null },
            onSecondary = { haptics.reject(); actions.deny(req.id); reviewing = null },
            header = { Avatar(info, size = 72.dp) },
        ) {
            InfoCard {
                Caption("Their device code")
                Mono(DeviceCode.full(req.pubkey), size = 17, color = MaterialTheme.colorScheme.onSurface, weight = FontWeight.Medium)
                Caption(
                    if (known) "You've verified this person before."
                    else "Check it matches the code on their screen, in person or on a call. Anyone who got hold of your link could be asking.",
                )
            }
            if (!known) SwitchRow("Their code matches", null, matches) { matches = it }
        }
    }
}

private const val EVERYONE_INFO = "Shows the people from all your circles on one map. Someone in more than one circle appears once, at their newest location."

/**
 * Tap to turn sharing on or off. Usually just an icon: a blue location arrow while sharing, the
 * same arrow in red and crossed out while nothing is (see [SharingButton]). When it changes, the
 * pill widens smoothly to say "Sharing", "Paused" or "Not sharing", and shrinks back to the icon
 * 5 seconds later. Screen readers hear what a tap does ([action]), then that state.
 */
@Composable
private fun SharingToggle(button: SharingButton, action: String, onToggle: () -> Unit) {
    val sharing = button == SharingButton.ON
    val label = when (button) {
        SharingButton.ON -> "Sharing"
        SharingButton.PAUSED, SharingButton.CIRCLES_PAUSED, SharingButton.THIS_CIRCLE_PAUSED -> "Paused"
        SharingButton.NOT_STARTED, SharingButton.NO_LOCATION, SharingButton.BLOCKED -> "Not sharing"
    }
    var showLabel by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf(label) }
    LaunchedEffect(label) {
        if (label == seen) return@LaunchedEffect
        seen = label
        showLabel = true
        delay(5_000)
        showLabel = false
    }
    val content by animateColorAsState(
        if (sharing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        androidx.compose.animation.core.tween(300),
        label = "sharingColor",
    )
    // Critically damped: smooth, no bounce.
    val grow = androidx.compose.animation.core.spring<androidx.compose.ui.unit.IntSize>(
        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
        stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow,
    )
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 3.dp,
        modifier = Modifier.height(MAP_BUTTON_SIZE).semantics { contentDescription = action; stateDescription = label },
    ) {
        Row(Modifier.padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            SharingIcon(sharing, content, Modifier.size(22.dp))
            AnimatedVisibility(
                visible = showLabel,
                enter = expandHorizontally(grow, expandFrom = Alignment.Start) + fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 60)),
                exit = shrinkHorizontally(grow, shrinkTowards = Alignment.Start) + fadeOut(androidx.compose.animation.core.tween(140)),
            ) {
                Text(label, color = content, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.padding(start = 8.dp, end = 4.dp))
            }
        }
    }
}

/** A location arrow tilted a little to the right; paused, a line strikes through it as it turns red. */
@Composable
private fun SharingIcon(sharing: Boolean, color: Color, modifier: Modifier) {
    val slash by animateFloatAsState(
        if (sharing) 0f else 1f,
        androidx.compose.animation.core.tween(350, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "sharingSlash",
    )
    val gap = MaterialTheme.colorScheme.surface
    androidx.compose.foundation.Canvas(modifier) {
        val u = size.minDimension / 24f
        val arrow = androidx.compose.ui.graphics.Path().apply {
            moveTo(12f * u, 2.5f * u); lineTo(19.5f * u, 20.5f * u); lineTo(12f * u, 16.5f * u); lineTo(4.5f * u, 20.5f * u); close()
        }
        rotate(25f) { drawPath(arrow, color) }
        if (slash > 0f) {
            val from = androidx.compose.ui.geometry.Offset(3.5f * u, 3.5f * u)
            val to = androidx.compose.ui.geometry.Offset((3.5f + 17f * slash) * u, (3.5f + 17f * slash) * u)
            // A gap in the pill's colour first, so the line reads clearly across the arrow.
            drawLine(gap, from, to, strokeWidth = 5.5f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(color, from, to, strokeWidth = 2.2f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

/** What a screen reader says for the button that opens someone's profile. */
internal fun profileLabel(isMe: Boolean, name: String): String = if (isMe) "Your profile" else "$name's profile"

@Composable
private fun MapButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp, modifier = Modifier.size(MAP_BUTTON_SIZE)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = description, modifier = Modifier.size(22.dp)) }
    }
}

// -------------------------------------------------------------------------------------------------
// People list
// -------------------------------------------------------------------------------------------------

@Composable
private fun PeopleList(
    listState: LazyListState,
    /** Only people whose name matches this are listed (see [matchesSearch]); null lists everyone. */
    filter: String?,
    /** The search box is open: the banners fold away, so the people found aren't pushed under the keyboard. */
    searching: Boolean = filter != null,
    state: AppState,
    me: String,
    circle: Circle,
    now: Long,
    shareStatus: ShareStatus,
    sharingBlocked: String?,
    onFixSharing: () -> Unit,
    noConnection: Boolean,
    onStartSharing: () -> Unit,
    onResumeCircle: () -> Unit,
    hasLocationPermission: Boolean,
    onRequestLocation: () -> Unit,
    onReview: (JoinRequest) -> Unit,
    onOpenCircle: (String) -> Unit,
    onStopWaiting: (PendingJoin) -> Unit,
    onDismissRefusal: (String) -> Unit,
    onPerson: (String) -> Unit,
    onProfile: (String) -> Unit,
    personMenu: @Composable (pubkey: String, at: Offset?, onDismiss: () -> Unit) -> Unit,
) {
    // Requests for your other circles too (the banner says which), since only you can answer them.
    val requests = state.joinRequests.filter { r -> state.circles.any { it.id == r.circleId } }.sortedBy { it.circleId != circle.id }
    val locs = remember(state.locations, state.circles, circle.id) { locationsFor(state, circle.id) }
    // One list per circle: rows animate when someone joins or moves inside a circle, but switching
    // circles must not slide the old rows into the new ones (it looked like every row left and came back).
    key(circle.id) {
    // Rows that come with a new circle pop in one after another, like the people on the map. Rows
    // that scroll into view later, or join a circle already showing, just appear.
    var intro by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(1200); intro = false }
    val shown = circle.members.sortedBy { if (it.pubkey == me) 0 else 1 }.let { all ->
        if (filter == null) all else all.filter { matchesSearch(avatarFor(state, it.pubkey, me, it.name).name, it.pubkey == me, filter) }
    }
    Box(Modifier.fillMaxWidth()) {
    LazyColumn(Modifier.fillMaxWidth(), state = listState) {
        item(key = "banners") {
            // Never quite empty: a list whose first item has no height counts as scrolled down by
            // one item, so it would never seem to be at its top.
            Column(Modifier.heightIn(min = 1.dp)) {
            // While searching, only the people found: banners would push them down under the keyboard.
            // They fold away and come back like the circle menu's invite row.
            AnimatedVisibility(
                !searching,
                enter = expandVertically(tween(260, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(220, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) + fadeOut(tween(140)),
            ) {
            Column {
                Banner(
                    visible = noConnection,
                    text = "No connection. People may have moved since their last update" + (if (state.sharing) ", and yours can't be sent until you're back online." else "."),
                    action = null,
                    onAction = null,
                )
                Banner(visible = state.sharing && !hasLocationPermission, text = "Allow location access so your circle can see you.", action = "Allow", onAction = onRequestLocation)
                Banner(visible = state.sharing && sharingBlocked != null, text = sharingBlocked ?: "", action = "Turn on", onAction = onFixSharing)
                val others = circle.members.filter { it.pubkey != me }.joinToString(", ") { avatarFor(state, it.pubkey, me, it.name).name }
                Banner(
                    visible = !circle.confirmed,
                    text = "You're in ${circle.name} with $others. Nobody here sees your location until you start sharing.",
                    action = "Start sharing",
                    onAction = onStartSharing,
                )
                // Let into a circle while looking at another: say so here, since its own banner isn't on show.
                state.circles.filter { !it.confirmed && it.id != circle.id }.forEach { c ->
                    Banner(visible = true, text = "You're in ${c.name} now. Nobody there sees your location until you start sharing.", action = "Open", onAction = { onOpenCircle(c.id) })
                }
                Banner(
                    visible = state.sharing && circle.confirmed && circle.paused,
                    text = "You've paused sharing with ${circle.name}. You still see everyone here." +
                        (if (circle.pausedUntil > 0) " It starts again at ${formatClock(circle.pausedUntil)}." else ""),
                    action = "Resume",
                    onAction = onResumeCircle,
                )
                val adminName = circle.members.firstOrNull { it.pubkey == circle.adminPubkey }?.let { avatarFor(state, it.pubkey, me, it.name).name } ?: "The admin"
                Banner(
                    visible = state.sharing && shareStatus == ShareStatus.KEY_REPLACED,
                    text = "Sharing with ${circle.name} is paused. The circle has a new key and this phone is still waiting for it.",
                    action = null,
                    onAction = null,
                )
                Banner(
                    visible = state.sharing && shareStatus == ShareStatus.ADMIN_AWAY,
                    text = "Sharing with ${circle.name} is paused. $adminName hasn't been online for 3 days, so this phone can't check the circle key is still current.",
                    action = null,
                    onAction = null,
                )
                val waiting = circle.pendingAcks.count { now - it.firstSentAt > 600 && circle.members.any { m -> m.pubkey == it.pubkey } }
                Banner(
                    visible = waiting > 0,
                    text = if (waiting == 1) "1 person hasn't received the circle's new key yet. Opaq keeps trying." else "$waiting people haven't received the circle's new key yet. Opaq keeps trying.",
                    action = null,
                    onAction = null,
                )
                requests.forEach { req ->
                    Banner(visible = true, text = "${req.name.ifBlank { "Someone" }} wants to join ${state.circles.firstOrNull { it.id == req.circleId }?.name.orEmpty()}", action = "Review") { onReview(req) }
                }
                state.pendingJoins.forEach { p ->
                    Banner(visible = true, text = "Waiting for ${p.inviterName.ifBlank { "the inviter" }} to let you into ${p.circleName}.", action = "Cancel", onAction = { onStopWaiting(p) })
                }
                state.joinRefusals.forEach { r ->
                    Banner(visible = true, text = "Couldn't join ${r.circleName}. ${r.message}", action = "OK") { onDismissRefusal(r.circleId) }
                }
            }
            }
            }
        }
        if (filter != null && shown.isEmpty()) item(key = "no matches") {
            Caption("No one here is called \"$filter\".", Modifier.animateItem().fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp))
        }
        itemsIndexed(shown, key = { _, m -> m.pubkey }) { index, m ->
            val pop = remember { Animatable(if (intro) 0f else 1f) }
            LaunchedEffect(Unit) {
                if (pop.value < 1f) {
                    delay(minOf(index, 9) * 45L)
                    pop.animateTo(1f, tween(320, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)))
                }
            }
            val info = avatarFor(state, m.pubkey, me, m.name)
            val loc = locs[m.pubkey]
            val offline = m.pubkey != me && Format.isOffline(loc, now)
            var menuAt by remember { mutableStateOf<Offset?>(null) }
            Row(
                Modifier
                    .animateItem()
                    .graphicsLayer {
                        val v = pop.value
                        alpha = v
                        scaleX = 0.92f + 0.08f * v
                        scaleY = 0.92f + 0.08f * v
                        translationY = (1f - v) * 12.dp.toPx()
                    }
                    .fillMaxWidth()
                    .personPress(enabled = m.pubkey != me, onClick = { onPerson(m.pubkey) }, onLongPress = { menuAt = it })
                    // The face starts PEOPLE_GUTTER in, like the search bar. The info button is 48 dp with its
                    // 24 dp icon centred, and the icon's circle (stroke included) is 20 dp across, so its edge is
                    // 12 + 2 dp in from the button's: ending the row 14 dp short of the gutter puts it on the
                    // bar's edge too.
                    .padding(start = PEOPLE_GUTTER, end = PEOPLE_GUTTER - 14.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (m.pubkey != me) personMenu(m.pubkey, menuAt) { menuAt = null }
                val paused = m.pubkey == me && (!state.sharing || circle.paused)
                // Your own ring follows what this circle is set to see, since your phone keeps your exact spot.
                val ring = if (m.pubkey == me) myRing(state, circle) else Format.ring(loc, now)
                Avatar(info, size = 48.dp, dimmed = offline, ring = ring)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (m.pubkey == me) "You" else info.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        val role = when (m.pubkey) {
                            circle.adminPubkey -> "Admin"
                            else -> null
                        }
                        if (role != null) {
                            Spacer(Modifier.width(8.dp))
                            Caption(role)
                        }
                    }
                    StatusLine(
                        if (paused) "Sharing paused" else Format.status(loc, now),
                        battery = if (paused) null else Format.battery(loc, now),
                    )
                }
                IconButton(onClick = { onProfile(m.pubkey) }) {
                    Icon(AppIcons.Info, contentDescription = profileLabel(m.pubkey == me, info.name), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item { Spacer(Modifier.height(96.dp)) }
    }
    // Rows scrolling up under the search bar fade out there rather than being cut off by a hard
    // edge, like the fades at the screen's bottom and the circle menu's. It grows in over the
    // first few pixels of scrolling, read while drawing, so scrolling stays just a redraw.
    val listGround = MaterialTheme.colorScheme.surface
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(LIST_TOP_FADE)
            .graphicsLayer {
                alpha = if (listState.firstVisibleItemIndex > 0) 1f
                else (listState.firstVisibleItemScrollOffset / LIST_TOP_FADE.toPx()).coerceIn(0f, 1f)
            }
            .background(Brush.verticalGradient(listOf(listGround, listGround.copy(alpha = 0.85f), listGround.copy(alpha = 0f)))),
    )
    }
    }
}

@Composable
private fun Banner(visible: Boolean, text: String, action: String?, onAction: (() -> Unit)?) {
    AnimatedVisibility(visible, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                if (action != null && onAction != null) TextButton(onClick = onAction) { Text(action) }
            }
        }
    }
}

/**
 * Your circles, opening out of the circle button at the top of the map (#185): the button itself
 * grows into the list, its name and arrow staying where they are (the arrow turning up) while it
 * widens and lengthens and its corners soften, and the list fades in below. Pick a circle (or
 * Everyone; it stays open, to invite someone), or join or make one. A long list scrolls within [maxHeight] (down to the people
 * sheet), fading out at the bottom while there's more. The close button, the top, Back or anywhere
 * else closes it, and it shrinks back into the button.
 */
@Composable
private fun CircleMenu(
    visible: Boolean,
    grow: Animatable<Float, AnimationVector1D>,
    button: Rect,
    state: AppState,
    name: String,
    selected: String?,
    width: Dp,
    onHeight: (Int) -> Unit,
    maxHeight: Dp,
    onSelect: (String) -> Unit,
    onNew: () -> Unit,
    onJoin: () -> Unit,
    onInvite: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    // Read as one yes or no, so the menu isn't recomposed on every frame of the animation.
    val closed by remember { derivedStateOf { grow.value == 0f && !grow.isRunning } }
    if (!visible && closed) return
    var explain by remember { mutableStateOf(false) }
    PlatformBackHandler(visible) { onDismiss() }
    val dismiss by rememberUpdatedState(onDismiss)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(Modifier.fillMaxSize()) {
        // Touching anywhere else closes it, like a pop-up. Only while it's open, so the map can be
        // used again as soon as it starts closing.
        if (visible) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); dismiss() } })
        }
        // The list is laid out once at its full size, with its start corner on the button's; only
        // what's shown of it changes as it grows, read while drawing, so each frame is just a redraw.
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val p = measurable.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val x = (if (rtl) button.right - p.width else button.left).roundToInt()
                        p.place(x.coerceIn(0, (constraints.maxWidth - p.width).coerceAtLeast(0)), button.top.roundToInt())
                    }
                }
                .graphicsLayer {
                    val g = grow.value.coerceIn(0f, 1f)
                    val bw = button.width
                    val bh = button.height
                    val w = if (bw <= 0f) size.width else bw + (size.width - bw) * g
                    val h = if (bh <= 0f) size.height else bh + (size.height - bh) * g
                    val r = bh / 2 + (24.dp.toPx() - bh / 2) * g
                    shape = Reveal(w, h, r, rtl)
                    clip = true
                    shadowElevation = (3f + 7f * g).dp.toPx()
                }
                .background(MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.width(width).onSizeChanged { onHeight(it.height) }) {
                // The button it grew from, in the same place: name, and the arrow turning up.
                Box(Modifier.fillMaxWidth().clickable(onClickLabel = "Close", onClick = onDismiss)) {
                    Row(Modifier.height(MAP_BUTTON_SIZE).padding(start = 16.dp, end = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(AppIcons.ChevronDown, contentDescription = null, modifier = Modifier.graphicsLayer { rotationZ = 180f * grow.value })
                    }
                    // A close button in the corner. It fades in with the list.
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.align(Alignment.CenterEnd).graphicsLayer { alpha = ((grow.value - 0.25f) / 0.75f).coerceIn(0f, 1f) },
                    ) {
                        Icon(AppIcons.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val scroll = rememberScrollState()
                Box(Modifier.graphicsLayer { alpha = ((grow.value - 0.25f) / 0.75f).coerceIn(0f, 1f) }) {
                    Column(
                        Modifier.heightIn(max = (maxHeight - 48.dp).coerceAtLeast(120.dp))
                            .scrollThumb(scroll, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
                            .verticalScroll(scroll)
                            .padding(bottom = 8.dp),
                    ) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(Modifier.height(4.dp))
                        // Everyone from every circle on one map (#147), once there's more than one circle.
                        if (state.circles.size >= 2) {
                            val people = state.circles.flatMap { c -> c.members.map { it.pubkey } }.distinct().size
                            SettingsRow(
                                title = "Everyone",
                                subtitle = "$people people from all your circles",
                                icon = AppIcons.Globe,
                                onClick = { onSelect(EVERYONE) },
                            ) {
                                IconButton(onClick = { explain = !explain }) {
                                    Icon(AppIcons.Info, contentDescription = "About Everyone", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                // The tick's place is always kept, so the text beside it wraps the same
                                // whether or not Everyone is the one picked.
                                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                                    if (selected == EVERYONE) Icon(AppIcons.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            AnimatedVisibility(explain) {
                                Caption(EVERYONE_INFO, Modifier.padding(start = 24.dp + 40.dp, end = 24.dp, bottom = 8.dp))
                            }
                        }
                        state.circles.forEach { c ->
                            SettingsRow(
                                title = c.name,
                                subtitle = "${c.members.size} ${if (c.members.size == 1) "person" else "people"}",
                                icon = AppIcons.Circles,
                                onClick = { onSelect(c.id) },
                            ) {
                                if (c.id == selected) Icon(AppIcons.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        // Slides open and shut as you move between circles you can invite to and Everyone, so
                        // the rows below it glide rather than jump. Its words are kept while it closes.
                        var inviteName by remember { mutableStateOf(name) }
                        var inviteAction by remember { mutableStateOf(onInvite) }
                        if (onInvite != null) { inviteName = name; inviteAction = onInvite }
                        AnimatedVisibility(
                            onInvite != null,
                            enter = expandVertically(tween(260, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) + fadeIn(tween(200)),
                            exit = shrinkVertically(tween(220, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) + fadeOut(tween(140)),
                        ) {
                            SettingsRow(title = "Invite to $inviteName", subtitle = "Share a QR code or link", icon = AppIcons.PersonAdd, titleColor = MaterialTheme.colorScheme.primary, onClick = { inviteAction?.invoke() })
                        }
                        SettingsRow(title = "Join a circle", subtitle = "Scan a QR code or open an invite link", icon = AppIcons.ScanQr, titleColor = MaterialTheme.colorScheme.primary, onClick = onJoin)
                        SettingsRow(title = "New circle", icon = AppIcons.Add, titleColor = MaterialTheme.colorScheme.primary, onClick = onNew)
                    }
                    // A long list fades out at the bottom while there's more to scroll to.
                    if (scroll.canScrollForward) {
                        val ground = MaterialTheme.colorScheme.surface
                        Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(48.dp)
                                .background(Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground.copy(alpha = 0.85f), ground))),
                        )
                    }
                }
            }
        }
    }
}

/**
 * How far (in px, signed: right, or left in RTL) to move [target], a button in the map's top bar, while
 * it is [level] of the way out and the circle menu growing out of [from] is [grow] open. It moves in
 * proportion to [level], from its place to just past the [bar]'s far edge (plus [gap], for the
 * shadow); opening, [level] is the menu's own growth, so both start, ease and stop together.
 * Whatever [level] is, it stays [gap] ahead of the menu's edge (as drawn by [Reveal]), so the menu never
 * covers it, whatever the screen's width.
 */
private fun slideAway(level: Float, grow: Float, target: Rect, from: Rect, menuWidth: Float, bar: Rect, gap: Float, rtl: Boolean): Float {
    if (target == Rect.Zero || bar == Rect.Zero) return 0f
    // Measured from the button's near side to the bar's far side, mirrored in RTL.
    val distance = (if (rtl) target.right - bar.left else bar.right - target.left).coerceAtLeast(0f) + gap
    val g = grow.coerceIn(0f, 1f)
    val ahead = if (from == Rect.Zero || g <= 0f) 0f else {
        val edge = from.width + g * (menuWidth - from.width).coerceAtLeast(0f)
        (if (rtl) target.right - (from.right - edge) else (from.left + edge) - target.left) + gap
    }
    val shift = maxOf(distance * level.coerceIn(0f, 1f), ahead.coerceAtMost(distance))
    return if (rtl) -shift else shift
}

/** How far closed the circle menu is (its growth) when the buttons it pushed away start to come back. */
private const val SLIDE_BACK_AT = 0.3f

/** The gap between the search bar and the people list below it. */
private val SEARCH_GAP = 8.dp

/** How tall the soft fade is where the people list scrolls under the search bar: just the gap, no further. */
private val LIST_TOP_FADE = SEARCH_GAP

/** Lets nothing inside be tapped or read out: for buttons slid off the screen. */
private fun Modifier.untouchable(): Modifier = this
    .clearAndSetSemantics { }
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }

/**
 * The height of every button in the map's top bar: the circle button, the sharing toggle and
 * settings, so they line up. The circle menu's top row uses it too, so the menu starts and ends
 * looking just like the button. Each button's surface is sized to it directly: a tappable surface
 * still gets a 48 dp touch target, but that extra space is invisible and doesn't shift the content.
 */
private val MAP_BUTTON_SIZE = 44.dp

/** The part of the circle menu shown while it grows: [width] by [height] from its top start corner. */
private class Reveal(private val width: Float, private val height: Float, private val radius: Float, private val rtl: Boolean) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
        val w = width.coerceIn(1f, size.width)
        val h = height.coerceIn(1f, size.height)
        val left = if (rtl) size.width - w else 0f
        return androidx.compose.ui.graphics.Outline.Rounded(
            androidx.compose.ui.geometry.RoundRect(left, 0f, left + w, h, androidx.compose.ui.geometry.CornerRadius(radius.coerceAtMost(minOf(w, h) / 2))),
        )
    }
}

/** Set up, but not in any circle yet (left one, or waiting to be let in). */
@Composable
private fun NoCircles(state: AppState, onCreate: () -> Unit, onJoin: () -> Unit, onSettings: () -> Unit, onStopWaiting: (PendingJoin) -> Unit, onDismissRefusal: (String) -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
    Column(Modifier.fillMaxHeight().widthIn(max = MAX_CONTENT_WIDTH).verticalScroll(rememberScrollState())) {
        TopBar("Opaq") { IconButton(onClick = onSettings) { Icon(AppIcons.Settings, contentDescription = "Settings") } }
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Spacer(Modifier.height(24.dp))
            BigIcon(AppIcons.Circles)
            state.joinRefusals.forEach { r ->
                InfoCard {
                    Text("Couldn't join ${r.circleName}", style = MaterialTheme.typography.titleMedium)
                    Caption(r.message)
                    TextButton(onClick = { onDismissRefusal(r.circleId) }) { Text("OK") }
                }
            }
            if (state.pendingJoins.isNotEmpty()) {
                state.pendingJoins.forEach { p ->
                    Text("Waiting for ${p.inviterName.ifBlank { "the inviter" }} to let you into ${p.circleName}", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    TextButton(onClick = { onStopWaiting(p) }) { Text("Stop waiting") }
                }
                Caption("You'll see everyone on the map as soon as they approve.")
            } else {
                Text("You're not in a circle yet", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Caption("Create one and invite people, or join someone else's.")
            }
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Create a circle", onCreate)
            TonalButton("Join a circle", onJoin, Modifier.fillMaxWidth(), icon = AppIcons.ScanQr)
        }
    }
    }
}

/**
 * Your own ring: grey while you've paused, green when [circle] sees only roughly where you are,
 * blue otherwise. It follows the setting rather than your stored spot, which is always exact. In
 * Everyone, green if any circle sees you only roughly.
 */
internal fun myRing(state: AppState, circle: Circle): Format.Ring {
    val real = state.circles.firstOrNull { it.id == circle.id }
    val circles = if (real != null) listOf(real) else state.circles.filter { it.confirmed }
    return when {
        !state.sharing || circles.all { it.paused } -> Format.Ring.OFFLINE
        circles.any { !it.paused && it.precision != Precision.EXACT } -> Format.Ring.APPROXIMATE
        else -> Format.Ring.EXACT
    }
}
