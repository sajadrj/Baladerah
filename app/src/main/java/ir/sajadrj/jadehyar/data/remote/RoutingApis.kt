package ir.sajadrj.jadehyar.data.remote

import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Headers
import kotlinx.serialization.Transient
import retrofit2.http.Path
import retrofit2.http.Query

// ۱. سرویس جستجوی مکان و آدرس مبتنی بر OpenStreetMap (Photon)
interface PhotonApi {
    @GET("api/")
    suspend fun searchPlaces(
        @Query("q") query: String,
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
        @Query("lang") lang: String? = null,
        @Query("limit") limit: Int = 8
    ): PhotonResponse
}

@Serializable
data class PhotonResponse(
    val features: List<PhotonFeature> = emptyList()
)

@Serializable
data class PhotonFeature(
    val geometry: PhotonGeometry,
    val properties: PhotonProperties
)

@Serializable
data class PhotonGeometry(
    val coordinates: List<Double> // [lng, lat]
)

@Serializable
data class PhotonProperties(
    val name: String? = null,
    val city: String? = null,
    val state: String? = null,
    val street: String? = null
)

// ۲. موتور مسیریابی متن‌باز OSRM
interface OsrmApi {
    @GET("route/v1/driving/{coordinates}")
    suspend fun getRoute(
        @Path("coordinates") coordinates: String, // "startLng,startLat;endLng,endLat"
        @Query("alternatives") alternatives: Int = 2,
        @Query("overview") overview: String = "full",
        @Query("geometries") geometries: String = "geojson",
        @Query("steps") steps: Boolean = true
    ): OsrmResponse
}

interface ValhallaApi {
    @Headers("X-Client-Id: ir.sajadrj.jadehyar")
    @GET("route")
    suspend fun getRoute(@Query("json") request: String): OsrmResponse
}

@Serializable
data class OsrmResponse(
    val routes: List<OsrmRoute> = emptyList()
)

@Serializable
data class OsrmRoute(
    val distance: Double, // متر
    val duration: Double, // ثانیه
    val geometry: OsrmGeometry,
    val legs: List<OsrmLeg> = emptyList(),
    @Transient val favorsMainRoads: Boolean = false
)

@Serializable
data class OsrmGeometry(
    val coordinates: List<List<Double>> // [[lng, lat], ...]
)

@Serializable
data class OsrmLeg(
    val steps: List<OsrmStep> = emptyList()
)

@Serializable
data class OsrmStep(
    val distance: Double,
    val name: String = "",
    val maneuver: OsrmManeuver
)

@Serializable
data class OsrmManeuver(
    val type: String, // turn, depart, arrive, roundabout, ...
    val location: List<Double> = emptyList(),
    val modifier: String? = null // left, right, straight, ...
)
