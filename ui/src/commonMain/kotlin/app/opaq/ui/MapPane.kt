package app.opaq.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.opaq.core.GeoPoint
import app.opaq.core.HistoryPath
import app.opaq.core.MapRoad
import app.opaq.core.PathMap
import app.opaq.core.PlaceAlerts
import app.opaq.core.HistoryPoint
import app.opaq.core.HistorySegment
import app.opaq.core.LocationHistory
import app.opaq.core.Prediction
import app.opaq.core.Roads
import app.opaq.core.Track
import app.opaq.core.model.Activity
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.Place
import app.opaq.core.model.Precision
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.ln
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.DpOffset
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.expressions.dsl.asDpOffset
import org.maplibre.compose.expressions.dsl.asNumber
import org.maplibre.compose.expressions.dsl.asString
import org.maplibre.compose.expressions.dsl.case
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.convertToColor
import org.maplibre.compose.expressions.dsl.feature
import org.maplibre.compose.expressions.dsl.format
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.dsl.not
import org.maplibre.compose.expressions.dsl.span
import org.maplibre.compose.expressions.dsl.switch
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.CameraConstraints
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.MultiLineString
import org.maplibre.spatialk.geojson.MultiPolygon
import org.maplibre.spatialk.geojson.Polygon
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position

/**
 * One person on the map. [color] is a hex color such as "#1251D3"; offline people are drawn grey.
 * [location] is their latest update, used to move the dot ahead between updates while they travel.
 */
data class MapMarker(
    val id: String,
    val lat: Double,
    val lon: Double,
    val initial: String,
    val color: String,
    val kind: Kind,
    val location: MemberLocation? = null,
    /** Their profile photo (base64 JPEG), drawn in the dot instead of the initial. */
    val photo: String? = null,
    /** The ring round their face: blue exact, green approximate, grey offline. */
    val ring: Format.Ring = Format.Ring.EXACT,
) {
    enum class Kind { ME, ONLINE, OFFLINE }
}

/** Ask the map to fly to a point. [seq] makes repeated requests for the same place still move. */
data class MapFocus(val lat: Double, val lon: Double, val seq: Int)

/** City-level zoom used when the map first opens. */
private const val CITY_ZOOM = 12.5

/** Street-level zoom used when centering on someone. */
private const val STREET_ZOOM = 15.5

private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

/**
 * OpenFreeMap's Liberty style, light or dark: the dark map is the same style recoloured in place
 * ([rememberNightPaint]), so it can fade between the two without reloading.
 */
private val MapStyle: BaseStyle = BaseStyle.Uri(STYLE_URL)

/** Text the map must show for OpenFreeMap / OpenMapTiles / OpenStreetMap data. */
const val MAP_ATTRIBUTION = "© OpenFreeMap © OpenMapTiles © OpenStreetMap contributors"

/** Rotation is off, as it was with the Android-only map. */
private val Interactions = MapInteractions(MapInteractions.Standard) {
    camera { rotate { enabled = false } }
}

/** Where the home map was looking, so it reopens there after being let go in the background (iOS, `ComposeHost`). */
private object LastCamera {
    var position: CameraPosition? = null
}

/**
 * MapLibre with OpenFreeMap tiles, on Android and iOS. The tile server learns roughly which area
 * is on screen, never anyone's exact location.
 *
 * - The map stays composed while other screens slide over it, so it keeps its position.
 * - It opens at city level around you, and [focus] glides the camera to a point (yourself for the
 *   recenter button, or a person you tapped).
 * - A person's dot shows their profile photo if they have one, otherwise their initial.
 * - Each face stands on a white pointer whose tip is the person's spot. People whose pins would
 *   overlap form a group (#146): their faces packed on one white backdrop, each on the side of the
 *   group where they really are and sized by how recently they moved, above one pointer whose tip
 *   is the group's middle ([PinArranger]). Faces glide, grow and shrink between their own pins and
 *   their group as you zoom, and the backdrop morphs with them ([PeopleAnimator]). They're drawn
 *   over the map in Compose ([PeopleLayer]), not as map symbols, so they never fade or swap order.
 * - Tapping someone on their own calls [onPersonClick] with their id. Tapping a group (a face,
 *   the backdrop or the pointer) calls [onGroupClick] with everyone in it and the area its faces cover on screen,
 *   after moving the map if needed so a list can pop up above them, clear of the controls at the top.
 * - Moving people travel smoothly between updates, along the roads on screen ([rememberMovingMarkers]).
 * - [bottomInset] keeps centred points above the people sheet, [endInset] clear of the side panel in landscape.
 * - [places] (alert areas, #151) are drawn as faint circles, true to scale, under the people.
 * - The built-in scale bar, compass and logo are off; [MAP_ATTRIBUTION] is shown by the home and history screens.
 */
