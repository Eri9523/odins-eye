package dev.odinseye.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockTest {
    private val minute = 60_000L
    private val day = 24 * 60 * minute

    @Test
    fun relocksOnColdStartAndAfterTheTimeout() {
        assertTrue("cold start", LockPolicy.relocks(0L, 1_000L, 15 * minute))
        assertTrue("away long enough", LockPolicy.relocks(1_000L, 1_000L + 15 * minute, 15 * minute))
        assertFalse("a quick glance away", LockPolicy.relocks(1_000L, 1_000L + 5 * minute, 15 * minute))
    }

    @Test
    fun needsPinOnScheduleAndAfterReboot() {
        val boot = 1_700_000_000_000L
        assertFalse("fresh, same boot", LockPolicy.needsPin(day, day + minute, 7 * day, boot, boot, 10_000L))
        assertTrue("seven days on", LockPolicy.needsPin(day, day + 7 * day, 7 * day, boot, boot, 10_000L))
        assertTrue("rebooted", LockPolicy.needsPin(day, day + minute, 7 * day, boot, boot + minute, 10_000L))
        assertFalse("clock drift within slack", LockPolicy.needsPin(day, day + minute, 7 * day, boot, boot + 5_000L, 10_000L))
        assertTrue("first run, nothing stored", LockPolicy.needsPin(0L, day, 7 * day, 0L, boot, 10_000L))
    }
}
