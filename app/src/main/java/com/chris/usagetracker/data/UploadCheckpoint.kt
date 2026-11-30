package com.chris.usagetracker.data

import java.time.LocalDate

/**
 * Rules for the upload checkpoint (`Prefs.uploadFromDay`, null until the first upload succeeds).
 * The Worker replaces every row on or after the upload's from_day, so from_day must never be
 * earlier than the oldest day the phone can still send, or history in D1 would be deleted.
 */
object UploadCheckpoint {
    /** from_day for the next upload: the pending day, or on a first upload the oldest local day. */
    fun uploadFrom(pending: LocalDate?, firstLocalDay: LocalDate?, today: LocalDate): LocalDate =
        pending ?: firstLocalDay?.let { minOf(it, today) } ?: today

    /** After a rebuild from [rebuiltFrom], make sure the rebuilt days are sent again. */
    fun afterCollect(pending: LocalDate?, rebuiltFrom: LocalDate): LocalDate? =
        if (pending != null && rebuiltFrom < pending) rebuiltFrom else pending
}