@Composable
fun MapPane(
    markers: List<MapMarker>,
    focusKey: Any?,
    focus: MapFocus?,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
    darkMap: Boolean = false,
    onPersonClick: (id: String) -> Unit = {},
    endInset: Dp = 0.dp,
    onGroupClick: (ids: List<String>, faces: DpRect) -> Unit = { _, _ -> },
    places: List<Place> = emptyList(),
) {
    val scope = rememberCoroutineScope()
    val onPerson by rememberUpdatedState(onPersonClick)
    val onGroup by rememberUpdatedState(onGroupClick)
    // Roads in the tiles on screen, for drawing travelling people along them. Nothing is sent anywhere.
    var roads by remember { mutableStateOf<Roads?>(null) }
    val shown = rememberMovingMarkers(markers, roads)
    // People whose dots would overlap at this zoom, regrouped every half zoom level (#146). You come
    // first, then people online, so your face is in front and your group doesn't move as others pass.
    // Each group's faces are packed round its middle, each on its own side of it and sized by how
    // recently they moved ([PinArranger]); the layer drawing them glides everything between layouts.
    var groupZoom by remember { mutableStateOf(CITY_ZOOM) }
    val arranger = remember { PinArranger() }
    val groups = remember(shown, groupZoom) { arranger.arrange(shown, groupZoom, epochMillis() / 1000.0) }
    // One picture per person: their photo or initial inside their status ring, dimmed when offline.
    val measurer = rememberTextMeasurer()
    val ringColors = Format.Ring.entries.associateWith { ringColor(it) }
    // The white round people's faces, groups and pointers stood out too much on the dark map:
    // there it's a light slate, clearly seen against the map without glaring.
    val pinBackdrop by androidx.compose.animation.animateColorAsState(if (darkMap) PinBackdropNight else Color.White, androidx.compose.animation.core.tween(MAP_FADE_MILLIS), label = "pin backdrop")
    val faceIcons = remember(shown.map(::faceKey).toSet(), ringColors) {
        shown.distinctBy { it.id }.map { m ->
            val offline = m.kind == MapMarker.Kind.OFFLINE
            faceKey(m) to FacePainter(GroupFace(if (offline) Color(0xFF9E9E9E) else hexColor(m.color), m.initial, m.photo?.let { PhotoCache.get(it) }, offline, ringColors.getValue(m.ring)), measurer) { pinBackdrop }
        }
    }
    val placesGeo = remember(places) { placesToGeoJson(places) }
    // People sharing only roughly where they are (#157): the area they could be anywhere in.
    val roughGeo = remember(shown.map { Triple(it.id, it.location?.precision, it.lat to it.lon) }) { approximateAreasToGeoJson(shown) }
    // Faces are drawn over the map but take no touches themselves, so a pinch or drag that starts on
    // a face still moves the map. A tap is matched to a face here instead.
    val hits = remember { FaceHits() }
    // Set while composing (it needs the map's size); called when a stack is tapped.
    val stackTap = remember { arrayOfNulls<(List<String>, DpRect) -> Unit>(1) }
    val mapRef = remember { arrayOfNulls<org.maplibre.compose.map.MapState>(1) }
    val peopleInteractions = remember {
        MapInteractions(MapInteractions.Standard) {
            camera { rotate { enabled = false } }
            callbacks {
                click {
                    onEvent { e ->
                        // A face picks its person, in a group too; the backdrop or pointer of a
                        // group (between faces) lists who's in it.
                        when (val hit = hits.at(e.screenOffset)) {
                            null -> ClickResult.Pass
                            is FaceHits.Hit.Person -> { onPerson(hit.id); ClickResult.Consume }
                            is FaceHits.Hit.Group -> {
                                stackTap[0]?.invoke(hit.ids, hit.faces) ?: onGroup(hit.ids, hit.faces)
                                ClickResult.Consume
                            }
                        }
                    }
                }
            }
        }
    }
    // Place names: the accent on a white outline, or white on a dark outline on the dark map,
    // where blue text on navy is hard to read.
    val placeText = mapColor(darkMap, Palette.Ultramarine, Color.White)
    val placeHalo = mapColor(darkMap, Color.White, NightHalo)
    val placeHaloWidth by androidx.compose.animation.core.animateFloatAsState(if (darkMap) 2f else 1.5f, androidx.compose.animation.core.tween(MAP_FADE_MILLIS), label = "place outline")
    val mapState = rememberMapState(baseStyle = MapStyle) {
        val rough = rememberGeoJsonSource(GeoJsonData.JsonString(roughGeo))
        FillLayer(id = "rough-fill", source = rough, color = feature["color"].convertToColor(), opacity = const(0.10f))
        LineLayer(
            id = "rough-edge",
            source = rough,
            color = feature["color"].convertToColor(),
            width = const(1.5.dp),
            opacity = const(0.8f),
            dasharray = const(listOf(2f, 2f)),
        )
        // Alert areas, only on this phone's map.
        val areas = rememberGeoJsonSource(GeoJsonData.JsonString(placesGeo))
        FillLayer(id = "places-fill", source = areas, color = const(Palette.Ultramarine), opacity = const(0.12f))
        LineLayer(id = "places-edge", source = areas, color = const(Palette.Ultramarine), width = const(1.5.dp), opacity = const(0.7f))
        SymbolLayer(
            id = "places-name",
            source = areas,
            textField = format(span(feature["name"].asString())),
            textFont = const(listOf("Noto Sans Bold")),
            textSize = const(12.sp),
            textColor = const(placeText),
            textHaloColor = const(placeHalo),
            textHaloWidth = const(placeHaloWidth.dp),
        )
    }
    mapRef[0] = mapState
    val nightCover = rememberNightPaint(mapState, darkMap)

    // Regroup every half zoom level, as the map zooms.
    LaunchedEffect(mapState) {
        snapshotFlow { floor(mapState.cameraPosition.zoom * 2) / 2 }.collect { groupZoom = it }
    }

    // Where to aim the camera so [lat], [lon] shows in the middle of the map above the people sheet
    // (and left of the side panel in landscape) at [z].
    fun clearOfSheet(lat: Double, lon: Double, z: Double): Position {
        val world = 512.0 * kotlin.math.exp(z * ln(2.0))
        val (x, y) = mercatorOf(lat, lon)
        val cx = x + endInset.value / 2 / world
        val cy = (y + bottomInset.value / 2 / world).coerceIn(0.0, 1.0)
        val clon = cx * 360.0 - 180.0
        val clat = kotlin.math.atan(kotlin.math.sinh(PI * (1 - 2 * cy))) * 180.0 / PI
        return Position(((clon + 540.0) % 360.0) - 180.0, clat)
    }

    // Open at city level around me (or whoever has a location first), once. Switching to another
    // circle or Everyone keeps the map where it is and as zoomed in as it was, and so does the map
    // coming back after iOS let the screens go in the background.
    var framedFor by remember { mutableStateOf<Any?>(Unit) }
    LaunchedEffect(mapState, focusKey, markers.isEmpty()) {
        if (markers.isEmpty() || framedFor == focusKey) return@LaunchedEffect
        val first = framedFor == Unit
        framedFor = focusKey
        if (!first) return@LaunchedEffect
        LastCamera.position?.let { mapState.setCameraPosition(it); return@LaunchedEffect }
        val center = markers.firstOrNull { it.kind == MapMarker.Kind.ME } ?: markers.first()
        mapState.setCameraPosition(CameraPosition(center = clearOfSheet(center.lat, center.lon, CITY_ZOOM), zoom = CITY_ZOOM))
    }
    LaunchedEffect(mapState) {
        // Only once framed: before that it's the default view of the whole world.
        snapshotFlow { mapState.cameraPosition }.collect { if (framedFor != Unit) LastCamera.position = it }
    }

    // Glide to a requested point.
    LaunchedEffect(mapState, focus) {
        val f = focus ?: return@LaunchedEffect
        mapState.animateCamera(CameraUpdate(center = clearOfSheet(f.lat, f.lon, STREET_ZOOM), zoom = STREET_ZOOM))
    }

    BoxWithConstraints(modifier) {
        val view = DpRect(0.dp, 0.dp, maxWidth, maxHeight)
        // Look up the roads again whenever the map stops moving, never per frame. The position is
        // watched too, since a camera that's set rather than animated (opening the map) never "moves".
        LaunchedEffect(mapState, view) {
            snapshotFlow { mapState.isCameraMoving to mapState.cameraPosition }.collectLatest { (moving, _) ->
                if (moving) return@collectLatest
                // Tiles for a new view arrive over a second or two, so look again as they do.
                var seen = -1
                for (wait in listOf(300L, 900L, 2000L)) {
                    delay(wait)
                    if (mapState.cameraPosition.zoom < ROAD_ZOOM) {
                        // Zoomed out, road shapes are simplified and minor roads missing: go straight.
                        if (roads != null) roads = null
                        seen = -1
                        continue
                    }
                    val lines = runCatching { visibleRoads(mapState.queryRenderedFeatures(view)) }.getOrDefault(emptyList())
                    if (lines.size == seen) continue
                    seen = lines.size
                    roads = if (lines.isEmpty()) null else withContext(Dispatchers.Default) { Roads(lines) }
                }
            }
        }
        val boxWidth = maxWidth
        val boxHeight = maxHeight
        // A tapped stack's list pops up above its faces (#146). When there isn't room for it under
        // the controls at the top, the map moves down first so there is, if it still fits above the
        // people sheet; otherwise the list opens below the faces instead.
        val topLimit = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 72.dp
        stackTap[0] = { ids, faces ->
            val need = (GROUP_LIST_BASE_DP + minOf(ids.size, GROUP_LIST_MAX_ROWS) * GROUP_LIST_ROW_DP).dp + GROUP_ARROW_GAP
            val lowest = boxHeight - bottomInset - 16.dp
            val height = faces.bottom - faces.top
            val wantTop = when {
                faces.top - need >= topLimit -> faces.top
                topLimit + need + height <= lowest -> topLimit + need
                else -> faces.top
            }
            if (wantTop != faces.top) {
                val camera = mapState.cameraPosition
                val world = 512.0 * kotlin.math.exp(camera.zoom * ln(2.0))
                val (cx, cy) = mercatorOf(camera.center.latitude, camera.center.longitude)
                val ny = (cy + (faces.top - wantTop).value / world).coerceIn(0.0, 1.0)
                val clat = kotlin.math.atan(kotlin.math.sinh(PI * (1 - 2 * ny))) * 180.0 / PI
                val clon = cx * 360.0 - 180.0
                scope.launch { mapState.animateCamera(CameraUpdate(center = Position(clon, clat), zoom = camera.zoom)) }
            }
            val shift = wantTop - faces.top
            onGroup(ids, DpRect(faces.left, faces.top + shift, faces.right, faces.bottom + shift))
        }
        MaplibreMap(
            modifier = Modifier.fillMaxSize(),
            state = mapState,
            // No viewport insets: MapLibre keeps the world filling the screen top to bottom only for
            // the inset area, so with the sheet's room as an inset, the map could be dragged until
            // a band past the bottom of the world showed below it. Points are kept clear of the
            // sheet by aiming the camera a little south instead ([clearOfSheet]).
            cameraConstraints = worldFills(maxHeight),
            interactions = peopleInteractions,
            uiOptions = remember { overlayMapUiOptions() },
            overlay = {
                WorldEdges(darkMap, mapState.cameraPosition.center.longitude, boxWidth, boxHeight)
                PinLabels(groups)
            },
        )
        NightCover(nightCover)
        // MapLibre puts a point that's off screen at the screen's edge, so people far off to one side
        // were drawn stuck to it while panning. They're placed from the camera's own centre instead.
        // Drawn over the map in one canvas that follows the camera every frame, rather than as map
        // symbols (which faded and swapped order while zooming) or one placed piece per group.
        PeopleLayer(
            groups = groups,
            painters = faceIcons.toMap(),
            keyOf = ::faceKey,
            camera = { mapState.cameraPosition },
            world = { (512.0 * kotlin.math.exp(mapState.cameraPosition.zoom * ln(2.0))).toFloat() },
            project = { m, anchor -> FlatProjection.at(mapState.cameraPosition, boxWidth, boxHeight, m, anchor) ?: runCatching { mapState.screenLocationFromPosition(Position(m.lon, m.lat)) }.getOrNull() },
            hits = hits,
            modifier = Modifier.fillMaxSize(),
            backdrop = { pinBackdrop },
        )
    }
}

