package ru.moyasemya.familytracker

import org.json.JSONObject

internal const val DOVE_FLIGHT_PREFIX = "DOVE_FLIGHT:"

internal data class DoveFlight(
    val id: String,
    val sender: String,
    val recipient: String,
    val fromLatitude: Double,
    val fromLongitude: Double,
    val toLatitude: Double,
    val toLongitude: Double,
    val sentAt: Long
)

internal fun encodeDoveFlightMessage(flight: DoveFlight): String =
    DOVE_FLIGHT_PREFIX + JSONObject()
        .put("id", flight.id)
        .put("sender", flight.sender)
        .put("recipient", flight.recipient)
        .put("fromLatitude", flight.fromLatitude)
        .put("fromLongitude", flight.fromLongitude)
        .put("toLatitude", flight.toLatitude)
        .put("toLongitude", flight.toLongitude)
        .put("sentAt", flight.sentAt)
        .toString()

internal fun parseDoveFlightMessage(body: String): DoveFlight? {
    if (!body.startsWith(DOVE_FLIGHT_PREFIX)) return null
    return runCatching {
        val json = JSONObject(body.removePrefix(DOVE_FLIGHT_PREFIX))
        val flight = DoveFlight(
            id = json.getString("id"),
            sender = json.optString("sender", "Участник"),
            recipient = json.optString("recipient", "Участник"),
            fromLatitude = json.getDouble("fromLatitude"),
            fromLongitude = json.getDouble("fromLongitude"),
            toLatitude = json.getDouble("toLatitude"),
            toLongitude = json.getDouble("toLongitude"),
            sentAt = json.getLong("sentAt")
        )
        require(flight.fromLatitude in -90.0..90.0 && flight.toLatitude in -90.0..90.0)
        require(flight.fromLongitude in -180.0..180.0 && flight.toLongitude in -180.0..180.0)
        flight
    }.getOrNull()
}

internal fun parseDoveFlightRecord(
    record: JSONObject,
    senderName: String,
    recipientName: String
): DoveFlight? = runCatching {
    val createdAt = java.time.Instant.parse(record.getString("created_at")).toEpochMilli()
    DoveFlight(
        id = record.getString("id"),
        sender = senderName,
        recipient = recipientName,
        fromLatitude = record.getDouble("from_latitude"),
        fromLongitude = record.getDouble("from_longitude"),
        toLatitude = record.getDouble("to_latitude"),
        toLongitude = record.getDouble("to_longitude"),
        sentAt = createdAt
    ).also { flight ->
        require(flight.fromLatitude in -90.0..90.0 && flight.toLatitude in -90.0..90.0)
        require(flight.fromLongitude in -180.0..180.0 && flight.toLongitude in -180.0..180.0)
    }
}.getOrNull()

internal fun formatDoveChatMessage(body: String): String {
    val flight = parseDoveFlightMessage(body) ?: return body
    return "🐦 Голубь отправлен: ${flight.sender} → ${flight.recipient}"
}
