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
 * User-triggered offline download of the Odesa map.
 * The selected area and zoom range stay below OpenFreeMap's 3,000-tile limit.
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
                        .header("User-Agent", "FamilyTracker-Android/0.2 (offline map)")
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
            var createdRegion: OfflineRegion? = null
            var finishing = false
            var failed = false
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
                                    if (status.completedResourceSize > MAX_BYTES && !failed && !finishing) {
                                        failed = true
                                        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                        if (continuation.isActive) {
                                            continuation.resumeWithException(
                                                IllegalStateException("Карта превысила лимит 50 МБ. Уменьшите область загрузки.")
                                            )
                                        }
                                        return
                                    }
                                    if (status.isComplete && !finishing && !failed) {
                                        finishing = true
                                        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                        onProgress("Новая карта загружена. Заменяем предыдущую…")
                                        removePreviousOdesaRegions(manager, region.id) { deleteError ->
                                            if (!continuation.isActive) return@removePreviousOdesaRegions
                                            if (deleteError == null) continuation.resume(Unit)
                                            else continuation.resumeWithException(
                                                IllegalStateException("Карта загружена, но старую версию удалить не удалось: $deleteError")
                                            )
                                        }
                                    }
                                }

                                override fun onError(error: OfflineRegionError) {
                                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                    if (continuation.isActive && !failed && !finishing) {
                                        failed = true
                                        continuation.resumeWithException(
                                            IllegalStateException("Не удалось загрузить карту: $error")
                                        )
                                    }
                                }

                                override fun mapboxTileCountLimitExceeded(limit: Long) {
                                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                    if (continuation.isActive && !failed && !finishing) {
                                        failed = true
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
    private fun removePreviousOdesaRegions(
        manager: OfflineManager,
        keepId: Long,
        onComplete: (String?) -> Unit
    ) {
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>) {
                val oldRegions = offlineRegions.filter { region ->
                    if (region.id == keepId) return@filter false
                    runCatching {
                        JSONObject(String(region.metadata)).optString("name") == REGION_NAME
                    }.getOrDefault(false)
                }
                if (oldRegions.isEmpty()) {
                    onComplete(null)
                    return
                }
                var remaining = oldRegions.size
                var firstError: String? = null
                oldRegions.forEach { old ->
                    old.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    old.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                        override fun onDelete() {
                            remaining--
                            if (remaining == 0) onComplete(firstError)
                        }
                        override fun onError(error: String) {
                            if (firstError == null) firstError = error
                            remaining--
                            if (remaining == 0) onComplete(firstError)
                        }
                    })
                }
            }
            override fun onError(error: String) = onComplete(error)
        })
    }

}