/**
 * The map on the place alert screen (#151). Move and zoom it freely; a tap puts the place there
 * ([onPick]). The area is drawn true to scale round [lat], [lon]. Changing [jump] means [lat], [lon]
 * may be off screen (someone was picked from the row under the map): the map moves there and the
 * area goes straight to it, rather than gliding across.
 *
 * The map opens on the area and follows its [radius] until you move it yourself; after that it
 * only zooms out, when the area outgrows it. [frame] is the width the area is framed for: the
 * map's own place on the page, not its size right now, which starts at nothing as it slides in
 * (framing for that zoomed out to half a continent) and changes as it grows to full screen.
 */
@Composable
fun PlacePickerMap(lat: Double, lon: Double, radius: Double, darkMap: Boolean, frame: Dp, onPick: (lat: Double, lon: Double) -> Unit, modifier: Modifier = Modifier, jump: Int = 0, placed: Boolean = true) {
    val pick by rememberUpdatedState(onPick)
    val interactions = remember {
        MapInteractions(MapInteractions.Standard) {
            camera { rotate { enabled = false } }
            callbacks {
                click {
                    onEvent { e ->
                        val at = e.position
                        if (at != null) pick(at.latitude, ((at.longitude + 540.0) % 360.0) - 180.0)
                        ClickResult.Consume
                    }
                }
            }
        }
    }
    // Picking a spot glides the area there on a spring that settles without bouncing. Picking again
    // mid-glide carries on from where it's drawn, at the speed it's going, so it never jerks. A
    // ripple spreads from where you tapped and the dot swells as it lands, and changing the radius
    // grows or shrinks the area on the same spring.
    // Positions are animated as millionths of a degree from where the screen opened: small enough
    // for a Float to be exact to well under a metre.
    val origin = remember { doubleArrayOf(lat, lon) }
    fun micro(la: Double, lo: Double) = Offset(((lo - origin[1]) * 1e6).toFloat(), ((la - origin[0]) * 1e6).toFloat())
    val glideSpring = spring<Offset>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
    val shown = remember { Animatable(micro(lat, lon), Offset.VectorConverter) }
    val ripple = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val picked = remember { doubleArrayOf(lat, lon) }
    val jumped = remember { intArrayOf(jump) }
    SideEffect {
        if (picked[0] != lat || picked[1] != lon) {
            picked[0] = lat; picked[1] = lon
            val to = micro(lat, lon)
            // Launched (not a LaunchedEffect restart, which would stop the glide first) so the new
            // glide starts at the current speed. A jump goes straight there: the map is moving too.
            if (jump != jumped[0]) scope.launch { shown.snapTo(to) }
            else scope.launch { shown.animateTo(to, glideSpring) }
            scope.launch { ripple.snapTo(0f); ripple.animateTo(1f, tween(700, easing = LinearOutSlowInEasing)) }
        }
    }
    val drawnRadius by animateFloatAsState(radius.toFloat(), spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow), label = "place radius")
    val shownLat = origin[0] + shown.value.y / 1e6
    val shownLon = origin[1] + shown.value.x / 1e6
    val r = ripple.value
    val pop = kotlin.math.sin(PI * r).toFloat()
    // Before there's a place, nothing is drawn.
    val drawnAt = if (placed) 1f else 0f
    val area = placesToGeoJson(if (placed) listOf(Place("", "", shownLat, shownLon, drawnRadius.toDouble())) else emptyList())
    val spot = buildJsonObject {
        put("type", "Point")
        putJsonArray("coordinates") { add(shownLon); add(shownLat) }
    }.toString()
    val tapped = buildJsonObject {
        put("type", "Point")
        putJsonArray("coordinates") { add(lon); add(lat) }
    }.toString()
    val mapState = rememberMapState(baseStyle = MapStyle) {
        val areaSource = rememberGeoJsonSource(GeoJsonData.JsonString(area))
        FillLayer(id = "pick-fill", source = areaSource, color = const(Palette.Ultramarine), opacity = const(0.15f))
        LineLayer(id = "pick-edge", source = areaSource, color = const(Palette.Ultramarine), width = const(2.dp))
        // The ripple where you tapped: it spreads out and fades.
        CircleLayer(
            id = "pick-ripple",
            source = rememberGeoJsonSource(GeoJsonData.JsonString(tapped)),
            radius = const((6f + 30f * r).dp),
            color = const(Palette.Ultramarine),
            opacity = const(0.3f * (1f - r) * drawnAt),
        )
        CircleLayer(
            id = "pick-spot",
            source = rememberGeoJsonSource(GeoJsonData.JsonString(spot)),
            radius = const((5f + 3f * pop).dp),
            color = const(Palette.Ultramarine),
            strokeColor = const(Color.White),
            strokeWidth = const(2.dp),
            opacity = const(drawnAt),
            strokeOpacity = const(drawnAt),
        )
    }
    val nightCover = rememberNightPaint(mapState, darkMap)
    BoxWithConstraints(modifier) {
        // Where the map was last put by the code below, to tell whether someone has moved it since.
        val framed = remember { arrayOfNulls<CameraPosition>(1) }
        fun frameArea() {
            val to = CameraPosition(center = Position(lon, lat), zoom = PlaceAlerts.zoomFor(lat, radius, frame.value / 3.0))
            framed[0] = to
            mapState.setCameraPosition(to)
        }
        // Opens on the place, then keeps the area in view as its radius changes.
        LaunchedEffect(mapState, radius, placed) {
            if (!placed) return@LaunchedEffect
            val last = framed[0]
            val now = mapState.cameraPosition
            val untouched = last == null ||
                (abs(now.zoom - last.zoom) < 0.01 && abs(now.center.latitude - last.center.latitude) < 1e-5 && abs(now.center.longitude - last.center.longitude) < 1e-5)
            if (untouched || now.zoom > PlaceAlerts.zoomFor(lat, radius, frame.value * 0.9)) frameArea()
        }
        LaunchedEffect(jump) {
            if (jump == jumped[0]) return@LaunchedEffect
            jumped[0] = jump
            val zoom = PlaceAlerts.zoomFor(lat, radius, frame.value / 3.0)
            mapState.animateCamera(CameraUpdate(center = Position(lon, lat), zoom = zoom))
            framed[0] = CameraPosition(center = Position(lon, lat), zoom = zoom)
        }
        MaplibreMap(
            modifier = Modifier.fillMaxSize(),
            state = mapState,
            cameraConstraints = worldFills(maxHeight),
            interactions = interactions,
            // Drawn with the rest of the screen, so the rounded corners clip it.
            uiOptions = remember { overlayMapUiOptions() },
            overlay = {},
        )
        NightCover(nightCover)
    }
}

