package com.dhananjaytech.messages.chat.common

import androidx.compose.ui.graphics.vector.ImageVector
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.intel.Detail

internal fun Detail.Trip.Mode.icon(): ImageVector = when (this) {
    Detail.Trip.Mode.TRAIN, Detail.Trip.Mode.METRO -> LineIcons.Train
    Detail.Trip.Mode.FLIGHT -> LineIcons.Plane
    Detail.Trip.Mode.BUS -> LineIcons.Bus
    Detail.Trip.Mode.CAB -> LineIcons.Car
    Detail.Trip.Mode.SHIP -> LineIcons.Ship
}
