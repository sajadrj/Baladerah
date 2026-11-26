package ir.sajadrj.jadehyar.ui.dashboard

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.Brightness7
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var lastAppliedNightMode by remember { mutableStateOf<Boolean?>(null) }
    var showReportSheet by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusToast) {
        state.statusToast?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusToast()
        }
    }

    val dayStyleUrl = "https://tiles.openfreemap.org/styles/liberty"
    val nightStyleUrl = "https://tiles.openfreemap.org/styles/dark"

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            viewModel.startLocationTracking()
        }
    }

    LaunchedEffect(Unit) {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
    }

    // تغییر خودکار یا دستی تم شب و روز نقشه
    LaunchedEffect(state.isNightMode, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (lastAppliedNightMode != state.isNightMode) {
            lastAppliedNightMode = state.isNightMode
            map.setStyle(if (state.isNightMode) nightStyleUrl else dayStyleUrl)
        }
    }

    // حرکت نرم دوربین با مختصات و زاویه خودرو
    LaunchedEffect(state.lat, state.lng, state.bearing, mapLibreMap) {
        mapLibreMap?.animateCamera(
            org.maplibre.android.camera.CameraUpdateFactory.newCameraPosition(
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

    LaunchedEffect(state.activeReports, state.routePoints, mapLibreMap) {
        val map = mapLibreMap ?: return@LaunchedEffect
        map.clear()
        state.activeReports.forEach { report ->
            val type = ir.sajadrj.jadehyar.data.remote.ReportType.fromCode(report.reportType)
            map.addMarker(
                org.maplibre.android.annotations.MarkerOptions()
                    .position(LatLng(report.lat, report.lng))
                    .title(type.titleFa)
            )
        }
        if (state.routePoints.size >= 2) {
            val latLngList = state.routePoints.map { LatLng(it.first, it.second) }
            map.addPolyline(
                org.maplibre.android.annotations.PolylineOptions()
                    .addAll(latLngList)
                    .color(android.graphics.Color.parseColor("#1976D2"))
                    .width(7f)
            )
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var mapViewInstance by remember { mutableStateOf<MapView?>(null) }

    DisposableEffect(lifecycleOwner, mapViewInstance) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapViewInstance?.onStart()
                Lifecycle.Event.ON_RESUME -> mapViewInstance?.onResume()
                Lifecycle.Event.ON_PAUSE -> mapViewInstance?.onPause()
                Lifecycle.Event.ON_STOP -> mapViewInstance?.onStop()
                Lifecycle.Event.ON_DESTROY -> mapViewInstance?.onDestroy()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                MapView(ctx).apply {
                    onCreate(null)
                    getMapAsync { map ->
                        mapLibreMap = map
                        map.uiSettings.isCompassEnabled = true
                    }
                    mapViewInstance = this
                }
            }
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 80.dp)
        )

        // نشانگر ثابت خودرو در مرکز پایین نقشه
        Surface(
            modifier = Modifier
                .align(Alignment.Center)
                .size(44.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            shadowElevation = 6.dp
        ) {
            Icon(
                imageVector = Icons.Default.Navigation,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.padding(10.dp)
            )
        }

        // نوار بالای صفحه: نام خیابان و دکمه تغییر تم شب/روز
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
                        text = state.streetName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { viewModel.toggleNightModeManual() }) {
                        Icon(
                            imageVector = if (state.isNightMode) Icons.Default.Brightness7 else Icons.Default.Brightness4,
                            contentDescription = "تغییر تم شب و روز"
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // نوار جستجوی مقصد (Photon)
            var searchQuery by remember { mutableStateOf("") }
            var isSearching by remember { mutableStateOf(false) }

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
                    Column(modifier = Modifier.padding(8.dp)) {
                        state.searchResults.forEach { feature ->
                            val name = feature.properties.name ?: "مکان ناشناس"
                            val city = feature.properties.city ?: feature.properties.state ?: ""
                            TextButton(
                                onClick = {
                                    val lat = feature.geometry.coordinates[1]
                                    val lng = feature.geometry.coordinates[0]
                                    viewModel.startNavigationTo(lat, lng, name)
                                    isSearching = false
                                    searchQuery = name
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "$name${if (city.isNotBlank()) " ($city)" else ""}",
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // اطلاعات مسیر فعال و هدایت صوتی
            if (state.routeDistanceKm != null) {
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
                            onClick = { viewModel.cancelNavigation() },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("پایان")
                        }
                    }
                }
            }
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

            FloatingActionButton(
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
                    ir.sajadrj.jadehyar.data.remote.ReportType.entries.forEach { type ->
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