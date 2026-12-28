package dev.stan.yotsuba.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.BuildConfig
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.lock.DeviceUnlock
import dev.stan.yotsuba.data.lock.UnlockResult
import dev.stan.yotsuba.domain.model.FontSize
import dev.stan.yotsuba.domain.model.HistoryRetention
import dev.stan.yotsuba.domain.model.LineSpacing
import dev.stan.yotsuba.domain.model.MediaAutoplay
import dev.stan.yotsuba.domain.model.QuoteTapAction
import dev.stan.yotsuba.domain.model.SeekStep
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.model.SwipeLeft
import dev.stan.yotsuba.domain.model.ThemeMode
import dev.stan.yotsuba.domain.model.TimestampMode
import dev.stan.yotsuba.domain.model.TimestampZone
import dev.stan.yotsuba.domain.text.FileSize
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.ChoiceRow
import dev.stan.yotsuba.ui.components.Group
import dev.stan.yotsuba.ui.components.GroupRow
import dev.stan.yotsuba.ui.components.IconButton
import dev.stan.yotsuba.ui.components.LargeBar
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Sheet
import dev.stan.yotsuba.ui.components.SheetTitle
import dev.stan.yotsuba.ui.components.SwitchRow
import dev.stan.yotsuba.ui.components.cloudStatus
import dev.stan.yotsuba.ui.components.openUrl
import dev.stan.yotsuba.ui.components.say
import dev.stan.yotsuba.ui.theme.LocalYotsubaColors
import dev.stan.yotsuba.ui.theme.postTypography
import kotlinx.coroutines.launch

/** Every setting on one page, in groups. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val stored by app.settings.settings.collectAsStateWithLifecycle(null)
    val snackbar = remember { SnackbarHostState() }
    val bar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { LargeBar(stringResource(R.string.settings), bar, nav::back) },
    ) { padding ->
        val settings = stored ?: return@Scaffold
        val change = remember(app) { { transform: (Settings) -> Settings -> app.change(transform) } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item { Group { CloudRow() } }
            item { Look(settings, change) }
            item { Boards(settings, change) }
            item { Reading(settings, change) }
            item { Watching(settings, change) }
            item { Media(settings, change) }
            item { Privacy(settings, change) }
            item { StorageAndAbout(snackbar) }
        }
    }
}

/** On the app's own scope: leaving the page right after a tap must not lose the change. */
internal fun AppContainer.change(transform: (Settings) -> Settings) {
    scope.launch { settings.update(transform) }
}

private typealias Change = ((Settings) -> Settings) -> Unit

@Composable
private fun CloudRow() {
    val status = cloudStatus()
    GroupRow(
        stringResource(R.string.nextcloud),
        summary = status?.text ?: stringResource(R.string.nextcloud_summary),
        icon = Icons.Rounded.CloudSync,
        onClick = LocalNav.current::nextcloud,
    )
}

@Composable
private fun Look(s: Settings, change: Change) = Group(stringResource(R.string.settings_look)) {
    ChoiceRow(
        stringResource(R.string.theme), ThemeMode.entries, s.themeMode,
        label = {
            stringResource(
                when (it) {
                    ThemeMode.SYSTEM -> R.string.theme_system
                    ThemeMode.LIGHT -> R.string.theme_light
                    ThemeMode.DARK -> R.string.theme_dark
                },
            )
        },
        onSelect = { mode -> change { it.copy(themeMode = mode) } },
    )
    SwitchRow(stringResource(R.string.dynamic_color), s.dynamicColor, { on -> change { it.copy(dynamicColor = on) } })
    if (s.themeMode != ThemeMode.LIGHT) {
        SwitchRow(
            stringResource(R.string.pure_black), s.pureBlack, { on -> change { it.copy(pureBlack = on) } },
            stringResource(R.string.pure_black_summary),
        )
    }
    SwitchRow(
        stringResource(R.string.reduce_motion), s.reduceMotion, { on -> change { it.copy(reduceMotion = on) } },
        stringResource(R.string.reduce_motion_summary),
    )
}

