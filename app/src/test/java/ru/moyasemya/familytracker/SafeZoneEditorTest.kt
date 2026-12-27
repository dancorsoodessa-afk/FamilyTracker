package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class SafeZoneEditorTest {
    @Test
    fun acceptsMinimumRadiusOfTwentyFiveMeters() {
        val zone = SafeZoneEditor.create(
            familyId = "family-id",
            name = "Дом",
            latitude = 46.4825,
            longitude = 30.7233,
            radiusMeters = 25f
        )
        assertEquals(25f, zone.radiusMeters)
    }

    @Test
    fun rejectsRadiusBelowTwentyFiveMeters() {
        try {
            SafeZoneEditor.create(
                familyId = "family-id",
                name = "Дом",
                latitude = 46.4825,
                longitude = 30.7233,
                radiusMeters = 24f
            )
            fail("Радиус 24 м не должен приниматься")
        } catch (expected: IllegalArgumentException) {
            assertEquals("Радиус должен быть от 25 до 1000 метров", expected.message)
        }
    }
}
