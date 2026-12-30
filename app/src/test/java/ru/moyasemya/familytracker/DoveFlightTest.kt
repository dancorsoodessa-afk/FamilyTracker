package ru.moyasemya.familytracker

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DoveFlightTest {
    @Test
    fun calculatesHeadingTowardAllCardinalDirections() {
        assertEquals(0f, calculateDoveBearingDegrees(0.0, 0.0, 1.0, 0.0), 0.1f)
        assertEquals(90f, calculateDoveBearingDegrees(0.0, 0.0, 0.0, 1.0), 0.1f)
        assertEquals(180f, calculateDoveBearingDegrees(0.0, 0.0, -1.0, 0.0), 0.1f)
        assertEquals(270f, calculateDoveBearingDegrees(0.0, 0.0, 0.0, -1.0), 0.1f)
    }

    @Test
    fun parsesValidFlightAndTimestamp() {
        val record = JSONObject()
            .put("id", "flight-1")
            .put("from_latitude", 46.48)
            .put("from_longitude", 30.72)
            .put("to_latitude", 46.50)
            .put("to_longitude", 30.75)
            .put("created_at", "2026-12-30T02:30:00Z")

        val flight = parseDoveFlightRecord(record, "Отправитель", "Получатель")

        assertEquals("flight-1", flight?.id)
        assertEquals("Отправитель", flight?.sender)
        assertEquals("Получатель", flight?.recipient)
        assertEquals(1798597800000L, flight?.sentAt)
    }

    @Test
    fun rejectsCoordinatesOutsideEarthBounds() {
        val record = JSONObject()
            .put("id", "flight-2")
            .put("from_latitude", 91.0)
            .put("from_longitude", 30.72)
            .put("to_latitude", 46.50)
            .put("to_longitude", 30.75)
            .put("created_at", "2026-12-30T02:30:00Z")

        assertNull(parseDoveFlightRecord(record, "A", "B"))
    }

    @Test
    fun rejectsMalformedTimestamp() {
        val record = JSONObject()
            .put("id", "flight-3")
            .put("from_latitude", 46.48)
            .put("from_longitude", 30.72)
            .put("to_latitude", 46.50)
            .put("to_longitude", 30.75)
            .put("created_at", "not-a-date")

        assertNull(parseDoveFlightRecord(record, "A", "B"))
    }
}