@Composable
private fun Boards(s: Settings, change: Change) {
    val nav = LocalNav.current
    Group(stringResource(R.string.boards)) {
        GroupRow(
            stringResource(R.string.choose_boards),
            summary = s.hiddenBoards.size.takeIf { it > 0 }?.let { stringResource(R.string.settings_hidden_boards, it) },
            icon = Icons.Rounded.Apps,
            onClick = nav::boards,
        )
        GroupRow(
            stringResource(R.string.filters),
            summary = s.filters.size.takeIf { it > 0 }?.toString(),
            icon = Icons.Rounded.FilterAlt,
            onClick = nav::filters,
        )
        GroupRow(stringResource(R.string.hidden_threads), icon = Icons.Rounded.VisibilityOff, onClick = nav::hiddenThreads)
        SwitchRow(
            stringResource(R.string.blur_thumbnails), s.blurThumbnails, { on -> change { it.copy(blurThumbnails = on) } },
            stringResource(R.string.blur_thumbnails_summary),
        )
    }
}

@Composable
private fun Reading(s: Settings, change: Change) = Group(stringResource(R.string.settings_reading)) {
    ReadingPreview()
    ChoiceRow(
        stringResource(R.string.text_size), FontSize.entries, s.fontSize,
        label = {
            stringResource(
                when (it) {
                    FontSize.SMALL -> R.string.text_small
                    FontSize.DEFAULT -> R.string.text_default
                    FontSize.LARGE -> R.string.text_large
                    FontSize.EXTRA_LARGE -> R.string.text_extra_large
                },
            )
        },
        onSelect = { size -> change { it.copy(fontSize = size) } },
    )
    ChoiceRow(
        stringResource(R.string.line_spacing), LineSpacing.entries, s.lineSpacing,
        label = {
            stringResource(
                when (it) {
                    LineSpacing.COMPACT -> R.string.spacing_compact
                    LineSpacing.DEFAULT -> R.string.text_default
                    LineSpacing.RELAXED -> R.string.spacing_relaxed
                },
            )
        },
        onSelect = { spacing -> change { it.copy(lineSpacing = spacing) } },
    )
    ChoiceRow(
        stringResource(R.string.post_time), TimestampMode.entries, s.timestampMode,
        label = {
            stringResource(
                when (it) {
                    TimestampMode.RELATIVE -> R.string.time_relative
                    TimestampMode.ABSOLUTE -> R.string.time_absolute
                    TimestampMode.BOTH -> R.string.time_both
                },
            )
        },
        onSelect = { mode -> change { it.copy(timestampMode = mode) } },
    )
    if (s.timestampMode != TimestampMode.RELATIVE) {
        ChoiceRow(
            stringResource(R.string.time_zone), TimestampZone.entries, s.timestampZone,
            label = {
                stringResource(
                    when (it) {
                        TimestampZone.LOCAL -> R.string.zone_phone
                        TimestampZone.BOARD -> R.string.zone_board
                    },
                )
            },
            onSelect = { zone -> change { it.copy(timestampZone = zone) } },
        )
    }
    ChoiceRow(
        stringResource(R.string.quote_tap), QuoteTapAction.entries, s.quoteTap,
        label = {
            stringResource(
                when (it) {
                    QuoteTapAction.POPOVER -> R.string.quote_preview
                    QuoteTapAction.JUMP -> R.string.quote_jump
                },
            )
        },
        onSelect = { action -> change { it.copy(quoteTap = action) } },
    )
    SwitchRow(
        stringResource(R.string.collapse_read), s.collapseReadPosts, { on -> change { it.copy(collapseReadPosts = on) } },
        stringResource(R.string.collapse_read_summary),
    )
    SwitchRow(
        stringResource(R.string.auto_refresh), s.autoRefreshEnabled, { on -> change { it.copy(autoRefreshEnabled = on) } },
        stringResource(R.string.auto_refresh_summary),
    )
    SwitchRow(
        stringResource(R.string.reveal_spoilers), s.revealAllSpoilers, { on -> change { it.copy(revealAllSpoilers = on) } },
        stringResource(R.string.reveal_spoilers_summary),
    )
    SwitchRow(
        stringResource(R.string.highlight_gets), s.highlightGets, { on -> change { it.copy(highlightGets = on) } },
        stringResource(R.string.highlight_gets_summary),
    )
}

@Composable
private fun ReadingPreview() = Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp)) {
        Text(
            stringResource(R.string.preview_greentext),
            style = postTypography.bodyMedium,
            color = LocalYotsubaColors.current.greentext,
        )
        Text(stringResource(R.string.preview_line), style = postTypography.bodyMedium)
    }
}

