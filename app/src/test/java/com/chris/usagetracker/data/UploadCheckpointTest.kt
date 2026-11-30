package com.chris.usagetracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UploadCheckpointTest {
    @Test
    fun firstUploadStartsAtOldestLocalDay() {
        assertEquals("2026-09-01", UploadCheckpoint.uploadFrom("", "2026-09-01", "2026-11-30"))
        assertEquals("2026-11-30", UploadCheckpoint.uploadFrom("", null, "2026-11-30"))
    }

    @Test
    fun pendingDayWins() {
        assertEquals("2026-11-28", UploadCheckpoint.uploadFrom("2026-11-28", "2026-09-01", "2026-11-30"))
    }

    @Test
    fun rebuildLowersPendingButNeverEarliestFirstUpload() {
        assertEquals("2026-11-23", UploadCheckpoint.afterCollect("2026-11-30", "2026-11-23"))
        assertEquals("2026-11-30", UploadCheckpoint.afterCollect("2026-11-30", "2026-11-30"))
        // Nothing uploaded yet: stays "", so the first upload still sends everything on the phone.
        assertEquals("", UploadCheckpoint.afterCollect("", "2026-11-23"))
    }

    @Test
    fun fromDayIsNeverTheWholeHistoryMarker() {
        val from = UploadCheckpoint.uploadFrom("", null, "2026-11-30")
        assert(Regex("""\d{4}-\d{2}-\d{2}""").matches(from))
    }
}
