package ru.moyasemya.familytracker

import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.location.Location
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.json.JSONArray
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.Marker
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.util.Locale

private enum class FamilyRouteMode(val title: String, val profile: String) {
    CAR("Автомобиль", "car"),
    FOOT("Пешком", "foot"),
    BIKE("Велосипед", "bike"),
    TRANSIT("Общественный транспорт", "transit")
}

private data class FamilyRouteStep(val instruction: String, val distanceMeters: Double)
private data class FamilyRouteResult(
    val points: List<LatLng>,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val steps: List<FamilyRouteStep>
)

private object FamilyRouteService {
    private var lastNominatimRequestAt = 0L

    @Synchronized
    private fun waitForNominatimSlot() {
        val now = System.currentTimeMillis()
        val waitMs = 1100L - (now - lastNominatimRequestAt)
        if (waitMs > 0) Thread.sleep(waitMs)
        lastNominatimRequestAt = System.currentTimeMillis()
    }

    private fun getJson(url: String): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("User-Agent", "FamilyTracker/0.6.0 (Android)")
            setRequestProperty("Accept-Language", "ru")
        }
        try {
            if (connection.responseCode !in 200..299) error("Сервис маршрутов ответил: HTTP ${connection.responseCode}")
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun getArray(url: String): org.json.JSONArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("User-Agent", "FamilyTracker/0.6.0 (Android)")
            setRequestProperty("Accept-Language", "ru")
        }
        try {
            if (connection.responseCode !in 200..299) error("Поиск адреса ответил: HTTP ${connection.responseCode}")
            return org.json.JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    suspend fun suggestions(query: String, city: String): List<String> = withContext(Dispatchers.IO) {
        if (query.trim().length < 3 || city.trim().length < 2) return@withContext emptyList()
        val scopedQuery = URLEncoder.encode("${query.trim()}, ${city.trim()}", "UTF-8")
        waitForNominatimSlot()
        val rows = getArray("https://nominatim.openstreetmap.org/search?q=$scopedQuery&format=jsonv2&addressdetails=1&limit=5")
        (0 until rows.length()).mapNotNull { index ->
            rows.optJSONObject(index)?.optString("display_name")?.takeIf { it.isNotBlank() }
        }.distinct()
    }

    suspend fun calculate(from: String, to: String, mode: FamilyRouteMode, city: String): FamilyRouteResult =
        withContext(Dispatchers.IO) {
            require(city.trim().length >= 2) { "Укажите город, чтобы не искать одноимённую улицу в другой стране." }
            val origin = geocode(from, city)
            val destination = geocode(to, city)
            val coordinates = "${origin.first},${origin.second};${destination.first},${destination.second}"
            val url = "https://routing.openstreetmap.de/routed-${mode.profile}/route/v1/driving/$coordinates?overview=full&geometries=geojson&steps=true"
            val root = getJson(url)
            if (root.optString("code") != "Ok") error("Маршрут не найден. Проверьте адреса или выберите другой способ передвижения.")
            val route = root.optJSONArray("routes")?.optJSONObject(0) ?: error("Сервис не вернул маршрут")
            val geometry = route.optJSONObject("geometry")?.optJSONArray("coordinates") ?: error("Нет линии маршрута")
            val points = (0 until geometry.length()).mapNotNull { index ->
                geometry.optJSONArray(index)?.let { pair ->
                    if (pair.length() < 2) null else LatLng(pair.optDouble(1), pair.optDouble(0))
                }
            }
            val steps = mutableListOf<FamilyRouteStep>()
            val legs = route.optJSONArray("legs")
            if (legs != null) for (legIndex in 0 until legs.length()) {
                val leg = legs.optJSONObject(legIndex) ?: continue
                val rows = leg.optJSONArray("steps") ?: continue
                for (stepIndex in 0 until rows.length()) {
                    val step = rows.optJSONObject(stepIndex) ?: continue
                    val maneuver = step.optJSONObject("maneuver")
                    val type = maneuver?.optString("type").orEmpty()
                    val modifier = maneuver?.optString("modifier").orEmpty()
                    val street = step.optString("name").ifBlank { "дорога без названия" }
                    val action = when (type) {
                        "depart" -> "Начните движение"
                        "arrive" -> "Вы прибыли в пункт назначения"
                        "turn" -> "Поверните ${modifier.ifBlank { "по маршруту" }}"
                        "roundabout", "rotary" -> "На круговом движении продолжайте по маршруту"
                        "merge" -> "Перестройтесь"
                        "on ramp" -> "Выезжайте на съезд"
                        "off ramp" -> "Съезжайте с дороги"
                        "fork" -> "Выберите ответвление ${modifier}"
                        "end of road" -> "В конце дороги поверните ${modifier}"
                        else -> "Продолжайте движение"
                    }
                    steps += FamilyRouteStep("$action: $street", step.optDouble("distance"))
                }
            }
            if (points.size < 2) error("Маршрут получен без координат линии")
            FamilyRouteResult(points, route.optDouble("distance"), route.optDouble("duration"), steps)
        }

    private fun geocode(query: String, city: String): Pair<Double, Double> {
        val coordinateParts = query.trim().split(Regex("[,;\\s]+"))
        if (coordinateParts.size == 2) {
            val latitude = coordinateParts[0].toDoubleOrNull()
            val longitude = coordinateParts[1].toDoubleOrNull()
            if (latitude != null && longitude != null &&
                latitude in -90.0..90.0 && longitude in -180.0..180.0
            ) return longitude to latitude
        }
        require(query.trim().length >= 3) { "Введите полный адрес или название места" }
        val scopedQuery = "${query.trim()}, ${city.trim()}"
        val encoded = URLEncoder.encode(scopedQuery, "UTF-8")
        waitForNominatimSlot()
        val rows = getArray("https://nominatim.openstreetmap.org/search?q=$encoded&format=jsonv2&addressdetails=1&limit=5")
        val candidates = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
        val cityName = city.substringBefore(",").trim()
        val first = candidates.firstOrNull { candidate ->
            candidate.optString("display_name").contains(cityName, ignoreCase = true)
        } ?: error("Не удалось подтвердить адрес «$query» в выбранном городе «$city». Выберите улицу из подсказок или проверьте город.")
        val lat = first.optString("lat").toDoubleOrNull()
            ?: error("Не удалось определить широту: $query")
        val lon = first.optString("lon").toDoubleOrNull()
            ?: error("Не удалось определить долготу: $query")
        return lon to lat
    }
}

