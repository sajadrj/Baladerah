package ir.sajadrj.jadehyar.data.repository

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import ir.sajadrj.jadehyar.data.remote.ReportType
import ir.sajadrj.jadehyar.data.remote.RoadReportDto
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoadReportRepository @Inject constructor(
    private val supabase: SupabaseClient
) {
    private suspend fun ensureSession(): String? {
        return try {
            val user = supabase.auth.currentUserOrNull()
            if (user != null) user.id
            else {
                supabase.auth.signInAnonymously()
                supabase.auth.currentUserOrNull()?.id
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchActiveReports(): List<RoadReportDto> {
        return try {
            supabase.from("road_reports")
                .select()
                .decodeList<RoadReportDto>()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun submitReport(type: ReportType, lat: Double, lng: Double): Result<Unit> {
        return try {
            val userId = ensureSession()
                ?: return Result.failure(IllegalStateException("احراز هویت برقرار نشد"))

            val dto = RoadReportDto(
                userId = userId,
                reportType = type.code,
                lat = lat,
                lng = lng
            )
            supabase.from("road_reports").insert(dto)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
