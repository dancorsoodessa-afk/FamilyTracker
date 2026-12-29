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

data class UkraineMapArea(val id: String, val name: String, val geocodeQuery: String)
data class DownloadedMapArea(val regionId: Long, val areaId: String?, val name: String, val createdAt: Long)

object OfflineMapManager {
    const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
    private const val MAX_TILES = 20000L
    private const val MAX_BYTES = 250L * 1024L * 1024L
    private const val MIN_ZOOM = 7.0
    private const val MAX_ZOOM = 13.0

    val ukraineAreas = listOf(
        UkraineMapArea("vinnytsia", "Винницкая область", "Vinnytsia Oblast, Ukraine"),
        UkraineMapArea("volyn", "Волынская область", "Volyn Oblast, Ukraine"),
        UkraineMapArea("dnipropetrovsk", "Днепропетровская область", "Dnipropetrovsk Oblast, Ukraine"),
        UkraineMapArea("donetsk", "Донецкая область", "Donetsk Oblast, Ukraine"),
        UkraineMapArea("zhytomyr", "Житомирская область", "Zhytomyr Oblast, Ukraine"),
        UkraineMapArea("zakarpattia", "Закарпатская область", "Zakarpattia Oblast, Ukraine"),
        UkraineMapArea("zaporizhzhia", "Запорожская область", "Zaporizhzhia Oblast, Ukraine"),
        UkraineMapArea("ivano-frankivsk", "Ивано-Франковская область", "Ivano-Frankivsk Oblast, Ukraine"),
        UkraineMapArea("kyiv-oblast", "Киевская область", "Kyiv Oblast, Ukraine"),
        UkraineMapArea("kirovohrad", "Кировоградская область", "Kirovohrad Oblast, Ukraine"),
        UkraineMapArea("luhansk", "Луганская область", "Luhansk Oblast, Ukraine"),
        UkraineMapArea("lviv", "Львовская область", "Lviv Oblast, Ukraine"),
        UkraineMapArea("mykolaiv", "Николаевская область", "Mykolaiv Oblast, Ukraine"),
        UkraineMapArea("odesa", "Одесская область", "Odesa Oblast, Ukraine"),
        UkraineMapArea("poltava", "Полтавская область", "Poltava Oblast, Ukraine"),
        UkraineMapArea("rivne", "Ровненская область", "Rivne Oblast, Ukraine"),
        UkraineMapArea("sumy", "Сумская область", "Sumy Oblast, Ukraine"),
        UkraineMapArea("ternopil", "Тернопольская область", "Ternopil Oblast, Ukraine"),
        UkraineMapArea("kharkiv", "Харьковская область", "Kharkiv Oblast, Ukraine"),
        UkraineMapArea("kherson", "Херсонская область", "Kherson Oblast, Ukraine"),
        UkraineMapArea("khmelnytskyi", "Хмельницкая область", "Khmelnytskyi Oblast, Ukraine"),
        UkraineMapArea("cherkasy", "Черкасская область", "Cherkasy Oblast, Ukraine"),
        UkraineMapArea("chernivtsi", "Черновицкая область", "Chernivtsi Oblast, Ukraine"),
        UkraineMapArea("chernihiv", "Черниговская область", "Chernihiv Oblast, Ukraine"),
        UkraineMapArea("kyiv-city", "Киев", "Kyiv, Ukraine"),
        UkraineMapArea("crimea", "Автономная Республика Крым", "Autonomous Republic of Crimea, Ukraine"),
        UkraineMapArea("sevastopol", "Севастополь", "Sevastopol, Ukraine")
    )

    @Volatile private var configured = false

