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
import android.speech.tts.TextToSpeech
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
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt

enum class ThemeMode {
    AUTO, DAY, NIGHT
}

data class DashboardUiState(
    val fixed: Boolean = false,
    val currentSpeedKmh: Int = 0,
    val speedLimitKmh: Int? = null,
    val streetName: String = "مسیر عمومی",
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
    client: OkHttpClient,
    private val reports: dagger.Lazy<RoadReportRepository>
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState(isNightMode = checkIsNightTime()))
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
    private var tts: TextToSpeech? = null
    private val alertedReportIds = mutableSetOf<String>()

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val faLocales = listOf(
                    Locale("fa", "IR"),
                    Locale("fa"),
                    Locale("per"),
                    Locale("fas")
                )
                var setSuccess = false
                for (loc in faLocales) {
                    val res = tts?.setLanguage(loc)
                    if (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED) {
                        setSuccess = true
                        break
                    }
                }
                if (!setSuccess) {
                    tts?.language = Locale.US
                }
            }
        }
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
                fixed = true,
                currentSpeedKmh = speedKmh,
                lat = location.latitude,
                lng = location.longitude,
                bearing = if (location.hasBearing()) location.bearing else it.bearing,
                isOverSpeeding = overSpeed,
                isNightMode = night
            )
        }

        if (offline.value) return
        if (overSpeed) {
            triggerSpeedWarning(limit!!)
        }

        if (_uiState.value.isNavigating) {
            advanceRoute(Point(location.latitude,location.longitude))
            _uiState.value.activeReports.forEach { report ->
                val reportId = report.id ?: return@forEach
                if (!alertedReportIds.contains(reportId)) {
                    val results = FloatArray(1)
                    Location.distanceBetween(location.latitude, location.longitude, report.lat, report.lng, results)
                    if (results[0] <= 400f) {
                        alertedReportIds.add(reportId)
                        val type = ReportType.fromCode(report.reportType)
                        val alertText = if (_uiState.value.isEnglishVoice) "Warning! Hazard ahead" else type.voiceAlertFa
                        tts?.speak(alertText, TextToSpeech.QUEUE_ADD, null, "REPORT_$reportId")
                    }
                }
            }
        }

        val now = System.currentTimeMillis()
        if (now - lastRoadQueryTime > 60000L) {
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

                val roadName = tags["name:fa"] ?: tags["name"] ?: "مسیر عمومی"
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
            tts?.speak(warningText, TextToSpeech.QUEUE_FLUSH, null, "SPEED_ALERT")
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

    fun toggleVoiceLanguage() {
        val newEnglish = !_uiState.value.isEnglishVoice
        _uiState.update { it.copy(isEnglishVoice = newEnglish) }
        val ttsEngine = tts ?: return
        if (newEnglish) {
            ttsEngine.language = Locale.US
            ttsEngine.speak("Voice language changed to English", TextToSpeech.QUEUE_FLUSH, null, "LANG_CHANGE")
        } else {
            val res = ttsEngine.setLanguage(Locale("fa", "IR"))
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                val resFa = ttsEngine.setLanguage(Locale("fa"))
                if (resFa == TextToSpeech.LANG_MISSING_DATA || resFa == TextToSpeech.LANG_NOT_SUPPORTED) {
                    _uiState.update { it.copy(statusToast = "زبان فارسی در موتور صوتی دستگاه نصب نیست. لطفاً تنظیمات TTS را بررسی کنید.") }
                    ttsEngine.language = Locale.US
                    ttsEngine.speak("Persian voice data is missing on device", TextToSpeech.QUEUE_FLUSH, null, "LANG_CHANGE")
                    return
                }
            }
            ttsEngine.speak("زبان صوتی به فارسی تغییر کرد", TextToSpeech.QUEUE_FLUSH, null, "LANG_CHANGE")
        }
    }

    private var reportJob: Job? = null
    fun refreshReports() {
        if (!reportsEnabled || offline.value || reportJob?.isActive == true) return
        reportJob = viewModelScope.launch {
            try {
                val items = reports.get().fetchActiveReports()
                _uiState.update { it.copy(activeReports = items) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiState.update { it.copy(statusToast = "سرویس گزارش‌های جاده‌ای در دسترس نیست") }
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
                _uiState.update { it.copy(searchResults = res.features) }
            } catch (_: Exception) {
                _uiState.update { it.copy(searchResults = emptyList()) }
            }
        }
    }

    private var steps = emptyList<OsrmStep>()
    private var turnIndex = 1
    private var announced = -1
    private var secondsPerMeter = 0.0

    private fun advanceRoute(position: Point) {
        while (turnIndex < steps.size) {
            val step = steps[turnIndex]
            val location = step.maneuver.location
            if (location.size < 2) return
            val distance = position.distance(Point(location[1],location[0]))
            if (distance < 22) {
                turnIndex++
                if (turnIndex == steps.size) {
                    cancelNavigation()
                    _uiState.update { it.copy(statusToast = "به نزدیکی مقصد رسیدید") }
                }
                continue
            }
            val en = _uiState.value.isEnglishVoice
            val text = if (step.maneuver.type == "arrive") {
                if (en) "Destination in ${distance.toInt()} meters" else "تا مقصد ${distance.toInt()} متر"
            } else formatInstruction(step.copy(distance = distance),en)
            val remaining = distance + steps.subList(turnIndex,steps.size).sumOf { it.distance }
            _uiState.update { it.copy(nextManeuverText = text,
                routeDistanceKm = (remaining/100).roundToInt()/10.0,
                routeDurationMin = (remaining*secondsPerMeter/60).roundToInt().coerceAtLeast(1)) }
            if (distance < 120 && announced != turnIndex) {
                announced = turnIndex
                tts?.speak(text,TextToSpeech.QUEUE_ADD,null,"turn_$turnIndex")
            }
            break
        }
    }

    private var routing: Job? = null

    fun previewDestination(destLat: Double, destLng: Double, destName: String) {
        val current = _uiState.value
        if (!current.fixed) {
            _uiState.update { it.copy(statusToast = "برای مسیر آنلاین منتظر موقعیت بمانید یا مبدأ را در حالت آفلاین انتخاب کنید") }
            return
        }
        searchJob?.cancel()
        routing?.cancel()
        _uiState.update {
            it.copy(
                routePoints = emptyList(), routeDistanceKm = null, routeDurationMin = null,
                searchResults = emptyList(),
                destinationLat = destLat,
                destinationLng = destLng,
                destinationName = destName,
                isNavigating = false,
                statusToast = "محاسبه پیش‌نمایش مسیر..."
            )
        }
        routing = viewModelScope.launch {
            try {
                val coords = "${current.lng},${current.lat};$destLng,$destLat"
                val response = osrmApi.getRoute(coords)
                val route = response.routes.firstOrNull()

                if (route == null) {
                    _uiState.update {
                        it.copy(
                            statusToast = "مسیر مناسبی یافت نشد",
                            routePoints = emptyList(),
                            routeDistanceKm = null,
                            routeDurationMin = null,
                            nextManeuverText = null
                        )
                    }
                    return@launch
                }

                val points = route.geometry.coordinates.map { Pair(it[1], it[0]) }
                steps = route.legs.firstOrNull()?.steps.orEmpty()
                secondsPerMeter = route.duration / route.distance.coerceAtLeast(1.0)
                turnIndex = 1
                announced = -1
                val firstStep = steps.getOrNull(1)?.copy(distance = steps.first().distance)
                val instruction = formatInstruction(firstStep, _uiState.value.isEnglishVoice)

                _uiState.update {
                    it.copy(
                        routePoints = points,
                        routeDistanceKm = (route.distance / 100.0).toInt() / 10.0,
                        routeDurationMin = (route.duration / 60.0).toInt().coerceAtLeast(1),
                        nextManeuverText = instruction,
                        statusToast = "مسیر آماده شروع سفر است"
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiState.update {
                    it.copy(statusToast = "خطا در محاسبه مسیر")
                }
            }
        }
    }

    fun startTrip() {
        if (_uiState.value.routePoints.size < 2) return
        _uiState.update { it.copy(isNavigating = true, statusToast = "سفر آغاز شد") }
        val name = _uiState.value.destinationName ?: "مقصد"
        val isEn = _uiState.value.isEnglishVoice
        val msg = if (isEn) "Navigation started to $name" else "مسیریابی به سمت $name آغاز شد"
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "TRIP_START")
    }

    fun cancelNavigation() {
        steps = emptyList()
        tts?.stop()
        routing?.cancel()
        _uiState.update {
            it.copy(
                routePoints = emptyList(),
                routeDistanceKm = null,
                routeDurationMin = null,
                nextManeuverText = null,
                destinationLat = null,
                destinationLng = null,
                destinationName = null,
                isNavigating = false,
                statusToast = "مسیریابی لغو شد"
            )
        }
    }

    private fun formatInstruction(step: OsrmStep?, isEn: Boolean): String {
        if (step == null) return if (isEn) "Continue straight" else "مستقیم به مسیر ادامه دهید"
        val dist = step.distance.toInt()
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
        tts?.shutdown()
        super.onCleared()
    }
}