@Composable
private fun Watching(s: Settings, change: Change) {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(RequestPermission()) {}
    Group(stringResource(R.string.settings_watching)) {
        ChoiceRow(
            stringResource(R.string.check_every),
            // An interval from an older version stays on the list until another one is picked.
            (listOf(15, 30, 60, 180) + s.bookmarkRefreshMinutes).distinct().sorted(),
            s.bookmarkRefreshMinutes,
            label = {
                if (it % 60 == 0) pluralStringResource(R.plurals.hours, it / 60, it / 60)
                else pluralStringResource(R.plurals.minutes, it, it)
            },
            onSelect = { minutes -> change { it.copy(bookmarkRefreshMinutes = minutes) } },
        )
        SwitchRow(
            stringResource(R.string.notify_replies), s.bookmarkNotifications,
            { on ->
                change { it.copy(bookmarkNotifications = on) }
                val allowed = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                if (on && !allowed) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
        )
        SwitchRow(stringResource(R.string.watch_where_i_post), s.watchWhereIPost, { on -> change { it.copy(watchWhereIPost = on) } })
    }
}

@Composable
private fun Media(s: Settings, change: Change) = Group(stringResource(R.string.settings_media)) {
    ChoiceRow(
        stringResource(R.string.autoplay), MediaAutoplay.entries, s.mediaAutoplay,
        label = {
            stringResource(
                when (it) {
                    MediaAutoplay.ALWAYS -> R.string.autoplay_always
                    MediaAutoplay.UNMETERED_ONLY -> R.string.autoplay_unmetered
                    MediaAutoplay.NEVER -> R.string.autoplay_never
                },
            )
        },
        onSelect = { autoplay -> change { it.copy(mediaAutoplay = autoplay) } },
    )
    SwitchRow(
        stringResource(R.string.inline_images), s.inlineImageExpansion, { on -> change { it.copy(inlineImageExpansion = on) } },
        stringResource(R.string.inline_images_summary),
    )
    SwitchRow(
        stringResource(R.string.hold_to_save), s.holdToSave, { on -> change { it.copy(holdToSave = on) } },
        stringResource(R.string.hold_to_save_summary),
    )
    ChoiceRow(
        stringResource(R.string.swipe_left), SwipeLeft.entries, s.swipeLeft,
        label = {
            stringResource(
                when (it) {
                    SwipeLeft.REPLIES -> R.string.swipe_left_replies
                    SwipeLeft.BACK -> R.string.swipe_left_back
                },
            )
        },
        onSelect = { swipe -> change { it.copy(swipeLeft = swipe) } },
    )
    SwitchRow(stringResource(R.string.keep_screen_on), s.keepScreenOnWhileWatching, { on -> change { it.copy(keepScreenOnWhileWatching = on) } })
    SwitchRow(
        stringResource(R.string.double_tap_seek), s.doubleTapSeekEnabled, { on -> change { it.copy(doubleTapSeekEnabled = on) } },
        stringResource(R.string.double_tap_seek_summary),
    )
    if (s.doubleTapSeekEnabled) {
        ChoiceRow(
            stringResource(R.string.seek_step), SeekStep.entries, s.seekStep,
            label = { pluralStringResource(R.plurals.seconds, it.seconds, it.seconds) },
            onSelect = { step -> change { it.copy(seekStep = step) } },
        )
    }
    SwitchRow(
        stringResource(R.string.data_saver), s.dataSaver, { on -> change { it.copy(dataSaver = on) } },
        stringResource(R.string.data_saver_summary),
    )
    if (!s.dataSaver) {
        ChoiceRow(
            stringResource(R.string.precache),
            (listOf(1, 2, 3, 5, 10) + s.precacheCount).distinct().sorted(), s.precacheCount,
            label = { pluralStringResource(R.plurals.precache_files, it, it) },
            onSelect = { count -> change { it.copy(precacheCount = count) } },
        )
        SwitchRow(stringResource(R.string.precache_unmetered), s.precacheUnmeteredOnly, { on -> change { it.copy(precacheUnmeteredOnly = on) } })
    }
}

@Composable
private fun Privacy(s: Settings, change: Change) {
    val activity = LocalActivity.current
    val confirm = stringResource(R.string.app_lock_confirm)
    // The user may be on the way back from setting a screen lock.
    var canLock by remember { mutableStateOf(true) }
    LifecycleResumeEffect(activity) {
        canLock = activity != null && DeviceUnlock.available(activity)
        onPauseOrDispose {}
    }
    var domains by remember { mutableStateOf(false) }
    Group(stringResource(R.string.settings_privacy)) {
        SwitchRow(
            stringResource(R.string.app_lock), s.appLock,
            { on ->
                if (!on) change { it.copy(appLock = false) }
                // One passed prompt first: a lock that never opens would be worse than none.
                else activity?.let {
                    DeviceUnlock.prompt(it, confirm) { result ->
                        if (result == UnlockResult.PASSED) change { now -> now.copy(appLock = true) }
                    }
                }
            },
            stringResource(if (canLock) R.string.app_lock_summary else R.string.app_lock_unavailable),
            enabled = canLock || s.appLock,
        )
        if (s.appLock) {
            ChoiceRow(
                stringResource(R.string.app_lock_delay),
                (listOf(0, 30, 60, 300) + s.appLockDelaySeconds).distinct().sorted(), s.appLockDelaySeconds,
                label = {
                    when {
                        it == 0 -> stringResource(R.string.app_lock_now)
                        it % 60 == 0 -> pluralStringResource(R.plurals.minutes, it / 60, it / 60)
                        else -> pluralStringResource(R.plurals.seconds, it, it)
                    }
                },
                onSelect = { seconds -> change { it.copy(appLockDelaySeconds = seconds) } },
            )
        }
        SwitchRow(stringResource(R.string.confirm_links), s.confirmBeforeOpeningLinks, { on -> change { it.copy(confirmBeforeOpeningLinks = on) } })
        if (s.confirmBeforeOpeningLinks) {
            GroupRow(
                stringResource(R.string.trusted_domains),
                summary = s.trustedDomains.sorted().joinToString().ifEmpty { stringResource(R.string.none) },
                onClick = if (s.trustedDomains.isEmpty()) null else ({ domains = true }),
            )
        }
        SwitchRow(stringResource(R.string.record_history), s.recordHistory, { on -> change { it.copy(recordHistory = on) } })
        ChoiceRow(
            stringResource(R.string.keep_history), HistoryRetention.entries, s.historyRetention,
            label = {
                when (it) {
                    HistoryRetention.FOREVER -> stringResource(R.string.keep_forever)
                    HistoryRetention.DAYS_30 -> pluralStringResource(R.plurals.days, 30, 30)
                    HistoryRetention.DAYS_7 -> pluralStringResource(R.plurals.days, 7, 7)
                }
            },
            onSelect = { retention -> change { it.copy(historyRetention = retention) } },
        )
    }
    if (domains) {
        Sheet(onDismiss = { domains = false }) {
            SheetTitle(stringResource(R.string.trusted_domains))
            s.trustedDomains.sorted().forEach { domain ->
                GroupRow(domain, trailing = {
                    IconButton(onClick = { change { it.copy(trustedDomains = it.trustedDomains - domain) } }) {
                        Icon(Icons.Rounded.Delete, stringResource(R.string.remove))
                    }
                })
            }
        }
    }
}

@Composable
private fun StorageAndAbout(snackbar: SnackbarHostState) {
    val app = LocalApp.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cleared = stringResource(R.string.cache_cleared)
    val noApp = stringResource(R.string.no_app_for_link)
    var measured by remember { mutableIntStateOf(0) }
    val cache by produceState<Long?>(null, measured) { value = app.cacheSize() }
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Group(stringResource(R.string.settings_storage)) {
            GroupRow(
                stringResource(R.string.clear_cache),
                summary = cache?.let(FileSize::format),
                onClick = {
                    scope.launch {
                        app.clearCaches()
                        measured++
                        snackbar.say(cleared)
                    }
                },
            )
        }
        Group(stringResource(R.string.settings_about), Modifier.padding(bottom = 24.dp)) {
            GroupRow(
                stringResource(R.string.version, BuildConfig.VERSION_NAME),
                summary = stringResource(R.string.version_summary),
                onClick = { if (!context.openUrl(AppContainer.REPOSITORY)) scope.launch { snackbar.say(noApp) } },
            )
            GroupRow(stringResource(R.string.app_name), summary = stringResource(R.string.attribution))
        }
    }
}
