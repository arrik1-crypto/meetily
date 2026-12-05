package com.meetily.mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrphanSweepTest {

    private val hour = 60L * 60 * 1000
    private val now = 1_800_000_000_000L

    @Test
    fun aPassIsDueAtMostOnceInTwentyHours() {
        assertTrue(OrphanSweep.due(0L, now))
        assertTrue(OrphanSweep.due(-1L, now))
        assertFalse(OrphanSweep.due(now, now))
        assertFalse(OrphanSweep.due(now - 20 * hour + 1, now))
        assertTrue(OrphanSweep.due(now - 20 * hour, now))
        assertTrue(OrphanSweep.due(now - 30 * 24 * hour, now))
    }

    @Test
    fun aClockSetBackMakesItDue() {
        assertTrue(OrphanSweep.due(now + hour, now))
    }
}
