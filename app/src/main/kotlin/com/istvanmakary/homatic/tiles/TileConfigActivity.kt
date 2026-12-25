package com.istvanmakary.homatic.tiles

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.exposure.EntityCatalog
import com.istvanmakary.homatic.core.exposure.WidgetCapacity
import com.istvanmakary.homatic.core.exposure.WidgetKind
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.HomaticTheme
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.widgets.Phone

/**
 * Long-press on a Quick Settings tile ("Device 1…4"): picks which exposed device it shows. Exported because the system
 * starts it (`QS_TILE_PREFERENCES`); it only edits the tile's choice and never performs an action.
 */
class TileConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fromTile = (if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra<ComponentName>(Intent.EXTRA_COMPONENT_NAME))?.className
        val slot = when {
            fromTile?.endsWith("EntityTile1") == true -> 1
            fromTile?.endsWith("EntityTile2") == true -> 2
            fromTile?.endsWith("EntityTile3") == true -> 3
            fromTile?.endsWith("EntityTile4") == true -> 4
            else -> 0 // the system didn't say which tile: the user picks the slot too
        }
        val phone = Phone.of(this)
        setContent {
            HomaticTheme(dark = isSystemInDarkTheme()) {
                AppBackground(Modifier.fillMaxSize()) {
                    var chosenSlot by remember { mutableIntStateOf(slot) }
                    var query by remember { mutableStateOf("") }
                    val items by produceState<List<EntityCatalog.Item>?>(null) {
                        value = EntityCatalog.sensorsFirst(phone.exposedItems(WidgetCapacity.domains(WidgetKind.Switches))).filter { it.domain != "sensor" && it.domain != "binary_sensor" }
                    }
                    val palette = LocalPalette.current
                    Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Device"), color = palette.primary, modifier = Modifier.weight(1f))
                            TextButton(onClick = { finish() }) { Text(tr("Done"), color = Theme.accent) }
                        }
                        if (slot == 0) Row { for (s in 1..TileConfig.SLOTS) Row(Modifier.clickable { chosenSlot = s }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(chosenSlot == s, { chosenSlot = s }); Text("$s", color = palette.primary, modifier = Modifier.padding(end = 12.dp))
                        } }
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(tr("Search")) })
                        val list = items
                        if (list == null) Text("…", color = palette.secondary, modifier = Modifier.padding(16.dp))
                        else if (list.isEmpty()) Text(
                            tr("Nothing is turned on yet. Turn entities on in Homatic: Profile → Assistant, widgets & shortcuts."),
                            color = palette.secondary, modifier = Modifier.padding(16.dp),
                        ) else LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(EntityCatalog.search(query, list), key = { it.id }) { item ->
                                val on = chosenSlot > 0 && TileConfig.get(this@TileConfigActivity, chosenSlot) == item.id
                                var refresh by remember { mutableIntStateOf(0) }
                                Row(
                                    Modifier.fillMaxWidth().clickable(enabled = chosenSlot > 0) {
                                        TileConfig.set(this@TileConfigActivity, chosenSlot, if (on) null else item.id)
                                        refresh++
                                        if (slot != 0 && !on) finish()
                                    }.padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    MdiIcon(item.icon, Theme.accent, 24.dp)
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        Text(item.name, color = palette.primary, maxLines = 1)
                                        Text(item.id, color = palette.secondary, maxLines = 1)
                                    }
                                    RadioButton(refresh >= 0 && on, null)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
