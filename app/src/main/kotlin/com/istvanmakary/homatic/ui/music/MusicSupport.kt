package com.istvanmakary.homatic.ui.music

import com.istvanmakary.homatic.ui.common.confirm
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.music.MAItem
import com.istvanmakary.homatic.core.music.MAMediaType
import com.istvanmakary.homatic.core.music.MusicModel
import com.istvanmakary.homatic.core.music.MusicPrefs
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass

/** The store's [MusicModel] for the music screens. */
val LocalMusic = staticCompositionLocalOf<MusicModel> { error("no MusicModel provided") }

/**
 * The model, read so the caller recomposes when anything it derives from changes (the players' own entity updates, MA's
 * player / provider lists, the selection). Inline: the read belongs to the caller's scope.
 */
@Composable
inline fun music(): MusicModel {
    val m = LocalMusic.current
    m.version.collectAsState(0).value
    return m
}

/** Pushed pages of the music stack (the home is the root). */
sealed interface MusicRoute {
    data class Category(val type: MAMediaType) : MusicRoute
    data class Detail(val item: MAItem) : MusicRoute
}

/** The music screens' back stack (iOS `NavigationStack` with `MAItem` / `MusicCategory` destinations). */
class MusicNav {
    val stack = mutableStateListOf<MusicRoute>()
    fun open(item: MAItem) { stack += MusicRoute.Detail(item) }
    fun open(type: MAMediaType) { stack += MusicRoute.Category(type) }
    /** Pops one page (nothing at the root). */
    fun back() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
}

val LocalMusicNav = staticCompositionLocalOf { MusicNav() }

/** Device-local music settings in SharedPreferences (selected player, switched-off sources, recent searches). */
class SharedMusicPrefs(context: Context) : MusicPrefs {
    private val p = context.applicationContext.getSharedPreferences("music", Context.MODE_PRIVATE)
    override fun string(key: String): String? = p.getString(key, null)
    override fun list(key: String): List<String>? = p.getString(key, null)?.split('\n')?.filter { it.isNotEmpty() }
    override fun put(key: String, value: String) { p.edit().putString(key, value).apply() }
    override fun put(key: String, value: List<String>) { p.edit().putString(key, value.joinToString("\n")).apply() }
    override fun remove(key: String) { p.edit().remove(key).apply() }
}

/** Provides the [MusicModel] (made on first use, persisted in SharedPreferences) and the haptic tick to the music screens. */
@Composable
fun MusicProvider(store: HAStore, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val model = remember(store) { MusicModel.of(store) { SharedMusicPrefs(context) } }
    val haptics = LocalHapticFeedback.current
    SideEffect { model.onHaptic = { haptics.confirm() } }
    CompositionLocalProvider(LocalMusic provides model, content = content)
}

/** iOS `.pink` / `.orange`. */
val Pink = Color(0xFFFF2D55)
val Orange = Color(0xFFFF9F0A)

/** Section title with an optional trailing link. */
@Composable
fun MusicSectionHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    val palette = LocalPalette.current
    Row(modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = Typo.sectionTitle, color = palette.primary, modifier = Modifier.padding(end = 8.dp))
        trailing()
    }
}

/** iOS `.card(padding:)`: the translucent card surface. */
@Composable
fun Modifier.musicCard(padding: androidx.compose.ui.unit.Dp = 14.dp): Modifier {
    val palette = LocalPalette.current
    return this.glass(palette).padding(padding)
}

internal val RoundedChip = RoundedCornerShape(50)

/** A filled / outlined pill (search type chips). */
@Composable
fun Modifier.pill(selected: Boolean): Modifier {
    val palette = LocalPalette.current
    return if (selected) background(com.istvanmakary.homatic.ui.theme.Theme.accent, RoundedChip)
    else background(palette.secondary.copy(alpha = 0.15f), RoundedChip)
}

@Composable
internal fun Modifier.hairline(color: Color, shape: androidx.compose.ui.graphics.Shape) = border(0.8.dp, color, shape)

/** iOS `.body` (17 pt). */
val Body17 = androidx.compose.ui.text.TextStyle(fontSize = 17.sp)
