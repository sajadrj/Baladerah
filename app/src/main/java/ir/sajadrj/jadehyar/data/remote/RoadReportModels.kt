package ir.sajadrj.jadehyar.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class ReportType(val code: String, val titleFa: String, val voiceAlertFa: String, val delayMinutes: Int = 0) {
    POLICE("POLICE", "پلیس راهور", "هشدار! کنترل پلیس در پیش رو"),
    CAMERA("CAMERA", "دوربین سرعت", "هشدار! دوربین کنترل سرعت در پیش رو"),
    ACCIDENT("ACCIDENT", "تصادف", "احتیاط! گزارش تصادف در مسیر پیش رو"),
    SLOW("SLOW","ترافیک • حدود ۵ دقیقه تأخیر","ترافیک در مسیر",5),
    HEAVY("HEAVY","ترافیک • حدود ۱۰ دقیقه تأخیر","ترافیک سنگین",10),
    JAM("JAM","ترافیک • حدود ۲۰ دقیقه تأخیر","ترافیک سنگین",20),
    HAZARD("HAZARD", "خطر / چاله", "احتیاط! مانع یا خطر جاده‌ای در پیش رو");

    companion object {
        fun fromCode(code: String): ReportType =
            entries.find { it.code == code } ?: HAZARD
    }
}

@Serializable
data class RoadReportDto(
    val id: String? = null,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("report_type") val reportType: String,
    val lat: Double,
    val lng: Double
)

@Serializable
data class NewRoadReport(
    @SerialName("user_id") val userId: String,
    @SerialName("report_type") val reportType: String,
    val lat: Double,
    val lng: Double
)
