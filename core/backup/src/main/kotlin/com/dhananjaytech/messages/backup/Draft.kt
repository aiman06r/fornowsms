package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.format.Manifest
import kotlinx.serialization.Serializable

/** Older drafts could mistake a read error for the end of a picture. */
internal const val DRAFT_WRITER = 1

/**
 * A backup that is not ready yet. Android may stop a job after ten minutes, so the next run goes on from here. One
 * file is always one point in time: messages that come later are in the next backup.
 */
@Serializable
internal data class Draft(
    val madeAt: Long,
    /** The name when it is ready. */
    val name: String,
    /** The folder or the Google account. Google puts a file where its upload was started, whoever sends the rest. */
    val place: String,
    /** Which password it has; null = none. */
    val lock: String?,
    val pictures: Boolean,
    /** The folder cannot rename, so the file has its last name from the start. */
    val direct: Boolean = false,
    /** Null = it was being written. Nothing of such a file can be used. */
    val written: Written? = null,
    /** Read again and compared. */
    val checked: Boolean = false,
    val session: String? = null,
    val sent: Long = 0,
    /** Runs since it last got further. */
    val stalled: Int = 0,
    val writer: Int = 0,
)

@Serializable
internal data class Written(val size: Long, val sha256: String, val manifest: Manifest, /** Sealed. */ val fileKey: String?)