    private fun configureRequests() {
        if (configured) return
        synchronized(this) {
            if (configured) return
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("User-Agent", "FamilyTracker-Android/1.0 (MapLibre offline regions)")
                            .build()
                    )
                }
                .build()
            HttpRequestUtil.setOkHttpClient(client)
            configured = true
        }
    }

    private fun manager(context: Context): OfflineManager {
        configureRequests()
        MapLibre.getInstance(context.applicationContext)
        return OfflineManager.getInstance(context.applicationContext)
    }

    suspend fun listAreas(context: Context): List<DownloadedMapArea> {
        return listRegions(manager(context)).map { region ->
            val metadata = runCatching {
                JSONObject(String(region.metadata, Charsets.UTF_8))
            }.getOrDefault(JSONObject())
            DownloadedMapArea(
                region.id,
                metadata.optString("area_id").takeIf { it.isNotBlank() && it != "null" },
                metadata.optString("name").ifBlank { "Сохранённая карта" },
                metadata.optLong("created_at")
            )
        }.sortedByDescending { it.createdAt }
    }

    suspend fun deleteArea(context: Context, regionId: Long) {
        val region = listRegions(manager(context)).firstOrNull { it.id == regionId } ?: return
        deleteRegion(region)
    }

    suspend fun downloadArea(
        context: Context,
        area: UkraineMapArea,
        onProgress: (String) -> Unit
    ) {
        val bounds = withContext(Dispatchers.IO) { geocodeBounds(area.geocodeQuery) }
        val newRegionId = downloadBounds(context, area, bounds, onProgress)
        // Keep the old map until the replacement has downloaded successfully.
        listRegions(manager(context))
            .filter { region ->
                region.id != newRegionId &&
                    runCatching {
                        JSONObject(String(region.metadata, Charsets.UTF_8)).optString("area_id") == area.id
                    }.getOrDefault(false)
            }
            .forEach { oldRegion -> deleteRegion(oldRegion) }
    }

    private suspend fun listRegions(offlineManager: OfflineManager): Array<OfflineRegion> =
        suspendCancellableCoroutine { continuation ->
            offlineManager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
                override fun onList(offlineRegions: Array<OfflineRegion>?) {
                    if (continuation.isActive) continuation.resume(offlineRegions ?: emptyArray())
                }

                override fun onError(error: String) {
                    if (continuation.isActive) continuation.resumeWithException(IllegalStateException(error))
                }
            })
        }

    private suspend fun deleteRegion(region: OfflineRegion) {
        suspendCancellableCoroutine<Unit> { continuation ->
            region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                override fun onDelete() {
                    if (continuation.isActive) continuation.resume(Unit)
                }

                override fun onError(error: String) {
                    if (continuation.isActive) continuation.resumeWithException(IllegalStateException(error))
                }
            })
        }
    }

    private fun geocodeBounds(query: String): LatLngBounds {
        Thread.sleep(1100)
        val encoded = URLEncoder.encode(query, "UTF-8")
        val connection = (URL(
            "https://nominatim.openstreetmap.org/search?q=$encoded&format=jsonv2&limit=1"
        ).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", "FamilyTracker-Android/1.0 (MapLibre offline regions)")
            setRequestProperty("Accept-Language", "ru")
        }
        try {
            if (connection.responseCode !in 200..299) error("Поиск области ответил: HTTP \${connection.responseCode}")
            val rows = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            val first = rows.optJSONObject(0) ?: error("Не удалось найти границы: $query")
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
        area: UkraineMapArea,
        bounds: LatLngBounds,
        onProgress: (String) -> Unit
    ): Long = suspendCancellableCoroutine { continuation ->
        var createdRegion: OfflineRegion? = null
        var finished = false
        continuation.invokeOnCancellation {
            createdRegion?.setDownloadState(OfflineRegion.STATE_INACTIVE)
        }
        try {
            val offlineManager = manager(context)
            offlineManager.setOfflineMapboxTileCountLimit(MAX_TILES)
            val definition = OfflineTilePyramidRegionDefinition(
                STYLE_URL, bounds, MIN_ZOOM, MAX_ZOOM,
                context.resources.displayMetrics.density
            )
            val metadata = JSONObject()
                .put("area_id", area.id)
                .put("name", area.name)
                .put("created_at", System.currentTimeMillis())
                .toString()
                .toByteArray(Charsets.UTF_8)
            offlineManager.createOfflineRegion(
                definition,
                metadata,
                object : OfflineManager.CreateOfflineRegionCallback {
                    override fun onCreate(region: OfflineRegion) {
                        createdRegion = region
                        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
                            override fun onStatusChanged(status: OfflineRegionStatus) {
                                onProgress("Загружено: \${status.completedResourceCount} из \${status.requiredResourceCount}")
                                if (status.completedResourceSize > MAX_BYTES && !finished) {
                                    finished = true
                                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                    region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                                        override fun onDelete() = Unit
                                        override fun onError(error: String) = Unit
                                    })
                                    if (continuation.isActive) continuation.resumeWithException(
                                        IllegalStateException("Карта превысила 250 МБ. Выберите меньшую область.")
                                    )
                                } else if (status.isComplete && !finished) {
                                    finished = true
                                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                    if (continuation.isActive) continuation.resume(region.id)
                                }
                            }

                            override fun onError(error: OfflineRegionError) {
                                if (finished) return
                                finished = true
                                region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                                    override fun onDelete() = Unit
                                    override fun onError(error: String) = Unit
                                })
                                if (continuation.isActive) continuation.resumeWithException(
                                    IllegalStateException("Не удалось загрузить карту: $error")
                                )
                            }

                            override fun mapboxTileCountLimitExceeded(limit: Long) {
                                if (finished) return
                                finished = true
                                region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                                    override fun onDelete() = Unit
                                    override fun onError(error: String) = Unit
                                })
                                if (continuation.isActive) continuation.resumeWithException(
                                    IllegalStateException("Превышен лимит загрузки $limit ресурсов. Попробуйте позже.")
                                )
                            }
                        })
                        region.setDownloadState(OfflineRegion.STATE_ACTIVE)
                        onProgress("Началась загрузка: \${area.name}")
                    }

                    override fun onError(error: String) {
                        if (!finished && continuation.isActive) {
                            finished = true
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
