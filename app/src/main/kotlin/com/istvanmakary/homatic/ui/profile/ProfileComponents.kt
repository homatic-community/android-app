package com.istvanmakary.homatic.ui.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.ui.common.HomaticTopBar
import com.istvanmakary.homatic.ui.common.SectionCard
import com.istvanmakary.homatic.ui.common.SectionDivider
import com.istvanmakary.homatic.ui.common.SectionHeader
import com.istvanmakary.homatic.ui.icons.MdiIcon

/*
 * The Profile pages in Material 3: a top app bar, titled sections of `ListItem`s on a Material card, a footer note.
 * Shared by every page of the Profile tab (behaviour as the iOS `List` / `Form`, presentation native to Android).
 */

/** Destructive actions and errors (the scheme's error role). */
internal val Destructive: Color @Composable get() = MaterialTheme.colorScheme.error
/** Warnings (the scheme's tertiary role). */
internal val Warning: Color @Composable get() = MaterialTheme.colorScheme.tertiary
/** Positive state (the scheme's primary role). */
internal val Positive: Color @Composable get() = MaterialTheme.colorScheme.primary

/** A pushed page: top app bar with back arrow, title, optional trailing action (Save), scrolling body on the app background. */
@Composable
fun ProfilePage(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    scrolls: Boolean = true,
    /** false: the body runs edge to edge (a WebView). */
    padded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        HomaticTopBar(title, onBack, actions = { trailing?.invoke() })
        val body = Modifier.weight(1f).fillMaxWidth()
        Column(
            (if (scrolls) body.verticalScroll(rememberScrollState()) else body).then(if (padded) Modifier.padding(bottom = 24.dp) else Modifier),
            content = content,
        )
    }
}

/** A text button in the top bar (Save). */
@Composable
fun TitleAction(title: String, onClick: () -> Unit) {
    TextButton(onClick) { Text(title) }
}

/** Header above, a Material card of rows, footer note below (SwiftUI `Section`). */
@Composable
fun ProfileSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    footerColor: Color? = null,
    footerIcon: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(top = if (header == null) 12.dp else 4.dp)) {
        if (header != null) SectionHeader(header)
        SectionCard(content = content)
        if (footer != null) {
            val color = footerColor ?: MaterialTheme.colorScheme.onSurfaceVariant
            Row(Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                if (footerIcon != null) MdiIcon(footerIcon, color, 16.dp, Modifier.padding(top = 2.dp))
                Text(footer, style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
    }
}

/** Between two rows of a card. */
@Composable
fun RowDivider(@Suppress("UNUSED_PARAMETER") inset: Boolean = false) = SectionDivider()

/**
 * One row (a Material `ListItem`): optional leading icon, title (+ supporting line), a value on the right, a chevron
 * when it opens a page. `titleColor`: links in the primary colour, destructive actions in the error colour.
 */
@Composable
fun ProfileRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: String? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    detail: String? = null,
    value: String? = null,
    chevron: Boolean = false,
    titleColor: Color? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    ListItem(
        headlineContent = { Text(title, color = titleColor ?: scheme.onSurface) },
        modifier = modifier.then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        supportingContent = detail?.let { { Text(it) } },
        leadingContent = icon?.let { { MdiIcon(it, iconTint, 24.dp) } },
        trailingContent = if (value != null || trailing != null || chevron) ({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (value != null) Text(value, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, textAlign = TextAlign.End,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
                trailing?.invoke()
                if (chevron) MdiIcon("chevron-right", scheme.onSurfaceVariant, 22.dp)
            }
        }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** A selectable row of a single-choice list: title and a check mark on the chosen one. */
@Composable
fun ChoiceRow(title: String, selected: Boolean, onClick: () -> Unit) {
    ProfileRow(title, onClick = onClick, trailing = { if (selected) MdiIcon("check", MaterialTheme.colorScheme.primary, 22.dp) })
}

/** A page-sized note ("Couldn't …") in the error colour under the sections. */
@Composable
fun ErrorNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 12.dp))
}
