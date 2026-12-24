package com.istvanmakary.homatic

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Small app preferences (iOS `@AppStorage`): never secrets – those live in [platform.SecureCredentialStore].
 * Backed by SharedPreferences, mirrored into Compose state so the UI follows changes.
 */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    enum class Appearance { dark, light, system }

    var onboardingDone by pref("onboarding_done", false)
    var appearance by mutableStateOf(runCatching { Appearance.valueOf(prefs.getString("appearance", "dark")!!) }.getOrDefault(Appearance.dark))
        private set
    var lastDashboard by stringPref("last_dashboard")
    /** The app's own dashboard order, one id per line ([core.DashboardOrder.apply]); empty = HA sidebar order. */
    var dashboardOrder by stringPref("dashboard_order")

    fun chooseAppearance(a: Appearance) { appearance = a; prefs.edit().putString("appearance", a.name).apply() }

    private fun pref(key: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        var state = mutableStateOf(prefs.getBoolean(key, default))
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) {
            state.value = value; prefs.edit().putBoolean(key, value).apply()
        }
    }

    private fun stringPref(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, String> {
        var state = mutableStateOf(prefs.getString(key, "") ?: "")
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String) {
            state.value = value; prefs.edit().putString(key, value).apply()
        }
    }
}
