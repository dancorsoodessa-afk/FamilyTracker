package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
import org.junit.Test

class DoveMessageStateTest {
    @Test
    fun sendingTakesPrecedenceWhileBirdIsFlying() {
        assertEquals(
            DoveMessageState.Sending,
            resolveDoveMessageState(isDelivered = false, isRead = false, shouldFly = true, isFailed = false)
        )
    }

    @Test
    fun failedDeliveryUsesRedFailureState() {
        assertEquals(
            DoveMessageState.Failed,
            resolveDoveMessageState(isDelivered = false, isRead = false, shouldFly = false, isFailed = true)
        )
    }

    @Test
    fun readReceiptTakesPrecedenceOverDeliveredReceipt() {
        assertEquals(
            DoveMessageState.Read,
            resolveDoveMessageState(isDelivered = true, isRead = true, shouldFly = false, isFailed = false)
        )
    }

    @Test
    fun deliveredReceiptUsesBlueDeliveredState() {
        assertEquals(
            DoveMessageState.Delivered,
            resolveDoveMessageState(isDelivered = true, isRead = false, shouldFly = false, isFailed = false)
        )
    }

    @Test
    fun pendingMessageUsesWaitingState() {
        assertEquals(
            DoveMessageState.WaitingForDelivery,
            resolveDoveMessageState(isDelivered = false, isRead = false, shouldFly = false, isFailed = false)
        )
    }
}