/** Below this zoom, people aren't moved along roads (the tiles' road shapes are too coarse). */
private const val ROAD_ZOOM = 12.0

/** Map refreshes per second while dots are moving. */
private const val FRAMES_PER_SECOND = 30

/** How one person's dot is moving: the plan for their latest update, and the catch-up to it. */
private class Motion(val key: MotionKey, val plan: Prediction.Plan, val track: Track?)

/** What a [Motion] was worked out from; when any of it changes, the dot sets off on a new one. */
private data class MotionKey(val time: Long?, val lat: Double, val lon: Double, val roads: Roads?)

/**
 * The markers as they should be drawn right now (#55, #57, #92, #93, #97, #98).
 *
 * - Someone travelling is carried forward at their speed, along the road they're on when it's on
 *   screen, and drawn on that road when within about 20 ft of it ([Prediction.plan]).
 * - A new update doesn't make the dot jump: it travels from where it's drawn to the new estimate
 *   along the recent path and the road ([Track]).
 * - An update gone stale, or someone offline, is shown where they really were.
 *
 * Plans and catch-ups are worked out once per update (or when the roads on screen change); each
 * frame only looks up a point along a line. Runs at [FRAMES_PER_SECOND] only while something
 * moves, and checks once a second otherwise, so an update that goes stale settles back in place.
 */
