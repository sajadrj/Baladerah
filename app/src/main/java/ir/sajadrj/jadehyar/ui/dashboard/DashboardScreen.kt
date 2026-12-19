package ir.sajadrj.jadehyar.ui.dashboard

import ir.sajadrj.jadehyar.offline.OfflineMap
import ir.sajadrj.jadehyar.offline.Point
import androidx.activity.compose.BackHandler
import android.Manifest
import kotlinx.coroutines.delay
import org.maplibre.android.maps.MapLibreMapOptions
import ir.sajadrj.jadehyar.BuildConfig
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.ui.zIndex
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import ir.sajadrj.jadehyar.R
import ir.sajadrj.jadehyar.data.remote.ReportType
import ir.sajadrj.jadehyar.ui.settings.SettingsScreen
import androidx.compose.material.icons.filled.Settings
import org.maplibre.android.annotations.IconFactory
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.BackgroundLayer
import androidx.core.view.WindowCompat

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    ir.sajadrj.jadehyar.ui.theme.JadehYarTheme(state.isNightMode) { DashboardContent(viewModel,state) }
}

@Composable
private fun DashboardContent(viewModel: DashboardViewModel, state: DashboardUiState) {
    val local by viewModel.offline.collectAsState()
    val owner = LocalLifecycleOwner.current
    val ctx = LocalContext.current
    val host = androidx.compose.ui.platform.LocalView.current
    SideEffect {
        val window = (host.context as? android.app.Activity)?.window
        if (window != null) {
            val bars = WindowCompat.getInsetsController(window,host)
            bars.isAppearanceLightStatusBars = !state.isNightMode
            bars.isAppearanceLightNavigationBars = !state.isNightMode
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it.values.any { granted -> granted }) viewModel.startLocationTracking()
    }
    val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    var denied by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) != 0)
            launcher.launch(permissions)
    }
    fun locate() {
        when {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) != 0 -> {
                if (denied) ctx.startActivity(android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + ctx.packageName)))
                else { denied = true; launcher.launch(permissions) }
            }
            !(ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager).isLocationEnabled ->
                ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            else -> viewModel.startLocationTracking()
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.stopTracking()
            if (event == Lifecycle.Event.ON_START &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == 0
            ) viewModel.startLocationTracking()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    if (local) {
        OfflineMap(viewModel,state)
        return
    }
    var currentScreen by remember { mutableStateOf("dashboard") }
    BackHandler(currentScreen == "settings" || state.destinationName != null) {
        if (currentScreen == "settings") currentScreen = "dashboard" else viewModel.cancelNavigation()
    }
    if (currentScreen == "settings") {
        SettingsScreen(viewModel = viewModel, onBack = { currentScreen = "dashboard" })
        return
    }

    var download by remember { mutableStateOf<Point?>(null) }
    download?.let { center ->
        AlertDialog(onDismissRequest = { download = null },
            title = { Text("ذخیرهٔ نقشهٔ آفلاین") },
            text = { Text("محدودهٔ ۳ × ۳ کیلومتر اطراف مرکز نقشه به Overpass فرستاده می‌شود. دانلود موفق جای نقشهٔ ذخیره‌شدهٔ قبلی را می‌گیرد.") },
            confirmButton = { Button(onClick = { download = null; viewModel.openMap(center) }) { Text("دانلود") } },
            dismissButton = {
                Row {
                    if (state.fixed) TextButton(onClick = {
                        download = null
                        viewModel.openMap(Point(state.lat,state.lng))
                    }) { Text("ذخیره اطراف من") }
                    TextButton(onClick = { download = null }) { Text("لغو") }
                }
            })
    }
    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }

    val traveling by rememberUpdatedState(state.isNavigating)
    var isTrackingUserLocation by remember { mutableStateOf(true) }

    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusToast) {
        state.statusToast?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusToast()
        }
    }

    val dayStyleUrl = "https://tiles.openfreemap.org/styles/liberty"
    val nightStyleUrl = "https://tiles.openfreemap.org/styles/dark"

    var backup by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var styleReady by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    val night = state.isNightMode
    fun retryMap(raster: Boolean) {
        backup = raster
        attempt++
    }
    fun onLoadError() {
        if (backup) failed = true else retryMap(true)
    }
    LaunchedEffect(mapLibreMap, state.isNightMode, attempt) {
        val map = mapLibreMap ?: return@LaunchedEffect
        val current = ++generation
        styleReady = false
        loaded = false
        failed = false
        mapLog("loading " + if (backup) "raster" else "vector")
        val style = if (backup) Style.Builder().fromJson(rasterStyle(state.isNightMode))
            else Style.Builder().fromUri(if (state.isNightMode) nightStyleUrl else dayStyleUrl)
        map.setStyle(style) {
            if (current == generation) {
                if (!backup) styleMap(it, night)
                styleReady = true
                mapLog("style ready")
            }
        }
        delay(if (backup) 18000L else 12000L)
        if (!loaded && !failed) onLoadError()
    }

    val density = ctx.resources.displayMetrics.density
    var cardHeight by remember { mutableIntStateOf(0) }
    val imeHeight = WindowInsets.ime.getBottom(LocalDensity.current)

    // حرکت نرم دوربین با مختصات و زاویه خودرو (فقط زمانی که حالت قفل روی لوکیشن فعال باشد)
    LaunchedEffect(state.fixed, state.lat, state.lng, state.bearing, state.isNavigating, state.destinationName == null, isTrackingUserLocation, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (isTrackingUserLocation && state.fixed && (state.isNavigating || state.destinationName == null)) {
            map.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .padding(0.0,if (state.isNavigating) 110.0 * density else 0.0,0.0,0.0)
                        .target(LatLng(state.lat, state.lng))
                        .zoom(if (state.isNavigating) 17.0 else 15.7)
                        .bearing(if (state.isNavigating) state.bearing.toDouble() else 0.0)
                        .tilt(if (state.isNavigating) 40.0 else 0.0)
                        .build()
                ),
                800
            )
        }
    }

    // زوم و تنظیم فریم دوربین هنگام محاسبه مسیر جدید
    LaunchedEffect(state.choices, state.isNavigating, cardHeight, imeHeight, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (!state.isNavigating && state.routePoints.isNotEmpty() && cardHeight > 0 && imeHeight == 0) {
            delay(180)
            try {
                val boundsBuilder = LatLngBounds.Builder()
                boundsBuilder.include(LatLng(state.lat, state.lng))
                if (state.destinationLat != null && state.destinationLng != null)
                    boundsBuilder.include(LatLng(state.destinationLat,state.destinationLng))
                state.choices.forEach { choice -> choice.points.forEach { boundsBuilder.include(LatLng(it.first,it.second)) } }
                map.animateCamera(
                    CameraUpdateFactory.newLatLngBounds(boundsBuilder.build(), (38*density).toInt(), (if (state.travelMode == ir.sajadrj.jadehyar.navigation.TravelMode.WALK) 165*density else 215*density).toInt(), (38*density).toInt(), cardHeight + (92*density).toInt()),
                    1200
                )
            } catch (_: Exception) {}
        }
    }

    val icons = remember { IconFactory.getInstance(ctx) }
    val dot = remember { icons.fromBitmap(getBitmapFromVector(ctx,R.drawable.position_dot)) }
    val pin = remember { icons.fromBitmap(getBitmapFromVector(ctx,R.drawable.destination_pin)) }
    val arrow = remember { icons.fromBitmap(getBitmapFromVector(ctx,R.drawable.ic_car)) }
    val alert = remember { icons.fromBitmap(getBitmapFromVector(ctx,R.drawable.report_pin)) }
    val trafficIcons = remember {
        ReportType.entries.filter { it.delayMinutes > 0 }.associateWith { type ->
            val px = (36*density).toInt()
            val image = Bitmap.createBitmap(px,px,Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            paint.color = android.graphics.Color.WHITE
            canvas.drawCircle(px/2f,px/2f,px/2f,paint)
            paint.color = type.trafficColor
            canvas.drawCircle(px/2f,px/2f,px*.44f,paint)
            paint.color = android.graphics.Color.WHITE
            paint.textSize = px*.38f
            paint.isFakeBoldText = true
            paint.textAlign = android.graphics.Paint.Align.CENTER
            canvas.drawText("+${type.delayMinutes}",px/2f,px*.63f,paint)
            icons.fromBitmap(image)
        }
    }
    var marker by remember { mutableStateOf<org.maplibre.android.annotations.Marker?>(null) }
    LaunchedEffect(styleReady, state.activeReports, state.choices, state.selectedRoute, state.showTraffic, state.isNavigating, state.routePoints, state.destinationLat, state.destinationLng, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        map.clear()
        marker = null
        state.activeReports.forEach { report ->
            val type = ReportType.fromCode(report.reportType)
            if (type.delayMinutes == 0 || state.showTraffic)
                map.addMarker(MarkerOptions().icon(trafficIcons[type] ?: alert).position(LatLng(report.lat,report.lng)).title(type.titleFa))
        }
        if (state.destinationLat != null && state.destinationLng != null) {
            map.addMarker(MarkerOptions().icon(pin).position(LatLng(state.destinationLat,state.destinationLng))
                .title(state.destinationName ?: "مقصد"))
        }
        if (state.routePoints.size >= 2) {
            if (!state.isNavigating) state.choices.forEachIndexed { index,choice ->
                if (index != state.selectedRoute) {
                    val line = choice.points.map { LatLng(it.first,it.second) }
                    map.addPolyline(PolylineOptions().addAll(line).color(0xFF627194.toInt()).width(8f))
                    map.addPolyline(PolylineOptions().addAll(line).color(0xFFB4C2E5.toInt()).width(5f))
                }
            }
            val points = state.routePoints.map { LatLng(it.first,it.second) }
            map.addPolyline(PolylineOptions().addAll(points).color(0xff163d9a.toInt()).width(10f))
            map.addPolyline(PolylineOptions().addAll(points).color(0xff2489ff.toInt()).width(6f))
            val selected = state.choices.getOrNull(state.selectedRoute)
            if (state.showTraffic && selected != null) {
                for (delay in selected.delays) {
                    if (delay.report !in state.activeReports) continue
                    val highlight = selected.line.section(delay.along,60.0).map { LatLng(it.lat,it.lon) }
                    val color = ReportType.fromCode(delay.report.reportType).trafficColor
                    if (highlight.size > 1) map.addPolyline(PolylineOptions().addAll(highlight).color(color).width(7f))
                }
            }
        }
    }
    LaunchedEffect(styleReady, state.fixed, state.lat, state.lng, state.isNavigating, marker, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val old = marker
        if (!state.fixed) {
            old?.let { map.removeMarker(it) }
            marker = null
        } else {
            val position = LatLng(state.lat,state.lng)
            val symbol = if (state.isNavigating) arrow else dot
            if (old == null) marker = map.addMarker(MarkerOptions().position(position).icon(symbol))
            else {
                old.position = position
                if (old.icon != symbol) old.icon = symbol
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var mapViewInstance by remember { mutableStateOf<MapView?>(null) }

    // Capture the same view as the effect key. Reading mutable state inside
    // onDispose can otherwise destroy the newly attached renderer.
    mapViewInstance?.let { view ->
        DisposableEffect(lifecycleOwner, view) {
            val lifecycle = lifecycleOwner.lifecycle
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> view.onStart()
                    Lifecycle.Event.ON_RESUME -> view.onResume()
                    Lifecycle.Event.ON_PAUSE -> view.onPause()
                    Lifecycle.Event.ON_STOP -> view.onStop()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
                view.onDestroy()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val options = MapLibreMapOptions.createFromAttributes(ctx)
                    .textureMode(true).foregroundLoadColor(android.graphics.Color.TRANSPARENT)
                    .setPrefetchZoomDelta(0)
                MapView(ctx,options).apply {
                    addOnDidFinishLoadingMapListener {
                        mapLog("map loaded")
                        loaded = true
                        failed = false
                    }
                    addOnDidFailLoadingMapListener {
                        mapLog("loading failed")
                        post { if (!loaded) onLoadError() }
                    }
                    onCreate(null)
                    getMapAsync { map ->
                        mapLog("map ready")
                        mapLibreMap = map
                        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(state.lat,state.lng),if (state.fixed) 16.0 else 4.5))
                        map.uiSettings.isCompassEnabled = false
                        map.uiSettings.isAttributionEnabled = false
                        map.uiSettings.isLogoEnabled = false
                        map.addOnCameraMoveStartedListener { reason ->
                            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                                isTrackingUserLocation = false
                            }
                        }
                        // لمس کوتاه نقشه برای پیش‌نمایش مقصد
                        map.addOnMapClickListener { point ->
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            if (!traveling) viewModel.selectDestinationOnMap(point.latitude, point.longitude)
                            true
                        }
                        // لمس طولانی نقشه برای پیش‌نمایش مقصد
                        map.addOnMapLongClickListener { point ->
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            if (!traveling) viewModel.selectDestinationOnMap(point.latitude, point.longitude)
                            true
                        }
                    }
                    mapViewInstance = this
                }
            }
        )

        if (!loaded) {
            Surface(Modifier.align(Alignment.Center),shape = RoundedCornerShape(18.dp),shadowElevation = 4.dp) {
                Row(Modifier.padding(12.dp),verticalAlignment = Alignment.CenterVertically) {
                    if (failed) {
                        Text("نقشه بارگیری نشد")
                        TextButton({ retryMap(false) }) { Text("تلاش دوباره") }
                    } else {
                        CircularProgressIndicator(Modifier.size(20.dp),strokeWidth = 2.dp)
                        Text(if (backup) "  دریافت نقشهٔ جایگزین…" else "  دریافت نقشه…")
                    }
                }
            }
        }
        MapControls(viewModel,state,isTrackingUserLocation,backup,{ retryMap(!backup) },{ cardHeight = it },locate = {
            isTrackingUserLocation = true
            if (!state.fixed) locate()
            else mapLibreMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(state.lat,state.lng),16.0))
        },settings = { currentScreen = "settings" },download = {
            if (isTrackingUserLocation && state.fixed) download = Point(state.lat,state.lng)
            else mapLibreMap?.cameraPosition?.target?.let { download = Point(it.latitude,it.longitude) }
        },start = { isTrackingUserLocation = true; viewModel.startTrip() })
        SnackbarHost(snackbarHostState,Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 174.dp))
    }
}

