package ir.sajadrj.jadehyar.ui.dashboard

import ir.sajadrj.jadehyar.offline.*
import ir.sajadrj.jadehyar.BuildConfig
import okhttp3.OkHttpClient
import kotlinx.coroutines.CancellationException
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.location.LocationListener
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.os.Looper
import ir.sajadrj.jadehyar.navigation.*
import ir.sajadrj.jadehyar.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope

import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import ir.sajadrj.jadehyar.data.remote.OverpassApi
import ir.sajadrj.jadehyar.data.remote.PhotonApi
import ir.sajadrj.jadehyar.data.remote.PhotonFeature
import ir.sajadrj.jadehyar.data.remote.OsrmApi
import ir.sajadrj.jadehyar.data.remote.OsrmStep
import ir.sajadrj.jadehyar.data.remote.ReportType
import ir.sajadrj.jadehyar.data.remote.RoadReportDto
import ir.sajadrj.jadehyar.data.repository.RoadReportRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject
import kotlin.math.roundToInt

enum class ThemeMode {
    AUTO, DAY, NIGHT
}

data class DashboardUiState(
    val reportStatus: String = "در حال اتصال…",
    val reportError: Boolean = false,
    val searching: Boolean = false,
    val travelMode: TravelMode = TravelMode.CAR,
    val preferMainRoads: Boolean = false,
    val choices: List<Choice> = emptyList(),
    val selectedRoute: Int = 0,
    val showTraffic: Boolean = true,
    val routeBusy: Boolean = false,
    val accuracy: Float = Float.MAX_VALUE,
    val fixed: Boolean = false,
    val currentSpeedKmh: Int = 0,
    val speedLimitKmh: Int? = null,
    val streetName: String = "",
    val lat: Double = 32.4,
    val lng: Double = 53.7,
    val bearing: Float = 0f,
    val isNightMode: Boolean = false,
    val isManualNightMode: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.AUTO,
    val isEnglishVoice: Boolean = false,
    val isOverSpeeding: Boolean = false,
    val isNavigating: Boolean = false,
    val activeReports: List<RoadReportDto> = emptyList(),
    val statusToast: String? = null,
    val searchResults: List<PhotonFeature> = emptyList(),
    val routePoints: List<Pair<Double, Double>> = emptyList(), // (lat, lng)
    val routeDistanceKm: Double? = null,
    val routeDurationMin: Int? = null,
    val nextManeuverText: String? = null,
    val destinationLat: Double? = null,
    val destinationLng: Double? = null,
    val destinationName: String? = null
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val overpassApi: OverpassApi,
    private val photonApi: PhotonApi,
    private val osrmApi: OsrmApi,
    private val valhallaApi: ir.sajadrj.jadehyar.data.remote.ValhallaApi,
    client: OkHttpClient,
    private val reports: dagger.Lazy<RoadReportRepository>
) : ViewModel() {

    private val voice = GuideVoice(context)
    private val routingPrefs = context.getSharedPreferences("route_options", Context.MODE_PRIVATE)
    private val _uiState = MutableStateFlow(DashboardUiState(
        travelMode = TravelMode.entries.firstOrNull { it.name == routingPrefs.getString("mode", null) } ?: TravelMode.CAR,
        preferMainRoads = routingPrefs.getBoolean("main_roads", false),
        isEnglishVoice = voice.english,isNightMode = checkIsNightTime()))
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    val reportsEnabled = BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank()
    private val store = MapStore(context,client)
    private val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val offline = MutableStateFlow(store.hasMap() &&
        network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true)
    val streets = MutableStateFlow<Streets?>(null)
    val busy = MutableStateFlow(false)
    val notice = MutableStateFlow("")
    fun openMap(center: Point? = null) {
        if (busy.value) return
        if (center == null && !store.hasMap()) {
            notice.value = "ابتدا «ذخیره محدوده» را بزنید و نقشهٔ اطراف خود را دانلود کنید."
            return
        }
        busy.value = true
        notice.value = ""
        viewModelScope.launch {
            try {
                streets.value = if (center == null) store.load() else store.download(center)
                switchMode(true)
            } catch (e: Exception) {
                notice.value = if (center == null) "خواندن نقشه ممکن نشد" else "دانلود انجام نشد. نقشهٔ قبلی محفوظ است."
            } finally {
                busy.value = false
            }
        }
    }

    fun switchMode(local: Boolean) {
        if (local && streets.value == null) {
            openMap()
            return
        }
        if (offline.value == local) return
        searchJob?.cancel()
        cancelNavigation()
        clearStatusToast()
        if (local) reportJob?.cancel()
        offline.value = local
        if (!local && reportsEnabled) refreshReports()
    }

    fun stopTracking() {
        manager.removeUpdates(listener)
        expiry?.cancel()
        _uiState.update { it.copy(fixed = false) }
    }

    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var expiry: Job? = null
    private var lastGps = 0L
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val now = SystemClock.elapsedRealtime()
            if (now - location.elapsedRealtimeNanos / 1_000_000 > 30_000) return
            if (location.provider == LocationManager.GPS_PROVIDER) lastGps = now
            else if (lastGps > 0 && now - lastGps < 10_000) return
            expiry?.cancel()
            expiry = viewModelScope.launch {
                delay(30_000)
                _uiState.update { it.copy(fixed = false, currentSpeedKmh = 0) }
            }
            handleNewLocation(location)
        }
        override fun onProviderDisabled(provider: String) {
            if (!manager.isLocationEnabled) _uiState.update { it.copy(fixed = false, currentSpeedKmh = 0) }
        }
        override fun onProviderEnabled(provider: String) {}
        @Deprecated("Legacy Android callback")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    }
    private var lastRoadQueryTime = 0L
    private var lastVoiceAlertTime = 0L
    private val alertedReportIds = mutableSetOf<String>()

    init {
        if (offline.value) openMap()
    }

    @SuppressLint("MissingPermission")
    fun startLocationTracking() {
        refreshReports()
        for (provider in listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER)) {
            if (provider !in manager.allProviders) continue
            try {
                manager.requestLocationUpdates(provider,1000L,0f,listener,Looper.getMainLooper())
            } catch (_: SecurityException) {
                // Approximate permission may only allow the network provider.
            }
        }
    }

    private fun handleNewLocation(location: Location) {
        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6f).roundToInt() else 0
        val limit = _uiState.value.speedLimitKmh
        val overSpeed = limit != null && speedKmh > limit

        val night = when (_uiState.value.themeMode) {
            ThemeMode.AUTO -> checkIsNightTime()
            ThemeMode.DAY -> false
            ThemeMode.NIGHT -> true
        }

        _uiState.update {
            it.copy(
                fixed = true, accuracy = if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE,
                currentSpeedKmh = speedKmh,
                lat = location.latitude,
                lng = location.longitude,
                bearing = if (location.hasBearing()) location.bearing else it.bearing,
                isOverSpeeding = overSpeed,
                isNightMode = night
            )
        }

        if (offline.value) return
        if (overSpeed && _uiState.value.travelMode != TravelMode.WALK) {
            triggerSpeedWarning(limit!!)
        }

        if (_uiState.value.isNavigating) {
            advanceRoute(Point(location.latitude,location.longitude), if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE)
            if (!_uiState.value.isNavigating || _uiState.value.routeBusy) return
            _uiState.value.activeReports.forEach { report ->
                val reportId = report.id ?: return@forEach
                if (!alertedReportIds.contains(reportId)) {
                    val results = FloatArray(1)
                    Location.distanceBetween(location.latitude, location.longitude, report.lat, report.lng, results)
                    if (results[0] <= 400f) {
                        alertedReportIds.add(reportId)
                        val type = ReportType.fromCode(report.reportType)
                        val alertText = if (_uiState.value.isEnglishVoice) "Warning! Hazard ahead" else type.voiceAlertFa
                        voice.say(when(type) {
                            ReportType.POLICE -> R.raw.fa_police
                            ReportType.CAMERA -> R.raw.fa_camera
                            ReportType.HAZARD -> R.raw.fa_hazard
                            ReportType.ACCIDENT -> R.raw.fa_accident
                            else -> R.raw.fa_traffic
                        },alertText)
                    }
                }
            }
        }

        val now = System.currentTimeMillis()
        if (now - lastRoadQueryTime > 60000L) {
            _uiState.update { it.copy(activeReports = it.activeReports.filter { report ->
                runCatching { java.time.Instant.parse(report.expiresAt).toEpochMilli() > now }.getOrDefault(false)
            }) }
            refreshReports()
            lastRoadQueryTime = now
            fetchRoadSpeedLimit(location.latitude, location.longitude)
        }
    }

    private fun fetchRoadSpeedLimit(lat: Double, lng: Double) {
        viewModelScope.launch {
            try {
                val query = """
                    [out:json][timeout:5];
                    way(around:35,$lat,$lng)["highway"];
                    out tags 1;
                """.trimIndent()
                val response = overpassApi.getRoadInfo(query)
                val tags = response.elements.firstOrNull()?.tags ?: return@launch

                val roadName = tags["name:fa"] ?: tags["name"] ?: ""
                val rawMaxSpeed = tags["maxspeed"]?.filter { it.isDigit() }?.toIntOrNull()

                _uiState.update {
                    it.copy(
                        streetName = roadName,
                        speedLimitKmh = rawMaxSpeed
                    )
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun triggerSpeedWarning(limit: Int) {
        val now = System.currentTimeMillis()
        if (now - lastVoiceAlertTime > 12000L) {
            lastVoiceAlertTime = now
            val warningText = if (_uiState.value.isEnglishVoice) {
                "Warning! Over speed. Limit is $limit km/h"
            } else {
                "هشدار! سرعت غیرمجاز. حداکثر سرعت $limit کیلومتر"
            }
            voice.say(R.raw.fa_speed,warningText)
        }
    }

    fun toggleNightModeManual() {
        _uiState.update { it.copy(isNightMode = !it.isNightMode, isManualNightMode = true) }
    }

    fun setThemeMode(mode: ThemeMode) {
        val night = when (mode) {
            ThemeMode.AUTO -> checkIsNightTime()
            ThemeMode.DAY -> false
            ThemeMode.NIGHT -> true
        }
        _uiState.update {
            it.copy(
                themeMode = mode,
                isNightMode = night,
                isManualNightMode = (mode != ThemeMode.AUTO)
            )
        }
    }

    fun selectVoice(english: Boolean) {
        _uiState.update { it.copy(isEnglishVoice = english) }
        voice.select(english)
    }

    fun offlinePrompt(clip: Int, en: String) = voice.say(clip,en)

    private var reportJob: Job? = null
    fun refreshReports() {
        if (!reportsEnabled || offline.value || reportJob?.isActive == true) return
        reportJob = viewModelScope.launch {
            _uiState.update { it.copy(reportStatus = "در حال اتصال…", reportError = false) }
            try {
                val items = reports.get().fetchActiveReports()
                if (BuildConfig.DEBUG) android.util.Log.d("JadehReports","read succeeded")
                val before = _uiState.value
                _uiState.update { it.copy(activeReports = items, reportStatus = "متصل", reportError = false) }
                if (!before.isNavigating && before.choices.isNotEmpty() && before.activeReports != items) {
                    val candidates = routeCandidates
                    val updated = withContext(Dispatchers.Default) {
                        rankedRoutes(candidates, items, before.travelMode, before.preferMainRoads)
                    }
                    val current = _uiState.value
                    if (current.choices === before.choices && !current.isNavigating && updated.isNotEmpty()) {
                        val index = if (current.selectedRoute == 0) 0 else
                            updated.indexOfFirst { it.route === current.choices[current.selectedRoute].route }.coerceAtLeast(0)
                        activate(updated,index,false)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (BuildConfig.DEBUG) android.util.Log.d("JadehReports","read failed: ${e.javaClass.simpleName}")
                val reason = when {
                    e.message?.contains("42501") == true -> "دسترسی به جدول رد شد"
                    e is kotlinx.serialization.SerializationException -> "ساختار گزارش ناسازگار است"
                    else -> "اتصال برقرار نشد"
                }
                _uiState.update { it.copy(reportStatus = reason, reportError = true) }
            }
        }
    }

    fun sendRoadReport(type: ReportType) {
        val current = _uiState.value
        if (!current.fixed || offline.value) return
        viewModelScope.launch {
            reports.get().submitReport(type, current.lat, current.lng)
                .onSuccess {
                    _uiState.update { it.copy(statusToast = "گزارش «${type.titleFa}» ثبت شد") }
                    refreshReports()
                }
                .onFailure {
                    _uiState.update { it.copy(statusToast = "خطا در ثبت گزارش") }
                }
        }
    }

    private var searchJob: Job? = null

    fun clearStatusToast() {
        _uiState.update { it.copy(statusToast = null) }
    }

    fun selectDestinationOnMap(lat: Double, lng: Double) {
        previewDestination(lat, lng, "مقصد انتخابی")
    }

    fun searchDestination(query: String) {
        searchJob?.cancel()
        _uiState.update { it.copy(searching = query.trim().length >= 2, searchResults = emptyList()) }
        if (query.trim().length < 2) {
            _uiState.update { it.copy(searchResults = emptyList()) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(300)
            try {
                val res = photonApi.searchPlaces(
                    query = query,
                    lat = _uiState.value.lat,
                    lon = _uiState.value.lng
                )
                _uiState.update { it.copy(searching = false,searchResults = res.features) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiState.update { it.copy(searching = false, searchResults = emptyList(), statusToast = "جست‌وجو انجام نشد") }
            }
        }
    }

    private var routing: Job? = null
    private var routeCandidates = emptyList<ir.sajadrj.jadehyar.data.remote.OsrmRoute>()
    private var tracker: RouteTracker? = null
    private var turnIndex = 1
    private var announced = -1
    private var lastSpeech = 0L

    private fun advanceRoute(position: Point, accuracy: Float) {
        val current = _uiState.value
        val choice = current.choices.getOrNull(current.selectedRoute) ?: return
        val track = tracker ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (current.routeBusy) return
        when (track.sample(position,accuracy,now)) {
            Tracking.UNCERTAIN, Tracking.OFF_ROUTE -> return
            Tracking.RECALCULATE -> {
                voice.say(R.raw.fa_recalculate,"Recalculating route")
                requestRoutes(position,current.destinationLat ?: return,current.destinationLng ?: return,true)
                return
            }
            Tracking.ON_ROUTE -> Unit
        }
        val progress = track.progress / choice.line.length.coerceAtLeast(1.0) * choice.route.distance
        val remaining = (choice.route.distance-progress).coerceAtLeast(0.0)
        if (remaining < 26 && position.distance(choice.line.points.last()) < 35) {
            cancelNavigation()
            voice.say(R.raw.fa_end,"You have arrived")
            _uiState.update { it.copy(statusToast = "به نزدیکی مقصد رسیدید") }
            return
        }
        while (turnIndex < choice.steps.lastIndex && progress >= choice.turnAt[turnIndex] + 6) turnIndex++
        val step = choice.steps.getOrNull(turnIndex)
        val distance = ((choice.turnAt.getOrNull(turnIndex) ?: choice.route.distance)-progress).coerceAtLeast(0.0)
        val text = formatInstruction(step?.copy(distance = distance),current.isEnglishVoice)
        val delay = choice.delays.filter { it.along >= track.progress && it.report in current.activeReports }.sumOf { it.minutes }
        val time = remaining * choice.route.duration / choice.route.distance / 60
        _uiState.update { it.copy(nextManeuverText = text,
            routeDistanceKm = (remaining/100).roundToInt()/10.0,
            routeDurationMin = kotlin.math.ceil(time + delay).toInt().coerceAtLeast(1)) }
        if (step != null && distance in 1.0..120.0 && now-lastSpeech >= 2500) {
            val ahead = distance >= 75
            val key = turnIndex*2 + if (ahead) 0 else 1
            if (key > announced && (ahead || distance <= 45)) {
                announced = key
                lastSpeech = now
                voice.say(prompt(step.maneuver,ahead),text)
            }
        }
    }

    private fun activate(choices: List<Choice>, selected: Int, navigating: Boolean) {
        val choice = choices[selected]
        tracker = RouteTracker(choice.line)
        turnIndex = 1
        announced = -1
        val step = choice.steps.getOrNull(1)?.copy(distance = choice.steps.first().distance)
        _uiState.update { it.copy(
            choices = choices, selectedRoute = selected, routePoints = choice.points,
            routeDistanceKm = choice.km, routeDurationMin = choice.minutes,
            nextManeuverText = formatInstruction(step,it.isEnglishVoice),
            isNavigating = navigating, routeBusy = false, statusToast = null
        ) }
    }

    fun selectRoute(index: Int) {
        val current = _uiState.value
        if (!current.isNavigating && !current.routeBusy && index in current.choices.indices)
            activate(current.choices,index,false)
    }

    fun setTravelOptions(mode: TravelMode, preferMain: Boolean) {
        val current = _uiState.value
        if (current.isNavigating || (current.travelMode == mode && current.preferMainRoads == preferMain)) return
        routingPrefs.edit().putString("mode", mode.name).putBoolean("main_roads", preferMain).apply()
        _uiState.update { it.copy(travelMode = mode, preferMainRoads = preferMain) }
        if (offline.value) return
        if (current.destinationLat != null && current.destinationLng != null && current.destinationName != null) {
            if (current.fixed) previewDestination(current.destinationLat, current.destinationLng, current.destinationName)
            else cancelNavigation()
        }
    }

    fun toggleTraffic() {
        _uiState.update { it.copy(showTraffic = !it.showTraffic) }
        if (_uiState.value.showTraffic) refreshReports()
    }

    fun previewDestination(destLat: Double, destLng: Double, destName: String) {
        val current = _uiState.value
        if (!current.fixed) {
            _uiState.update { it.copy(statusToast = "برای مسیر آنلاین منتظر موقعیت بمانید یا مبدأ را در حالت آفلاین انتخاب کنید") }
            return
        }
        searchJob?.cancel()
        routing?.cancel()
        _uiState.update { it.copy(
            choices = emptyList(), selectedRoute = 0, routePoints = emptyList(),
            routeDistanceKm = null, routeDurationMin = null, searchResults = emptyList(),
            destinationLat = destLat, destinationLng = destLng, destinationName = destName,
            isNavigating = false, statusToast = null
        ) }
        requestRoutes(Point(current.lat,current.lng),destLat,destLng,false)
    }

    private fun requestRoutes(origin: Point, lat: Double, lng: Double, reroute: Boolean) {
        _uiState.update { it.copy(routeBusy = true) }
        val options = _uiState.value
        routing = viewModelScope.launch {
            try {
                val destination = Point(lat, lng)
                val mode = options.travelMode
                val preferMain = options.preferMainRoads && mode != TravelMode.WALK
                val routes = if (mode == TravelMode.CAR && !preferMain) {
                    osrmApi.getRoute("${origin.lon},${origin.lat};$lng,$lat").routes
                } else {
                    try {
                        valhallaApi.getRoute(valhallaRequest(origin, destination, mode, false)).routes
                    } catch (e: Exception) {
                        if (e is CancellationException || mode != TravelMode.CAR) throw e
                        osrmApi.getRoute("${origin.lon},${origin.lat};$lng,$lat").routes
                    }
                }
                val preferred = if (preferMain && routes.isNotEmpty()) {
                    try {
                        valhallaApi.getRoute(valhallaRequest(origin, destination, mode, true))
                            .routes.firstOrNull()?.copy(favorsMainRoads = true)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        null
                    }
                } else null
                val candidates = if (preferred == null) routes else {
                    val matching = routes.any { it.geometry == preferred.geometry }
                    if (matching) routes.map { route ->
                        if (route.geometry == preferred.geometry) route.copy(favorsMainRoads = true) else route
                    } else routes + preferred
                }
                val reports = _uiState.value.activeReports
                val choices = withContext(Dispatchers.Default) { rankedRoutes(candidates, reports, mode, preferMain) }
                if (choices.isEmpty()) throw IllegalStateException("No route")
                routeCandidates = candidates
                activate(choices,0,reroute)
                if (reroute) {
                    lastSpeech = android.os.SystemClock.elapsedRealtime()
                    voice.say(R.raw.fa_changed,"Route updated")
                    _uiState.update { it.copy(statusToast = "مسیر جدید انتخاب شد") }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiState.update { it.copy(routeBusy = false,
                    nextManeuverText = if (reroute) "خارج از مسیر • تلاش دوباره با دریافت موقعیت" else null,
                    statusToast = if (reroute) "مسیر جدید دریافت نشد؛ مسیر قبلی روی نقشه باقی ماند" else "مسیر پیدا نشد یا اتصال برقرار نیست") }
            }
        }
    }

    fun startTrip() {
        val current = _uiState.value
        if (current.routePoints.size < 2) return
        if (!current.fixed) {
            _uiState.update { it.copy(statusToast = "منتظر موقعیت دقیق بمانید") }
            return
        }
        _uiState.update { it.copy(isNavigating = true, statusToast = null) }
        lastSpeech = android.os.SystemClock.elapsedRealtime()
        voice.say(R.raw.fa_start,"Navigation started")
    }

    fun cancelNavigation() {
        routeCandidates = emptyList()
        tracker = null
        voice.stop()
        routing?.cancel()
        _uiState.update { it.copy(
            choices = emptyList(), selectedRoute = 0, routePoints = emptyList(),
            routeDistanceKm = null, routeDurationMin = null, nextManeuverText = null,
            routeBusy = false, destinationLat = null, destinationLng = null,
            destinationName = null, isNavigating = false, statusToast = null
        ) }
    }

    private fun formatInstruction(step: OsrmStep?, isEn: Boolean): String {
        if (step == null) return if (isEn) "Continue straight" else "مستقیم به مسیر ادامه دهید"
        val dist = step.distance.toInt()
        when(step.maneuver.type) {
            "arrive" -> return if (isEn) "Destination in $dist meters" else "تا مقصد $dist متر"
            "rotary","roundabout" -> return if (isEn) "In $dist meters, enter the roundabout" else "$dist متر دیگر وارد میدان شوید"
            "exit rotary","exit roundabout" -> return if (isEn) "In $dist meters, exit the roundabout" else "$dist متر دیگر از میدان خارج شوید"
        }
        val mod = step.maneuver.modifier ?: ""
        val dir = if (isEn) {
            when (mod) {
                "left", "sharp left", "slight left" -> "turn left"
                "right", "sharp right", "slight right" -> "turn right"
                "uturn" -> "make a U-turn"
                else -> "continue straight"
            }
        } else {
            when (mod) {
                "left", "sharp left", "slight left" -> "به چپ بپیچید"
                "right", "sharp right", "slight right" -> "به راست بپیچید"
                "uturn" -> "دور بزنید"
                else -> "مستقیم ادامه دهید"
            }
        }
        val street = if (step.name.isNotBlank()) {
            if (isEn) " onto ${step.name}" else " وارد ${step.name} شوید"
        } else ""
        return if (isEn) "In $dist meters, $dir$street" else "تا $dist متر دیگر $dir$street"
    }

    private fun checkIsNightTime(): Boolean {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return hour >= 19 || hour < 6
    }

    override fun onCleared() {
        manager.removeUpdates(listener)
        expiry?.cancel()
        voice.release()
        super.onCleared()
    }
}