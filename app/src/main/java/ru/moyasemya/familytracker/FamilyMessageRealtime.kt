package ru.moyasemya.familytracker

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal class FamilyMessageRealtime(
    private val backend: FamilyBackend,
    private val conversationId: String,
    private val onFlight: (String) -> Unit
) : AutoCloseable {
    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private var socket: WebSocket? = null

    fun connect() {
        val token = backend.accessToken() ?: return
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
                    val changes = org.json.JSONArray().put(
                        JSONObject()
                            .put("event", "INSERT")
                            .put("schema", "public")
                            .put("table", "messages")
                            .put("filter", "conversation_id=eq.$conversationId")
                    )
                    val config = JSONObject()
                        .put("broadcast", JSONObject().put("ack", false).put("self", false))
                        .put("presence", JSONObject().put("key", ""))
                        .put("postgres_changes", changes)
                    webSocket.send(
                        JSONObject()
                            .put("topic", "realtime:family-messages-$conversationId")
                            .put("event", "phx_join")
                            .put("payload", JSONObject().put("config", config).put("access_token", token))
                            .put("ref", "1")
                            .toString()
                    )
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val envelope = JSONObject(text)
                        if (envelope.optString("event") != "postgres_changes") return
                        val payload = envelope.optJSONObject("payload") ?: return
                        val data = payload.optJSONObject("data") ?: payload
                        val record = data.optJSONObject("record") ?: payload.optJSONObject("record") ?: return
                        val body = record.optString("body")
                        if (body.startsWith(DOVE_FLIGHT_PREFIX)) onFlight(body)
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) = Unit
            })
    }

    override fun close() {
        socket?.close(1000, "map stopped")
        socket = null
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}
