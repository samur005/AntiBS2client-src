package net.antibs.client.engine

import org.junit.Assert.*
import org.junit.Test

class AutoReconnectPolicyTest {
    @Test fun noRetryWithoutPhysicalNetwork() {
        val p = AutoReconnectPolicy()
        p.begin(null, 0, true)
        assertFalse(p.canAttempt(1_000_000))
        p.networkChanged("wifi", 10_000)
        assertFalse(p.canAttempt(12_499))
        assertTrue(p.canAttempt(12_500))
        p.takeAttempt()
        assertFalse(p.canAttempt(100_000))
    }
    @Test fun handoverDebouncesAndDoesNotTriggerRepeat() {
        val p = AutoReconnectPolicy()
        p.begin("wifi", 0, false)
        p.networkChanged(null, 1_000)
        assertFalse(p.canAttempt(2_000))
        p.networkChanged("mobile", 2_000)
        p.networkChanged("mobile", 4_000)
        assertFalse(p.canAttempt(4_499))
        assertTrue(p.canAttempt(4_500))
        p.takeAttempt()
        p.networkChanged("mobile", 5_000)
        assertFalse(p.canAttempt(999_999))
    }
    @Test fun failureBackoffBoundedAndVerificationResetsIt() {
        val p = AutoReconnectPolicy()
        p.begin("wifi", 0, false)
        var now = 0L
        for (delay in listOf(2_000L, 5_000L, 10_000L, 20_000L, 30_000L, 60_000L, 60_000L)) {
            p.failed(now)
            assertFalse(p.canAttempt(now + delay - 1))
            assertTrue(p.canAttempt(now + delay))
            p.takeAttempt(); now += delay
        }
        p.probe(true, now, false)
        p.failed(now)
        assertTrue(p.canAttempt(now + 2_000))
    }
    @Test fun twoConsecutiveFailuresAndSuccessResetsCount() {
        val p = AutoReconnectPolicy()
        p.begin("wifi", 0, false)
        p.probe(false, 10, false); assertFalse(p.waiting)
        p.probe(true, 20, false)
        p.probe(false, 30, false); assertFalse(p.waiting)
        p.probe(false, 40, false); assertTrue(p.waiting)
        assertFalse(p.canAttempt(2_039)); assertTrue(p.canAttempt(2_040))
    }
    @Test fun autoPinHasMoreTimeToFailOverBeforeFullRestart() {
        val p = AutoReconnectPolicy()
        p.begin("wifi", 0, false)
        repeat(4) { p.probe(false, it * 15_000L, true); assertFalse(p.waiting) }
        p.probe(false, 60_000, true)
        assertTrue(p.canAttempt(62_000))
    }
    @Test fun stoppingCancelsPendingBackoff() {
        val p = AutoReconnectPolicy()
        p.begin("wifi", 0, false); p.failed(1)
        assertTrue(p.waiting)
        p.stop()
        assertFalse(p.waiting); assertFalse(p.canAttempt(Long.MAX_VALUE))
    }
}
