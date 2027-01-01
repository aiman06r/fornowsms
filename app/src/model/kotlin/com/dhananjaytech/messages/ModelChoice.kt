package com.dhananjaytech.messages

import android.app.Application
import com.dhananjaytech.messages.ai.ModelTen
import com.dhananjaytech.messages.intel.ModelReader

/** A build with a model pack. The model opens at its first question. */
internal class ModelChoice(app: Application) {
    val model: ModelReader? = ModelTen(app)
}
