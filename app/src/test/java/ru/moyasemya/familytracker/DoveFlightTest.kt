package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.json.JSONObject
import org.junit.Test

class DoveFlightTest {
    @Test
    fun bearingToNorthIsZeroDegrees() {
        assertEquals(0f, calculateDoveBearingDegrees(0.0, 0.0, 1.0, 0.0), 0.01f)
    }

    @Test
    fun bearingToEastIsNinetyDegrees() {
        assertEquals(90f, calculateDoveBearingDegrees(0.0, 0.0, 0.0, 1.0), 0.01f)
    }

    @Test
    fun bearingToSouthIsOneHundredEightyDegrees() {
        assertEquals(180f, calculateDoveBearingDegrees(0.0, 0.0, -1.0, 0.0), 0.01f)
    }

    @Test
    fun bearingToWestIsTwoHundredSeventyDegrees() {
        assertEquals(270f, calculateDoveBearingDegrees(0.0, 0.0, 0.0, -1.0), 0.01f)
    }

    @Test
    fun headTurnsNorthFromEastFacingBody() {
        assertEquals(-90f, calculateDoveHeadTurnDegrees(0f), 0.01f)
    }

    @Test
    fun headFacesStraightAheadWhenBearingIsEast() {
        assertEquals(0f, calculateDoveHeadTurnDegrees(90f), 0.01f)
    }

    @Test
    fun headTurnsSouthFromEastFacingBody() {
        assertEquals(90f, calculateDoveHeadTurnDegrees(180f), 0.01f)
    }

    @Test
    fun headCanTurnBackTowardWest() {
        assertEquals(-180f, calculateDoveHeadTurnDegrees(270f), 0.01f)
    }

    @Test
    fun headTurnNormalizesWrappedBearing() {
        assertEquals(-90f, calculateDoveHeadTurnDegrees(360f), 0.01f)
    }

    @Test
    fun parsesValidDoveFlightWithSenderAndRecipient() {
        val record = JSONObject()
            .put("id", "flight-1")
            .put("from_latitude", 46.48)
            .put("from_longitude", 30.72)
            .put("to_latitude", 46.50)
            .put("to_longitude", 30.75)
            .put("created_at", "2026-12-30T02:30:00Z")

        val flight = parseDoveFlightRecord(record, "Отправитель", "Получатель")

        assertNotNull(flight)
        assertEquals("flight-1", flight?.id)
        assertEquals("Отправитель", flight?.sender)
        assertEquals("Получатель", flight?.recipient)
        assertEquals(1798597800000L, flight?.sentAt)
    }

    @Test
    fun rejectsDoveFlightWithOutOfRangeCoordinates() {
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
    fun rejectsDoveFlightWithMalformedTimestamp() {
        val record = JSONObject()
            .put("id", "flight-3")
            .put("from_latitude", 46.48)
            .put("from_longitude", 30.72)
            .put("to_latitude", 46.50)
            .put("to_longitude", 30.75)
            .put("created_at", "not-a-date")

        assertNull(parseDoveFlightRecord(record, "A", "B"))
    }

    @Test
    fun rejectsDoveFlightWithBlankId() {
        val record = JSONObject()
            .put("id", " ")
            .put("from_latitude", 46.48)
            .put("from_longitude", 30.72)
            .put("to_latitude", 46.50)
            .put("to_longitude", 30.75)
            .put("created_at", "2026-12-30T02:30:00Z")

        assertNull(parseDoveFlightRecord(record, "A", "B"))
    }
}
