package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.cards.TemplateLogic
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The latest result of a live Jinja template (iOS `TemplateResult`). */
@Stable
class TemplateState {
    var value by mutableStateOf<JSON?>(null)
    var error by mutableStateOf<String?>(null)

    /** The result as display text; empty while nothing arrived. */
    val text: String get() = TemplateLogic.text(value)
    val stringValue: String? get() = value.string
}

/**
 * Live Jinja template rendering via a `render_template` subscription, resubscribed on reconnect (store epoch) or when
 * the template / variables change, released when the composable leaves. Text without `{{` / `{%` is its own result.
 * `template == null` subscribes nothing.
 */
@Composable
fun rememberTemplate(template: String?, variables: Map<String, JSON> = emptyMap()): TemplateState {
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    val state = remember { TemplateState() }
    LaunchedEffect(store, epoch, template, variables) {
        if (template == null) return@LaunchedEffect
        if (!TemplateLogic.isTemplate(template)) { state.value = JsonPrimitive(template); return@LaunchedEffect }
        var id: Int? = null
        try {
            id = store.connection.subscribe(
                jsonOf("type" to "render_template", "template" to template, "variables" to JsonObject(variables), "report_errors" to true, "strict" to false),
            ) { ev ->
                ev["result"]?.let { state.value = it; state.error = null }
                ev["error"].string?.let { state.error = it }
            }
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            state.error = e.message
        } finally {
            id?.let { store.connection.unsubscribe(it) }
        }
    }
    return state
}

/** Renders a template string live (iOS `TemplateText`); `entityID` is the template's `entity`. */
@Composable
fun TemplateText(template: String, entityID: String? = null, content: @Composable (String) -> Unit) {
    val vars = remember(entityID) { TemplateLogic.variables(entityID) }
    content(rememberTemplate(template, vars).text)
}

/** The round icon of tiles and toggles (iOS `EntityIcon`): glyph in a tinted circle, a spinner while the action is slow. */
@Composable
fun GlyphCircle(icon: String?, tint: Color, size: Dp = 36.dp, filled: Boolean = false, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).background(tint.copy(alpha = if (filled) 0.2f else 0.12f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        PendingIndicator(size * 0.55f) { MdiIcon(icon, tint, size * 0.55f) }
    }
}
