package dev.stan.yotsuba.ui.post

import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.data.net.toNetworkError
import dev.stan.yotsuba.data.vault.LegacyImport
import dev.stan.yotsuba.domain.model.Board
import dev.stan.yotsuba.domain.model.Captcha
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.Draft
import dev.stan.yotsuba.domain.model.DraftFile
import dev.stan.yotsuba.domain.model.DraftProblem
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.PostAnswer
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.problem
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PostStep { WRITING, SENDING, WAITING }

/** Something the user should read before going on. */
sealed interface PostNotice {
    /** 4chan's own words. */
    data class Refused(val reason: String) : PostNotice
    data class NotSent(val error: NetworkError) : PostNotice

    /** It may have been posted after all. */
    data object Unclear : PostNotice
    data object BadFile : PostNotice
}

data class PostState(
    /** False until the draft has been read, so a screen that is not ready cannot save an empty one over it. */
    val ready: Boolean = false,
    val file: DraftFile? = null,
    /** A file is being copied or made smaller. */
    val attaching: Boolean = false,
    val board: Board? = null,
    val step: PostStep = PostStep.WRITING,
    val notice: PostNotice? = null,
    /** The address of 4chan's captcha script; null while it is looked up. */
    val script: String? = null,
    val scriptError: NetworkError? = null,
    val captcha: Captcha? = null,
    /** Goes up when the captcha is used, as each is good for one try. */
    val round: Int = 0,
    val posted: PostAnswer.Posted? = null,
)

/** Writing a reply to [threadNo], or a new thread. The draft is saved while it is typed. */
class PostViewModel(private val app: AppContainer, private val code: String, private val threadNo: Long) : ViewModel() {
    val subject = TextFieldState()
    val comment = TextFieldState()
    val name = TextFieldState()
    val options = TextFieldState()

    private val _state = MutableStateFlow(PostState())
    val state: StateFlow<PostState> = _state

    init {
        viewModelScope.launch {
            val draft = app.drafts.get(code, threadNo)
            subject.setTextAndPlaceCursorAtEnd(draft.subject)
            comment.setTextAndPlaceCursorAtEnd(draft.comment)
            name.setTextAndPlaceCursorAtEnd(draft.name)
            options.setTextAndPlaceCursorAtEnd(draft.options)
            _state.update { it.copy(ready = true, file = draft.file) }
            keepSaved()
        }
        viewModelScope.launch { _state.update { it.copy(board = app.imageboard.board(code)) } }
        loadCaptcha()
    }

    private fun draft() = Draft(
        board = code,
        threadNo = threadNo,
        name = name.text.toString(),
        options = options.text.toString(),
        subject = subject.text.toString(),
        comment = comment.text.toString(),
        file = _state.value.file,
    )

    /** What 4chan would say no to; null when there is nothing, or when the board is not known. */
    fun problem(): DraftProblem? = _state.value.board?.let { draft().problem(it) }
        ?: DraftProblem.EMPTY.takeIf { comment.text.isBlank() && _state.value.file == null }

    @OptIn(FlowPreview::class)
    private suspend fun keepSaved() = snapshotFlow { draft() }.drop(1).debounce(TYPING_PAUSE).collect {
        if (_state.value.step == PostStep.WRITING) app.drafts.keep(it)
    }

    /** On the way out the last words are not saved yet. The file is, with the change that brought it. */
    override fun onCleared() {
        val last = draft()
        if (_state.value.ready && _state.value.step == PostStep.WRITING) app.scope.launch { app.drafts.keep(last) }
    }

    fun loadCaptcha() {
        _state.update { it.copy(scriptError = null) }
        viewModelScope.launch {
            try {
                val script = app.posting.captchaScript(code)
                _state.update { it.copy(script = script) }
            } catch (e: IOException) {
                Log.w("PostViewModel", "No captcha", e)
                _state.update { it.copy(scriptError = e.toNetworkError()) }
            }
        }
    }

    fun onCaptcha(captcha: Captcha?) = _state.update { it.copy(captcha = captcha) }

    fun attach(uri: Uri) = attach {
        val resolver = app.context.contentResolver
        val full = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file"
        val ext = LegacyImport.extensionOf(full)
        app.drafts.attach(full.dropLast(ext.length), ext, limit()) { to ->
            val from = resolver.openInputStream(uri) ?: throw IOException("cannot read $uri")
            from.use { bytes -> to.outputStream().use { bytes.copyTo(it) } }
        }
    }

