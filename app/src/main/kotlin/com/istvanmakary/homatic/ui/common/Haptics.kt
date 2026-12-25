package com.istvanmakary.homatic.ui.common

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/**
 * The app's haptics on Android's own feedback types (iOS `Actions.haptic()` / `selection()` / error notification),
 * so they feel like the platform and follow the system's touch-feedback setting. Older Android versions get the
 * nearest type the system supports.
 *  - [toggled]: a switch / light turned on or off by a tap (iOS light impact).
 *  - [confirm]: a button, scene, script or service call (iOS light impact).
 *  - [tick]: a slider step, a −/+ press, a picker change (iOS selection).
 *  - [dragStart]: hold-then-drag starts adjusting (iOS medium impact).
 *  - [longPress]: a long press that opens something.
 *  - [reject]: an action failed (iOS error notification).
 */
fun HapticFeedback.toggled(turnedOn: Boolean) = performHapticFeedback(if (turnedOn) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
fun HapticFeedback.confirm() = performHapticFeedback(HapticFeedbackType.Confirm)
fun HapticFeedback.tick() = performHapticFeedback(HapticFeedbackType.SegmentTick)
fun HapticFeedback.dragStart() = performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
fun HapticFeedback.longPress() = performHapticFeedback(HapticFeedbackType.LongPress)
fun HapticFeedback.reject() = performHapticFeedback(HapticFeedbackType.Reject)
