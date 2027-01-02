package ru.moyasemya.familytracker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeZoneTargetingTest {
    private fun zone(targets: String) = SafeZoneEntity(
        id = "zone",
        familyId = "family",
        name = "Дом",
        latitude = 46.4825,
        longitude = 30.7233,
        radiusMeters = 150f,
        targetProfileIds = targets
    )

    @Test
    fun emptyTargetListAppliesToAllFamilyMembers() {
        assertTrue(isZoneAssignedToProfile(zone(""), "profile-a"))
        assertTrue(isZoneAssignedToProfile(zone(""), null))
    }

    @Test
    fun selectedTargetListAppliesOnlyToSelectedProfiles() {
        assertTrue(isZoneAssignedToProfile(zone("profile-a,profile-b"), "profile-a"))
        assertTrue(isZoneAssignedToProfile(zone("profile-a, profile-b"), "profile-b"))
        assertFalse(isZoneAssignedToProfile(zone("profile-a,profile-b"), "profile-c"))
        assertFalse(isZoneAssignedToProfile(zone("profile-a,profile-b"), null))
    }
}
