package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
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
}
