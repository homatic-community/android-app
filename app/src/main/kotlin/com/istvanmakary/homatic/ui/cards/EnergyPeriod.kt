package com.istvanmakary.homatic.ui.cards

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.istvanmakary.homatic.core.charts.EnergyRange

/**
 * The period the energy cards show (iOS `DashboardContext.energy`): `energy-date-selection` moves it, every energy
 * card of the dashboard follows. The dashboard screen should provide one [LocalEnergyPeriod] per dashboard; without
 * a provider all energy cards share [EnergyPeriodState.Shared].
 */
class EnergyPeriodState {
    var range by mutableStateOf(EnergyRange())

    companion object { val Shared = EnergyPeriodState() }
}

val LocalEnergyPeriod = compositionLocalOf { EnergyPeriodState.Shared }
