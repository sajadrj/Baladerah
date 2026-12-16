package ir.sajadrj.jadehyar.data.repository

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import ir.sajadrj.jadehyar.data.remote.NewRoadReport
import ir.sajadrj.jadehyar.data.remote.ReportType
import ir.sajadrj.jadehyar.data.remote.RoadReportDto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoadReportRepository @Inject constructor(
    private val supabase: SupabaseClient
) {
    private val sessionLock = Mutex()

    private suspend fun ensureSession(): String = sessionLock.withLock {
        val auth = supabase.auth
        auth.awaitInitialization()
        if (auth.currentUserOrNull() == null) auth.signInAnonymously()
        checkNotNull(auth.currentUserOrNull()?.id) { "ورود مهمان انجام نشد" }
    }

    suspend fun fetchActiveReports(): List<RoadReportDto> {
        ensureSession()
        return supabase.from("road_reports").select(Columns.list("id","report_type","lat","lng","expires_at")).decodeList<RoadReportDto>()
    }

    suspend fun submitReport(type: ReportType, lat: Double, lng: Double): Result<Unit> {
        return try {
            val userId = ensureSession()

            val dto = NewRoadReport(
                userId = userId,
                reportType = type.code,
                lat = lat,
                lng = lng
            )
            supabase.from("road_reports").insert(dto)
            Result.success(Unit)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }
}