@Composable
private fun rememberMovingMarkers(markers: List<MapMarker>, roads: Roads?): List<MapMarker> {
    var shown by remember { mutableStateOf(markers) }
    // Kept across new marker lists, so a dot always leaves from where it is drawn.
    val drawn = remember { HashMap<String, GeoPoint>() }
    val motions = remember { HashMap<String, Motion>() }
    LaunchedEffect(markers, roads) {
        val ids = markers.map { it.id }.toSet()
        drawn.keys.retainAll(ids)
        motions.keys.retainAll(ids)
        var lastFrame = 0L
        while (true) {
            val nowMs = epochMillis()
            val now = nowMs / 1000.0
            var moving = false
            val next = markers.map { m ->
                val loc = m.location?.takeIf { m.kind != MapMarker.Kind.OFFLINE && !Prediction.isStale(it, now) }
                val key = MotionKey(loc?.time, m.lat, m.lon, roads.takeIf { loc != null })
                val old = motions[m.id]
                val motion = if (old != null && old.key == key) old else {
                    val plan = loc?.let { Prediction.plan(it, roads) } ?: Prediction.Plan.still(GeoPoint(m.lat, m.lon))
                    val previous = old?.key?.time
                    // The path taken since the update the dot was following.
                    val recent = loc?.let { l ->
                        l.points.filter { (previous == null || it.t > previous) && it.t < l.time }.map { GeoPoint(it.lat, it.lon) }
                    }.orEmpty()
                    val snap = if (loc?.activity == Activity.WALKING) Prediction.SNAP_METERS else Prediction.FOLLOW_METERS
                    val track = drawn[m.id]?.let { Track.build(it, plan, now, recent, roads, snap) }
                    Motion(key, plan, track).also { motions[m.id] = it }
                }
                val track = motion.track?.takeUnless { it.done(now) }
                val pos = track?.at(now) ?: motion.plan.at(now).let { GeoPoint(it.lat, it.lon) }
                if (track != null || motion.plan.advancing(now)) moving = true
                drawn[m.id] = pos
                if (pos.lat == m.lat && pos.lon == m.lon) m else m.copy(lat = pos.lat, lon = pos.lon)
            }
            if (next != shown && (nowMs - lastFrame >= 1000 / FRAMES_PER_SECOND || !moving)) {
                shown = next
                lastFrame = nowMs
            }
            if (moving) withFrameMillis { } else delay(1_000)
        }
    }
    return shown
}

