package ir.sajadrj.jadehyar.ui.dashboard

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.location.*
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
    val currentSpeedKmh: Int = 0,
    val speedLimitKmh: Int? = null,
    val streetName: String = "مسیر عمومی",
    val lat: Double = 37.2808,
    val lng: Double = 49.5832,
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
    private val reportRepository: RoadReportRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState(isNightMode = checkIsNightTime()))
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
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
        refreshReports()
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            handleNewLocation(location)
        }
    }

    @SuppressLint("MissingPermission")
    fun startLocationTracking() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .build()
        fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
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
                currentSpeedKmh = speedKmh,
                lat = location.latitude,
                lng = location.longitude,
                bearing = if (location.hasBearing()) location.bearing else it.bearing,
                isOverSpeeding = overSpeed,
                isNightMode = night
            )
        }

        if (overSpeed) {
            triggerSpeedWarning(limit!!)
        }

        if (_uiState.value.isNavigating) {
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
        if (now - lastRoadQueryTime > 8000L) {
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

    fun refreshReports() {
        viewModelScope.launch {
            val reports = reportRepository.fetchActiveReports()
            _uiState.update { it.copy(activeReports = reports) }
        }
    }

    fun sendRoadReport(type: ReportType) {
        val current = _uiState.value
        viewModelScope.launch {
            reportRepository.submitReport(type, current.lat, current.lng)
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

    fun previewDestination(destLat: Double, destLng: Double, destName: String) {
        val current = _uiState.value
        _uiState.update {
            it.copy(
                searchResults = emptyList(),
                destinationLat = destLat,
                destinationLng = destLng,
                destinationName = destName,
                isNavigating = false,
                statusToast = "محاسبه پیش‌نمایش مسیر..."
            )
        }
        viewModelScope.launch {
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
                val firstStep = route.legs.firstOrNull()?.steps?.getOrNull(1)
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
                _uiState.update {
                    it.copy(statusToast = "خطا در محاسبه مسیر")
                }
            }
        }
    }

    fun startTrip() {
        _uiState.update { it.copy(isNavigating = true, statusToast = "سفر آغاز شد") }
        val name = _uiState.value.destinationName ?: "مقصد"
        val isEn = _uiState.value.isEnglishVoice
        val msg = if (isEn) "Navigation started to $name" else "مسیریابی به سمت $name آغاز شد"
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "TRIP_START")
    }

    fun startNavigationTo(destLat: Double, destLng: Double, destName: String) {
        previewDestination(destLat, destLng, destName)
        startTrip()
    }

    fun cancelNavigation() {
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
        fusedLocationClient.removeLocationUpdates(locationCallback)
        tts?.shutdown()
        super.onCleared()
    }
}