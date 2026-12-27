package dev.stan.yotsuba.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.lock.DeviceUnlock
import dev.stan.yotsuba.ui.components.Message

/**
 * Stands in for the whole app while it is locked, rather than over it, so nothing underneath
 * reaches a screen reader.
 *
 * A phone can lose its screen lock while the app's own lock is on, and a restored phone starts
 * without one. There is nothing to unlock with then, so the button leads to where one is set.
 */
@Composable
fun LockScreen(onUnlock: () -> Unit) = Surface {
    val context = LocalContext.current
    var canUnlock by remember { mutableStateOf(DeviceUnlock.available(context)) }
    LifecycleResumeEffect(context) {
        canUnlock = DeviceUnlock.available(context)
        onPauseOrDispose {}
    }
    val title = stringResource(R.string.locked)
    if (canUnlock) {
        Message(Icons.Rounded.Lock, title, action = stringResource(R.string.unlock) to onUnlock)
    } else {
        Message(
            Icons.Rounded.Lock, title, text = stringResource(R.string.unlock_needs_screen_lock),
            action = stringResource(R.string.set_screen_lock) to { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) },
        )
    }
}