/**
 * For each person sharing approximately (#157), the circle they could be anywhere in: their
 * update's accuracy, about 1 mi for a neighbourhood and 10 mi for a city, round the cell's centre.
 */
private fun approximateAreasToGeoJson(markers: List<MapMarker>): String = buildJsonObject {
    put("type", "FeatureCollection")
    putJsonArray("features") {
        markers.forEach { m ->
            val loc = m.location ?: return@forEach
            if (loc.precision == null || loc.precision == Precision.EXACT) return@forEach
            addJsonObject {
                put("type", "Feature")
                putJsonObject("geometry") {
                    put("type", "Polygon")
                    putJsonArray("coordinates") {
                        addJsonArray { circlePoints(loc.lat, loc.lon, loc.accuracy.toDouble()).forEach { (lat, lon) -> addJsonArray { add(lon); add(lat) } } }
                    }
                }
                putJsonObject("properties") { put("color", if (m.kind == MapMarker.Kind.OFFLINE) "#9E9E9E" else m.color) }
            }
        }
    }
}.toString()

/** Alert areas as circles of 64 points, true to scale on the map. */
private fun placesToGeoJson(places: List<Place>): String = buildJsonObject {
    put("type", "FeatureCollection")
    putJsonArray("features") {
        places.filter { it.enabled }.forEach { p ->
            addJsonObject {
                put("type", "Feature")
                putJsonObject("geometry") {
                    put("type", "Polygon")
                    putJsonArray("coordinates") {
                        addJsonArray { circlePoints(p.lat, p.lon, p.radius).forEach { (lat, lon) -> addJsonArray { add(lon); add(lat) } } }
                    }
                }
                putJsonObject("properties") { put("name", p.name) }
            }
        }
    }
}.toString()

/** A closed ring of points [radius] metres round a centre, as (lat, lon). */
internal fun circlePoints(lat: Double, lon: Double, radius: Double, steps: Int = 64): List<Pair<Double, Double>> {
    val dLat = radius / 111_320.0
    val dLon = radius / (111_320.0 * cos(lat * PI / 180).coerceAtLeast(0.01))
    return (0..steps).map { i ->
        val a = 2 * PI * i / steps
        (lat + dLat * kotlin.math.sin(a)) to (lon + dLon * cos(a))
    }
}

/** Identifies a person's picture: who, and how they look right now. */
internal fun faceKey(m: MapMarker): String = "${m.id}:${m.kind.ordinal}:${m.ring.ordinal}:${m.color}:${m.initial}:${m.photo?.hashCode() ?: 0}"



/** Web Mercator, as a fraction of the world across and down. */
internal fun mercatorOf(lat: Double, lon: Double): Pair<Double, Double> {
    val phi = lat.coerceIn(-85.0511, 85.0511) * PI / 180.0
    return (lon + 180.0) / 360.0 to (1.0 - ln(kotlin.math.tan(phi) + 1.0 / cos(phi)) / PI) / 2.0
}

/**
 * A day of someone's history: the path coloured by activity (driving, walking) and a
 * dot where they stayed put. Frames the whole day, or [focus] (one tapped stretch) when set.
 *
 * The path is cleaned of GPS jumps, lined up with roads it runs close to and smoothed
 * ([HistoryPath]), using the roads and water in the map tiles already on screen, so it's redone
 * whenever the map stops moving. Where few updates came through (weak signal), the stretch between
 * is drawn in yellow as an estimate, along the roads when they join it up, and left out when the
 * only way would be straight across water. Nothing is sent anywhere.
 */
