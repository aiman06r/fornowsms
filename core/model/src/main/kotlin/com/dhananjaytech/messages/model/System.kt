package com.dhananjaytech.messages.model

/** Time for the whole app, so tests and screenshots can freeze it. */
interface AppClock {
    fun now(): Long
    /** IANA zone, for "Today" and "Yesterday". */
    val zone: String
}

enum class AppPermission { SMS, CONTACTS, PHONE_STATE, NOTIFICATIONS, EXACT_ALARMS }

/** What Android allows right now. It can change outside the app: call [SystemRepository.refresh] when the app returns. */
data class SystemState(
    /** False = show the "not the default SMS app" state and do not read or send. */
    val isDefaultSmsApp: Boolean,
    val granted: Set<AppPermission>,
    /** Battery saving of the phone maker does not limit the app. Null = cannot be known on this phone. */
    val batteryUnrestricted: Boolean?,
    /** True when Google Messages chat features may still be on; shown before the switch. */
    val rcsWarning: Boolean = false,
)

enum class IndexPhase { IDLE, FIRST_READ, UPDATING, REBUILDING }

/** Progress of our index over Android's SMS store. */
data class IndexState(
    val phase: IndexPhase,
    val done: Int = 0,
    val total: Int = 0,
    /** False until the first read of Android's store has ended once. Health then warns, also while [phase] is IDLE. */
    val complete: Boolean = true,
    /** True when the last comparison with Android's store did not end (the store did not answer, or a message could not be read). */
    val failed: Boolean = false,
)

enum class HealthCheck {
    DEFAULT_APP, SMS_PERMISSION, NOTIFICATIONS_ALLOWED, NOTIFICATION_SOUND, BATTERY, AUTOSTART, EXACT_ALARMS, SIM, INDEX,
}

enum class HealthResult { OK, WARNING, PROBLEM, UNKNOWN }

/** The system screen that repairs a failed check. The screen opens it; the repository only names it. */
enum class HealthFix { DEFAULT_APP, APP_PERMISSIONS, NOTIFICATION_SETTINGS, BATTERY_SETTINGS, AUTOSTART_SETTINGS, ALARM_SETTINGS, REBUILD_INDEX }

/** One message of Android's store that could not be read. [sender] and [at] are null when they are not known. */
data class FailedMessage(val id: String, val sender: String?, val at: Long?)

/** Android's own count of the messages on this phone beside ours. [failed] are the ones that could not be read. */
data class MessageCheck(val onPhone: Int, val here: Int, val failed: List<FailedMessage> = emptyList())

/** What Android's own settings do so that a code is not seen on the lock screen or above another app. */
enum class CodeBlock { NOTIFICATIONS, CHANNEL, LOCK_SCREEN, BANNERS, DO_NOT_DISTURB }

/** [channel] = the notification channel whose page repairs it, for [CodeBlock.CHANNEL]. */
data class CodeBlocked(val by: CodeBlock, val channel: String? = null)

data class HealthItem(val check: HealthCheck, val result: HealthResult, val fix: HealthFix? = null)

enum class BackupTarget { LOCAL_FILE, GOOGLE_DRIVE }

enum class BackupError {
    NO_NETWORK, SIGN_IN_NEEDED,
    /** This build has no Google Cloud client id. */
    NOT_SET_UP,
    NO_SPACE, FOLDER_LOST,
    /** The file is locked and no password was given, or encryption is on and the phone has no password yet. */
    PASSWORD_NEEDED,
    WRONG_PASSWORD, BAD_FILE,
    /** Made by a newer version of the app. */
    NEWER_FILE,
    /** A restore writes messages, and only the default SMS app may do that. */
    NOT_DEFAULT_APP,
    /** It is the default SMS app, but the SMS permission is off. */
    SMS_ACCESS_OFF,
    /** Android stopped the backup; the next run goes on. */
    STOPPED,
    /** The last backup is there and can be used, but some pictures could not be read, so they are not in it. */
    INCOMPLETE,
    OTHER,
}

