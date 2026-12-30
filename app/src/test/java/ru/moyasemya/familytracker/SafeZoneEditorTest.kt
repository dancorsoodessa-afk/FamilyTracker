package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SafeZoneEditorTest {
    @Test
    fun acceptsMinimumSafeZoneRadiusOfTwentyFiveMeters() {
        val zone = SafeZoneEditor.create(
            familyId = "family-1",
            name = "Дом",
            latitude = 46.4825,
            longitude = 30.7233,
            radiusMeters = 25f
        )
        assertEquals(25f, zone.radiusMeters)
    }

    @Test
    fun rejectsRadiusBelowTwentyFiveMeters() {
        assertThrows(IllegalArgumentException::class.java) {
            SafeZoneEditor.create("family-1", "Дом", 46.4825, 30.7233, 24.99f)
        }
    }

    @Test
    fun stillRejectsRadiusAboveOneThousandMeters() {
        assertThrows(IllegalArgumentException::class.java) {
            SafeZoneEditor.create("family-1", "Дом", 46.4825, 30.7233, 1000.01f)
        }
    }
}
