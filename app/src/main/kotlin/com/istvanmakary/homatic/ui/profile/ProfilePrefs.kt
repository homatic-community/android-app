package com.istvanmakary.homatic.ui.profile

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.istvanmakary.homatic.core.profile.TextSize

/**
 * Profile-only preferences that [com.istvanmakary.homatic.AppSettings] doesn't hold yet (the in-app text size). Same
 * `settings` SharedPreferences file and iOS key (`text_size`), mirrored into Compose state; one instance per process so
 * [ProvideTextSize] (around the whole app) and the Appearance page see the same value. If AppSettings gains a
 * `textSize` property, this class can go.
 */
class ProfilePrefs private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var textSize by mutableStateOf(TextSize.parse(prefs.getString(KEY, "")))
        private set

    fun chooseTextSize(t: TextSize) {
        textSize = t
        prefs.edit().putString(KEY, t.raw).apply()
    }

    companion object {
        private const val KEY = "text_size"
        @Volatile private var instance: ProfilePrefs? = null

        fun of(context: Context): ProfilePrefs =
            instance ?: synchronized(this) { instance ?: ProfilePrefs(context).also { instance = it } }
    }
}

/**
 * The in-app text size (iOS `.textSize(_:)` on the root view): a fixed size replaces the system font scale for
 * everything inside; "System" leaves it alone. Wrap the whole app content (MainActivity `setContent`), inside the theme.
 */
@Composable
fun ProvideTextSize(content: @Composable () -> Unit) {
    val prefs = ProfilePrefs.of(LocalContext.current)
    ProvideTextSize(prefs.textSize, content)
}

/** [ProvideTextSize] with the size given (gallery / previews). */
@Composable
fun ProvideTextSize(size: TextSize, content: @Composable () -> Unit) {
    val scale = size.scale
    if (scale == null) content()
    else {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale), content = content)
    }
}
