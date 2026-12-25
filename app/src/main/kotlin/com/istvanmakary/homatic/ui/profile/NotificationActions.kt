package com.istvanmakary.homatic.ui.profile

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.istvanmakary.homatic.push.PushManager
import com.istvanmakary.homatic.ui.LocalStore
import kotlinx.coroutines.launch

/** Profile → Notifications actions: turning on asks for the permission first (Android 13+), then registers in HA. */
@Composable
fun rememberNotificationActions(): (NotificationsAction) -> Unit {
    val context = LocalContext.current
    val store = LocalStore.current
    val push = remember { PushManager.of(context) }
    val scope = rememberCoroutineScope()
    val enable = { scope.launch { push.enable(store.user.value.name) }; Unit }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { enable() }
    return { action ->
        when (action) {
            NotificationsAction.TurnOn ->
                if (Build.VERSION.SDK_INT >= 33 && !notificationsPermitted(context)) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else enable()
            NotificationsAction.SendTest -> { scope.launch { push.sendTest() }; Unit }
            NotificationsAction.TurnOff -> push.disable()
            NotificationsAction.OpenSystemSettings -> ProfileHooks.onNotifications(context, action)
        }
    }
}
