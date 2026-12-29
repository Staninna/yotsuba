package dev.stan.yotsuba.ui.components

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.text.Urls
import kotlinx.coroutines.launch

/** What happened, in the four ways the phone can say it. The system's touch feedback setting rules them all. */
@Stable
class Haptics(private val view: View) {
    fun longPress() = play(HapticFeedbackConstants.LONG_PRESS)
    fun confirm() = play(HapticFeedbackConstants.CONFIRM)
    fun reject() = play(HapticFeedbackConstants.REJECT)
    fun tick() = play(HapticFeedbackConstants.CLOCK_TICK)

    private fun play(constant: Int) {
        view.performHapticFeedback(constant)
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}

@Composable
fun BackButton(onBack: () -> Unit) = IconButton(onClick = onBack) {
    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
}

/** The bar of a page that is a list of things: a large title that shrinks while the page scrolls. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LargeBar(
    title: String,
    scroll: TopAppBarScrollBehavior,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) = LargeFlexibleTopAppBar(
    title = { Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    subtitle = subtitle?.let { { Text(it, maxLines = 1) } },
    navigationIcon = { onBack?.let { BackButton(it) } },
    actions = actions,
    // The blocks that scroll under it stand out against the page, and so do they against the bar.
    colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface),
    scrollBehavior = scroll,
)

/**
 * Starts at [query] and owns the text from there. The results come back a moment later, and a
 * field that waited for them would drop letters under a fast thumb.
 *
 * [clearOnBack] is for a field that is always there. One that opens and closes handles back itself.
 */
@Composable
fun SearchField(
    query: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    clearOnBack: Boolean = false,
) {
    var text by rememberSaveable { mutableStateOf(query) }
    fun set(new: String) { text = new; onChange(new) }
    val focus = LocalFocusManager.current
    BackHandler(enabled = clearOnBack && text.isNotEmpty()) { set(""); focus.clearFocus() }
    // The process died with words in the field: ask again.
    LaunchedEffect(Unit) { if (text != query) onChange(text) }
    TextField(
        value = text,
        onValueChange = ::set,
        placeholder = { Text(hint, maxLines = 1) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = if (text.isEmpty()) null else {
            { IconButton(onClick = { set("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.clear)) } }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // The results are there already; the key only has to get the keyboard off them.
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = modifier,
    )
}

/** A row that goes when it is dragged most of the way out; the caller offers the undo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeToDelete(onDelete: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val haptics = rememberHaptics()
    // Not saveable: a list keeps an item's saved state under its key, so a row that an undo
    // brings back would return already dismissed and delete itself again.
    val state = remember {
        SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, positionalThreshold = { it * 0.6f })
    }
    SwipeToDismissBox(
        state = state,
        onDismiss = { haptics.confirm(); onDelete() },
        backgroundContent = {
            val committing = state.targetValue != SwipeToDismissBoxValue.Settled
            val color by animateColorAsState(
                if (committing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.errorContainer,
                label = "swipe",
            )
            Box(
                Modifier.fillMaxSize().background(color).padding(horizontal = 24.dp),
                contentAlignment = if (state.dismissDirection == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(
                    Icons.Rounded.Delete, stringResource(R.string.remove),
                    tint = if (committing) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        },
        modifier = modifier,
    ) { content() }
}

/** Says [message] and offers [undo]. Whatever was said before makes room at once. */
suspend fun SnackbarHostState.offerUndo(message: String, label: String, undo: () -> Unit) {
    currentSnackbarData?.dismiss()
    if (showSnackbar(message, label, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
}

suspend fun SnackbarHostState.say(message: String) {
    currentSnackbarData?.dismiss()
    showSnackbar(message)
}

private val BlockCorner = 24.dp
private val RowCorner = 4.dp
private val PressedCorner = 16.dp

/** The gap between the rows of a block. */
val RowGap = 2.dp

/**
 * The shape of row [index] of [count] in a block: round where the block ends and nearly square
 * where the next row is. While [touch] has a finger on it, all four corners are alike.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun rowShape(touch: InteractionSource, index: Int = 1, count: Int = 3): Shape {
    val pressed by touch.collectIsPressedAsState()
    val spring = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    fun rest(atTheEnd: Boolean) = if (pressed) PressedCorner else if (atTheEnd) BlockCorner else RowCorner
    val top by animateDpAsState(rest(index == 0), spring, label = "top corners")
    val bottom by animateDpAsState(rest(index == count - 1), spring, label = "bottom corners")
    // A spring can shoot past zero, and a corner cannot.
    fun Dp.corner() = coerceAtLeast(0.dp)
    return RoundedCornerShape(top.corner(), top.corner(), bottom.corner(), bottom.corner())
}

/** What a block of rows is called. */
@Composable
fun BlockTitle(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
)

/** Rows that belong together: one rounded block with hairline gaps. */
@Composable
fun Group(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (title != null) BlockTitle(title)
        Column(
            Modifier.clip(RoundedCornerShape(BlockCorner)),
            verticalArrangement = Arrangement.spacedBy(RowGap),
            content = content,
        )
    }
}

/** One row of a [Group]. A [modifier] that reacts to a finger reports it to [touch]. */
@Composable
fun GroupRow(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    touch: MutableInteractionSource = remember { MutableInteractionSource() },
    shape: Shape = rowShape(touch),
    onClick: (() -> Unit)? = null,
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    modifier = Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .then(if (onClick != null) Modifier.clickable(touch, LocalIndication.current, onClick = onClick) else Modifier)
        .then(modifier)
        .heightIn(min = 56.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp),
) {
    if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    trailing?.invoke()
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    summary: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val touch = remember { MutableInteractionSource() }
    GroupRow(
        title = title,
        summary = summary,
        icon = icon,
        trailing = {
            Switch(
                checked, onCheckedChange = null, enabled = enabled,
                thumbContent = if (checked) ({ Icon(Icons.Rounded.Check, null, Modifier.size(SwitchDefaults.IconSize)) }) else null,
            )
        },
        touch = touch,
        modifier = Modifier.toggleable(checked, touch, LocalIndication.current, enabled, Role.Switch, onChange),
    )
}

/** One of a few answers in a [Group] of them. */
@Composable
fun PickRow(title: String, picked: Boolean, onPick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    GroupRow(
        title,
        trailing = { RadioButton(picked, onClick = null) },
        touch = touch,
        modifier = Modifier.selectable(picked, touch, LocalIndication.current, role = Role.RadioButton, onClick = onPick),
    )
}

/** A setting with a handful of answers: the current one in the row, all of them in a dialog. */
@Composable
fun <T> ChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    icon: ImageVector? = null,
) {
    var open by remember { mutableStateOf(false) }
    GroupRow(title, summary = label(selected), icon = icon, onClick = { open = true })
    if (open) {
        ChoiceDialog(title, options, selected, label, onSelect = { open = false; onSelect(it) }, onDismiss = { open = false })
    }
}

@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
        Column {
            options.forEach { option ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(option == selected, role = Role.RadioButton) { onSelect(option) },
                ) {
                    RadioButton(option == selected, onClick = null)
                    Spacer(Modifier.width(16.dp))
                    Text(label(option), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)

/** Asks before something that cannot be undone. */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)

/**
 * A bottom sheet whose content can leave politely: `close { … }` slides it away first and
 * then does what was picked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onDismiss: () -> Unit, tall: Boolean = false, content: @Composable ColumnScope.(close: (then: () -> Unit) -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = tall)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        content { then ->
            scope.launch { state.hide() }.invokeOnCompletion {
                onDismiss()
                then()
            }
        }
    }
}

/**
 * This padding and a bit more. A bar that slides away changes a Scaffold's padding on every
 * frame; summed here, during layout, that moves the list and recomposes nothing.
 */
fun PaddingValues.plus(horizontal: Dp = 0.dp, top: Dp = 0.dp, bottom: Dp = 0.dp): PaddingValues = MorePadding(this, horizontal, top, bottom)

private data class MorePadding(val base: PaddingValues, val horizontal: Dp, val top: Dp, val bottom: Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = base.calculateLeftPadding(layoutDirection) + horizontal
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = base.calculateRightPadding(layoutDirection) + horizontal
    override fun calculateTopPadding() = base.calculateTopPadding() + top
    override fun calculateBottomPadding() = base.calculateBottomPadding() + bottom
}

/** Pull to refresh with the expressive indicator, clear of the bars that take up [padding]. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RefreshBox(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    padding: PaddingValues,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    val haptics = rememberHaptics()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { haptics.tick(); onRefresh() },
        state = state,
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(state, refreshing, Modifier.align(Alignment.TopCenter).padding(padding))
        },
        modifier = modifier,
        content = content,
    )
}

/** One line of a bottom sheet. */
@Composable
fun SheetRow(icon: ImageVector, label: String, onClick: () -> Unit) = ListItem(
    headlineContent = { Text(label) },
    leadingContent = { Icon(icon, null) },
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    modifier = Modifier.clickable(onClick = onClick),
)

@Composable
fun SheetTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 2, modifier = Modifier.padding(horizontal = 16.dp))
    Spacer(Modifier.height(8.dp))
}

suspend fun Clipboard.copy(text: String) = setClipEntry(ClipEntry(ClipData.newPlainText(null, text)))

/** Copies without the keyboard and the system showing what it was. */
suspend fun Clipboard.copySecret(text: String) {
    val clip = ClipData.newPlainText(null, text)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    setClipEntry(ClipEntry(clip))
}

fun Context.shareText(text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, null))
}

private const val LIBRETUBE = "com.github.libretube"

/** False when nothing on the phone opens [url]. */
fun Context.openUrl(url: String): Boolean = openInLibreTube(url) || view(url)

/** Android gives a web link to the browser unless the app that plays it is asked by name. False when it can't. */
fun Context.openInLibreTube(url: String): Boolean = Urls.isYouTube(url) && view(url, LIBRETUBE)

private fun Context.view(url: String, app: String? = null): Boolean = try {
    startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).setPackage(app))
    true
} catch (_: ActivityNotFoundException) {
    false
}