/** What the user sees before a restore. Nothing is written yet. */
data class RestorePreview(
    val createdAt: Long,
    /** Phone model that made the backup. */
    val device: String,
    val messages: Int,
    /** Messages that are not on this phone yet. */
    val new: Int,
    val firstDate: Long?,
    val lastDate: Long?,
    val pictures: Int,
    /** True = the file has a password. */
    val locked: Boolean,
    /** The backup has picture messages, but it was made without their pictures. */
    val picturesLeftOut: Boolean = false,
    /** Messages on this phone that lack a picture and get it from this file. */
    val picturesToAdd: Int = 0,
    /** Its settings lock the app, Money or a chat. On a phone without a screen lock everybody can open them. */
    val hasLock: Boolean = false,
    /** Pictures that were cut short or could not be opened when the backup was made. */
    val incompletePictures: Int = 0,
    /** Message marks and app data that merge even when the look stays as it is. */
    val hasAppData: Boolean = false,
) {
    /** False = a restore would change nothing here. */
    fun brings(withSettings: Boolean) = new > 0 || picturesToAdd > 0 || hasAppData || withSettings
}

/** One backup in the hidden Drive folder, of any phone. */
data class DriveCopy(
    val id: String,
    /** Phone model. */
    val device: String,
    val madeAt: Long,
    val sizeBytes: Long,
    /** True = it has a password. */
    val locked: Boolean,
    /** False = made by another phone, or before the app was installed again. */
    val thisPhone: Boolean,
) {
    /** For [BackupRepository.prepareRestore]. */
    val uri: String get() = URI_START + id

    companion object {
        const val URI_START = "drive:"
    }
}

sealed interface PasswordResult {
    /** Show the recovery key once. The app cannot show it again. */
    data class Saved(val recoveryKey: String) : PasswordResult { override fun toString() = "Saved" }
    data object NotTheSame : PasswordResult
    data object TooShort : PasswordResult
    /** The phone could not store it (no space). The old password still holds. */
    data object NotSaved : PasswordResult
}

data class BackupProgress(val restoring: Boolean, val target: BackupTarget, val done: Int, val total: Int)

/** A backup that Android stopped; the next run goes on with it. [percent] is 0 to 99: a complete backup is not waiting. */
data class WaitingBackup(val target: BackupTarget, /** Messages up to this time are in it. */ val madeAt: Long, val percent: Int)

data class BackupState(
    /** Email of the signed-in Google account, or null. */
    val driveAccount: String? = null,
    val lastLocalAt: Long? = null,
    val lastDriveAt: Long? = null,
    val lastSizeBytes: Long? = null,
    val running: BackupProgress? = null,
    val error: BackupError? = null,
    val waiting: List<WaitingBackup> = emptyList(),
    /** What went wrong in each place, for its own card. [error] is the newest of them. */
    val errors: Map<BackupTarget, BackupError> = emptyMap(),
    /** What went wrong in the last restore, import or export. Null after one that worked, also while [error] of an old backup stays. */
    val jobError: BackupError? = null,
    /** Size of all backups of this phone, in the folder and on Google Drive. Null = not known. */
    val usedBytes: Long? = null,
    /** How many backups of this phone each place holds now. A place that was not asked is missing. */
    val keptFiles: Map<BackupTarget, Int> = emptyMap(),
)

/**
 * The result of reading a backup back ("Test the backup"). [madeAt] = when the tested backup was made. With [error] the
 * backup cannot be used, except NO_NETWORK, NO_SPACE and PASSWORD_NEEDED, which mean that it could not be tested.
 */
data class BackupCheck(val target: BackupTarget, val checkedAt: Long, val madeAt: Long, val messages: Int, val pictures: Int, val error: BackupError? = null)

/** [filled] = messages that were there and got their picture from the file. [total] = all messages of the file; 0 = not known. */
data class ImportResult(val added: Int, val alreadyThere: Int, val failed: Int, val filled: Int = 0, val total: Int = 0, val incompletePictures: Int = 0)

enum class UndoKind { ARCHIVE, DELETE, SPAM, BLOCK, MOVE, MARK_READ, PIN, MUTE, SEND, REMINDER_DELETE, REMINDER_DONE, IGNORE, CATEGORY_DELETE, RULE_DELETE, CLEAN_UP, OTHER }

/** The action that can be undone now. One at a time: a new action replaces the old one. */
data class PendingUndo(
    val id: Long,
    val kind: UndoKind,
    /** How many chats or messages it touched, for "3 archived". */
    val count: Int,
    /** After this time the undo is gone. */
    val expiresAt: Long,
    /** True = the screen draws the Undo itself ([UndoRepository.showsItself]); the app's bar does not show it. */
    val shownByScreen: Boolean = false,
)
