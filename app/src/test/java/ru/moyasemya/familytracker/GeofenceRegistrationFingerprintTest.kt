package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GeofenceRegistrationFingerprintTest {
    private fun zone(
        id: String = "zone-1",
        latitude: Double = 46.4825,
        longitude: Double = 30.7233,
        radius: Float = 150f
    ) = SafeZoneEntity(
        id = id,
        familyId = "family-1",
        name = "Дом",
        latitude = latitude,
        longitude = longitude,
        radiusMeters = radius
    )

    @Test
    fun sameDefinitionsProduceSameFingerprintRegardlessOfOrder() {
        val first = zone()
        val second = zone(id = "zone-2", latitude = 46.49)
        assertEquals(
            GeofenceRegistrationFingerprint.create(listOf(first, second), true),
            GeofenceRegistrationFingerprint.create(listOf(second, first), true)
        )
    }

    @Test
    fun coordinateChangeRequiresNewRegistration() {
        assertNotEquals(
            GeofenceRegistrationFingerprint.create(listOf(zone()), true),
            GeofenceRegistrationFingerprint.create(listOf(zone(latitude = 46.50)), true)
        )
    }

    @Test
    fun radiusChangeRequiresNewRegistration() {
        assertNotEquals(
            GeofenceRegistrationFingerprint.create(listOf(zone()), true),
            GeofenceRegistrationFingerprint.create(listOf(zone(radius = 250f)), true)
        )
    }

    @Test
    fun consentChangeRequiresNewRegistration() {
        assertNotEquals(
            GeofenceRegistrationFingerprint.create(listOf(zone()), true),
            GeofenceRegistrationFingerprint.create(emptyList(), false)
        )
    }
}
