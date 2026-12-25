package com.istvanmakary.homatic.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.profile.ConnectionText
import com.istvanmakary.homatic.core.profile.UserInitials
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.images.HAImage
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.icons.MdiIcon

/** Where a Profile row leads (the pushed pages of the tab). */
enum class ProfilePageId { Server, HASettings, Notifications, Location, Exposure, Appearance, Language, TabBar, Diagnostics, Feedback, CommunityExtensions }

/** What the "On this phone" and "App" rows show on their right (device state the Profile tab doesn't own). */
data class ProfileSummary(
    val notificationsOn: Boolean,
    val locationOn: Boolean,
    val appearance: String,
    val language: String,
    val version: String,
)

/**
 * The Profile tab (iOS `ProfileView`): the signed-in user, the dashboards that didn't fit the tab bar, then the settings
 * groups in the iOS order – Server (+ HA settings for admins), On this phone (notifications, location), App
 * (appearance, language, tab bar) – and sign out. `others`: dashboards under Profile.
 */
@Composable
fun ProfileScreen(
    others: List<DashboardInfo>,
    summary: ProfileSummary,
    onOpenDashboard: (DashboardInfo) -> Unit,
    onOpenPage: (ProfilePageId) -> Unit,
    onSignOut: () -> Unit,
) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val user by store.user.collectAsState()
    val status by store.connection.status.collectAsState()
    val route by store.connection.route.collectAsState()
    val base by store.connection.baseURL.collectAsState()
    val epoch by store.epoch.collectAsState()
    val picture = remember(user, epoch) { store.userPicture() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Text(tr("Profile"), style = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold), color = palette.primary,
            modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp))
        ProfileSection {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                AvatarView(user.name, picture, 56.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(user.name, style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = palette.primary)
                    Text(user.role, style = TextStyle(fontSize = 14.sp), color = palette.secondary)
                }
            }
        }
        if (others.isNotEmpty()) ProfileSection(header = tr("More dashboards")) {
            others.forEachIndexed { i, d ->
                if (i > 0) RowDivider(inset = true)
                ProfileRow(d.title, icon = d.icon ?: "mdi:view-dashboard", chevron = true, onClick = { onOpenDashboard(d) })
            }
        }
        ProfileSection(header = tr("Server")) {
            ProfileRow(tr("Server"), icon = "server", detail = base?.host, value = ConnectionText.short(status, route), chevron = true,
                onClick = { onOpenPage(ProfilePageId.Server) })
            if (user.isAdmin) {
                RowDivider(inset = true)
                ProfileRow(tr("Home Assistant settings"), icon = "cog-transfer-outline", chevron = true, onClick = { onOpenPage(ProfilePageId.HASettings) })
            }
        }
        ProfileSection(header = tr("On this phone")) {
            ProfileRow(tr("Notifications"), icon = "bell-outline", value = if (summary.notificationsOn) tr("On") else tr("Off"), chevron = true,
                onClick = { onOpenPage(ProfilePageId.Notifications) })
            RowDivider(inset = true)
            ProfileRow(tr("Location"), icon = "navigation-variant-outline", value = if (summary.locationOn) tr("On") else tr("Off"), chevron = true,
                onClick = { onOpenPage(ProfilePageId.Location) })
            RowDivider(inset = true)
            ProfileRow(exposureTitle(), icon = "widgets-outline", chevron = true, onClick = { onOpenPage(ProfilePageId.Exposure) })
        }
        ProfileSection(header = tr("App")) {
            ProfileRow(tr("Appearance"), icon = "theme-light-dark", value = summary.appearance, chevron = true, onClick = { onOpenPage(ProfilePageId.Appearance) })
            RowDivider(inset = true)
            ProfileRow(tr("Language"), icon = "translate", value = summary.language, chevron = true, onClick = { onOpenPage(ProfilePageId.Language) })
            RowDivider(inset = true)
            ProfileRow(tr("Tab bar"), icon = "dock-bottom", chevron = true, onClick = { onOpenPage(ProfilePageId.TabBar) })
            RowDivider(inset = true)
            val installedPlugins = com.istvanmakary.homatic.ui.plugins.rememberPluginHost().installedFlow.collectAsState().value.size
            ProfileRow(tr("Community extensions"), icon = "puzzle-outline", value = if (installedPlugins > 0) "$installedPlugins" else null, chevron = true,
                onClick = { onOpenPage(ProfilePageId.CommunityExtensions) })
        }
        ProfileSection {
            ProfileRow(tr("Diagnostics"), icon = "stethoscope", chevron = true, onClick = { onOpenPage(ProfilePageId.Diagnostics) })
            RowDivider(inset = true)
            ProfileRow(tr("Feedback"), icon = "message-text-outline", chevron = true, onClick = { onOpenPage(ProfilePageId.Feedback) })
        }
        ProfileSection(footer = "Homatic ${summary.version}") {
            ProfileRow(tr("Sign out"), titleColor = Destructive, onClick = onSignOut)
        }
    }
}

/** The user's picture in a circle, or their initials on an accent circle (iOS `AvatarView`). */
@Composable
fun AvatarView(name: String, picture: String?, size: Dp) {
    val initials = UserInitials.of(name)
    val fallback: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().background(Theme.accent, CircleShape), contentAlignment = Alignment.Center) {
            if (initials.isEmpty()) MdiIcon("account", androidx.compose.ui.graphics.Color.White, size * 0.55f)
            else Text(initials, style = TextStyle(fontSize = (size.value * 0.38f).sp, fontWeight = FontWeight.SemiBold), color = androidx.compose.ui.graphics.Color.White)
        }
    }
    Box(Modifier.size(size).clip(CircleShape)) {
        if (picture != null) HAImage(picture, Modifier.fillMaxSize(), diskCache = true, placeholder = fallback) else fallback()
    }
}
