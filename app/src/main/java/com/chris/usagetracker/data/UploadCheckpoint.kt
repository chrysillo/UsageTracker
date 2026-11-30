package com.chris.usagetracker.data

/**
 * Rules for the upload checkpoint (`Prefs.uploadFromDay`, "" until the first upload succeeds).
 * The Worker replaces every row on or after the upload's from_day, so from_day must never be
 * earlier than the oldest day the phone can still send, or history in D1 would be deleted.
 */
object UploadCheckpoint {
    /** from_day for the next upload: the pending day, or on a first upload the oldest local day. */
    fun uploadFrom(pending: String, firstLocalDay: String?, today: String): String =
        pending.ifEmpty { firstLocalDay?.let { minOf(it, today) } ?: today }

    /** After a rebuild from [rebuiltFrom], make sure the rebuilt days are sent again. */
    fun afterCollect(pending: String, rebuiltFrom: String): String =
        if (pending.isNotEmpty() && rebuiltFrom < pending) rebuiltFrom else pending
}
