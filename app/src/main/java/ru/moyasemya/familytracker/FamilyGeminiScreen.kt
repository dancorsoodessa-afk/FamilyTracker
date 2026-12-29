package ru.moyasemya.familytracker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlinx.coroutines.launch

private data class GeminiLine(val question: String, val answer: String? = null, val error: String? = null)

@Composable
fun FamilyGeminiScreen(backend: FamilyBackend, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val conversation = remember { mutableStateListOf<GeminiLine>() }
    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var connectionState by remember { mutableStateOf("Подключение не проверено") }
    var checkingConnection by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("family_preferences", 0) }
    val voiceEnabled = remember { preferences.getBoolean("gemini_voice", true) }
    val languageCode = remember {
        FamilyLanguage.codeFor(preferences.getString("interface_language", "Русский (основной)") ?: "Русский (основной)")
    }
    var speechEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var speechReady by remember { mutableStateOf(false) }
    var lastSpokenConversationSize by remember { mutableIntStateOf(0) }

    DisposableEffect(context) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val selectedLocale = Locale.forLanguageTag(languageCode)
                val languageResult = engine.setLanguage(selectedLocale)
                if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                    languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.language = Locale("ru")
                }
                speechReady = true
            }
        }
        speechEngine = engine
        onDispose {
            speechReady = false
            speechEngine = null
            engine.stop()
            engine.shutdown()
        }
    }

    LaunchedEffect(busy, conversation.size, speechReady, voiceEnabled) {
        val answer = conversation.lastOrNull()?.answer
        if (!busy && voiceEnabled && speechReady && !answer.isNullOrBlank() &&
            lastSpokenConversationSize != conversation.size) {
            speechEngine?.speak(
                answer,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "gemini-answer-${conversation.size}"
            )
            lastSpokenConversationSize = conversation.size
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = tr("Назад")) }
            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(tr("ИИ-помощник Gemini"), fontWeight = FontWeight.Bold)
                Text(tr("Защищённое серверное подключение"), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Default.Lock, contentDescription = tr("Защищённое подключение"),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                connectionState,
                color = if (connectionState == "Gemini подключён") MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall
            )
            TextButton(
                enabled = !checkingConnection,
                onClick = {
                    checkingConnection = true
                    connectionState = "Проверяем соединение…"
                    scope.launch {
                        runCatching { backend.askGemini("Ответь одним словом: ГОТОВО", languageCode) }
                            .onSuccess { connectionState = "Gemini подключён" }
                            .onFailure { failure ->
                                connectionState = failure.message?.take(100) ?: "Подключение не удалось"
                            }
                        checkingConnection = false
                    }
                }
            ) {
                Text(tr(if (checkingConnection) "Проверка…" else "Проверить подключение"))
            }
        }

        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("Конфиденциальность"), fontWeight = FontWeight.Bold)
                Text(
                    "Gemini получает только текст вопроса, который вы отправили. Личные чаты и координаты семьи автоматически не передаются.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth().weight(1f),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            if (conversation.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(22.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(tr("Чем помочь вашей семье?"), style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(tr("Задайте вопрос текстом. Ответ придёт от Gemini через защищённый сервер."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(conversation) { line ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Text(line.question, Modifier.fillMaxWidth().padding(12.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        if (line.answer != null) {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                                Text(line.answer, Modifier.fillMaxWidth().padding(12.dp))
                            }
                        }
                        if (line.error != null) {
                            Text(line.error, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (busy) item {
                        DoveFlightIndicator(
                            label = "Gemini готовит ответ…",
                            statusColor = MaterialTheme.colorScheme.primary,
                            isFlying = true,
                            repeatWhileFlying = true
                        )
                    }
                }
            }
        }

        if (error != null) Text(tr(error!!), color = MaterialTheme.colorScheme.error)
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it.take(4000); error = null },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(tr("Спросите Gemini…")) },
            trailingIcon = {
                IconButton(
                    enabled = !busy && prompt.isNotBlank(),
                    onClick = {
                        val question = prompt.trim()
                        prompt = ""
                        conversation.add(GeminiLine(question))
                        busy = true
                        error = null
                        scope.launch {
                            runCatching { backend.askGemini(question, languageCode) }
                                .onSuccess { answer ->
                                    val last = conversation.lastIndex
                                    if (last >= 0) conversation[last] = GeminiLine(question, answer = answer)
                                }
                                .onFailure { failure ->
                                    val message = failure.message ?: "Не удалось получить ответ"
                                    val last = conversation.lastIndex
                                    if (last >= 0) conversation[last] = GeminiLine(question, error = message)
                                    error = message
                                }
                            busy = false
                        }
                    }
                ) { Icon(Icons.Default.Send, contentDescription = tr("Отправить вопрос")) }
            },
            maxLines = 4
        )
        Button(
            onClick = {
                val question = prompt.trim()
                if (question.isNotEmpty() && !busy) {
                    prompt = ""
                    conversation.add(GeminiLine(question))
                    busy = true
                    error = null
                    scope.launch {
                        runCatching { backend.askGemini(question) }
                            .onSuccess { answer ->
                                val last = conversation.lastIndex
                                if (last >= 0) conversation[last] = GeminiLine(question, answer = answer)
                            }
                            .onFailure { failure ->
                                val message = failure.message ?: "Не удалось получить ответ"
                                val last = conversation.lastIndex
                                if (last >= 0) conversation[last] = GeminiLine(question, error = message)
                                error = message
                            }
                        busy = false
                    }
                }
            },
            enabled = !busy && prompt.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            shape = CircleShape
        ) { Text(tr(if (busy) "Ожидайте ответ…" else "Отправить")) }
    }
}
