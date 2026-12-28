package dev.stan.yotsuba.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.R
import dev.stan.yotsuba.ui.components.IconButton
import dev.stan.yotsuba.ui.components.rememberHaptics
import dev.stan.yotsuba.ui.post.CaptchaPage
import dev.stan.yotsuba.ui.post.CaptchaState
import dev.stan.yotsuba.ui.post.CaptchaStep
import dev.stan.yotsuba.ui.post.Captchas

/** Where the user is, as far as the bar cares. */
enum class BarPlace {
    SCREEN,

    /** A picture fills the screen, so the bar only comes when there is something to do. */
    VIEWER,

    /** The captcha itself is in sight. */
    POST,
}

private val BAR_HEIGHT = 48.dp

/** Below the buttons at the top of the viewer. */
private val VIEWER_BUTTONS = 64.dp

/** How far the bar pushes a screen down. */
private val LocalCaptchaRoom = staticCompositionLocalOf<State<Dp>> { mutableStateOf(0.dp) }

/** A screen that makes room for the bar. It counts as part of the status bar for what is in it. */
@Composable
fun BelowCaptchaBar(content: @Composable () -> Unit) {
    val room = PaddingValues(top = LocalCaptchaRoom.current.value)
    Box(Modifier.padding(room).consumeWindowInsets(room)) { content() }
}

/**
 * Keeps a captcha in sight while the user reads on: how long 4chan's wait still takes, and once it is
 * over the way back to the post it is for.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WithCaptchaBar(captchas: Captchas, place: BarPlace, onOpen: (CaptchaPage) -> Unit, content: @Composable () -> Unit) {
    val asked by captchas.asked.collectAsStateWithLifecycle(null)
    // What was in the bar last, so there is something in it while it leaves.
    var last by remember { mutableStateOf<CaptchaPage?>(null) }
    asked?.let { last = it }
    val state = last?.state?.collectAsStateWithLifecycle()?.value ?: CaptchaState()
    val needsUser = state.step.needsUser

    val haptics = rememberHaptics()
    var before by remember { mutableStateOf(state.step) }
    LaunchedEffect(state.step) {
        if (asked != null && place != BarPlace.POST && !before.needsUser && needsUser) haptics.confirm()
        before = state.step
    }

    val status = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val room = animateDpAsState(
        if (asked != null && place != BarPlace.POST) status + BAR_HEIGHT + 8.dp else 0.dp,
        MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "captcha room",
    )
    val move = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    Box {
        CompositionLocalProvider(LocalCaptchaRoom provides room, content = content)
        AnimatedVisibility(
            asked != null && (place == BarPlace.SCREEN || place == BarPlace.VIEWER && needsUser),
            enter = slideInVertically(move) { -it } + fadeIn(fade),
            exit = slideOutVertically(move) { -it } + fadeOut(fade),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            last?.let { page ->
                CaptchaBar(
                    state, page.board,
                    onOpen = { onOpen(page) },
                    onClose = { captchas.drop(page) },
                    modifier = Modifier
                        .padding(top = status + 4.dp + if (place == BarPlace.VIEWER) VIEWER_BUTTONS else 0.dp)
                        .padding(horizontal = 12.dp, vertical = 0.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CaptchaBar(state: CaptchaState, board: String, onOpen: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val needsUser = state.step.needsUser
    val colors = MaterialTheme.colorScheme
    val ground by animateColorAsState(
        if (needsUser) colors.primary else colors.secondaryContainer, MaterialTheme.motionScheme.slowEffectsSpec(), label = "ground",
    )
    Surface(
        onClick = onOpen,
        shape = CircleShape,
        color = ground,
        contentColor = if (needsUser) colors.onPrimary else colors.onSecondaryContainer,
        modifier = modifier.widthIn(max = 480.dp).fillMaxWidth().heightIn(min = BAR_HEIGHT)
            // Read out when it is the user's turn, and not every second before that.
            .semantics { if (needsUser) liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            Modifier.padding(start = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val mark = Modifier.size(24.dp)
            when (state.step) {
                CaptchaStep.WAITING -> CircularWavyProgressIndicator(
                    progress = { 1f - state.secondsLeft.toFloat() / state.wait.coerceAtLeast(1) },
                    modifier = mark, color = LocalContentColor.current, trackColor = LocalContentColor.current.copy(alpha = 0.2f),
                )
                CaptchaStep.UNTOUCHED, CaptchaStep.LOADING ->
                    CircularWavyProgressIndicator(mark, color = LocalContentColor.current, trackColor = LocalContentColor.current.copy(alpha = 0.2f))
                CaptchaStep.SOLVED -> Icon(Icons.Rounded.CheckCircle, null, mark)
                CaptchaStep.CHECK, CaptchaStep.READY, CaptchaStep.OPEN -> Icon(Icons.Rounded.Extension, null, mark)
            }
            Text(
                when (state.step) {
                    CaptchaStep.UNTOUCHED, CaptchaStep.LOADING -> stringResource(R.string.captcha_loading, board)
                    CaptchaStep.CHECK -> stringResource(R.string.captcha_check, board)
                    CaptchaStep.WAITING -> stringResource(R.string.captcha_waiting, board, state.secondsLeft)
                    CaptchaStep.READY -> stringResource(R.string.captcha_ready, board)
                    CaptchaStep.OPEN -> stringResource(R.string.captcha_open, board)
                    CaptchaStep.SOLVED -> stringResource(R.string.captcha_solved, board)
                },
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.captcha_drop), Modifier.size(20.dp)) }
        }
    }
}
