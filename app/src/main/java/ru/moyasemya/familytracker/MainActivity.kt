package ru.moyasemya.familytracker

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import androidx.core.content.ContextCompat

private val Cream = Color(0xFFF7F5EF)
private val Forest = Color(0xFF315E50)
private val Mint = Color(0xFFE2EEE7)
private val Ink = Color(0xFF26352F)
private val Muted = Color(0xFF7D8982)
private val Coral = Color(0xFFD98270)

class MainActivity : ComponentActivity() {
    private var locationGranted by mutableStateOf(false)
    private val locationPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        locationGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        locationGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Forest, background = Cream, surface = Color.White,
                onBackground = Ink, onSurface = Ink, secondary = Coral
            )) {
                FamilyHome(
                    locationGranted = locationGranted,
                    onEnableLocation = {
                        locationPermission.launch(arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ))
                    }
                )
            }
        }
    }
}

private data class FamilyMember(val name: String, val status: String, val initials: String, val tint: Color)

@Composable
private fun FamilyHome(locationGranted: Boolean, onEnableLocation: () -> Unit) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val members = listOf(
        FamilyMember("Вы", if (locationGranted) "Геопозиция доступна" else "Нужно разрешение", "ВЫ", Mint),
        FamilyMember("Анна", "Последнее обновление недавно", "А", Color(0xFFF4E6D9)),
        FamilyMember("Миша", "Ожидает подключения", "М", Color(0xFFE9E5F4))
    )

    Scaffold(
        containerColor = Cream,
        bottomBar = {
            NavigationBar(containerColor = Color.White, tonalElevation = 8.dp) {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Map, null) }, label = { Text("Карта") })
                NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Icon(Icons.Default.ChatBubbleOutline, null) }, label = { Text("Чаты") })
                NavigationBarItem(selected = selectedTab == 2, onClick = { selectedTab = 2 }, icon = { Icon(Icons.Default.PeopleAlt, null) }, label = { Text("Семья") })
                NavigationBarItem(selected = selectedTab == 3, onClick = { selectedTab = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Ещё") })
            }
        }
    ) { padding ->
        when (selectedTab) {
            0 -> MapScreen(members, locationGranted, onEnableLocation, Modifier.padding(padding))
            1 -> ChatScreen(Modifier.padding(padding))
            2 -> FamilyScreen(members, Modifier.padding(padding))
            else -> MoreScreen(Modifier.padding(padding))
        }
    }
}

@Composable
private fun MapScreen(members: List<FamilyMember>, locationGranted: Boolean, onEnableLocation: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Моя семья", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Ink)
                Text("Все рядом, даже на расстоянии", color = Muted, style = MaterialTheme.typography.bodyMedium)
            }
            Box(Modifier.size(46.dp).background(Mint, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.FamilyRestroom, null, tint = Forest)
            }
        }
        Spacer(Modifier.height(18.dp))
        Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFE5EDE7)), modifier = Modifier.fillMaxWidth().weight(1f)) {
            Box(Modifier.fillMaxSize().padding(18.dp)) {
                Column(Modifier.align(Alignment.TopStart)) {
                    Text("ОДЕССА", color = Forest, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                    Text("Карта семьи", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                MapLibreMap(Modifier.fillMaxSize())

                Row(Modifier.align(Alignment.BottomStart), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.MyLocation, null, tint = Forest, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(if (locationGranted) "Ожидаем координаты GPS" else "Геопозиция пока выключена", color = Ink, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ваша семья", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${members.size} участника", color = Muted, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            members.forEach { member ->
                Card(Modifier.weight(1f), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(42.dp).background(member.tint, CircleShape), contentAlignment = Alignment.Center) {
                            Text(member.initials, color = Forest, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(member.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        if (!locationGranted) {
            Spacer(Modifier.height(12.dp))
            Button(onClick = onEnableLocation, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Icon(Icons.Default.LocationOn, null)
                Spacer(Modifier.width(8.dp))
                Text("Разрешить геопозицию")
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}


@Composable
private fun MapLibreMap(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val styleUrl = "https://tiles.openfreemap.org/styles/liberty"
    val mapViewHolder = remember { mutableStateOf<MapView?>(null) }

    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            MapLibre.getInstance(viewContext)
            MapView(viewContext).apply {
                mapViewHolder.value = this
                onCreate(null)
                getMapAsync { map ->
                    map.setStyle(styleUrl) {
                        map.cameraPosition = CameraPosition.Builder()
                            .target(LatLng(46.4825, 30.7233))
                            .zoom(12.0)
                            .build()
                    }
                }
            }
        }
    ) { }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            mapViewHolder.value?.let { map ->
                when (event) {
                    Lifecycle.Event.ON_START -> map.onStart()
                    Lifecycle.Event.ON_RESUME -> map.onResume()
                    Lifecycle.Event.ON_PAUSE -> map.onPause()
                    Lifecycle.Event.ON_STOP -> map.onStop()
                    else -> Unit
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapViewHolder.value?.let { map ->
                map.onPause()
                map.onStop()
                map.onDestroy()
            }
            mapViewHolder.value = null
        }
    }
}

@Composable
private fun ChatScreen(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(20.dp)) {
        Text("Сообщения", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Общайтесь всей семьёй", color = Muted)
        Spacer(Modifier.height(22.dp))
        Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(Mint, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Default.Forum, null, tint = Forest) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Семейный чат", fontWeight = FontWeight.Bold)
                    Text("Здесь появятся ваши сообщения", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                Icon(Icons.Default.ChevronRight, null, tint = Muted)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Личные переписки появятся после приглашения участников.", color = Muted)
    }
}

@Composable
private fun FamilyScreen(members: List<FamilyMember>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(20.dp)) {
        Text("Участники семьи", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Приглашайте близких и управляйте доступом", color = Muted)
        Spacer(Modifier.height(18.dp))
        members.forEach { member ->
            Card(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).background(member.tint, CircleShape), contentAlignment = Alignment.Center) { Text(member.initials, color = Forest, fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(member.name, fontWeight = FontWeight.SemiBold)
                        Text(member.status, color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Default.Circle, null, tint = if (member.name == "Вы") Forest else Color.LightGray, modifier = Modifier.size(10.dp))
                }
            }
        }
        OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Icon(Icons.Default.PersonAddAlt1, null)
            Spacer(Modifier.width(8.dp))
            Text("Пригласить участника")
        }
    }
}

@Composable
private fun MoreScreen(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(20.dp)) {
        Text("Настройки", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(18.dp))
        listOf("Уведомления", "Зоны безопасности", "Конфиденциальность", "Помощь и поддержка").forEach { item ->
            Card(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(item, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    Icon(Icons.Default.ChevronRight, null, tint = Muted)
                }
            }
        }
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Mint)) {
            Text("Геопозиция доступна только участникам, которые сами включили её передачу.", Modifier.padding(16.dp), color = Forest)
        }
    }
}
