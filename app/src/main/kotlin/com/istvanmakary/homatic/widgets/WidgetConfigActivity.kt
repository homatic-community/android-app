package com.istvanmakary.homatic.widgets

import android.app.Activity
import android.appwidget.AppWidgetManager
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
import androidx.compose.material3.Checkbox
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.compose.runtime.produceState
import com.istvanmakary.homatic.core.exposure.EntityCatalog
import com.istvanmakary.homatic.core.exposure.WidgetCapacity
import com.istvanmakary.homatic.core.exposure.WidgetKind
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.HomaticTheme
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope

/**
 * Picks the entities of a widget from the exposure list ("Assistant, widgets & shortcuts"): opens when a widget is
 * placed (and from an empty widget). Exported only because the launcher starts it; it changes nothing but this widget's
 * list and never performs an action.
 */
class WidgetConfigActivity : ComponentActivity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Back out without choosing: the widget isn't placed.
        setResult(Activity.RESULT_CANCELED)
        appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        val kind = kindOf(appWidgetId)
        val phone = Phone.of(this)
        setContent {
            HomaticTheme(dark = isSystemInDarkTheme()) {
                AppBackground(Modifier.fillMaxSize()) {
                    val items by produceState<List<EntityCatalog.Item>?>(null) {
                        val exposed = phone.exposedItems(WidgetCapacity.domains(kind))
                        value = if (kind == WidgetKind.Switches) exposed else EntityCatalog.sensorsFirst(exposed)
                    }
                    val picked = remember { mutableStateListOf<String>().also { it.addAll(WidgetConfig.get(this@WidgetConfigActivity, appWidgetId)) } }
                    WidgetPicker(items, picked, WidgetCapacity.maxPicked(kind), kind) { save(kind, picked.toList()) }
                }
            }
        }
    }

    private fun kindOf(id: Int): WidgetKind {
        val cls = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className.orEmpty()
        return when {
            cls.endsWith("StateWidgetReceiver") -> WidgetKind.State
            cls.endsWith("StatesWidgetReceiver") -> WidgetKind.States
            else -> WidgetKind.Switches
        }
    }

    private fun save(kind: WidgetKind, ids: List<String>) {
        WidgetConfig.set(this, appWidgetId, ids)
        Phone.of(this).cache.request(ids)
        lifecycleScope.launch {
            runCatching {
                val glanceId = GlanceAppWidgetManager(this@WidgetConfigActivity).getGlanceIdBy(appWidgetId)
                when (kind) {
                    WidgetKind.Switches -> SwitchesWidget()
                    WidgetKind.State -> StateWidget()
                    WidgetKind.States -> StatesWidget()
                }.update(this@WidgetConfigActivity, glanceId)
            }
            setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            finish()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WidgetPicker(items: List<EntityCatalog.Item>?, picked: MutableList<String>, max: Int, kind: WidgetKind, onDone: () -> Unit) {
    var query by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        CenterAlignedTopAppBar(
            title = { Text(when (kind) { WidgetKind.State -> tr("Sensor or device"); WidgetKind.States -> tr("Sensors or devices"); WidgetKind.Switches -> tr("Devices") }) },
            actions = { TextButton(onClick = onDone) { Text(tr("Done")) } },
            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.Transparent),
        )
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, placeholder = { Text(tr("Search")) })
        when {
            items == null -> Text("…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            items.isEmpty() -> Text(
                tr("Nothing is turned on yet. Turn entities on in Homatic: Profile → Assistant, widgets & shortcuts."),
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp),
            )
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(EntityCatalog.search(query, items), key = { it.id }) { item ->
                    val on = item.id in picked
                    ListItem(
                        headlineContent = { Text(item.name, maxLines = 1) },
                        modifier = Modifier.clickable(role = Role.Checkbox) {
                            if (on) picked.remove(item.id)
                            else if (max == 1) { picked.clear(); picked.add(item.id) }
                            else if (picked.size < max) picked.add(item.id)
                        },
                        supportingContent = { Text(item.id, maxLines = 1) },
                        leadingContent = { MdiIcon(item.icon, MaterialTheme.colorScheme.primary, 24.dp) },
                        trailingContent = { Checkbox(on, null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
        }
    }
}
