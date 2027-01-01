package com.dhananjaytech.messages.backup.drive

import android.app.PendingIntent

/**
 * Asks Google for an account and for the key to the app's own Drive folder. `src/google` has the real one, with Google's
 * library, which is not free software. A build with -Pmessages.google=off has `src/noGoogle` instead: no Drive backup.
 */
internal interface GoogleSignIn {
    /** [email] null = Google shows the account list. */
    suspend fun authorize(email: String?): SignInAnswer
    /** Opens the page that asks the user. Its result goes to `BackupEngine.finishSignIn`. */
    fun openWindow(email: String?)
    /** Keys of this account only, whatever the user chooses meanwhile. */
    fun forAccount(email: String): DriveAccess
}

/** With a [window] the user must answer first. */
internal class SignInAnswer(val token: String?, val window: PendingIntent?)

/** What the sign-in window hands back to the app. */
internal sealed interface SignInStep {
    data class Ask(val window: PendingIntent) : SignInStep
    data object Done : SignInStep
}