@Composable
fun HistoryMap(points: List<HistoryPoint>, segments: List<HistorySegment>, focus: List<HistoryPoint>?, modifier: Modifier = Modifier, darkMap: Boolean = false, animate: Boolean = true, showStops: Boolean = true) {
    // The roads and water on screen, and the lines drawn from them. Both are worked out off the
    // main thread, one at a time: a new day, reload or view cancels the drawing in progress (#271).
    var pathMap by remember { mutableStateOf(PathMap.EMPTY) }
    var lines by remember { mutableStateOf(NO_FEATURES) }
    var linesFrom by remember { mutableStateOf<Long?>(null) }
    // A cancelled drawing only stops at the next stretch, so the one replacing it waits for that:
    // otherwise several run side by side while someone keeps zooming, each with its own roads.
    val drawing = remember { Mutex() }
    LaunchedEffect(segments, pathMap) {
        // Another day: take the old one's path away now rather than leave it up while this one is drawn.
        val from = segments.firstOrNull()?.start
        if (from != linesFrom) lines = NO_FEATURES
        lines = drawing.withLock { withContext(Dispatchers.Default) { historyLines(segments, pathMap) } }
        linesFrom = from
    }
    val stops = remember(segments, showStops) { if (showStops) historyStops(segments) else historyStops(emptyList()) }
    val mapState = rememberMapState(baseStyle = MapStyle) {
        val lineSource = rememberGeoJsonSource(GeoJsonData.JsonString(lines))
        val stopSource = rememberGeoJsonSource(GeoJsonData.JsonString(stops))
        LineLayer(
            id = "history-path",
            source = lineSource,
            color = feature["color"].convertToColor(),
            width = const(5.dp),
        )
        CircleLayer(
            id = "history-stops",
            source = stopSource,
            radius = const(7.dp),
            color = feature["color"].convertToColor(),
            strokeColor = const(Color.White),
            strokeWidth = const(2.dp),
        )
    }
    val nightCover = rememberNightPaint(mapState, darkMap)
    // Framed when the day (its first point) or the tapped stretch changes, not on every reload as
    // updates come in: that pulled the map back while someone was looking round it, and each move
    // started the roads and the drawing all over again (#271).
    val latestPoints by rememberUpdatedState(points)
    LaunchedEffect(mapState, points.firstOrNull()?.t, focus) {
        val frame = focus?.takeIf { it.isNotEmpty() } ?: latestPoints
        if (frame.isEmpty()) return@LaunchedEffect
        val minLat = frame.minOf { it.lat }; val maxLat = frame.maxOf { it.lat }
        val minLon = frame.minOf { it.lon }; val maxLon = frame.maxOf { it.lon }
        val midLat = (minLat + maxLat) / 2
        val span = maxOf(maxLat - minLat, (maxLon - minLon) * cos(midLat * PI / 180), 0.0005)
        // At zoom z the world is 512·2^z dp wide; leave room around the path in a ~300 dp map.
        val zoom = (ln(200.0 * 360 / (512 * span)) / ln(2.0)).coerceIn(3.0, STREET_ZOOM)
        val center = Position((minLon + maxLon) / 2, midLat)
        if (animate) mapState.animateCamera(CameraUpdate(center = center, zoom = zoom))
        else mapState.setCameraPosition(CameraPosition(center = center, zoom = zoom))
    }
    BoxWithConstraints(modifier) {
        val view = DpRect(0.dp, 0.dp, maxWidth, maxHeight)
        LaunchedEffect(mapState) {
            snapshotFlow { mapState.isCameraMoving }.collectLatest { moving ->
                if (moving) return@collectLatest
                // Tiles for a new view arrive over a second or two, so look again as they do.
                var seen = -1
                for (wait in listOf(300L, 900L, 2000L)) {
                    delay(wait)
                    val map = runCatching { visiblePathMap(mapState.queryRenderedFeatures(view)) }.getOrDefault(PathMap.EMPTY)
                    val count = map.roads.size + map.water.size
                    if (count == seen) continue
                    seen = count
                    pathMap = map
                }
            }
        }
        MaplibreMap(modifier = Modifier.fillMaxSize(), state = mapState, cameraConstraints = worldFills(maxHeight), interactions = Interactions, uiOptions = remember { overlayMapUiOptions() }, overlay = {})
        NightCover(nightCover)
    }
}

/**
 * Don't zoom out so far that the world is shorter than the map: below Antarctica (and above the
 * Arctic) there's only the style's plain background, a light band that shows even in dark mode.
 * At zoom z the world is 512·2^z dp tall, so the smallest zoom that fills [height] is log2(height / 512).
 */
@Composable
private fun worldFills(height: Dp): CameraConstraints = remember(height) {
    val fill = ln(height.value / 512.0) / ln(2.0) + 0.02
    CameraConstraints { minZoom = fill.coerceAtLeast(0.0) }
}

/** Road classes in OpenMapTiles' transportation layer that people travel along (not rail or ferries). */
private val ROAD_CLASSES = setOf("motorway", "trunk", "primary", "secondary", "tertiary", "minor", "service", "track", "path", "busway")

/** Roads cars don't use (footpaths, cycleways) and roads walkers don't (motorways). */
private val NOT_DRIVABLE = setOf("path")
private val NOT_WALKABLE = setOf("motorway")

/** Water classes in OpenMapTiles' water layer (areas, not the waterway lines). */
private val WATER_CLASSES = setOf("ocean", "lake", "river", "pond", "dock")

/** Drawn over a stretch where few updates came through, so the way taken is an estimate. */
internal const val ESTIMATE_COLOR_HEX = "#F2B705"

private typealias MapFeature = org.maplibre.spatialk.geojson.Feature<org.maplibre.spatialk.geojson.Geometry, kotlinx.serialization.json.JsonObject?>

private fun lineParts(f: MapFeature): List<List<Position>> = when (val g = f.geometry) {
    is LineString -> listOf(g.coordinates)
    is MultiLineString -> g.coordinates
    else -> emptyList()
}

/** The roads among the features drawn on the map, once each (a road is drawn by several layers). */
private fun visibleRoads(features: List<MapFeature>): List<List<GeoPoint>> = roadsOf(features).map { it.second }

private fun roadsOf(features: List<MapFeature>): List<Pair<String, List<GeoPoint>>> {
    val seen = HashSet<String>()
    val roads = ArrayList<Pair<String, List<GeoPoint>>>()
    for (f in features) {
        val cls = (f.properties?.get("class") as? JsonPrimitive)?.content ?: continue
        if (cls !in ROAD_CLASSES) continue
        for (part in lineParts(f)) {
            if (part.size < 2) continue
            val a = part.first(); val b = part.last()
            if (seen.add("${a.longitude},${a.latitude},${b.longitude},${b.latitude},${part.size}")) roads += cls to part.map { GeoPoint(it.latitude, it.longitude) }
        }
    }
    return roads
}