private fun styleMap(style: Style, night: Boolean) {
    val areas = if (night) mapOf(
        "water" to "#0A324E", "landcover_wood" to "#153D3B", "landuse_park" to "#194B48",
        "landuse_residential" to "#17293F", "building" to "#233951", "aeroway-area" to "#233951"
    ) else mapOf(
        "water" to "#8CCEF8", "landcover_wood" to "#A8DEBB", "park" to "#BAE7C5",
        "landcover_grass" to "#CBEACD", "building" to "#DFE4EC", "landuse_residential" to "#EBEFF4"
    )
    val roads = if (night) mapOf(
        "highway_path" to "#364861", "highway_minor" to "#4B637E",
        "highway_major_casing" to "#30455F", "highway_major_inner" to "#8099B4",
        "highway_motorway_casing" to "#755038", "highway_motorway_inner" to "#E4AE68",
        "waterway" to "#19547B"
    ) else mapOf(
        "road_minor_casing" to "#D8DFE7", "road_service_track_casing" to "#DCE2E9",
        "road_secondary_tertiary" to "#FFF1BD", "road_trunk_primary" to "#FFD486",
        "road_motorway" to "#FFBB72"
    )
    style.layers.forEach { layer ->
        val id = layer.id
        when (layer) {
            is BackgroundLayer -> layer.setProperties(PropertyFactory.backgroundColor(if (night) "#132439" else "#EDF1F6"))
            is FillLayer -> areas[id]?.let { layer.setProperties(PropertyFactory.fillColor(it)) }
            is LineLayer -> roads[id]?.let { layer.setProperties(PropertyFactory.lineColor(it)) }
        }
        if (layer is SymbolLayer && (id.contains("name") || id.contains("place") || id.startsWith("poi") || id.startsWith("label_"))) {
            layer.setProperties(
                PropertyFactory.textColor(if (night) "#F0F6FF" else "#374C64"),
                PropertyFactory.textHaloColor(if (night) "#102138" else "#FFFFFF"),
                PropertyFactory.textHaloWidth(if (night) 1.6f else 1.2f),
                PropertyFactory.textOpacity(1f)
            )
            try {
                layer.setProperties(
                    PropertyFactory.textField(
                        Expression.coalesce(
                            Expression.get("name:fa"),
                            Expression.get("name_fa"),
                            Expression.get("name")
                        )
                    )
                )
            } catch (_: Exception) {}
        }
    }
}

