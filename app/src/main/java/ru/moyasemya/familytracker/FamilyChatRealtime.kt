package ru.moyasemya.familytracker

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Device-scoped Supabase Realtime Broadcast listener.
 * The private channel topic is bound to the installation key hash and membership.
 * REST remains the source for message payloads; periodic sync repairs missed events.
 */
internal class FamilyChatRealtime(
    private val backend: FamilyBackend,
    private val conversationId: String,
    private val onMessageChange: () -> Unit
) : AutoCloseable {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val stopped = AtomicBoolean(false)
    private val reconnectScheduled = AtomicBoolean(false)
    private val refs = AtomicLong(1L)
    private val refreshPending = AtomicBoolean(false)

    @Volatile private var socket: WebSocket? = null
    @Volatile private var heartbeat: ScheduledFuture<*>? = null
    @Volatile private var reconnectAttempt = 0

    fun connect() = scheduleConnect(0L)

    private fun scheduleRefresh() {
        if (stopped.get() || !refreshPending.compareAndSet(false, true)) return
        mainHandler.postDelayed({
            refreshPending.set(false)
            if (!stopped.get()) onMessageChange()
        }, 250L)
    }

    private fun scheduleConnect(delaySeconds: Long) {
        if (stopped.get() || !reconnectScheduled.compareAndSet(false, true)) return
        runCatching {
            scheduler.schedule({
                reconnectScheduled.set(false)
                if (!stopped.get()) openSocket()
            }, delaySeconds, TimeUnit.SECONDS)
        }.onFailure { reconnectScheduled.set(false) }
    }

    private fun openSocket() {
        val token = backend.realtimeAccessToken()
        if (token.isNullOrBlank()) {
            scheduleReconnect()
            return
        }
        val topic = runCatching { backend.realtimeChatTopic(conversationId) }.getOrElse {
            scheduleReconnect()
            return
        }

        val httpUrl = SupabaseConfig.URL.toHttpUrl().newBuilder()
            .addPathSegments("realtime/v1/websocket")
            .addQueryParameter("apikey", SupabaseConfig.PUBLISHABLE_KEY)
            .addQueryParameter("vsn", "1.0.0")
            .build()
        val webSocketUrl = httpUrl.toString().replaceFirst("https://", "wss://")

        socket = client.newWebSocket(
            Request.Builder().url(webSocketUrl).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                    if (stopped.get()) {
                        webSocket.close(1000, "chat stopped")
                        return
                    }
                    val config = JSONObject()
                        .put("private", true)
                        .put("broadcast", JSONObject().put("ack", false).put("self", false))
                        .put("presence", JSONObject().put("key", ""))
                    val joined = webSocket.send(
                        JSONObject()
                            .put("topic", "realtime:$topic")
                            .put("event", "phx_join")
                            .put(
                                "payload",
                                JSONObject().put("config", config).put("access_token", token)
                            )
                            .put("ref", refs.getAndIncrement().toString())
                            .toString()
                    )
                    if (!joined) {
                        webSocket.close(1011, "chat join could not be sent")
                        scheduleReconnect()
                        return
                    }
                    heartbeat?.cancel(false)
                    heartbeat = scheduler.scheduleAtFixedRate({
                        if (!stopped.get()) {
                            val sent = webSocket.send(
                                JSONObject()
                                    .put("topic", "phoenix")
                                    .put("event", "heartbeat")
                                    .put("payload", JSONObject())
                                    .put("ref", refs.getAndIncrement().toString())
                                    .toString()
                            )
                            if (!sent) scheduleReconnect()
                        }
                    }, 25L, 25L, TimeUnit.SECONDS)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val envelope = JSONObject(text)
                        when (envelope.optString("event")) {
                            "broadcast" -> {
                                val payload = envelope.optJSONObject("payload")
                                if (payload?.optString("event") == "message_changed") {
                                    scheduleRefresh()
                                }
                            }
                            "phx_error", "phx_close" -> {
                                heartbeat?.cancel(false)
                                webSocket.close(1011, "chat channel error")
                                scheduleReconnect()
                            }
                            "phx_reply" -> {
                                val payload = envelope.optJSONObject("payload") ?: return
                                when (payload.optString("status")) {
                                    "ok" -> {
                                        reconnectAttempt = 0
                                        scheduleRefresh()
                                    }
                                    "error" -> {
                                        heartbeat?.cancel(false)
                                        webSocket.close(1011, "chat join rejected")
                                        scheduleReconnect()
                                    }
                                }
                            }
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) = Unit

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    heartbeat?.cancel(false)
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    heartbeat?.cancel(false)
                    if (!stopped.get()) scheduleReconnect()
                }

                override fun onFailure(
                    webSocket: WebSocket,
                    t: Throwable,
                    response: okhttp3.Response?
                ) {
                    heartbeat?.cancel(false)
                    if (!stopped.get()) scheduleReconnect()
                }
            }
        )
    }

    private fun scheduleReconnect() {
        if (stopped.get()) return
        reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(6)
        val delaySeconds = (1L shl (reconnectAttempt - 1)).coerceAtMost(60L)
        scheduleConnect(delaySeconds)
    }

    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        heartbeat?.cancel(true)
        socket?.close(1000, "chat stopped")
        socket = null
        scheduler.shutdownNow()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}
