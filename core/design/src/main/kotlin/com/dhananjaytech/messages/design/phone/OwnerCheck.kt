package com.dhananjaytech.messages.design.phone

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

/** The phone's own question for a fingerprint, face, PIN or pattern. The app never sees any of them. */
interface OwnerCheck {
    /** False when the phone has no screen lock, so there is nothing to ask for. Decide yourself what that means. */
    val ready: Boolean

    /** Asks once; a second call while the question is open does nothing. A wrong finger is not an answer yet. */
    fun ask(title: String, onResult: (passed: Boolean) -> Unit)
}

/** Replaces the phone in tests, where nobody can answer. */
val LocalOwnerCheck = compositionLocalOf<OwnerCheck?> { null }

/**
 * The check for a page that needs both answers. From Android 11 on it lies over the app. Before that it is a page of
 * the phone, so the app is in the background for a moment. The question goes away with the screen that asked.
 */
@Composable
fun rememberOwnerCheck(): OwnerCheck = LocalOwnerCheck.current ?: rememberPhoneCheck {}

/**
 * A key for one lock: it asks for the owner and then runs [onSuccess]. A phone without a screen lock has nothing to
 * check against, so there the lock opens at once. The answer also arrives when Android rebuilt the app meanwhile.
 */
@Composable
fun rememberOwnerKey(title: String, onSuccess: () -> Unit): () -> Unit {
    val open by rememberUpdatedState(onSuccess)
    val check = LocalOwnerCheck.current ?: rememberPhoneCheck { open() }
    return { if (check.ready) check.ask(title) { passed -> if (passed) open() } else open() }
}

/** [onLateSuccess] runs for a "yes" to a question of the screen before Android rebuilt it. */
@Composable
private fun rememberPhoneCheck(onLateSuccess: () -> Unit): OwnerCheck {
    val context = LocalContext.current
    val check = remember(context) { PhoneCheck(context) }
    val page = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val passed = result.resultCode == Activity.RESULT_OK
        if (!check.answer(passed) && passed) onLateSuccess()
    }
    check.openPage = page::launch
    DisposableEffect(check) { onDispose(check::stop) }
    return check
}

private class PhoneCheck(private val context: Context) : OwnerCheck {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private var waiting: ((Boolean) -> Unit)? = null
    private var signal: CancellationSignal? = null
    var openPage: (Intent) -> Unit = {}

    override val ready: Boolean get() = keyguard?.isDeviceSecure == true

    override fun ask(title: String, onResult: (passed: Boolean) -> Unit) {
        if (waiting != null) return
        waiting = onResult
        if (Build.VERSION.SDK_INT >= 30) return prompt(title)
        // A few phones have no such page.
        @Suppress("DEPRECATION")
        val opened = keyguard?.createConfirmDeviceCredentialIntent(title, null)?.let { runCatching { openPage(it) }.isSuccess } ?: false
        if (!opened) answer(false)
    }

    /** False when nobody waits for it. */
    fun answer(passed: Boolean): Boolean {
        val then = waiting ?: return false
        waiting = null
        signal = null
        then(passed)
        return true
    }

    fun stop() {
        waiting = null
        signal?.cancel()
        signal = null
    }

    @RequiresApi(30)
    private fun prompt(title: String) {
        val cancel = CancellationSignal().also { signal = it }
        BiometricPrompt.Builder(context).setTitle(title)
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL).build()
            .authenticate(
                cancel, context.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { answer(true) }

                    // The phone keeps asking after a wrong finger. This is the end: closed, or too many tries.
                    override fun onAuthenticationError(code: Int, text: CharSequence) { if (signal === cancel) answer(false) }
                },
            )
    }
}
