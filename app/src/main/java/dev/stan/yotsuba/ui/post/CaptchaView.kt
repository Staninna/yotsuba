package dev.stan.yotsuba.ui.post

import android.widget.FrameLayout
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect

/** Shows a captcha that lives on when this leaves the screen. */
@Composable
fun CaptchaView(page: CaptchaPage) = key(page) {
    val context = LocalContext.current
    val frame = remember { FrameLayout(context) }
    AndroidView(
        factory = { frame },
        onRelease = page::detach,
        modifier = Modifier.fillMaxWidth().aspectRatio(CAPTCHA_WIDTH.toFloat() / CAPTCHA_HEIGHT),
    )
    // Another activity may have shown it since, for instance one that a notification opened.
    LifecycleStartEffect(page) {
        page.attach(frame)
        onStopOrDispose {}
    }
}
