package com.dhananjaytech.messages.design

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import java.io.File

/**
 * A picture that a test looks into. It is taken in a plain test run too, not only while pictures are recorded, and an
 * old [file] can never stand in for it.
 */
@OptIn(ExperimentalRoborazziApi::class)
internal fun frame(file: File, capture: (RoborazziOptions) -> Unit): Bitmap {
    file.delete()
    capture(RoborazziOptions(taskType = RoborazziTaskType.Record))
    return BitmapFactory.decodeFile(file.path)
}