private fun getBitmapFromVector(context: Context, @DrawableRes drawableId: Int): Bitmap {
    val drawable = ContextCompat.getDrawable(context, drawableId)
    val bitmap = Bitmap.createBitmap(
        drawable?.intrinsicWidth?.takeIf { it > 0 } ?: 96,
        drawable?.intrinsicHeight?.takeIf { it > 0 } ?: 96,
        Bitmap.Config.ARGB_8888
    )
    val canvas = Canvas(bitmap)
    drawable?.setBounds(0, 0, canvas.width, canvas.height)
    drawable?.draw(canvas)
    return bitmap
}
private fun mapLog(event: String) {
    if (BuildConfig.DEBUG) android.util.Log.d("JadehMap",event)
}

internal fun rasterStyle(dark: Boolean): String = """
{
  "version":8,
  "sources":{"osm":{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
     "tileSize":256,"minzoom":0,"maxzoom":19,"attribution":"© OpenStreetMap contributors"}},
  "layers":[
    {"id":"paper","type":"background","paint":{"background-color":"${if (dark) "#15263a" else "#e7f1f8"}"}},
    {"id":"streets","type":"raster","source":"osm","paint":{"raster-fade-duration":180,
      "raster-brightness-max":${if (dark) 0.62 else 1.0},"raster-saturation":-0.18}}
  ]
}
""".trimIndent()
