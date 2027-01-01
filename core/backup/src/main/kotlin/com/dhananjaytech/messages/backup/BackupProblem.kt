package com.dhananjaytech.messages.backup

import android.database.sqlite.SQLiteFullException
import android.system.ErrnoException
import android.system.OsConstants
import com.dhananjaytech.messages.model.BackupError
import java.io.IOException

/** Our reasons, with the [BackupError] that the screen shows. */
enum class BackupProblem(val shown: BackupError, val worthRetry: Boolean = false) {
    NO_NETWORK(BackupError.NO_NETWORK, worthRetry = true),
    DRIVE_NOT_SET_UP(BackupError.NOT_SET_UP),
    SIGN_IN_NEEDED(BackupError.SIGN_IN_NEEDED),
    NO_SPACE(BackupError.NO_SPACE),
    FOLDER_LOST(BackupError.FOLDER_LOST),
    /** The file is locked and no password was given, or encryption is on and the phone has no password yet. */
    PASSWORD_NEEDED(BackupError.PASSWORD_NEEDED),
    WRONG_PASSWORD(BackupError.WRONG_PASSWORD),
    /** Cut off, changed, or not a backup. */
    BAD_FILE(BackupError.BAD_FILE),
    /** Made by a newer version of the app. */
    NEWER_FILE(BackupError.NEWER_FILE),
    NO_BACKUP_FOUND(BackupError.BAD_FILE),
    NOT_DEFAULT_APP(BackupError.NOT_DEFAULT_APP),
    SMS_ACCESS_OFF(BackupError.SMS_ACCESS_OFF),
    /** Android ended the app or the job before the backup was ready. */
    STOPPED(BackupError.STOPPED, worthRetry = true),
    /** The backup is ready, and a picture that is on the phone is not in it, or not all of it. */
    INCOMPLETE(BackupError.INCOMPLETE),
    OTHER(BackupError.OTHER),
}

class BackupException(val problem: BackupProblem, detail: String? = null, cause: Throwable? = null) :
    IOException(detail ?: problem.name, cause)

internal fun badFile(detail: String, cause: Throwable? = null): Nothing = throw BackupException(BackupProblem.BAD_FILE, detail, cause)

/** Turns any failure into a problem the user can act on. */
internal fun Throwable.toProblem(): BackupProblem {
    generateSequence(this) { it.cause }.take(8).forEach { error ->
        when {
            error is BackupException -> return error.problem
            error is ErrnoException && (error.errno == OsConstants.ENOSPC || error.errno == OsConstants.EDQUOT) -> return BackupProblem.NO_SPACE
            error is SQLiteFullException -> return BackupProblem.NO_SPACE
            error is IOException && error.message.orEmpty().let { "ENOSPC" in it || "No space left" in it } -> return BackupProblem.NO_SPACE
        }
    }
    return BackupProblem.OTHER
}
