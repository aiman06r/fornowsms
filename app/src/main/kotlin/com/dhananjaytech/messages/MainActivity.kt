package com.dhananjaytech.messages

import android.animation.ValueAnimator
import android.content.ContentResolver
import android.content.Context
import android.app.Activity
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.ContactsContract
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.LinearInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.IntentCompat
import androidx.core.os.BundleCompat
import androidx.lifecycle.lifecycleScope
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.DeepLink
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Where a notification, a shortcut or another app wants to go, until the navigation has opened it. A newer one replaces it. */
    private var link by mutableStateOf<DeepLink?>(null)
    /** The intent of [link], saved with the page: Android can make the page again before the link is opened. */
    private var asking: Intent? = null
    private fun follow(intent: Intent) { intent.toDeepLink(this)?.let { link = it; asking = intent } }

    /** When the app itself last opened a page or a question of the phone that gives an answer back. See [AwayLock]. */
    private var askedAt = 0L
    internal fun asked() { askedAt = SystemClock.elapsedRealtime() }
    private val outside = Outside { SystemClock.elapsedRealtime() - askedAt < 3_000 }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(ShellMemory.localized(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        applyDebugIntent(this, intent)
        // First of all: the settings and the database open while Android makes the window.
        val app = application as MessagesApplication
        val graph = app.graph()
        ShellMemory.paintWindow(this) // The user's own background before the first frame: no white flash.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        fadeSplashMark()
        ActivityCompat.setPermissionCompatDelegate(PermissionQuestions)
        (if (savedInstanceState == null) intent else BundleCompat.getParcelable(savedInstanceState, ASKING, Intent::class.java))?.let(::follow)
        fullyDrawnReporter.addOnReportDrawnListener { app.firstRowsDrawn() }
        // Runs at once when the graph is there, as after a change of the window.
        lifecycleScope.launch {
            val end = SystemClock.uptimeMillis() + SPLASH_WAIT
            if (!graph.isCompleted) holdFirstFrame { graph.isCompleted || SystemClock.uptimeMillis() > end }
            val made = graph.await()
            setContent { MessagesApp(made, link, outside, updates = { app.updates }, onLinkOpened = { link = null; asking = null }) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        asking?.let { outState.putParcelable(ASKING, it) }
    }

    /** The splash stays until there is something to draw, and the main thread stays free for that time. */
    private fun holdFirstFrame(ready: () -> Boolean) {
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!ready()) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    // A picker, the page for the SMS role, the phone's PIN page on old versions. A page without an answer (a share, the
    // dialler, the browser) has the number -1: there the user leaves the app.
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (requestCode >= 0) askedAt = SystemClock.elapsedRealtime()
        super.startActivityForResult(intent, requestCode, options)
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun startIntentSenderForResult(intent: IntentSender, requestCode: Int, fillInIntent: Intent?, flagsMask: Int, flagsValues: Int, extraFlags: Int, options: Bundle?) {
        if (requestCode >= 0) askedAt = SystemClock.elapsedRealtime()
        super.startIntentSenderForResult(intent, requestCode, fillInIntent, flagsMask, flagsValues, extraFlags, options)
    }

    /** Android 10 and later: the list of recent apps opens without a pause. See [Outside]. */
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        // Two apps side by side: the page stays in front of the user while the other app is the first one.
        if (isTopResumedActivity || !isInMultiWindowMode) outside.onTop(isTopResumedActivity)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        (application as MessagesApplication).userActs()
        return super.dispatchTouchEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        outside.onLink()
        setIntent(intent)
        if (applyDebugIntent(this, intent)) return recreate()
        follow(intent)
    }

    /** The system splash goes as soon as the first frame is ready. Only its mark fades, in 120 ms. */
    private fun fadeSplashMark() {
        if (Build.VERSION.SDK_INT < 31) return
        splashScreen.setOnExitAnimationListener { splash ->
            if (!ValueAnimator.areAnimatorsEnabled()) return@setOnExitAnimationListener splash.remove()
            splash.animate().alpha(0f).setDuration(120).setInterpolator(LinearInterpolator()).withEndAction { splash.remove() }.start()
        }
    }

    private companion object {
        const val ASKING = "asking"
        /** When the settings take longer, the storage does not answer. Then the window shows its background alone. */
        const val SPLASH_WAIT = 3_000L
    }
}

/** A permission question does not go through `startActivityForResult` of the page: AndroidX tells it here first. */
private object PermissionQuestions : ActivityCompat.PermissionCompatDelegate {
    override fun requestPermissions(activity: Activity, permissions: Array<String>, requestCode: Int): Boolean {
        (activity as? MainActivity)?.asked()
        return false // Android asks as always.
    }

    override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) = false
}

private val SMS_SCHEMES = setOf("sms", "smsto", "mms", "mmsto")
private val SMS_PROVIDERS = setOf("sms", "mms", "mms-sms")
private val CONTACT_CARDS = setOf("as_vcard", "as_multi_vcard")

/** Our own links, `sms:` `smsto:` `mms:` `mmsto:` links of other apps, and text and files shared to us. */
internal fun Intent.toDeepLink(context: Context): DeepLink? {
    DeepLink.parse(dataString)?.let { return it }
    val scheme = data?.scheme
    val shared = action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE
    if (scheme !in SMS_SCHEMES && !shared) return null
    // Cut first, then decode each piece once: an "&" in the text is written %26.
    val part = if (scheme in SMS_SCHEMES) data?.encodedSchemeSpecificPart.orEmpty() else ""
    val to = Uri.decode(part.substringBefore('?')).split(',', ';').map(String::trim).filter(String::isNotEmpty)
    val query = part.substringAfter('?', "").split('&').firstOrNull { it.startsWith("body=") }?.removePrefix("body=")?.let(Uri::decode)
    val body = getStringExtra("sms_body") ?: getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: query.orEmpty()
    val files = when (action) {
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(this, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }.filter { it.isFromAnotherApp(context) }
    return DeepLink.Compose(to, body, files.map { file ->
        // The other app is asked only when its share does not name the type: this runs on the main thread, and it may be slow or throw.
        Attachment(file.toString(), type?.takeIf { '*' !in it && '/' in it } ?: runCatching { context.contentResolver.getType(file) }.getOrNull() ?: type ?: "*/*")
    })
}

/**
 * Only a `content:` address of another app may become an attachment. A `file:` address, or one of our own providers,
 * would be opened with this app's own rights: another app could so put our private files into a message.
 */
internal fun Uri.isFromAnotherApp(context: Context): Boolean {
    if (scheme != ContentResolver.SCHEME_CONTENT) return false
    // "10@media" names the user 10 of the provider "media".
    val provider = authority?.substringAfterLast('@').orEmpty()
    if (provider.isEmpty()) return false
    val ours = context.packageName
    if (provider == ours || provider.startsWith("$ours.")) return false
    // Android lets the SMS app read these, and almost no other app: an address of them from outside is not the sender's own.
    if (provider in SMS_PROVIDERS) return false
    // The same for contacts, except a contact's card, which the Contacts app shares in this form.
    if (provider == ContactsContract.AUTHORITY && pathSegments.getOrNull(1) !in CONTACT_CARDS) return false
    return context.packageManager.resolveContentProvider(provider, 0)?.packageName != ours
}
