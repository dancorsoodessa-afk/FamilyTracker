package ru.moyasemya.familytracker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharingConsentPolicyTest {
    @Test
    fun preservesExistingServerConsentWhenDeviceHasNoLocalDecision() {
        assertTrue(SharingConsentPolicy.resolve(null, remoteEnabled = true))
    }

    @Test
    fun localOptOutOverridesStaleServerConsent() {
        assertFalse(SharingConsentPolicy.resolve(false, remoteEnabled = true))
    }

    @Test
    fun remoteOptOutAlwaysDisablesSharing() {
        assertFalse(SharingConsentPolicy.resolve(true, remoteEnabled = false))
    }

    @Test
    fun explicitLocalOptInRequiresServerPermission() {
        assertTrue(SharingConsentPolicy.resolve(true, remoteEnabled = true))
    }
}
