package com.flownotes.android.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncScheduleTest {
    @Test
    fun editsDebounceAndAnEditDuringThePassGetsItsOwnDeadline() {
        var now = 0L
        val schedule = SyncSchedule { now }
        schedule.changed()
        now = 3_000
        schedule.changed()
        now = 6_999
        assertEquals(1L, schedule.nextDelay())
        assertNull(schedule.take())
        now++
        assertEquals(SyncTrigger.DIRTY, schedule.take())
        now++
        schedule.changed()
        now++
        schedule.finished(retryable = false, more = true)
        assertEquals(3_999L, schedule.nextDelay())
        now += 3_999
        assertEquals(SyncTrigger.DIRTY, schedule.take())
        assertNull(schedule.take())
    }

    @Test
    fun automaticTriggersRespectBackoffAndSuccessResetsIt() {
        var now = 0L
        val schedule = SyncSchedule { now }
        schedule.opened()
        assertEquals(SyncTrigger.OPEN, schedule.take())
        schedule.finished(retryable = true)
        now = 1_000
        schedule.changed()
        schedule.opened()
        assertTrue(schedule.backedOff())
        assertEquals(14_000L, schedule.nextDelay())
        assertNull(schedule.take())
        now = 15_000
        assertEquals(SyncTrigger.RETRY, schedule.take())
        schedule.finished(retryable = true)
        assertEquals(30_000L, schedule.nextDelay())
        now = 45_000
        assertEquals(SyncTrigger.RETRY, schedule.take())
        schedule.finished(retryable = false)
        assertFalse(schedule.backedOff())
        assertNull(schedule.nextDelay())
        schedule.finished(retryable = true)
        assertEquals(15_000L, schedule.nextDelay())
        schedule.reset()
        assertNull(schedule.nextDelay())
    }
}
