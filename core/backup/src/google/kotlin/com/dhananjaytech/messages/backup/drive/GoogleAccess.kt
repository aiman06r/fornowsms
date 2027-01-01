package com.dhananjaytech.messages.backup.drive

import android.accounts.Account
import android.content.Context
import android.content.Intent
import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.BackupProblem
import com.dhananjaytech.messages.backup.BuildConfig
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google's AuthorizationClient, with the one permission `drive.appdata`: the app sees only the hidden folder that it
 * made itself, never the user's other files. Google finds the app by its package name and signing key, so the client
 * id is not sent; it only says that the Google Cloud project exists.
 */
internal class GoogleAccess(private val context: Context) : GoogleSignIn {
    // Not before it is needed: a phone without Google Play must still open the app.
    private val client by lazy { Identity.getAuthorizationClient(context) }

    override suspend fun authorize(email: String?): SignInAnswer {
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE)))
        email?.let { request.setAccount(Account(it, "com.google")) }
        return client.authorize(request.build()).result().run { SignInAnswer(accessToken, pendingIntent.takeIf { hasResolution() }) }
    }

    override fun openWindow(email: String?) =
        context.startActivity(Intent(context, DriveSignInActivity::class.java).putExtra(DriveSignInActivity.EMAIL, email).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    override fun forAccount(email: String): DriveAccess = object : DriveAccess {
        override suspend fun token(): String {
            val answer = authorize(email)
            return answer.token?.takeIf { answer.window == null } ?: throw BackupException(BackupProblem.SIGN_IN_NEEDED)
        }

        override suspend fun forget(token: String) {
            runCatching { client.clearToken(ClearTokenRequest.builder().setToken(token).build()).result() }
        }
    }

    private suspend fun <T> Task<T>.result(): T = suspendCancellableCoroutine { wait ->
        addOnCompleteListener { task ->
            val error = task.exception
            when {
                task.isCanceled -> wait.cancel()
                error == null -> wait.resume(task.result)
                error is ApiException && error.statusCode in NETWORK -> wait.resumeWithException(BackupException(BackupProblem.NO_NETWORK, cause = error))
                else -> wait.resumeWithException(BackupException(BackupProblem.SIGN_IN_NEEDED, cause = error))
            }
        }
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        private val NETWORK = setOf(CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT)
    }
}

/** Null = this build has no Google Cloud client (`drive.clientId`). */
internal fun googleSignIn(context: Context): GoogleSignIn? = if (BuildConfig.DRIVE_CLIENT_ID.isEmpty()) null else GoogleAccess(context)
