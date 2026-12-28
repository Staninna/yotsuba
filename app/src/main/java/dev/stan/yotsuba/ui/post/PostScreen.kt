package dev.stan.yotsuba.ui.post

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.Board
import dev.stan.yotsuba.domain.model.Draft
import dev.stan.yotsuba.domain.model.DraftFile
import dev.stan.yotsuba.domain.model.DraftProblem
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.canBePosted
import dev.stan.yotsuba.domain.model.isPdf
import dev.stan.yotsuba.domain.model.isVideoExt
import dev.stan.yotsuba.domain.model.postLength
import dev.stan.yotsuba.domain.text.FileSize
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.BackButton
import dev.stan.yotsuba.ui.components.Button
import dev.stan.yotsuba.ui.components.FilledTonalButton
import dev.stan.yotsuba.ui.components.IconButton
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Sheet
import dev.stan.yotsuba.ui.components.SheetTitle
import dev.stan.yotsuba.ui.components.Thumbnail
import dev.stan.yotsuba.ui.components.VideoMarks
import dev.stan.yotsuba.ui.components.errorText
import dev.stan.yotsuba.ui.components.rememberHaptics
import dev.stan.yotsuba.ui.components.say
import dev.stan.yotsuba.ui.theme.LocalDarkTheme
import dev.stan.yotsuba.ui.theme.LocalYotsubaColors
import java.io.File
import kotlinx.coroutines.launch

private val CardShape = RoundedCornerShape(24.dp)

/** Writing a post: the words, a file, and 4chan's captcha at the end. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostScreen(board: String, threadNo: Long, captchas: Captchas) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val haptics = rememberHaptics()
    val model = viewModel { PostViewModel(app, board, threadNo) }
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    val isThread = threadNo == Draft.NEW_THREAD
    val writing = state.step == PostStep.WRITING
    val pages by captchas.pages.collectAsStateWithLifecycle()
    val captcha = pages.find { it.isFor(board, threadNo) }

    LaunchedEffect(state.posted) {
        state.posted?.let {
            haptics.confirm()
            nav.posted(board, it)
        }
    }

    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    LaunchedEffect(captcha, state.script, dark, writing) {
        val script = state.script?.takeIf { writing } ?: return@LaunchedEffect
        // One that is in use keeps its old colours: a new one would have to wait again.
        val stale = captcha == null || captcha.dark != dark && captcha.state.value.step == CaptchaStep.UNTOUCHED
        if (stale) captchas.open(context, script, board, threadNo, colors, dark)
    }
    LaunchedEffect(captcha) { captcha?.state?.collect { model.onCaptcha(it.answer) } }
    DisposableEffect(captcha) { onDispose { captcha?.let(captchas::left) } }

    val comment = remember { FocusRequester() }
    LaunchedEffect(state.ready) {
        when {
            !state.ready -> {}
            // Whoever comes back for the captcha should not find the keyboard over it.
            captcha?.state?.value?.step?.needsUser == true -> scroll.scrollTo(scroll.maxValue)
            else -> comment.requestFocus()
        }
    }

    val needsCaptcha = stringResource(R.string.post_needs_captcha)
    val problems = DraftProblem.entries.associateWith { problemText(it, state) }
    fun send() {
        val wrong = model.problem()?.let(problems::getValue) ?: needsCaptcha.takeIf { state.captcha == null }
        focus.clearFocus()
        if (wrong == null) {
            model.send()
            captcha?.let(captchas::drop)
        } else {
            haptics.reject()
            scope.launch { snackbar.say(wrong) }
            if (wrong == needsCaptcha) scope.launch { scroll.animateScrollTo(scroll.maxValue) }
        }
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(nav::back) },
                title = { Text(stringResource(if (isThread) R.string.new_thread_on else R.string.reply_to, board), maxLines = 1) },
                actions = {
                    Button(onClick = ::send, enabled = state.ready && writing && !state.attaching, modifier = Modifier.padding(end = 12.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.Send, null, Modifier.size(18.dp))
                        Text(stringResource(R.string.post), Modifier.padding(start = 8.dp))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.verticalScroll(scroll).padding(padding).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Progress(state.step)
            state.notice?.let { Notice(it, model::dismissNotice) }
            if (isThread) Field(model.subject, stringResource(R.string.post_subject), enabled = writing)
            Comment(model, state, writing, comment)
            Marks(model, state.board, writing)
            if (state.board?.textOnly != true) Attachment(model, state, writing)
            NameAndOptions(model, writing)
            // The last one went with the post, and only a post that failed needs another.
            if (writing) CaptchaCard(captcha, state, onRetry = model::loadCaptcha)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Progress(step: PostStep) = AnimatedVisibility(step != PostStep.WRITING) {
    Column(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(if (step == PostStep.WAITING) R.string.post_waiting else R.string.post_sending),
            style = MaterialTheme.typography.titleMedium,
        )
        LinearWavyProgressIndicator(Modifier.fillMaxWidth())
    }
}

/** What went wrong, until it is closed or the next try. */
@Composable
private fun Notice(notice: PostNotice, onClose: () -> Unit) = Surface(
    color = MaterialTheme.colorScheme.errorContainer,
    shape = CardShape,
    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive },
) {
    Row(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when (notice) {
                is PostNotice.Refused -> notice.reason
                is PostNotice.NotSent -> stringResource(R.string.post_not_sent, errorText(notice.error))
                PostNotice.Unclear -> stringResource(R.string.post_unclear)
                PostNotice.BadFile -> stringResource(R.string.post_file_bad)
            },
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f).padding(vertical = 12.dp),
        )
        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
    }
}

