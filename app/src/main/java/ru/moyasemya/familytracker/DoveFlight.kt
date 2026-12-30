package ru.moyasemya.familytracker

import org.json.JSONObject
import java.time.Instant

internal data class DoveFlight(
    val id: String,
    val fromLatitude: Double,
    val fromLongitude: Double,
    val toLatitude: Double,
    val toLongitude: Double,
    val sender: String = "",
    val recipient: String = "",
    val sentAt: Long = System.currentTimeMillis()
)

internal fun parseDoveFlightRecord(
    record: JSONObject,
    senderName: String,
    recipientName: String
): DoveFlight? = runCatching {
    val flight = DoveFlight(
        id = record.getString("id"),
        fromLatitude = record.getDouble("from_latitude"),
        fromLongitude = record.getDouble("from_longitude"),
        toLatitude = record.getDouble("to_latitude"),
        toLongitude = record.getDouble("to_longitude"),
        sender = senderName,
        recipient = recipientName,
        sentAt = Instant.parse(record.getString("created_at")).toEpochMilli()
    )
    require(flight.id.isNotBlank())
    require(flight.fromLatitude in -90.0..90.0 && flight.toLatitude in -90.0..90.0)
    require(flight.fromLongitude in -180.0..180.0 && flight.toLongitude in -180.0..180.0)
    flight
}.getOrNull()
