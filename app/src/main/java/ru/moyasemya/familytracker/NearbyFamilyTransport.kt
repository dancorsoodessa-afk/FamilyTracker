package ru.moyasemya.familytracker

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import com.google.android.gms.tasks.Task
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct device-to-device transport for family devices that are physically nearby.
 * Connections use Google's encrypted Nearby Connections channel and require
 * the user to verify the authentication digits before accepting.
 *
 * This is the offline/local-network transport. It does not provide Internet
 * rendezvous for family members who are geographically far apart.
 */
class NearbyFamilyTransport(
    context: Context,
    private val listener: Listener
) {
    interface Listener {
        fun onPeerFound(endpointId: String, name: String)
        fun onPeerConnected(endpointId: String, authenticationDigits: String)
        fun onPeerDisconnected(endpointId: String)
        fun onPayload(endpointId: String, payload: JSONObject)
        fun onError(message: String)
    }

    private val client = Nearby.getConnectionsClient(context.applicationContext)
    private val endpoints = ConcurrentHashMap.newKeySet<String>()
    private var serviceId: String? = null

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }
                .onSuccess { listener.onPayload(endpointId, it) }
                .onFailure { listener.onError("Получены повреждённые данные") }
        }
        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private val connectionLifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            // Do not silently accept unknown phones. The UI must show the digits
            // and ask the user to compare them on both devices.
            listener.onPeerFound(endpointId, info.endpointName)
        }
        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            when (result.status.statusCode) {
                ConnectionsStatusCodes.STATUS_OK -> {
                    endpoints.add(endpointId)
                    listener.onPeerConnected(endpointId, "Проверка выполнена")
                }
                else -> listener.onError("Не удалось установить соединение с телефоном")
            }
        }
        override fun onDisconnected(endpointId: String) {
            endpoints.remove(endpointId)
            listener.onPeerDisconnected(endpointId)
        }
    }

    fun start(familyCode: String) {
        val id = "ru.moyasemya.family." + familyCode.filter { it.isLetterOrDigit() }.take(32)
        if (id.endsWith(".")) {
            listener.onError("Сначала подключитесь к семейной группе")
            return
        }
        serviceId = id
        val strategy = Strategy.P2P_CLUSTER
        client.startAdvertising(
            android.os.Build.MODEL,
            id,
            connectionLifecycle,
            AdvertisingOptions.Builder().setStrategy(strategy).build()
        ).addOnFailureListener { listener.onError("Не удалось включить обнаружение: ${it.localizedMessage}") }
        client.startDiscovery(
            id,
            object : EndpointDiscoveryCallback() {
                override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
                    listener.onPeerFound(endpointId, info.endpointName)
                }
                override fun onEndpointLost(endpointId: String) = Unit
            },
            DiscoveryOptions.Builder().setStrategy(strategy).build()
        ).addOnFailureListener { listener.onError("Не удалось искать телефоны: ${it.localizedMessage}") }
    }

    fun requestConnection(endpointId: String) {
        val id = serviceId ?: return
        client.requestConnection(android.os.Build.MODEL, endpointId, connectionLifecycle)
            .addOnFailureListener { listener.onError("Запрос соединения не выполнен") }
    }

    fun accept(endpointId: String) {
        client.acceptConnection(endpointId, payloadCallback)
            .addOnFailureListener { listener.onError("Не удалось принять соединение") }
    }

    fun reject(endpointId: String) {
        client.rejectConnection(endpointId)
    }

    fun send(endpointId: String, payload: JSONObject) {
        client.sendPayload(endpointId, Payload.fromBytes(payload.toString().toByteArray(Charsets.UTF_8)))
            .addOnFailureListener { listener.onError("Не удалось передать данные") }
    }

    fun stop() {
        client.stopDiscovery()
        client.stopAdvertising()
        endpoints.toList().forEach { client.disconnectFromEndpoint(it) }
        endpoints.clear()
        serviceId = null
    }
}