@Composable
fun RoutePlannerScreen(modifier: Modifier, locationGranted: Boolean, backend: FamilyBackend, familyId: String?, onBack: () -> Unit) {
    var origin by remember { mutableStateOf("") }
    var destination by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("Одесса, Украина") }
    var downloadedAreas by remember { mutableStateOf(emptyList<DownloadedMapArea>()) }
    var areaMenuExpanded by remember { mutableStateOf(false) }
    var originSuggestions by remember { mutableStateOf(emptyList<String>()) }
    var destinationSuggestions by remember { mutableStateOf(emptyList<String>()) }
    var mode by remember { mutableStateOf(FamilyRouteMode.CAR) }
    var result by remember { mutableStateOf<FamilyRouteResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var locationLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var navigationActive by remember { mutableStateOf(false) }
    var currentStepIndex by remember { mutableStateOf(0) }
    var distanceToNextStep by remember { mutableStateOf(0.0) }
    var currentPosition by remember { mutableStateOf<LatLng?>(null) }
    var navigationStatus by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        downloadedAreas = runCatching { OfflineMapManager.listAreas(context) }.getOrDefault(emptyList())
        val selectedArea = downloadedAreas.firstOrNull { it.name.contains("Одес", ignoreCase = true) }
            ?: downloadedAreas.firstOrNull()
        if (selectedArea != null) {
            city = if (selectedArea.name.contains("Одес", ignoreCase = true)) {
                "Одесса, Украина"
            } else {
                "${selectedArea.name}, Украина"
            }
        }
    }

    LaunchedEffect(origin, city) {
        originSuggestions = emptyList()
        if (origin.trim().length >= 3) {
            delay(400)
            originSuggestions = runCatching { FamilyRouteService.suggestions(origin, city) }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(destination, city) {
        destinationSuggestions = emptyList()
        if (destination.trim().length >= 3) {
            delay(400)
            destinationSuggestions = runCatching { FamilyRouteService.suggestions(destination, city) }.getOrDefault(emptyList())
        }
    }

    LaunchedEffect(navigationActive, result) {
        val route = result ?: return@LaunchedEffect
        if (!navigationActive) return@LaunchedEffect
        val fused = LocationServices.getFusedLocationProviderClient(context)
        val cumulativeDistances = DoubleArray(route.points.size)
        for (index in 1 until route.points.size) {
            cumulativeDistances[index] = cumulativeDistances[index - 1] +
                routeDistanceMeters(route.points[index - 1], route.points[index])
        }
        val stepEnds = mutableListOf<Double>()
        var stepDistance = 0.0
        route.steps.forEach { step ->
            stepDistance += step.distanceMeters
            stepEnds += stepDistance
        }
        var lastAnnouncedStep = -1
        navigationStatus = "Навигация активна"
        while (navigationActive) {
            val location = runCatching {
                fused.getCurrentLocation(
                    Priority.PRIORITY_HIGH_ACCURACY,
                    CancellationTokenSource().token
                ).await()
            }.getOrNull()
            if (location != null) {
                val point = LatLng(location.latitude, location.longitude)
                currentPosition = point
                var nearestIndex = 0
                var nearestDistance = Double.MAX_VALUE
                route.points.forEachIndexed { index, routePoint ->
                    val distance = routeDistanceMeters(point, routePoint)
                    if (distance < nearestDistance) {
                        nearestDistance = distance
                        nearestIndex = index
                    }
                }
                val travelled = cumulativeDistances[nearestIndex]
                val nextStep = stepEnds.indexOfFirst { it >= travelled }
                    .let { if (it < 0) (route.steps.lastIndex).coerceAtLeast(0) else it }
                currentStepIndex = nextStep
                distanceToNextStep = ((stepEnds.getOrNull(nextStep) ?: route.distanceMeters) - travelled)
                    .coerceAtLeast(0.0)
                if (nextStep != lastAnnouncedStep) {
                    lastAnnouncedStep = nextStep
                }
                if (routeDistanceMeters(point, route.points.last()) < 35.0) {
                    navigationActive = false
                    navigationStatus = "Вы прибыли в пункт назначения"
                    break
                }
                navigationStatus = if (nearestDistance > 120.0) {
                    "Вы отклонились от линии маршрута"
                } else "Навигация активна"
            } else {
                navigationStatus = "Ожидаем GPS…"
            }
            delay(5000)
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Маршрут А–Б", style = MaterialTheme.typography.headlineMedium)
        Text(
            when {
                familyId == null -> "Сначала подключите телефон к семье."
                backend.isSharingEnabled() -> "Ваш маршрут виден участникам семьи на карте."
                else -> "Чтобы семья видела маршрут и ваше движение по нему, включите передачу геопозиции во вкладке «Семья»."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        if (familyId != null && backend.isSharingEnabled()) {
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        runCatching { backend.deleteFamilyRoute() }
                            .onSuccess { error = "Ваш маршрут скрыт от остальных участников семьи." }
                            .onFailure { error = "Не удалось скрыть маршрут: ${it.message}" }
                    }
                }
            ) { Text("Скрыть мой маршрут от семьи") }
        }
        OutlinedTextField(
            value = city,
            onValueChange = { city = it.take(100) },
            label = { Text("Город / область загруженной карты") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        if (downloadedAreas.isNotEmpty()) {
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { areaMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Выбрать загруженную карту")
                }
                DropdownMenu(expanded = areaMenuExpanded, onDismissRequest = { areaMenuExpanded = false }) {
                    downloadedAreas.forEach { area ->
                        DropdownMenuItem(
                            text = { Text(area.name) },
                            onClick = {
                                city = if (area.name.contains("Одес", ignoreCase = true)) {
                                    "Одесса, Украина"
                                } else {
                                    "${area.name}, Украина"
                                }
                                areaMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = origin,
                onValueChange = { origin = it },
                label = { Text("Откуда — улица и номер дома") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            DropdownMenu(
                expanded = originSuggestions.isNotEmpty(),
                onDismissRequest = { originSuggestions = emptyList() }
            ) {
                originSuggestions.forEach { suggestion ->
                    DropdownMenuItem(
                        text = { Text(suggestion, maxLines = 2) },
                        onClick = { origin = suggestion; originSuggestions = emptyList() }
                    )
                }
            }
        }
        OutlinedButton(
            enabled = locationGranted && !locationLoading && !loading,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                locationLoading = true
                val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (!hasPermission) {
                    error = "Разрешите доступ к геопозиции, чтобы начать маршрут от текущего места."
                    locationLoading = false
                } else {
                    LocationServices.getFusedLocationProviderClient(context)
                        .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token)
                        .addOnSuccessListener { location ->
                            if (location != null) {
                                origin = "${location.latitude}, ${location.longitude}"
                                error = null
                            } else {
                                error = "Не удалось получить текущую геопозицию. Проверьте GPS."
                            }
                            locationLoading = false
                        }
                        .addOnFailureListener {
                            error = it.message ?: "Не удалось получить геопозицию."
                            locationLoading = false
                        }
                }
            }
        ) { Text(if (locationLoading) "Определяем местоположение…" else "Начать от моего местоположения") }
        Box(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = destination,
                onValueChange = { destination = it },
                label = { Text("Куда — улица и номер дома") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            DropdownMenu(
                expanded = destinationSuggestions.isNotEmpty(),
                onDismissRequest = { destinationSuggestions = emptyList() }
            ) {
                destinationSuggestions.forEach { suggestion ->
                    DropdownMenuItem(
                        text = { Text(suggestion, maxLines = 2) },
                        onClick = { destination = suggestion; destinationSuggestions = emptyList() }
                    )
                }
            }
        }
        Text("Способ передвижения", style = MaterialTheme.typography.titleSmall)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FamilyRouteMode.entries.forEach { option ->
                val selected = mode == option
                val icon = when (option) {
                    FamilyRouteMode.CAR -> Icons.Default.DirectionsCar
                    FamilyRouteMode.FOOT -> Icons.Default.DirectionsWalk
                    FamilyRouteMode.BIKE -> Icons.Default.DirectionsBike
                    FamilyRouteMode.TRANSIT -> Icons.Default.DirectionsTransit
                }
                Surface(
                    onClick = { mode = option },
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            icon,
                            contentDescription = option.title,
                            tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        Button(
            enabled = !loading && origin.isNotBlank() && destination.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                error = null
                result = null
                if (mode == FamilyRouteMode.TRANSIT) {
                    runCatching {
                        val uri = Uri.Builder()
                            .scheme("https")
                            .authority("www.google.com")
                            .appendPath("maps")
                            .appendPath("dir")
                            .appendQueryParameter("api", "1")
                            .appendQueryParameter("origin", origin.trim())
                            .appendQueryParameter("destination", destination.trim())
                            .appendQueryParameter("travelmode", "transit")
                            .build()
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    }.onFailure { error = it.message ?: "Не удалось открыть общественный транспорт" }
                } else {
                    loading = true
                    scope.launch {
                    runCatching { FamilyRouteService.calculate(origin, destination, mode, city) }
                        .onSuccess { route ->
                            result = route
                            if (familyId != null && backend.isSharingEnabled()) {
                                val shareablePoints = if (route.points.size <= 1500) {
                                    route.points
                                } else {
                                    List(1500) { index ->
                                        route.points[index * (route.points.size - 1) / 1499]
                                    }
                                }
                                val routePoints = JSONArray().apply {
                                    shareablePoints.forEach { point ->
                                        put(JSONObject()
                                            .put("latitude", point.latitude)
                                            .put("longitude", point.longitude))
                                    }
                                }
                                runCatching {
                                    backend.upsertFamilyRoute(
                                        origin, destination,
                                        route.points.first().latitude, route.points.first().longitude,
                                        route.points.last().latitude, route.points.last().longitude,
                                        mode.profile, routePoints
                                    )
                                }.onFailure {
                                    error = "Маршрут построен, но не передан семье: ${it.message ?: "ошибка связи"}"
                                }
                            } else if (familyId != null) {
                                error = "Маршрут построен только на этом телефоне. Включите передачу геопозиции, чтобы семья видела маршрут."
                            }
                        }
                        .onFailure { error = it.message ?: "Не удалось построить маршрут" }
                    loading = false
                    }
                }
            }
        ) { Text(if (loading) "Строим маршрут…" else "Построить маршрут") }
        if (loading) CircularProgressIndicator()
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        result?.let { route ->
            Text(
                "${formatRouteDistance(route.distanceMeters)} · ${formatRouteDuration(route.durationSeconds)}",
                style = MaterialTheme.typography.titleMedium
            )
            if (!navigationActive && navigationStatus == null) {
                Button(
                    enabled = locationGranted,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        currentStepIndex = 0
                        distanceToNextStep = route.steps.firstOrNull()?.distanceMeters ?: 0.0
                        currentPosition = null
                        navigationStatus = "Подключаем GPS…"
                        navigationActive = true
                    }
                ) { Text("Начать навигацию") }
            }
            if (navigationActive || navigationStatus != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (navigationActive) "Через ${distanceToNextStep.toInt()} м"
                            else navigationStatus.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            route.steps.getOrNull(currentStepIndex)?.instruction ?: "Двигайтесь к пункту назначения",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        OutlinedButton(
                            onClick = {
                                navigationActive = false
                                navigationStatus = "Маршрут завершён"
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Завершить маршрут") }
                    }
                }
            }
            Text(
                "Линия маршрута отображается на главной семейной карте и синхронизируется для участников семьи.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "Маршрут строится по данным OpenStreetMap. Для построения нужен интернет; во время движения показываются только визуальные подсказки. Точность дорог зависит от данных карты.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun RouteMap(points: List<LatLng>, modifier: Modifier, currentPosition: LatLng?) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var mapView by remember { mutableStateOf<MapView?>(null) }
    var nativeMap by remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    var currentMarker by remember { mutableStateOf<Marker?>(null) }
    LaunchedEffect(points, nativeMap) {
        val map = nativeMap ?: return@LaunchedEffect
        map.clear()
        currentMarker = null
        map.addPolyline(PolylineOptions().addAll(points).color(AndroidColor.rgb(49, 94, 80)).width(6f))
        map.addMarker(MarkerOptions().position(points.first()).title("Начало маршрута"))
        map.addMarker(MarkerOptions().position(points.last()).title("Пункт назначения"))
        val middle = points[points.size / 2]
        map.cameraPosition = CameraPosition.Builder().target(middle).zoom(12.0).build()
    }
    LaunchedEffect(currentPosition, nativeMap) {
        val map = nativeMap ?: return@LaunchedEffect
        currentMarker?.let { map.removeMarker(it) }
        currentMarker = currentPosition?.let { point ->
            map.addMarker(MarkerOptions().position(point).title("Вы здесь"))
        }
        if (currentPosition != null) {
            map.cameraPosition = CameraPosition.Builder().target(currentPosition).zoom(15.0).build()
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            MapLibre.getInstance(ctx)
            MapView(ctx).apply {
                mapView = this
                onCreate(null)
                getMapAsync { map ->
                    map.setStyle("https://tiles.openfreemap.org/styles/liberty") {
                        nativeMap = map
                    }
                }
            }
        }
    )
    DisposableEffect(lifecycleOwner) {
        val view = mapView
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view?.onStart()
                Lifecycle.Event.ON_RESUME -> view?.onResume()
                Lifecycle.Event.ON_PAUSE -> view?.onPause()
                Lifecycle.Event.ON_STOP -> view?.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view?.onPause()
            view?.onStop()
            view?.onDestroy()
            mapView = null
            nativeMap = null
        }
    }
}

private fun routeDistanceMeters(first: LatLng, second: LatLng): Double {
    val results = FloatArray(1)
    Location.distanceBetween(first.latitude, first.longitude, second.latitude, second.longitude, results)
    return results[0].toDouble()
}

private fun formatRouteDistance(meters: Double): String =
    if (meters >= 1000.0) String.format(Locale.getDefault(), "%.1f км", meters / 1000.0)
    else "${meters.toInt()} м"

private fun formatRouteDuration(seconds: Double): String {
    val minutes = (seconds / 60.0).toInt()
    return if (minutes >= 60) "${minutes / 60} ч ${minutes % 60} мин" else "${minutes} мин"
}