/** Roads (and who can use them) and water areas drawn on the map, for [HistoryPath]. */
private fun visiblePathMap(features: List<MapFeature>): PathMap {
    val roads = roadsOf(features).map { (cls, points) -> MapRoad(points, walkable = cls !in NOT_WALKABLE, drivable = cls !in NOT_DRIVABLE) }
    val seen = HashSet<String>()
    val water = ArrayList<List<List<GeoPoint>>>()
    for (f in features) {
        val cls = (f.properties?.get("class") as? JsonPrimitive)?.content ?: continue
        if (cls !in WATER_CLASSES) continue
        val polygons: List<List<List<Position>>> = when (val g = f.geometry) {
            is Polygon -> listOf(g.coordinates)
            is MultiPolygon -> g.coordinates
            else -> continue
        }
        for (rings in polygons) {
            val outer = rings.firstOrNull() ?: continue
            if (outer.size < 3) continue
            val a = outer.first(); val b = outer[outer.size / 2]
            if (seen.add("${a.longitude},${a.latitude},${b.longitude},${b.latitude},${outer.size}")) {
                water += rings.map { ring -> ring.map { GeoPoint(it.latitude, it.longitude) } }
            }
        }
    }
    return PathMap(roads, water)
}

private const val NO_FEATURES = """{"type":"FeatureCollection","features":[]}"""

/**
 * The drawn path as GeoJSON. Checks between stretches whether it's still wanted, so a drawing
 * that a newer one replaces stops early rather than running on beside it (#271).
 */
private suspend fun historyLines(segments: List<HistorySegment>, map: PathMap): String {
    val recorded = ArrayList<Pair<List<GeoPoint>, String>>()
    val estimated = ArrayList<List<GeoPoint>>()
    segments.forEachIndexed { i, seg ->
        currentCoroutineContext().ensureActive()
        if (!LocationHistory.moving(seg.activity)) return@forEachIndexed
        // Start from where the previous stretch ended, so the path has no gaps, unless that was
        // a pause (#156): then there's no knowing the way taken, so draw none. A long silence
        // or a jump across water is left out or drawn as an estimate by HistoryPath.
        val previous = segments.getOrNull(i - 1)
        val before = previous?.takeIf { !it.paused }?.points?.lastOrNull()
        // Still leave from the dot of the stop before, which is drawn where it was recorded.
        val fromStop = before != null && !LocationHistory.moving(previous.activity)
        HistoryPath.draw(listOfNotNull(before) + seg.points, seg.activity, map, pinFirst = fromStop).forEach { run ->
            if (run.points.size < 2) return@forEach
            if (run.kind == HistoryPath.Kind.ESTIMATED) estimated += run.points else recorded += run.points to activityColorHex(seg.activity)
        }
    }
    currentCoroutineContext().ensureActive()
    return buildJsonObject {
        put("type", "FeatureCollection")
        putJsonArray("features") {
            // Estimates first, so the recorded path is drawn over them where they meet.
            (estimated.map { it to ESTIMATE_COLOR_HEX } + recorded).forEach { (path, color) ->
                addJsonObject {
                    put("type", "Feature")
                    putJsonObject("geometry") {
                        put("type", "LineString")
                        putJsonArray("coordinates") { path.forEach { p -> addJsonArray { add(p.lon); add(p.lat) } } }
                    }
                    putJsonObject("properties") { put("color", color) }
                }
            }
        }
    }.toString()
}

private fun historyStops(segments: List<HistorySegment>): String = buildJsonObject {
    put("type", "FeatureCollection")
    putJsonArray("features") {
        segments.filter { !LocationHistory.moving(it.activity) }.forEach { seg ->
            val p = seg.points.last()
            val color = if (seg.paused) "#9E9E9E" else activityColorHex(seg.activity)
            addJsonObject {
                put("type", "Feature")
                putJsonObject("geometry") {
                    put("type", "Point")
                    putJsonArray("coordinates") { add(p.lon); add(p.lat) }
                }
                putJsonObject("properties") { put("color", color) }
            }
        }
    }
}.toString()

/**
 * Puts people on a flat map by their distance from the camera's centre, so someone off screen is
 * placed where they really are rather than at the screen's edge, on the copy of the world nearest
 * the centre ([Grouping.offsetFrom]). The centre is the middle of the map's [width] by [height],
 * moved by the camera's padding, worked out rather than asked of the map, which can answer from a
 * frame before or after this camera position and so make everyone shake a little. A tilted or
 * turned map ([at] gives null) is left to the map's own projection.
 */
internal object FlatProjection {
    fun at(cam: CameraPosition, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp, m: MapMarker, anchor: MapMarker = m): DpOffset? {
        if (cam.pitch != 0.0 || cam.bearing != 0.0) return null
        val p = cam.padding
        val ltr = androidx.compose.ui.unit.LayoutDirection.Ltr
        val cx = (width + p.calculateLeftPadding(ltr) - p.calculateRightPadding(ltr)) / 2
        val cy = (height + p.calculateTopPadding() - p.calculateBottomPadding()) / 2
        val (dx, dy) = app.opaq.core.Grouping.offsetFrom(cam.center.latitude, cam.center.longitude, m.lat, m.lon, cam.zoom, anchor.lat, anchor.lon)
        return DpOffset(cx + dx.dp, cy + dy.dp)
    }
}
