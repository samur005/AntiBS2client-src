package net.antibs.client.engine

/** Foreground-service recovery policy. All calls are serialized by the service's control executor.
 * Monotonic time is supplied by the caller so wall-clock changes cannot trigger retries.
 */
internal class AutoReconnectPolicy {
    private var network: String? = null
    private var stableAt = 0L
    private var retryAt: Long? = null
    private var failures = 0
    private var backoff = 0
    val waiting: Boolean get() = retryAt != null

    /** Start a new intentional session, not a persisted always-on request. */
    fun begin(key: String?, now: Long, waitForNetwork: Boolean) {
        network = key
        stableAt = now
        retryAt = if (waitForNetwork) now else null
        failures = 0
        backoff = 0
    }

    /** A physical network identity changed (including loss). Debounce a burst of Wi-Fi/mobile events. */
    fun networkChanged(key: String?, now: Long) {
        if (key == network) return
        network = key
        stableAt = now + NETWORK_SETTLE_MS
        failures = 0
        retryAt = stableAt
    }

    fun failed(now: Long) {
        failures = 0
        val delay = BACKOFF_MS[backoff.coerceAtMost(BACKOFF_MS.lastIndex)]
        backoff = (backoff + 1).coerceAtMost(BACKOFF_MS.lastIndex)
        retryAt = now + delay
    }

    /** Two consecutive failed normal probes; give the existing member failover loop time to recover. */
    fun probe(ok: Boolean, now: Long, autoPin: Boolean) {
        if (ok) {
            failures = 0
            backoff = 0
            return
        }
        if (waiting || network == null) return
        failures++
        if (failures >= (if (autoPin) 5 else 2)) failed(now)
    }

    fun canAttempt(now: Long): Boolean = network != null && now >= stableAt && retryAt?.let { now >= it } == true
    fun takeAttempt() { retryAt = null; failures = 0 }
    fun stop() { retryAt = null; network = null; failures = 0; backoff = 0 }

    companion object {
        const val NETWORK_SETTLE_MS = 2_500L
        const val PROBE_PERIOD_MS = 15_000L
        private val BACKOFF_MS = longArrayOf(2_000, 5_000, 10_000, 20_000, 30_000, 60_000)
    }
}