@Composable
private fun problemText(problem: DraftProblem, state: PostState): String = when (problem) {
    DraftProblem.EMPTY -> stringResource(R.string.post_needs_text)
    DraftProblem.COMMENT_TOO_LONG -> stringResource(R.string.post_too_long)
    DraftProblem.FILE_TOO_LARGE ->
        stringResource(R.string.post_file_too_large, FileSize.format(state.file?.let { state.board?.maxBytes(it.ext) } ?: 0))
    DraftProblem.FILE_NEEDED -> stringResource(R.string.post_needs_file)
    DraftProblem.SUBJECT_NEEDED -> stringResource(R.string.post_needs_subject)
}

/** A filled field without a line under it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Field(
    text: TextFieldState,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    hint: String? = null,
    capitals: Boolean = true,
) = TextField(
    state = text,
    enabled = enabled,
    label = { Text(label) },
    placeholder = hint?.let { { Text(it) } },
    lineLimits = TextFieldLineLimits.SingleLine,
    keyboardOptions = KeyboardOptions(capitalization = if (capitals) KeyboardCapitalization.Sentences else KeyboardCapitalization.None),
    shape = CardShape,
    colors = TextFieldDefaults.colors(
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
    ),
    modifier = modifier.fillMaxWidth(),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Comment(model: PostViewModel, state: PostState, enabled: Boolean, focus: FocusRequester) {
    val green = LocalYotsubaColors.current.greentext
    val quote = LocalYotsubaColors.current.quotelink
    val max = state.board?.maxComment ?: 0
    val length = model.comment.text.toString().postLength
    TextField(
        state = model.comment,
        enabled = enabled,
        placeholder = { Text(stringResource(R.string.post_comment)) },
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 5),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        outputTransformation = remember(green, quote) { PostColors(green, quote) },
        textStyle = MaterialTheme.typography.bodyLarge,
        supportingText = if (max == 0 || length * 4 < max * 3) null else {
            { Text(stringResource(R.string.post_length, length, max)) }
        },
        isError = max in 1..<length,
        shape = CardShape,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

/** Colours a quote the way the thread will show it. */
private data class PostColors(val green: Color, val quote: Color) : OutputTransformation {
    override fun androidx.compose.foundation.text.input.TextFieldBuffer.transformOutput() {
        LINES.findAll(toString()).forEach { line ->
            val color = if (POST.matches(line.value)) quote else green
            addStyle(SpanStyle(color = color), line.range.first, line.range.last + 1)
        }
    }

    private companion object {
        val LINES = Regex("""(?m)^>.*$""")
        val POST = Regex(""">>\d+\s*""")
    }
}

/** What 4chan makes of text on this board, one tap each. */
@Composable
private fun Marks(model: PostViewModel, board: Board?, enabled: Boolean) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Mark(Icons.Rounded.FormatQuote, R.string.post_quote, enabled, model::greentext)
    if (board?.spoilers == true) Mark(Icons.Rounded.VisibilityOff, R.string.post_spoiler, enabled) { model.wrap("[spoiler]", "[/spoiler]") }
    if (board?.codeTags == true) Mark(Icons.Rounded.Code, R.string.post_code, enabled) { model.wrap("[code]", "[/code]") }
    if (board?.mathTags == true) Mark(Icons.Rounded.Functions, R.string.post_math, enabled) { model.wrap("[math]", "[/math]") }
}

