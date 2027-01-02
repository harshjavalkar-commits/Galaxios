package com.watchbridge.ble

import com.watchbridge.ble.ReconnectPlan.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPlanTest {

    private val plan = ReconnectPlan()

    private fun useUpQuickTries() {
        while (plan.next() is Step.Quick) Unit
    }

    @Test
    fun `tries three times quickly and then leaves it to Android`() {
        assertEquals(
            listOf(Step.Quick(1_000), Step.Quick(2_000), Step.Quick(4_000), Step.Background(0)),
            List(4) { plan.next() }
        )
    }

    @Test
    fun `a background wait that fails is armed again after a pause`() {
        useUpQuickTries()
        assertEquals(Step.Background(20_000), plan.next())
    }

    @Test
    fun `renewing the background wait adds no quick tries`() {
        useUpQuickTries()
        plan.renewWait(userLooking = false)
        assertEquals(Step.Background(0), plan.next())
    }

    @Test
    fun `looking at the watch adds one quick try`() {
        useUpQuickTries()
        plan.renewWait(userLooking = true)
        assertTrue(plan.next() is Step.Quick)
        assertEquals(Step.Background(0), plan.next())
    }

    @Test
    fun `a link that held gives all the quick tries back`() {
        useUpQuickTries()
        plan.onLinkLost(heldMs = 60_000)
        assertEquals(Step.Quick(1_000), plan.next())
    }

    @Test
    fun `a link that drops right away goes straight back to Android`() {
        useUpQuickTries()
        plan.onLinkLost(heldMs = 9_000)
        assertEquals(Step.Background(0), plan.next())
    }

    @Test
    fun `the background wait is left alone for five minutes`() {
        assertFalse(ReconnectPlan.isStale(waiting = true, userLooking = false, forMs = 299_000))
        assertTrue(ReconnectPlan.isStale(waiting = true, userLooking = false, forMs = 300_000))
    }

    @Test
    fun `a stuck connection is still restarted after a minute and a half`() {
        assertFalse(ReconnectPlan.isStale(waiting = false, userLooking = false, forMs = 89_000))
        assertTrue(ReconnectPlan.isStale(waiting = false, userLooking = false, forMs = 90_000))
    }

    @Test
    fun `looking at the watch restarts anything ten seconds old`() {
        assertFalse(ReconnectPlan.isStale(waiting = true, userLooking = true, forMs = 9_000))
        assertTrue(ReconnectPlan.isStale(waiting = true, userLooking = true, forMs = 10_000))
    }
}
