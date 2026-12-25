package com.istvanmakary.homatic.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass

/*
 * The grouped-list look of the iOS Profile pages (`List` / `Form` on the app background): section header, a glass card
 * of rows with hairlines, a footer note. Shared by every page of the Profile tab.
 */

internal val Destructive = Color(0xFFFF453A)
internal val Warning = Color(0xFFFF9F0A)
internal val Positive = Color(0xFF30D158)

/** A pushed page: back chevron, centred title, optional trailing action (Save), scrolling body on the app background. */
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
    val palette = LocalPalette.current
    Column(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            if (onBack != null) Box(Modifier.align(Alignment.CenterStart).size(40.dp).clip(CircleShape).clickable(onClick = onBack)
                .semantics { contentDescription = tr("Back") }, contentAlignment = Alignment.Center) {
                MdiIcon("chevron-left", Theme.accent, 28.dp)
            }
            Text(title, style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = palette.primary)
            if (trailing != null) Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
        }
        val body = Modifier.weight(1f).fillMaxWidth()
        Column(
            (if (scrolls) body.verticalScroll(rememberScrollState()) else body).then(if (padded) Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp) else Modifier),
            content = content,
        )
    }
}

/** A text button in the title bar (Save). */
@Composable
fun TitleAction(title: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 40.dp).clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(title, style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = Theme.accent)
    }
}

/** Header above, glass card of rows, footer note below (SwiftUI `Section`). */
@Composable
fun ProfileSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    footerColor: Color? = null,
    footerIcon: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalPalette.current
    Column(modifier.fillMaxWidth().padding(top = 20.dp)) {
        if (header != null) Text(header, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = palette.secondary,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().glass(palette, RoundedCornerShape(22.dp)), content = content)
        if (footer != null) Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            if (footerIcon != null) MdiIcon(footerIcon, footerColor ?: palette.secondary, 14.dp, Modifier.padding(top = 2.dp))
            Text(footer, style = TextStyle(fontSize = 13.sp), color = footerColor ?: palette.secondary)
        }
    }
}

/** Hairline between two rows of a card. */
@Composable
fun RowDivider(inset: Boolean = false) {
    Box(Modifier.padding(start = if (inset) 56.dp else 16.dp).fillMaxWidth().height(0.5.dp).background(LocalPalette.current.separator))
}

/**
 * One row: optional icon in the accent, title (+ detail line), a value on the right, a chevron when it opens a page.
 * `titleColor`: links in the accent, destructive actions red.
 */
@Composable
fun ProfileRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: String? = null,
    iconTint: Color = Theme.accent,
    detail: String? = null,
    value: String? = null,
    chevron: Boolean = false,
    titleColor: Color? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalPalette.current
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 50.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) { MdiIcon(icon, iconTint, 24.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = TextStyle(fontSize = 16.sp), color = titleColor ?: palette.primary)
            if (detail != null) Text(detail, style = TextStyle(fontSize = 13.sp), color = palette.secondary)
        }
        if (value != null) Text(value, style = TextStyle(fontSize = 16.sp), color = palette.secondary, textAlign = TextAlign.End, maxLines = 2,
            modifier = Modifier.widthIn(max = 200.dp))
        trailing?.invoke()
        if (chevron) MdiIcon("chevron-right", palette.tertiary, 22.dp)
    }
}

/** A selectable row of a single-choice list: title and a check mark on the chosen one. */
@Composable
fun ChoiceRow(title: String, selected: Boolean, onClick: () -> Unit) {
    ProfileRow(title, onClick = onClick, trailing = { if (selected) MdiIcon("check", Theme.accent, 22.dp) })
}

/** A page-sized note ("Couldn't …") in red under the sections. */
@Composable
fun ErrorNote(text: String) {
    Text(text, style = Typo.rowName, color = Destructive, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
}
