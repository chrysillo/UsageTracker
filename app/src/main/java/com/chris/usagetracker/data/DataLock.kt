package com.chris.usagetracker.data

/**
 * Held while usage rows are rebuilt and while an upload reads them and moves the checkpoint,
 * so a rebuild can never land between an upload's read and its checkpoint update.
 */
object DataLock
