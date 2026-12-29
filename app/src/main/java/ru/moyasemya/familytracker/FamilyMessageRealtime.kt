package ru.moyasemya.familytracker

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Receives family-scoped dove-flight inserts from the dedicated device table.
 * Reconnects with bounded exponential backoff while the map is active.
 */
internal class FamilyMessageRealtime(
    private val backend: FamilyBackend,
    private val familyId: String,
    private val onFlight: (JSONObject) -> Unit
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
    @Volatile private var socket: WebSocket? = null
    @Volatile private var heartbeat: ScheduledFuture<*>? = null
    @Volatile private var reconnectAttempt = 0

    fun connect() {
        scheduleConnect(0L)
    }

    private fun scheduleConnect(delaySeconds: Long) {
        if (stopped.get() || !reconnectScheduled.compareAndSet(false, true)) return
        scheduler.schedule({
            reconnectScheduled.set(false)
            if (!stopped.get()) openSocket()
        }, delaySeconds, TimeUnit.SECONDS)
    }

    private fun openSocket() {
        val token = backend.realtimeAccessToken()
        if (token.isNullOrBlank()) {
            scheduleReconnect()
            return
        }
        val httpUrl = okhttp3.HttpUrl.Builder()
            .scheme("wss")
            .host("cocldutmmbuqzlnffkjv.supabase.co")
            .addPathSegments("realtime/v1/websocket")
            .addQueryParameter("apikey", SupabaseConfig.PUBLISHABLE_KEY)
            .addQueryParameter("vsn", "1.0.0")
            .build()

        socket = client.newWebSocket(Request.Builder().url(httpUrl).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                    if (stopped.get()) {
                        webSocket.close(1000, "map stopped")
                        return
                    }
                    reconnectAttempt = 0
                    val changes = org.json.JSONArray().put(
                        JSONObject()
                            .put("event", "INSERT")
                            .put("schema", "public")
                            .put("table", "device_dove_flights")
                            .put("filter", "family_id=eq.$familyId")
                    )
                    val config = JSONObject()
                        .put("broadcast", JSONObject().put("ack", false).put("self", false))
                        .put("presence", JSONObject().put("key", ""))
                        .put("postgres_changes", changes)
                    webSocket.send(
                        JSONObject()
                            .put("topic", "realtime:family-dove-flights-$familyId")
                            .put("event", "phx_join")
                            .put("payload", JSONObject().put("config", config).put("access_token", token))
                            .put("ref", refs.getAndIncrement().toString())
                            .toString()
                    )
                    heartbeat?.cancel(false)
                    heartbeat = scheduler.scheduleAtFixedRate({
                        if (!stopped.get()) {
                            webSocket.send(
                                JSONObject()
                                    .put("topic", "phoenix")
                                    .put("event", "heartbeat")
                                    .put("payload", JSONObject())
                                    .put("ref", refs.getAndIncrement().toString())
                                    .toString()
                            )
                        }
                    }, 25L, 25L, TimeUnit.SECONDS)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val envelope = JSONObject(text)
                        when (envelope.optString("event")) {
                            "postgres_changes" -> {
                                val payload = envelope.optJSONObject("payload") ?: return
                                val data = payload.optJSONObject("data") ?: payload
                                val record = data.optJSONObject("record")
                                    ?: payload.optJSONObject("record") ?: return
                                mainHandler.post { if (!stopped.get()) onFlight(record) }
                            }
                            "phx_error", "phx_close" -> {
                                heartbeat?.cancel(false)
                                webSocket.close(1011, "realtime channel error")
                                scheduleReconnect()
                            }
                            "phx_reply" -> {
                                val payload = envelope.optJSONObject("payload") ?: return
                                if (payload.optString("status") == "error") {
                                    webSocket.close(1011, "realtime join rejected")
                                    scheduleReconnect()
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

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                    heartbeat?.cancel(false)
                    if (!stopped.get()) scheduleReconnect()
                }
            })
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
        socket?.close(1000, "map stopped")
        socket = null
        scheduler.shutdownNow()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}