    /** One of the vault's own. A file that is only on Nextcloud comes here first. */
    fun attach(media: SavedMedia) = attach {
        if (!media.onPhone) app.sync.bring(media.id)
        app.drafts.attach(media.filename, media.ext, limit()) { to -> app.vault.file(media).copyTo(to, overwrite = true) }
    }

    private suspend fun limit(): (String) -> Long {
        val board = app.imageboard.board(code)
        return { ext -> board?.maxBytes(ext) ?: 0 }
    }

    private fun attach(copy: suspend () -> DraftFile) {
        _state.update { it.copy(attaching = true, notice = null) }
        viewModelScope.launch {
            val file = try {
                copy()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Whatever another app or a broken picture throws at it.
                Log.w("PostViewModel", "Cannot attach", e)
                null
            }
            if (file != null) replaceFile(file)
            _state.update { it.copy(attaching = false, notice = if (file == null) PostNotice.BadFile else null) }
        }
    }

    fun removeFile() {
        viewModelScope.launch { replaceFile(null) }
    }

    private suspend fun replaceFile(file: DraftFile?) {
        val old = _state.value.file
        _state.update { it.copy(file = file) }
        app.drafts.keep(draft())
        app.drafts.discard(old)
    }

    fun changeFile(change: (DraftFile) -> DraftFile) {
        _state.update { it.copy(file = it.file?.let(change)) }
        viewModelScope.launch { app.drafts.keep(draft()) }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    /**
     * Sends the post. What has to happen once 4chan has it runs on the app's own scope: leaving
     * this screen halfway must not lose whose post it was.
     */
    fun send() {
        val now = _state.value
        val captcha = now.captcha ?: return
        if (now.step != PostStep.WRITING || problem() != null) return
        val draft = draft()
        _state.update { it.copy(step = PostStep.SENDING, notice = null) }
        val sending = app.scope.async {
            app.drafts.keep(draft)
            app.posting.send(draft, captcha).also { answer ->
                if (answer !is PostAnswer.Posted) return@also
                app.library.setClaimed(code, answer.threadNo, answer.postNo, mine = true)
                app.drafts.remove(draft)
            }
        }
        viewModelScope.launch {
            val notice = try {
                when (val answer = sending.await()) {
                    is PostAnswer.Posted -> {
                        _state.update { it.copy(step = PostStep.WAITING) }
                        app.scope.async { waitFor(answer) }.await()
                        _state.update { it.copy(posted = answer) }
                        return@launch
                    }
                    is PostAnswer.Refused -> PostNotice.Refused(answer.reason)
                    is PostAnswer.Unclear -> PostNotice.Unclear
                }
            } catch (e: IOException) {
                Log.w("PostViewModel", "Not sent", e)
                PostNotice.NotSent(e.toNetworkError())
            }
            _state.update { it.copy(step = PostStep.WRITING, notice = notice, captcha = null, round = it.round + 1) }
        }
    }

    /** 4chan shows a post a few seconds after it took it. Once it is there, the thread is watched. */
    private suspend fun waitFor(post: PostAnswer.Posted) {
        repeat(TRIES) {
            delay(BETWEEN_TRIES)
            val thread = (app.imageboard.thread(code, post.threadNo, fresh = true) as? DataResult.Success)?.value
            if (thread == null || thread.posts.none { it.no == post.postNo }) return@repeat
            val wanted = app.settings.settings.first().watchWhereIPost
            if (wanted && app.library.watched(code, post.threadNo).first() == null) app.library.watch(thread)
            return
        }
    }

    /** Wraps what is selected, or puts the cursor between [open] and [close]. */
    fun wrap(open: String, close: String) = comment.edit {
        val from = selection.min
        val to = selection.max
        replace(to, to, close)
        replace(from, from, open)
        selection = androidx.compose.ui.text.TextRange(from + open.length, to + open.length)
    }

    /** Makes every selected line a quote. */
    fun greentext() = comment.edit {
        if (length == 0) {
            append(">")
            placeCursorAtEnd()
            return@edit
        }
        val text = toString()
        val from = text.lastIndexOf('\n', (selection.min - 1).coerceAtLeast(-1)).let { if (selection.min == 0) 0 else it + 1 }
        val lines = text.substring(from, selection.max)
        val quoted = lines.split('\n').joinToString("\n") { ">$it" }
        val end = selection.max
        replace(from, end, quoted)
        selection = androidx.compose.ui.text.TextRange(from + quoted.length)
    }

    private companion object {
        val TYPING_PAUSE = 400.milliseconds
        val BETWEEN_TRIES = 2.seconds
        const val TRIES = 10
    }
}
