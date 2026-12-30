package ru.moyasemya.familytracker

import android.content.Context
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Downloads the approved Odesa map area into MapLibre's persistent offline store.
 * The region is intentionally bounded to avoid an unbounded tile download.
 */
object OfflineMapManager {
    const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
    private const val MAX_TILES = 3000L
    private const val MAX_BYTES = 50L * 1024L * 1024L
    private const val REGION_NAME = "familytracker-odesa"

    @Volatile private var configured = false

    private fun configureRequests() {
        if (configured) return
        synchronized(this) {
            if (configured) return
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("User-Agent", "FamilyTracker-Android/0.9 (offline map)")
                        .build()
                    chain.proceed(request)
                }
                .build()
            HttpRequestUtil.setOkHttpClient(client)
            configured = true
        }
    }

    suspend fun downloadOdesa(context: Context, onProgress: (String) -> Unit) =
        suspendCancellableCoroutine<Unit> { continuation ->
            val preferences = context.getSharedPreferences("offline_maps", Context.MODE_PRIVATE)
            if (preferences.getBoolean("odesa_downloaded", false)) {
                onProgress("Карта Одессы уже сохранена на этом телефоне.")
                continuation.resume(Unit)
                return@suspendCancellableCoroutine
            }
            var createdRegion: OfflineRegion? = null
            continuation.invokeOnCancellation {
                createdRegion?.setDownloadState(OfflineRegion.STATE_INACTIVE)
            }
            try {
                configureRequests()
                val manager = OfflineManager.getInstance(context.applicationContext)
                manager.setOfflineMapboxTileCountLimit(MAX_TILES)
                val bounds = LatLngBounds.from(46.70, 30.95, 46.30, 30.50)
                val definition = OfflineTilePyramidRegionDefinition(
                    STYLE_URL,
                    bounds,
                    8.0,
                    14.0,
                    context.resources.displayMetrics.density
                )
                val metadata = JSONObject().put("name", REGION_NAME).toString().toByteArray()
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
                                        if (continuation.isActive) {
                                            continuation.resumeWithException(
                                                IllegalStateException("Карта превысила лимит 50 МБ. Уменьшите область загрузки.")
                                            )
                                        }
                                        return
                                    }
                                    if (status.isComplete) {
                                        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                        preferences.edit().putBoolean("odesa_downloaded", true).apply()
                                        if (continuation.isActive) continuation.resume(Unit)
                                    }
                                }

                                override fun onError(error: OfflineRegionError) {
                                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(
                                            IllegalStateException("Не удалось загрузить карту: $error")
                                        )
                                    }
                                }

                                override fun mapboxTileCountLimitExceeded(limit: Long) {
                                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(
                                            IllegalStateException("Превышен лимит загрузки карты: $limit плиток")
                                        )
                                    }
                                }
                            })
                            region.setDownloadState(OfflineRegion.STATE_ACTIVE)
                            onProgress("Началась загрузка карты Одессы…")
                        }

                        override fun onError(error: String) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(IllegalStateException(error))
                            }
                        }
                    }
                )
            } catch (error: Exception) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }
}
