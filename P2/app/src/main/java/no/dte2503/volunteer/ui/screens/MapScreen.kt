package no.dte2503.volunteer.ui.screens

import android.Manifest
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlin.math.roundToInt
import no.dte2503.volunteer.MainViewModel
import no.dte2503.volunteer.AppUiState
import no.dte2503.volunteer.data.*
import no.dte2503.volunteer.platform.hasLocationAccess
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon

@Composable
fun MapScreen(model: MainViewModel, expanded: Boolean = false, onExpandedChange: (Boolean) -> Unit = {}) {
    val state by model.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BackHandler(enabled = expanded) { onExpandedChange(false) }
    var facilities by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf<FacilityKind?>(null) }
    var showDirection by rememberSaveable { mutableStateOf(false) }
    var focusUserToken by remember { mutableIntStateOf(0) }
    var zoomRequest by remember { mutableIntStateOf(0) }
    var showDemoWalk by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) { model.requestLocationRefresh(); focusUserToken++ }
        else model.setLocationMessage("Location access was denied. Your task markers are still available.", true)
    }
    if (showDemoWalk) AlertDialog(
        onDismissRequest = { showDemoWalk = false },
        title = { Text("Rehearse a Narvik walk") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Labelled practice positions let you rehearse from anywhere. They do not change your phone's GPS.")
            demoWalkPoints.forEach { point -> OutlinedButton(
                onClick = { model.setDemoWalk(point.id); focusUserToken++; showDemoWalk = false },
                modifier = Modifier.fillMaxWidth().testTag("practice_" + point.id),
            ) { Text(point.label) } }
        } },
        confirmButton = { TextButton(onClick = { model.requestLocationRefresh(); showDemoWalk = false }) { Text("Use phone GPS") } },
    )
    LaunchedEffect(state.selectedLocationId) {
        if (state.selectedLocationId != null) {
            facilities = true
            val selected = state.locations.firstOrNull { it.id == state.selectedLocationId }
            if (selected != null && filterFacilities(listOf(selected), query, kind).isEmpty()) { query = ""; kind = null }
        }
    }
    LaunchedEffect(state.selectedTaskId) { if (state.selectedTaskId != null) { facilities = false; query = "" } }
    val taskItems = tasksByDistance(state.tasks.filter { query.isBlank() || (it.title + " " + it.details).contains(query.trim(), ignoreCase = true) }, state.currentPosition)
    val locationItems = filterFacilities(state.locations, query, kind).map {
        LocationWithDistance(it, state.currentPosition?.let { position -> distanceMetres(position, it.position) })
    }.sortedBy { it.distanceMetres ?: Float.MAX_VALUE }
    val list = rememberLazyListState()
    LaunchedEffect(expanded, state.selectedTaskId, state.selectedLocationId, facilities, query, kind, taskItems.map { it.task.id }, locationItems.map { it.location.id }) {
        if (expanded) return@LaunchedEffect
        val index = if (facilities) locationItems.indexOfFirst { it.location.id == state.selectedLocationId } else taskItems.indexOfFirst { it.task.id == state.selectedTaskId }
        if (index >= 0) list.animateScrollToItem(index + 1) else list.scrollToItem(0)
    }
    val destination = state.tasks.firstOrNull { it.id == state.selectedTaskId }?.place?.position
        ?: state.locations.firstOrNull { it.id == state.selectedLocationId }?.position
    val canGuide = state.currentPosition?.let { position -> destination?.let { distanceMetres(position, it) <= 20_000f } } == true
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = if (expanded) 8.dp else 16.dp).testTag("map_screen")) {
        val wide = maxWidth >= 650.dp
        val showMap = expanded || !keyboardVisible
        val sideBySide = wide && !expanded && showMap
        val mapWidth = if (sideBySide) (maxWidth - 20.dp) / 2 else maxWidth
        val mapHeight = if (expanded || wide) maxHeight else (maxHeight * .55f).coerceAtMost(430.dp)
        val pointsWidth = if (sideBySide) maxWidth - mapWidth - 20.dp else maxWidth
        val pointsHeight = if (showMap && !sideBySide) (maxHeight - mapHeight - 8.dp).coerceAtLeast(0.dp) else maxHeight
        val mapPanel: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !facilities, onClick = { facilities = false; query = "" }, label = { Text("Tasks") })
                    FilterChip(selected = facilities, onClick = { facilities = true; query = "" }, label = { Text("Facilities") }, modifier = Modifier.testTag("facilities_filter"))
                    Spacer(Modifier.weight(1f))
                    FilledTonalButton(onClick = { keyboard?.hide(); onExpandedChange(!expanded) }, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.testTag("toggle_map_size")) {
                        Icon(if (expanded) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, null, Modifier.size(18.dp))
                        Text(if (expanded) " Collapse" else " Expand map", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(20.dp)).testTag("map_viewport")) {
                    OsmMap(model, state, facilities, focusUserToken, locationItems.map { it.location.id }.toSet(), showDirection && canGuide, zoomRequest)
                    FilledTonalButton(onClick = {
                        model.setDemoWalk(null)
                        if (hasLocationAccess(context)) { model.requestLocationRefresh(); focusUserToken++; model.selectTask(null) }
                        else permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).testTag("locate_me")) {
                        Icon(Icons.Rounded.MyLocation, null, Modifier.size(18.dp)); Text(" Locate me")
                    }
                    Surface(Modifier.align(Alignment.BottomStart).padding(8.dp), shape = RoundedCornerShape(12.dp), color = Color.White) {
                        Row {
                            IconButton(onClick = { zoomRequest++ }, modifier = Modifier.size(48.dp).testTag("map_zoom_in")) { Icon(Icons.Rounded.Add, "Zoom in", tint = Color(0xFF0A2547)) }
                            IconButton(onClick = { zoomRequest-- }, modifier = Modifier.size(48.dp).testTag("map_zoom_out")) { Icon(Icons.Rounded.Remove, "Zoom out", tint = Color(0xFF0A2547)) }
                        }
                    }
                }
                Surface(color = MaterialTheme.colorScheme.surface) {
                        Text("© OpenStreetMap contributors", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelSmall, modifier = Modifier.clickable {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright")))
                        }.padding(6.dp))
                    }
                if (state.currentPosition != null) Text(
                    if (state.locationIsPreview) "Practice position · Not your phone GPS · Straight-line distances"
                    else "GPS accuracy ≈ " + (state.accuracyMetres?.roundToInt() ?: 0) + " m · Straight-line distances",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("position_source"),
                )
                state.locationMessage?.let { message -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    if (message.contains("settings") || message.contains("denied")) TextButton(onClick = {
                        val intent = if (message.contains("denied") || message.contains("permission")) Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)) else Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                        context.startActivity(intent)
                    }) { Text("Settings") }
                } }
                if (state.arrivalLocationId != null) Text(arrivalDescription(state), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("arrival_status"))
                if (expanded && !state.isOnline) Text("Offline · Saved map points", style = MaterialTheme.typography.bodySmall)
                if (!expanded) Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = showDirection, onClick = { showDirection = !showDirection }, enabled = canGuide, label = { Text("Direction line") }, modifier = Modifier.testTag("direction_line"))
                    Text(if (canGuide) "Straight line · Not a walking route" else "Select a point within 20 km of your position", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        val pointsPanel: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, label = { Text(if (facilities) "Search facilities" else "Search tasks") },
                    singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear search") } },
                    modifier = Modifier.weight(1f).testTag("map_search"),
                )
                if (state.isDemoMode) FilledTonalButton(onClick = { showDemoWalk = true }, modifier = Modifier.testTag("demo_walk"), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Demo walk") }
                }
                if (facilities) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = kind == null, onClick = { kind = null }, label = { Text("All") }, modifier = Modifier.testTag("facility_all"))
                    FacilityKind.entries.filter { category -> state.locations.any { facilityKind(it) == category } }.forEach { category ->
                        FilterChip(selected = kind == category, onClick = { kind = category },
                            label = { Text(category.symbol + " · " + category.label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color(category.color), selectedLabelColor = Color.White),
                            modifier = Modifier.testTag("facility_kind_" + category.name),
                        )
                    }
                }
                Box(Modifier.weight(1f)) { RefreshableScreen(model, "pull_refresh_map") {
                    LazyColumn(Modifier.fillMaxSize().testTag("map_points_list"), state = list, contentPadding = PaddingValues(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (facilities) "Nearby facilities" else if (state.currentPosition != null) "Tasks · Nearest first" else "Your task points", style = MaterialTheme.typography.titleMedium)
                            Text("Pull down to refresh · Numbered tasks, square facilities. Walking estimates use 4 km/h over straight-line distance.", style = MaterialTheme.typography.bodySmall)
                            if (!state.isOnline) Text("Offline · Saved markers and GPS work; only visited map tiles may be cached.", style = MaterialTheme.typography.bodySmall)
                        } }
                        if ((facilities && locationItems.isEmpty()) || (!facilities && taskItems.isEmpty())) item {
                            InfoCard { Text("No matching points. Clear the search or choose All facilities.") }
                        }
                        if (facilities) items(locationItems, key = { it.location.id }) { item ->
                            val location = item.location
                            val category = facilityKind(location)
                            InfoCard(highlighted = state.selectedLocationId == location.id, onClick = { model.selectLocation(location.id) }, modifier = Modifier.testTag("facility_" + location.id)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(color = Color(category.color), shape = RoundedCornerShape(8.dp)) { Text(category.symbol, Modifier.padding(10.dp), color = Color.White, style = MaterialTheme.typography.titleMedium) }
                                    Column(Modifier.padding(start = 12.dp)) { Text(location.name, style = MaterialTheme.typography.titleMedium); Text(category.label, style = MaterialTheme.typography.labelMedium) }
                                }
                                Text(location.description, style = MaterialTheme.typography.bodyMedium)
                                item.distanceMetres?.let { Text(formatDistance(it) + " away · " + walkingEstimate(it, state.accuracyMetres), style = MaterialTheme.typography.labelMedium) }
                                if (state.selectedLocationId == location.id) {
                                    TextButton(onClick = { model.watchArrival(if (state.arrivalLocationId == location.id) null else location.id) }, modifier = Modifier.testTag("watch_" + location.id)) { Icon(Icons.Rounded.NotificationsActive, null, Modifier.size(18.dp)); Text(if (state.arrivalLocationId == location.id) " Stop arrival reminder" else " Watch arrival") }
                                    Text(if (state.arrivalAlertsEnabled) "150 m arrival zone · Reminds you while this app is open." else "Arrival alerts are off in Settings.", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        } else items(taskItems, key = { it.task.id }) { item ->
                            val task = item.task
                            InfoCard(highlighted = state.selectedTaskId == task.id, onClick = { model.selectTask(task.id) }, modifier = Modifier.testTag("map_task_" + task.id)) {
                                Text(task.title, style = MaterialTheme.typography.titleMedium)
                                Text(listOfNotNull(state.locations.firstOrNull { it.id == task.locationId }?.name, task.place.area, task.place.floor).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                StatusPill(task.status)
                                item.distanceMetres?.let { Text(formatDistance(it) + " · " + walkingEstimate(it, state.accuracyMetres), style = MaterialTheme.typography.bodyMedium) }
                            }
                        }
                    }
                } }
            }
        }
        // Keep the same map composition while resizing so pan/zoom and selection survive.
        if (showMap) mapPanel(Modifier.align(Alignment.TopStart).width(mapWidth).height(mapHeight))
        if (!expanded) pointsPanel(Modifier.align(Alignment.BottomEnd).width(pointsWidth).height(pointsHeight))
    }
}

