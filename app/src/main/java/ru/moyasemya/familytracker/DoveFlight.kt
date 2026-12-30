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

internal fun calculateDoveBearingDegrees(
    fromLatitude: Double,
    fromLongitude: Double,
    toLatitude: Double,
    toLongitude: Double
): Float {
    val startLat = Math.toRadians(fromLatitude)
    val endLat = Math.toRadians(toLatitude)
    val deltaLongitude = Math.toRadians(toLongitude - fromLongitude)
    val y = kotlin.math.sin(deltaLongitude) * kotlin.math.cos(endLat)
    val x = kotlin.math.cos(startLat) * kotlin.math.sin(endLat) -
        kotlin.math.sin(startLat) * kotlin.math.cos(endLat) * kotlin.math.cos(deltaLongitude)
    return ((Math.toDegrees(kotlin.math.atan2(y, x)) + 360.0) % 360.0).toFloat()
}


internal fun calculateDoveHeadTurnDegrees(bearingDegrees: Float): Float {
    val normalizedBearing = ((bearingDegrees % 360f) + 360f) % 360f
    return ((normalizedBearing - 90f + 540f) % 360f) - 180f
}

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
