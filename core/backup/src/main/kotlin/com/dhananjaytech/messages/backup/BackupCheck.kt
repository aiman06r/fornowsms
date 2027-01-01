package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.model.BackupCheck
import com.dhananjaytech.messages.model.BackupTarget
import kotlinx.serialization.Serializable

/** How the result of a test is stored. Everybody else sees [BackupCheck]. */
@Serializable
internal data class SavedCheck(
    val target: BackupTarget,
    val checkedAt: Long,
    val madeAt: Long,
    val messages: Int,
    val pictures: Int,
    /** Null = every message and picture can be read. NO_BACKUP_FOUND = the file is not there any more. */
    val problem: BackupProblem? = null,
) {
    /** False = the file was not judged: no network, no key or no room just now. */
    val counts: Boolean get() = problem == null || problem in FAULTS

    fun toModel() = BackupCheck(target, checkedAt, madeAt, messages, pictures, problem?.shown)
}

private val FAULTS = setOf(BackupProblem.BAD_FILE, BackupProblem.NEWER_FILE, BackupProblem.NO_BACKUP_FOUND, BackupProblem.FOLDER_LOST, BackupProblem.OTHER)

/** The finished backups of this phone in one place. */
@Serializable
internal data class KeptBackups(val files: Int, val bytes: Long)

/** The newest finished backup, with all that a test needs. So it asks nobody for a password. */
@Serializable
internal data class Finished(val name: String, /** Folder or account, as in [Draft]. */ val place: String, val madeAt: Long, val written: Written)
