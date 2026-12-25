package com.istvanmakary.homatic.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.lovelace.Actions

/**
 * Per-dashboard UI state the cards drive (iOS `DashboardContext`): Bubble pop-ups, the more-info sheet, a pending
 * confirmation, navigation. The dashboard screen presents what's set here.
 */
class DashboardContext {
    var popups by mutableStateOf<Map<String, JSON>>(emptyMap())
    var presentedPopup by mutableStateOf<String?>(null)
    var moreInfoEntity by mutableStateOf<String?>(null)
    /** The card's `icon` for the more-info sheet (the entity alone doesn't know it). */
    var moreInfoIcon by mutableStateOf<String?>(null)
    var pendingConfirmation by mutableStateOf<PendingAction?>(null)
    var navigateToPath by mutableStateOf<String?>(null)
    /** `url` actions: opened in a Custom Tab by the screen. */
    var openUrl: (String) -> Unit = {}
    /** Haptic after a tap toggle (`true`: turned on) / a service call (`null`) – iOS `Actions.haptic()`; set by the screen, a no-op in tests. */
    var haptic: (turnedOn: Boolean?) -> Unit = {}

    data class PendingAction(val text: String, val run: () -> Unit)

    /** Collects standalone Bubble Card pop-ups anywhere in the dashboard config. */
    fun indexPopups(config: JSON) { popups = Actions.indexPopups(config) }
}

val LocalDashboard = compositionLocalOf { DashboardContext() }

/** The surrounding card's action is still running after 300 ms (`HAStore.slow`): its pending indicators spin. */
val LocalActionPending = compositionLocalOf { false }

/** Gallery screenshots: spinners and animations hold still. */
val LocalStillFrames = compositionLocalOf { false }