@Composable
private fun OsmMap(model: MainViewModel, state: AppUiState, facilities: Boolean, focusUserToken: Int, visibleLocations: Set<String>, showDirection: Boolean, zoomRequest: Int) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var map by remember { mutableStateOf<MapView?>(null) }
    var lastFocus by remember { mutableStateOf<String?>(null) }
    var lastUserToken by remember { mutableIntStateOf(0) }
    var lastZoomRequest by remember { mutableIntStateOf(0) }
    val density = context.resources.displayMetrics.density
    val markerIcons = remember(context, state.outdoorMarkers) { mutableMapOf<String, android.graphics.drawable.BitmapDrawable>() }
    val taskColor = 0xFF003DA6.toInt()
    val facilityColor = 0xFF005A70.toInt()
    val doneColor = 0xFF00613C.toInt()
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) map?.onResume() else if (event == Lifecycle.Event.ON_PAUSE) map?.onPause() }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer); map?.onPause(); map?.onDetach() }
    }
    AndroidView(modifier = Modifier.fillMaxSize(), factory = {
        Configuration.getInstance().apply {
            userAgentValue = "${context.packageName}/${no.dte2503.volunteer.BuildConfig.VERSION_NAME}"
            osmdroidBasePath = File(context.filesDir, "osm")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
            tileFileSystemCacheMaxBytes = 64L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 48L * 1024 * 1024
        }
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(14.5)
            val centre = state.locations.firstOrNull()?.position ?: MockRepository.centre
            controller.setCenter(GeoPoint(centre.latitude, centre.longitude))
            onResume()
            map = this
        }
    }, update = { view ->
        view.setUseDataConnection(state.isOnline)
        if (zoomRequest != lastZoomRequest) {
            if (zoomRequest > lastZoomRequest) view.controller.zoomIn() else view.controller.zoomOut()
            lastZoomRequest = zoomRequest
        }
        view.overlays.clear()
        val destination = state.tasks.firstOrNull { it.id == state.selectedTaskId }?.place?.position
            ?: state.locations.firstOrNull { it.id == state.selectedLocationId }?.position
        val guideOrigin = state.currentPosition
        if (showDirection && guideOrigin != null && destination != null && distanceMetres(guideOrigin, destination) <= 20_000f) {
            val path = listOf(GeoPoint(guideOrigin.latitude, guideOrigin.longitude), GeoPoint(destination.latitude, destination.longitude))
            view.overlays.add(org.osmdroid.views.overlay.Polyline(view).apply {
                setPoints(path)
                outlinePaint.color = android.graphics.Color.WHITE
                outlinePaint.strokeWidth = 9 * density
            })
            view.overlays.add(org.osmdroid.views.overlay.Polyline(view).apply {
                setPoints(path)
                outlinePaint.color = taskColor
                outlinePaint.strokeWidth = 5 * density
                outlinePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(14 * density, 10 * density), 0f)
            })
        }
        fun circle(point: GeoPointData, radius: Double, color: Int) {
            view.overlays.add(Polygon(view).apply {
                points = Polygon.pointsAsCircle(GeoPoint(point.latitude, point.longitude), radius)
                fillPaint.color = (color and 0x00FFFFFF) or 0x22000000
                outlinePaint.color = color
                outlinePaint.strokeWidth = 2 * density
            })
        }
        state.locations.firstOrNull { it.id == state.arrivalLocationId }?.let { circle(it.position, ARRIVAL_RADIUS_METRES.toDouble(), facilityColor) }
        if (!state.locationIsPreview) state.currentPosition?.let { position -> state.accuracyMetres?.takeIf { it.isFinite() && it in 1f..5000f }?.let { circle(position, it.toDouble(), 0xFF00B7C2.toInt()) } }
        fun addPoint(id: String, point: GeoPointData, title: String, selected: Boolean, facility: Boolean, label: String, completed: Boolean = false, onClick: () -> Unit) {
            val marker = Marker(view).apply {
                position = GeoPoint(point.latitude, point.longitude)
                this.title = title
                val color = if (completed) doneColor else if (facility) facilityKind(state.locations.first { it.id == id.removePrefix("location:") }).color else taskColor
                val cacheKey = label + ":" + color + ":" + selected + ":" + facility
                icon = markerIcons.getOrPut(cacheKey) { mapMarker(context, label, color, selected, facility, state.outdoorMarkers) }
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setOnMarkerClickListener { _, _ -> onClick(); true }
            }
            view.overlays.add(marker)
            if (selected && lastFocus != id) { view.controller.setZoom(16.8); view.controller.animateTo(marker.position); lastFocus = id }
        }
        if (facilities) state.locations.filter { it.id in visibleLocations }.forEach { location -> addPoint("location:${location.id}", location.position, location.name, state.selectedLocationId == location.id, true, facilityKind(location).symbol) { model.selectLocation(location.id) } }
        else state.tasks.forEachIndexed { index, task -> addPoint("task:${task.id}", task.place.position, task.title, state.selectedTaskId == task.id, false, if (task.status == TaskStatus.DONE) "✓" else "${index + 1}", task.status == TaskStatus.DONE) { model.selectTask(task.id) } }
        if (state.selectedTaskId == null && state.selectedLocationId == null) lastFocus = null
        state.currentPosition?.let { current ->
            val marker = Marker(view).apply {
                position = GeoPoint(current.latitude, current.longitude); title = if (state.locationIsPreview) "Practice position" else "Your location"
                icon = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF0055B8.toInt()); setStroke((4 * density).roundToInt(), 0xFFFFFFFF.toInt()); val size = (32 * density).roundToInt(); setSize(size, size) }
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            }
            view.overlays.add(marker)
            if (focusUserToken > lastUserToken) { view.controller.animateTo(marker.position); view.controller.setZoom(15.5); lastUserToken = focusUserToken }
        }
        view.invalidate()
    })
}