@Composable
private fun Mark(icon: ImageVector, label: Int, enabled: Boolean, onClick: () -> Unit) = AssistChip(
    onClick = onClick,
    enabled = enabled,
    label = { Text(stringResource(label)) },
    leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Attachment(model: PostViewModel, state: PostState, enabled: Boolean) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val phone = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> uri?.let(model::attach) }
    // Or the keyboard is back over everything once a file is picked.
    val focus = LocalFocusManager.current
    val file = state.file
    when {
        state.attaching -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LoadingIndicator(Modifier.size(40.dp))
            Text(stringResource(R.string.post_file_busy))
        }
        file != null -> AttachedFile(file, state.board, enabled, model)
        else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = { focus.clearFocus(); phone.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) },
                enabled = enabled,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.Image, null, Modifier.size(18.dp))
                Text(stringResource(R.string.post_from_phone), Modifier.padding(start = 8.dp))
            }
            FilledTonalButton(onClick = { focus.clearFocus(); picking = true }, enabled = enabled, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(18.dp))
                Text(stringResource(R.string.post_from_vault), Modifier.padding(start = 8.dp))
            }
        }
    }
    if (picking) VaultPicker(onPick = model::attach, onDismiss = { picking = false })
}

/** The file that goes along. Everyone in the thread sees its name, so that can be changed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttachedFile(file: DraftFile, board: Board?, enabled: Boolean, model: PostViewModel) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = CardShape,
    modifier = Modifier.fillMaxWidth(),
) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                Thumbnail(File(file.path).takeUnless { isVideoExt(file.ext) || isPdf(file.ext) }, null, Modifier.size(72.dp))
                if (isVideoExt(file.ext)) VideoMarks()
                if (isPdf(file.ext)) Icon(Icons.Rounded.PictureAsPdf, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                "${file.ext.drop(1).uppercase()} · ${FileSize.format(file.sizeBytes)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = model::removeFile, enabled = enabled) { Icon(Icons.Rounded.Close, stringResource(R.string.remove)) }
        }
        TextField(
            value = file.name,
            onValueChange = { name -> model.changeFile { it.copy(name = name) } },
            enabled = enabled,
            label = { Text(stringResource(R.string.post_file_name)) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (board?.spoilers == true) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                Text(stringResource(R.string.post_spoiler), Modifier.weight(1f))
                Switch(file.spoiler, { on -> model.changeFile { it.copy(spoiler = on) } }, enabled = enabled)
            }
        }
    }
}

@Composable
private fun VaultPicker(onPick: (SavedMedia) -> Unit, onDismiss: () -> Unit) = Sheet(onDismiss, tall = true) { close ->
    val vault = LocalApp.current.vault
    val items by vault.items.collectAsStateWithLifecycle()
    SheetTitle(stringResource(R.string.post_pick_from_vault))
    val postable = remember(items) { items.orEmpty().filter { it.canBePosted } }
    if (items != null && postable.isEmpty()) {
        Text(stringResource(R.string.vault_empty), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    LazyVerticalGrid(
        GridCells.Adaptive(104.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(postable, key = { it.id }) { media ->
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable { close { onPick(media) } }) {
                Thumbnail(remember(media) { vault.picture(media) }, media.displayName, Modifier.matchParentSize())
                if (media.isVideo) VideoMarks(media.durationMs, media.hasSound)
            }
        }
    }
}

/** Seldom needed, so out of the way until one of them is filled in. */
@Composable
private fun NameAndOptions(model: PostViewModel, enabled: Boolean) {
    var asked by rememberSaveable { mutableStateOf(false) }
    val open = asked || model.name.text.isNotEmpty() || model.options.text.isNotEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { asked = !asked }.padding(12.dp),
        ) {
            Text(stringResource(R.string.post_name_and_options), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
        }
        AnimatedVisibility(open) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(model.name, stringResource(R.string.post_name), enabled, Modifier.weight(1f), stringResource(R.string.post_name_hint))
                Field(
                    model.options, stringResource(R.string.post_options), enabled, Modifier.weight(1f),
                    stringResource(R.string.post_options_hint), capitals = false,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CaptchaCard(captcha: CaptchaPage?, state: PostState, onRetry: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = CardShape, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.captcha != null) Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(if (state.captcha == null) R.string.post_captcha else R.string.post_captcha_ready),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            when {
                captcha != null -> CaptchaView(captcha)
                state.scriptError != null -> {
                    Text("${stringResource(R.string.post_captcha_failed)} ${errorText(state.scriptError)}")
                    FilledTonalButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                }
                else -> LoadingIndicator(Modifier.padding(24.dp).size(48.dp))
            }
        }
    }
}
