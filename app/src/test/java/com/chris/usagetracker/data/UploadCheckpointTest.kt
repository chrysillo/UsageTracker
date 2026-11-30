package com.chris.usagetracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class UploadCheckpointTest {
    private val today = LocalDate.of(2026, 11, 30)
    private fun d(s: String) = LocalDate.parse(s)

    @Test
    fun firstUploadStartsAtOldestLocalDay() {
        assertEquals(d("2026-09-01"), UploadCheckpoint.uploadFrom(null, d("2026-09-01"), today))
        assertEquals(today, UploadCheckpoint.uploadFrom(null, null, today))
    }

    @Test
    fun pendingDayWins() {
        assertEquals(d("2026-11-28"), UploadCheckpoint.uploadFrom(d("2026-11-28"), d("2026-09-01"), today))
    }

    @Test
    fun rebuildLowersPendingDay() {
        assertEquals(d("2026-11-23"), UploadCheckpoint.afterCollect(today, d("2026-11-23")))
        assertEquals(today, UploadCheckpoint.afterCollect(today, today))
    }

    @Test
    fun nothingUploadedYetStaysNull() {
        // The first upload then still sends everything the phone holds.
        assertNull(UploadCheckpoint.afterCollect(null, d("2026-11-23")))
    }
}
