package ru.moyasemya.familytracker

import android.content.Context
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Offline vector map downloads from the free, keyless OpenFreeMap style.
 * Each requested place is geocoded through Nominatim; the free source's
 * 3,000-resource and 50 MiB safeguards are enforced before completion.
 */
object OfflineMapManager {
    const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
    private const val MAX_TILES = 3000L
    private const val MAX_BYTES = 50L * 1024L * 1024L

    @Volatile private var configured = false

    private fun configureRequests() {
        if (configured) return
        synchronized(this) {
            if (configured) return
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("User-Agent", "FamilyTracker-Android/0.6 (offline map)")
                            .build()
                    )
                }
                .build()
            HttpRequestUtil.setOkHttpClient(client)
            configured = true
        }
    }

    suspend fun downloadArea(
        context: Context,
        areaQuery: String,
        onProgress: (String) -> Unit
    ) {
        require(areaQuery.trim().length >= 3) { "Введите название города или области" }
        val bounds = withContext(Dispatchers.IO) { geocodeBounds(areaQuery.trim()) }
        downloadBounds(context, areaQuery.trim(), bounds, onProgress)
    }

    private fun geocodeBounds(query: String): LatLngBounds {
        // Respect the public Nominatim service policy: no more than one request per second.
        Thread.sleep(1100)
        val encoded = URLEncoder.encode(query, "UTF-8")
        val connection = (URL(
            "https://nominatim.openstreetmap.org/search?q=$encoded&format=jsonv2&limit=1"
        ).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", "FamilyTracker-Android/0.6 (offline map)")
            setRequestProperty("Accept-Language", "ru")
        }
        try {
            if (connection.responseCode !in 200..299) {
                error("Поиск области ответил: HTTP ${connection.responseCode}")
            }
            val rows = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            val first = rows.optJSONObject(0) ?: error("Не удалось найти область: $query")
            val box = first.optJSONArray("boundingbox") ?: error("Сервис не вернул границы области")
            if (box.length() < 4) error("Границы области неполные")
            val south = box.optString(0).toDoubleOrNull() ?: error("Некорректная южная граница")
            val north = box.optString(1).toDoubleOrNull() ?: error("Некорректная северная граница")
            val west = box.optString(2).toDoubleOrNull() ?: error("Некорректная западная граница")
            val east = box.optString(3).toDoubleOrNull() ?: error("Некорректная восточная граница")
            if (south !in -90.0..90.0 || north !in -90.0..90.0 ||
                west !in -180.0..180.0 || east !in -180.0..180.0 ||
                south >= north || west >= east
            ) error("Сервис вернул некорректные границы области")
            return LatLngBounds.from(north, east, south, west)
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadBounds(
        context: Context,
        name: String,
        bounds: LatLngBounds,
        onProgress: (String) -> Unit
    ) = suspendCancellableCoroutine<Unit> { continuation ->
        var createdRegion: OfflineRegion? = null
        continuation.invokeOnCancellation {
            createdRegion?.setDownloadState(OfflineRegion.STATE_INACTIVE)
        }
        try {
            configureRequests()
            MapLibre.getInstance(context.applicationContext)
            val manager = OfflineManager.getInstance(context.applicationContext)
            manager.setOfflineMapboxTileCountLimit(MAX_TILES)
            val definition = OfflineTilePyramidRegionDefinition(
                STYLE_URL,
                bounds,
                8.0,
                14.0,
                context.resources.displayMetrics.density
            )
            val metadata = JSONObject()
                .put("name", name)
                .put("created_at", System.currentTimeMillis())
                .toString()
                .toByteArray()
            manager.createOfflineRegion(
                definition,
                metadata,
                object : OfflineManager.CreateOfflineRegionCallback {
                    override fun onCreate(region: OfflineRegion) {
                        createdRegion = region
                        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
                            override fun onStatusChanged(status: OfflineRegionStatus) {
                                onProgress(
                                    "Загружено: ${status.completedResourceCount} из ${status.requiredResourceCount}"
                                )
                                if (status.completedResourceSize > MAX_BYTES) {
                                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                    if (continuation.isActive) continuation.resumeWithException(
                                        IllegalStateException("Область превысила 50 МБ. Выберите меньший город или район.")
                                    )
                                    return
                                }
                                if (status.isComplete) {
                                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                    if (continuation.isActive) continuation.resume(Unit)
                                }
                            }

                            override fun onError(error: OfflineRegionError) {
                                region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                if (continuation.isActive) continuation.resumeWithException(
                                    IllegalStateException("Не удалось загрузить карту: $error")
                                )
                            }

                            override fun mapboxTileCountLimitExceeded(limit: Long) {
                                region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                if (continuation.isActive) continuation.resumeWithException(
                                    IllegalStateException("Превышен бесплатный лимит источника: $limit ресурсов. Уменьшите область.")
                                )
                            }
                        })
                        region.setDownloadState(OfflineRegion.STATE_ACTIVE)
                        onProgress("Началась загрузка области: $name")
                    }

                    override fun onError(error: String) {
                        if (continuation.isActive) continuation.resumeWithException(
                            IllegalStateException(error)
                        )
                    }
                }
            )
        } catch (error: Exception) {
            if (continuation.isActive) continuation.resumeWithException(error)
        }
    }
}
