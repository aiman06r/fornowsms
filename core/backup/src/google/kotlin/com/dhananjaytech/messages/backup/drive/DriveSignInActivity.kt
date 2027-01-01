package com.dhananjaytech.messages.backup.drive

import android.app.Activity
import android.content.Intent
import android.content.IntentSender
import android.os.Bundle
import com.dhananjaytech.messages.backup.BackupHost
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Holds Google's window for the account and the permission, and has no look of its own. The result is in
 * `BackupState`: the email address after a sign-in, SIGN_IN_NEEDED when the user said no.
 */
class DriveSignInActivity : Activity() {
    private val scope: CoroutineScope = MainScope()
    private val engine get() = (applicationContext as? BackupHost)?.backupEngine
    /** Google's window is open above this one, or was asked to open. */
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val engine = engine ?: return finish()
        // A turned phone makes this window again. Only Google's own window survives that, not the question before it.
        asked = savedInstanceState?.getBoolean(ASKED) ?: false
        if (asked) return
        scope.launch {
            when (val step = engine.startSignIn(intent.getStringExtra(EMAIL))) {
                is SignInStep.Ask -> try {
                    startIntentSenderForResult(step.window.intentSender, REQUEST, null, 0, 0, 0)
                    asked = true
                } catch (_: IntentSender.SendIntentException) {
                    engine.finishSignIn(null)
                    finish()
                }
                SignInStep.Done -> finish()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ASKED, asked)
    }

    @Deprecated("The replacement needs androidx.activity, which this module does not use.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val token = try {
            data?.let { Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(it).accessToken }
        } catch (_: ApiException) {
            null
        }
        // Not in this window's scope: it closes now, and the address is still to be asked.
        engine?.finishSignIn(token)
        finish()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        internal const val EMAIL = "email"
        internal const val ASKED = "asked"
        private const val REQUEST = 1
    }
}
