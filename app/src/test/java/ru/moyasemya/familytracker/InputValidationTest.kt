package ru.moyasemya.familytracker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputValidationTest {
    @Test
    fun displayNameAcceptsTrimmedNamesFromOneToEightyCharacters() {
        assertTrue(InputValidation.isDisplayNameValid(" A "))
        assertTrue(InputValidation.isDisplayNameValid("x".repeat(80)))
        assertFalse(InputValidation.isDisplayNameValid("   "))
        assertFalse(InputValidation.isDisplayNameValid("x".repeat(81)))
    }

    @Test
    fun familyNameUsesTheSameLengthLimits() {
        assertTrue(InputValidation.isFamilyNameValid("Наша семья"))
        assertFalse(InputValidation.isFamilyNameValid(" "))
        assertFalse(InputValidation.isFamilyNameValid("я".repeat(81)))
    }

    @Test
    fun messageMustContainOneToFiveThousandCharacters() {
        assertTrue(InputValidation.isMessageValid("Привет"))
        assertTrue(InputValidation.isMessageValid("x".repeat(5000)))
        assertFalse(InputValidation.isMessageValid("  "))
        assertFalse(InputValidation.isMessageValid("x".repeat(5001)))
    }

    @Test
    fun coordinatesMustBeFiniteAndWithinEarthBounds() {
        assertTrue(InputValidation.areCoordinatesValid(46.4825, 30.7233))
        assertTrue(InputValidation.areCoordinatesValid(-90.0, 180.0))
        assertFalse(InputValidation.areCoordinatesValid(90.1, 0.0))
        assertFalse(InputValidation.areCoordinatesValid(0.0, -180.1))
        assertFalse(InputValidation.areCoordinatesValid(Double.NaN, 0.0))
        assertFalse(InputValidation.areCoordinatesValid(0.0, Double.POSITIVE_INFINITY))
    }
}
