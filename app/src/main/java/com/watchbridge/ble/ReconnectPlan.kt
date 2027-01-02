package com.watchbridge.ble

/**
 * How to get the iPhone back with little battery: a few quick tries, which keep the watch awake,
 * then Android's background connect, which lets it sleep and still connects once the iPhone is near.
 */
class ReconnectPlan {

    sealed interface Step {
        data class Quick(val delayMs: Long) : Step
        data class Background(val delayMs: Long) : Step
    }

    private var tries = 0
    /** Whether the background connect was already started since the last link. */
    private var waiting = false

    fun next(): Step {
        if (tries < QUICK_TRIES) return Step.Quick(FIRST_DELAY_MS shl tries++)
        // It has no timeout: if it ends without a link, Bluetooth is in trouble, so not at once
        return Step.Background(if (waiting) REARM_DELAY_MS else 0).also { waiting = true }
    }

    fun startOver() {
        tries = 0
        waiting = false
    }

    /** Start the background connect afresh, with one quick try if someone is looking at the watch. */
    fun renewWait(userLooking: Boolean) {
        tries = if (userLooking) QUICK_TRIES - 1 else QUICK_TRIES
        waiting = false
    }

    /** At the edge of the range the link keeps dropping: only one that held earns new quick tries. */
    fun onLinkLost(heldMs: Long) {
        if (heldMs >= STEADY_MS) startOver() else waiting = false
    }

    companion object {
        private const val QUICK_TRIES = 3
        private const val FIRST_DELAY_MS = 1_000L
        private const val REARM_DELAY_MS = 20_000L
        private const val STEADY_MS = 30_000L

        private const val STUCK_MS = 90_000L
        /** Samsung's Bluetooth can lose a background connect, so it's renewed now and then. */
        private const val WAIT_RENEW_MS = 5 * 60_000L
        private const val USER_LOOKING_MS = 10_000L

        /** Whether an unfinished connection, unchanged for [forMs], should be started afresh. */
        fun isStale(waiting: Boolean, userLooking: Boolean, forMs: Long): Boolean = forMs >= when {
            userLooking -> USER_LOOKING_MS
            waiting -> WAIT_RENEW_MS
            else -> STUCK_MS
        }
    }
}
