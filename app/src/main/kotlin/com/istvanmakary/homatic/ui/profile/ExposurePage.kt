package com.istvanmakary.homatic.ui.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.exposure.EntityCatalog
import com.istvanmakary.homatic.core.exposure.Exposure
import com.istvanmakary.homatic.core.exposure.ExposureCategory
import com.istvanmakary.homatic.core.exposure.ShortcutVariants
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.telemetry.TelemetryShape
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.shortcuts.AppShortcuts
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.widgets.Phone
import com.istvanmakary.homatic.widgets.PhoneIntegrations

/** The page's title: what the iOS "Siri, Widgets & Shortcuts" is on Android. */
fun exposureTitle() = tr("Assistant, widgets & shortcuts")

/**
 * Profile → Assistant, widgets & shortcuts: which entities the assistant, widgets, Quick Settings tiles, Device Controls
 * and app shortcuts may use, per category (sub-page) and per entity (iOS `SiriSettingsView`). `favourites` / `onPin`
 * add the shortcut options to an entity row that is turned on.
 */
@Composable
fun ExposurePage(
    items: List<EntityCatalog.Item>,
    exposure: Exposure,
    onChange: (Exposure) -> Unit,
    onBack: (() -> Unit)?,
    favourites: Set<String> = emptySet(),
    onFavourite: (String, Boolean) -> Unit = { _, _ -> },
    onPin: ((EntityCatalog.Item, String) -> Unit)? = null,
    initialCategory: String? = null,
) {
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    var query by rememberSaveable { mutableStateOf("") }
    val current = category?.let { id -> ExposureCategory.all.firstOrNull { it.id == id } }
    BackHandler(enabled = current != null) { category = null; query = "" }
    val palette = LocalPalette.current
    val categories = ExposureCategory.all.mapNotNull { c -> items.filter { it.domain in c.domains }.takeIf { it.isNotEmpty() }?.let { c to it } }

    ProfilePage(current?.title ?: exposureTitle(), if (current != null) ({ category = null; query = "" }) else onBack) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 12.dp), singleLine = true, placeholder = { Text(tr("Search")) })
        when {
            current != null -> {
                val list = items.filter { it.domain in current.domains }
                if (query.isEmpty()) ProfileSection(
                    footer = tr("With All on, entities added to Home Assistant later are included too; you can still turn single ones off below."),
                ) {
                    ProfileRow(tr("All"), icon = current.icon, trailing = { Toggle(current.id in exposure.allCategories) { onChange(exposure.setAll(it, current)) } })
                }
                ProfileSection {
                    entityRows(if (query.isEmpty()) list else EntityCatalog.search(query, list), exposure, onChange, favourites, onFavourite, onPin)
                }
            }
            query.isNotEmpty() -> ProfileSection { entityRows(EntityCatalog.search(query, items), exposure, onChange, favourites, onFavourite, onPin) }
            else -> {
                ProfileSection(
                    footer = tr("Only what is turned on here can be used by the assistant, widgets, Quick Settings tiles, Device Controls and shortcuts. Stored only on this device; nothing changes in HA."),
                ) {
                    categories.forEachIndexed { i, (c, list) ->
                        if (i > 0) RowDivider(inset = true)
                        ProfileRow(c.title, icon = c.icon, value = summary(c, list, exposure), chevron = true, onClick = { category = c.id })
                    }
                }
                if (items.isEmpty()) Text(
                    tr("The list fills in once the app has connected to Home Assistant."), color = palette.secondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun entityRows(
    list: List<EntityCatalog.Item>, exposure: Exposure, onChange: (Exposure) -> Unit,
    favourites: Set<String>, onFavourite: (String, Boolean) -> Unit, onPin: ((EntityCatalog.Item, String) -> Unit)?,
) {
    list.forEachIndexed { i, item ->
        if (i > 0) RowDivider(inset = true)
        val on = exposure.isExposed(item.id)
        val shortcut = on && item.domain in AppShortcuts.domains
        ProfileRow(item.name, icon = item.icon, detail = item.id, trailing = {
            if (shortcut) {
                val fav = item.id in favourites
                Box(Modifier.size(36.dp).clickable { onFavourite(item.id, !fav) }, contentAlignment = Alignment.Center) {
                    MdiIcon(if (fav) "mdi:star" else "mdi:star-outline", if (fav) Theme.accent else LocalPalette.current.tertiary, 22.dp)
                }
                if (onPin != null) {
                    var menu by remember { mutableStateOf(false) }
                    val variants = ShortcutVariants.of(item.domain)
                    Box {
                        Box(Modifier.size(36.dp).clickable { if (variants.size == 1) onPin(item, variants[0]) else menu = true }, contentAlignment = Alignment.Center) {
                            MdiIcon("mdi:cellphone-arrow-down", LocalPalette.current.tertiary, 22.dp)
                        }
                        DropdownMenu(menu, { menu = false }) {
                            variants.forEach { kind ->
                                DropdownMenuItem(text = { Text(AppShortcuts.variantTitle(item.domain, kind)) }, onClick = { menu = false; onPin(item, kind) })
                            }
                        }
                    }
                }
            }
            Toggle(on) { onChange(exposure.set(it, item.id)) }
        })
    }
}

@Composable
private fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit) =
    Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Theme.accent, checkedThumbColor = Color.White))

private fun summary(c: ExposureCategory, list: List<EntityCatalog.Item>, x: Exposure): String {
    val on = list.count { x.isExposed(it.id) }
    return when {
        c.id in x.allCategories && on == list.size -> tr("All")
        on == 0 -> tr("None")
        else -> tr("%lld / %lld", on, list.size)
    }
}

/** The Profile entry: owns the saved choice and tells widgets, tiles, controls and shortcuts when it changes. */
@Composable
fun ExposureScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = LocalStore.current
    val phone = remember { Phone.of(context) }
    var exposure by remember { mutableStateOf(phone.exposure()) }
    var favourites by remember { mutableStateOf(AppShortcuts.favourites(context).toSet()) }
    val entityIDs by store.entityIDs.collectAsState()
    // The saved catalog; before the first save (never connected here yet), the live entities.
    val items = remember(entityIDs) {
        phone.catalog.load().ifEmpty { EntityCatalog.items(store.allEntities(), store::isSecondary).also { phone.catalog.save(it) } }
    }
    LaunchedEffect(Unit) { Telemetry.signal("Feature.siriSettings") }
    ExposurePage(
        items, exposure,
        onChange = { x ->
            exposure = x
            Telemetry.signal("Settings.siriExposure", mapOf("allCategories" to TelemetryShape.bucket(x.allCategories.size), "included" to TelemetryShape.bucket(x.included.size)))
            phone.saveExposure(x)
            PhoneIntegrations.reloadAll(context)
        },
        onBack = onBack,
        favourites = favourites,
        onFavourite = { id, on -> AppShortcuts.setFavourite(context, id, on); favourites = AppShortcuts.favourites(context).toSet() },
        onPin = if (AppShortcuts.canPin(context)) ({ item, kind -> AppShortcuts.pin(context, item, kind) }) else null,
    )
}
