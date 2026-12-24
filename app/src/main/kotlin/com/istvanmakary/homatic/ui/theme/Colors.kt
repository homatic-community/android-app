package com.istvanmakary.homatic.ui.theme

import androidx.compose.ui.graphics.Color
import com.istvanmakary.homatic.core.format.Rgba

/** :core colours (`Rgba`) as Compose colours. */
val Rgba.color: Color get() = Color(argb)
