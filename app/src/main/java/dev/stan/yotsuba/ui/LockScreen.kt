package dev.stan.yotsuba.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.stan.yotsuba.R
import dev.stan.yotsuba.ui.components.Message

/**
 * Stands in for the whole app while it is locked, rather than over it, so nothing underneath
 * reaches a screen reader.
 */
@Composable
fun LockScreen(onUnlock: () -> Unit) = Surface {
    Message(Icons.Rounded.Lock, stringResource(R.string.locked), action = stringResource(R.string.unlock) to onUnlock)
}
