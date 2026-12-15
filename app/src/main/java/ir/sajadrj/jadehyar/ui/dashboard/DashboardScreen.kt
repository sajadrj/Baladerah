package ir.sajadrj.jadehyar.ui.dashboard

import ir.sajadrj.jadehyar.offline.OfflineMap
import ir.sajadrj.jadehyar.offline.Point
import androidx.activity.compose.BackHandler
import android.Manifest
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
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val local by viewModel.offline.collectAsState()
    val owner = LocalLifecycleOwner.current
    val ctx = LocalContext.current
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
    val busy by viewModel.busy.collectAsState()
    val notice by viewModel.notice.collectAsState()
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
    var lastAppliedNightMode by remember { mutableStateOf<Boolean?>(null) }
    var showReportSheet by remember { mutableStateOf(false) }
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

    // تغییر تم شب و روز نقشه همراه با تنظیم زبان فارسی
    var styleReady by remember { mutableStateOf(false) }
    LaunchedEffect(state.isNightMode, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (lastAppliedNightMode != state.isNightMode) {
            lastAppliedNightMode = state.isNightMode
            val styleUrl = if (state.isNightMode) nightStyleUrl else dayStyleUrl
            styleReady = false
            map.setStyle(Style.Builder().fromUri(styleUrl)) { style ->
                applyPersianLanguageToStyle(style)
                styleReady = true
            }
        }
    }

    // حرکت نرم دوربین با مختصات و زاویه خودرو (فقط زمانی که حالت قفل روی لوکیشن فعال باشد)
    LaunchedEffect(state.fixed, state.lat, state.lng, state.bearing, state.isNavigating, isTrackingUserLocation, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (isTrackingUserLocation && state.fixed && (state.isNavigating || state.routePoints.isEmpty())) {
            map.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(state.lat, state.lng))
                        .zoom(16.5)
                        .bearing(state.bearing.toDouble())
                        .tilt(45.0)
                        .build()
                ),
                800
            )
        }
    }

    // زوم و تنظیم فریم دوربین هنگام محاسبه مسیر جدید
    LaunchedEffect(state.routePoints, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (state.routePoints.isNotEmpty()) {
            try {
                val boundsBuilder = LatLngBounds.Builder()
                boundsBuilder.include(LatLng(state.lat, state.lng))
                state.routePoints.forEach { boundsBuilder.include(LatLng(it.first, it.second)) }
                map.animateCamera(
                    CameraUpdateFactory.newLatLngBounds(boundsBuilder.build(), 120),
                    1200
                )
            } catch (_: Exception) {}
        }
    }

    val context = LocalContext.current

    // رسم مارکرهای موقعیت واقعی کاربر، گزارشات، مقصد و پولی‌لاین مسیر
    LaunchedEffect(styleReady, state.fixed, state.activeReports, state.routePoints, state.destinationLat, state.destinationLng, state.lat, state.lng, state.isNavigating, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        map.clear()

        // ۱. مارکر موقعیت من روی خود نقشه (شکل ماشین هنگام سفر)
        val markerOptions = MarkerOptions()
            .position(LatLng(state.lat, state.lng))
            .title("موقعیت من")

        if (state.isNavigating) {
            try {
                val bitmap = getBitmapFromVector(context, R.drawable.ic_car)
                val icon = IconFactory.getInstance(context).fromBitmap(bitmap)
                markerOptions.icon(icon)
            } catch (_: Exception) {}
        }
        if (state.fixed) map.addMarker(markerOptions)

        // ۲. مارکرهای گزارشات جاده‌ای
        state.activeReports.forEach { report ->
            val type = ReportType.fromCode(report.reportType)
            map.addMarker(
                MarkerOptions()
                    .position(LatLng(report.lat, report.lng))
                    .title(type.titleFa)
            )
        }

        // ۳. مارکر مقصد
        if (state.destinationLat != null && state.destinationLng != null) {
            map.addMarker(
                MarkerOptions()
                    .position(LatLng(state.destinationLat!!, state.destinationLng!!))
                    .title(state.destinationName ?: "مقصد")
            )
        }

        // ۴. خط مسیر
        if (state.routePoints.size >= 2) {
            val latLngList = state.routePoints.map { LatLng(it.first, it.second) }
            map.addPolyline(
                PolylineOptions()
                    .addAll(latLngList)
                    .color(android.graphics.Color.parseColor("#1976D2"))
                    .width(7f)
            )
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var mapViewInstance by remember { mutableStateOf<MapView?>(null) }

    DisposableEffect(lifecycleOwner, mapViewInstance) {
        val view = mapViewInstance
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view?.onStart()
                Lifecycle.Event.ON_RESUME -> view?.onResume()
                Lifecycle.Event.ON_PAUSE -> view?.onPause()
                Lifecycle.Event.ON_STOP -> view?.onStop()
                Lifecycle.Event.ON_DESTROY -> Unit
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view?.onPause()
            view?.onStop()
            view?.onDestroy()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                MapView(ctx).apply {
                    onCreate(null)
                    getMapAsync { map ->
                        mapLibreMap = map
                        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(state.lat,state.lng),if (state.fixed) 16.0 else 4.5))
                        map.uiSettings.isCompassEnabled = true
                        map.addOnCameraMoveStartedListener { reason ->
                            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                                isTrackingUserLocation = false
                            }
                        }
                        // لمس کوتاه نقشه برای پیش‌نمایش مقصد
                        map.addOnMapClickListener { point ->
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            viewModel.selectDestinationOnMap(point.latitude, point.longitude)
                            true
                        }
                        // لمس طولانی نقشه برای پیش‌نمایش مقصد
                        map.addOnMapLongClickListener { point ->
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            viewModel.selectDestinationOnMap(point.latitude, point.longitude)
                            true
                        }
                    }
                    mapViewInstance = this
                }
            }
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 220.dp).zIndex(2f)
        )

        // نوار بالای صفحه: نام خیابان، دکمه تغییر زبان صوتی، دکمه تغییر تم و جستجو
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(16.dp)
                .fillMaxWidth()
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                tonalElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (state.fixed) state.streetName else "منتظر GPS",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.switchMode(true) }) { Text("آفلاین") }
                    TextButton(enabled = !busy, onClick = {
                        if (isTrackingUserLocation && state.fixed) download = Point(state.lat,state.lng)
                        else mapLibreMap?.cameraPosition?.target?.let { download = Point(it.latitude,it.longitude) }
                    }) { Text(if (busy) "دانلود…" else "ذخیره محدوده") }
                    IconButton(onClick = { currentScreen = "settings" }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "تنظیمات",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (notice.isNotEmpty()) Surface { Text(notice) }
            if (!state.fixed) Surface(shape = RoundedCornerShape(12.dp)) {
                TextButton(onClick = { isTrackingUserLocation = true; locate() }) {
                    Text("برای موقعیت من، GPS و دسترسی مکان را بررسی کنید")
                }
            }
            // نوار جستجوی مقصد (Photon)
            var searchQuery by remember { mutableStateOf("") }
            var isSearching by remember { mutableStateOf(false) }

            LaunchedEffect(state.destinationName) {
                if (state.destinationName != null) {
                    searchQuery = state.destinationName!!
                } else if (state.routePoints.isEmpty()) {
                    searchQuery = ""
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    viewModel.searchDestination(it)
                    isSearching = true
                },
                placeholder = { Text("جستجوی مقصد (مثلا میدان شهرداری)...") },
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f), RoundedCornerShape(12.dp)),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface
                )
            )

            if (isSearching && state.searchResults.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 8.dp
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .padding(8.dp)
                    ) {
                        items(state.searchResults) { feature ->
                            val name = feature.properties.name ?: "مکان ناشناس"
                            val city = feature.properties.city ?: feature.properties.state ?: ""
                            TextButton(
                                onClick = {
                                    val coords = feature.geometry.coordinates
                                    if (coords.size >= 2) {
                                        val lng = coords[0]
                                        val lat = coords[1]
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                        isSearching = false
                                        searchQuery = name
                                        viewModel.previewDestination(lat, lng, name)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "$name${if (city.isNotBlank()) " ($city)" else ""}",
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // اطلاعات پیش‌نمایش مسیر (قبل از شروع سفر)
            if (state.routeDistanceKm != null && !state.isNavigating) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "مقصد: ${state.destinationName ?: "مکان انتخابی"}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "مسافت: ${state.routeDistanceKm} کیلومتر | زمان تخمینی: ${state.routeDurationMin} دقیقه",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { isTrackingUserLocation = true; viewModel.startTrip() },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                            ) {
                                Text("شروع سفر", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.cancelNavigation()
                                    searchQuery = ""
                                    isSearching = false
                                    keyboardController?.hide()
                                    focusManager.clearFocus()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("لغو")
                            }
                        }
                    }
                }
            }

            // اطلاعات مسیر فعال و هدایت صوتی (هنگام سفر)
            if (state.routeDistanceKm != null && state.isNavigating) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    tonalElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "مسافت: ${state.routeDistanceKm} کیلومتر | زمان: ${state.routeDurationMin} دقیقه",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = state.nextManeuverText ?: "در حال هدایت...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                            )
                        }
                        Button(
                            onClick = {
                                viewModel.cancelNavigation()
                                searchQuery = ""
                                isSearching = false
                                keyboardController?.hide()
                                focusManager.clearFocus()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("پایان")
                        }
                    }
                }
            }
        }

        // دکمه شناور "موقعیت من" (My Location)
        FloatingActionButton(
            onClick = {
                isTrackingUserLocation = true
                if (!state.fixed) locate()
                else mapLibreMap?.animateCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder()
                            .target(LatLng(state.lat, state.lng))
                            .zoom(16.5)
                            .bearing(state.bearing.toDouble())
                            .tilt(45.0)
                            .build()
                    ),
                    1000
                )
            },
            containerColor = if (isTrackingUserLocation) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            contentColor = if (isTrackingUserLocation) Color.White else MaterialTheme.colorScheme.primary,
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(bottom = 112.dp, end = 20.dp)
        ) {
            Icon(
                imageVector = if (isTrackingUserLocation) Icons.Default.MyLocation else Icons.Default.GpsFixed,
                contentDescription = "موقعیت من"
            )
        }

        // داشبورد پایین: سرعت‌سنج GPS و تابلو محدودیت سرعت
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(20.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            // سرعت‌سنج دیجیتال
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = if (state.isOverSpeeding) Color(0xFFD32F2F) else MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "${state.currentSpeedKmh}",
                        fontSize = 42.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (state.isOverSpeeding) Color.White else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "km/h",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (state.isOverSpeeding) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // تابلو استاندارد محدودیت سرعت خیابان
            Surface(
                modifier = Modifier.size(82.dp),
                shape = CircleShape,
                color = Color.White,
                border = BorderStroke(8.dp, Color(0xFFD32F2F)),
                shadowElevation = 8.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = state.speedLimitKmh?.toString() ?: "--",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.Black
                    )
                }
            }

            if (viewModel.reportsEnabled && state.fixed) FloatingActionButton(
                onClick = { showReportSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                shape = CircleShape
            ) {
                Icon(
                    imageVector = Icons.Default.AddAlert,
                    contentDescription = "ثبت گزارش جاده‌ای",
                    tint = Color.White
                )
            }
        }

        if (showReportSheet) {
            @OptIn(ExperimentalMaterial3Api::class)
            ModalBottomSheet(onDismissRequest = { showReportSheet = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "ثبت گزارش لحظه‌ای در این نقطه",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    ReportType.entries.forEach { type ->
                        FilledTonalButton(
                            onClick = {
                                viewModel.sendRoadReport(type)
                                showReportSheet = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                        ) {
                            Text(text = type.titleFa, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

private fun applyPersianLanguageToStyle(style: Style) {
    style.layers.forEach { layer ->
        if (layer is SymbolLayer) {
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