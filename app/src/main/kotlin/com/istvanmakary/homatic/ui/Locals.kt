package com.istvanmakary.homatic.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.HAStore

/** The store every card reads (iOS `@Environment(HAStore.self)`). */
val LocalStore = staticCompositionLocalOf<HAStore> { error("no HAStore provided") }

/** Width the dashboard is laid out in (dp ≈ CSS px ≈ iOS pt): screen visibility conditions, section columns. */
val LocalScreenWidth = compositionLocalOf { 390.0 }

/** One entity's live state: only the composables reading it recompose when it changes. */
@Composable
fun entityState(id: String): State<Entity> {
    val store = LocalStore.current
    val model = remember(store, id) { store.entity(id) }
    return model.flow.collectAsState()
}

/** `(String) -> Entity?` for the pure :core logic (visibility, actions), reading current values without subscribing. */
@Composable
fun entityLookup(): (String) -> Entity? {
    val store = LocalStore.current
    return remember(store) { { id: String -> store.entity(id).value } }
}

/** Every `entity` id a visibility / conditions tree refers to. */
fun referencedEntities(j: com.istvanmakary.homatic.core.JSON?): Set<String> {
    val out = LinkedHashSet<String>()
    fun walk(x: com.istvanmakary.homatic.core.JSON?) {
        when (x) {
            is kotlinx.serialization.json.JsonArray -> x.forEach(::walk)
            is kotlinx.serialization.json.JsonObject -> {
                (x["entity"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.let { out += it.content }
                x["conditions"]?.let(::walk)
            }
            else -> {}
        }
    }
    walk(j)
    return out
}

/**
 * Whether `conditions` hold, recomposing only when one of the entities they mention changes (or the width does).
 * `extra` (a conditional card's `conditions`) must also hold.
 */
@Composable
fun visibleWhen(conditions: com.istvanmakary.homatic.core.JSON?, extra: com.istvanmakary.homatic.core.JSON? = null): Boolean {
    if (conditions == null && extra == null) return true
    val store = LocalStore.current
    val width = LocalScreenWidth.current
    val ids = remember(conditions, extra) { (referencedEntities(conditions) + referencedEntities(extra)).toList() }
    val flow = remember(store, ids) {
        if (ids.isEmpty()) kotlinx.coroutines.flow.flowOf(Unit)
        else kotlinx.coroutines.flow.combine(ids.map { store.entity(it).flow }) { }
    }
    flow.collectAsState(Unit).value
    val lookup = { id: String -> store.entity(id).value }
    return com.istvanmakary.homatic.core.lovelace.Visibility.isVisible(conditions, width, lookup) &&
        (extra == null || com.istvanmakary.homatic.core.lovelace.Visibility.isVisible(extra, width, lookup))
}
