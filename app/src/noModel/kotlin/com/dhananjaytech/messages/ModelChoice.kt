package com.dhananjaytech.messages

import android.app.Application
import com.dhananjaytech.messages.intel.ModelReader

/** A build without a model pack (see `modelPack` in build-logic): the rules sort alone, and the app has no LiteRT library. */
internal class ModelChoice(@Suppress("UNUSED_PARAMETER") app: Application) {
    val model: ModelReader? = null
}
