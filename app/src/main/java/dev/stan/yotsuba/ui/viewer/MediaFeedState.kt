package dev.stan.yotsuba.ui.viewer

import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the user set in one viewer and expects in the next, until the app closes. */
internal object ViewerChoices {
    var muted by mutableStateOf(false)

    /** Go to the next file when a video ends, instead of playing it again. */
    var autoAdvance by mutableStateOf(false)
}

/** Which page is open and what the controls are doing. */
@Stable
class MediaFeedState internal constructor(val pager: PagerState, private val scope: CoroutineScope, playing: Boolean) {
    var playbackOn by mutableStateOf(playing)
    var chromeVisible by mutableStateOf(true)

    /** Goes up with every touch of a control; the timer that hides them starts over. */
    var chromeTouches by mutableIntStateOf(0)
        private set

    /** The seek bar is being dragged, so the controls stay. */
    var scrubbing by mutableStateOf(false)

    /** The menu hangs off a control, so it would leave with them. */
    var menuOpen by mutableStateOf(false)

    /** Set for the length of a gesture that is clearly sideways, so the pager sits it out. */
    var pagerLocked by mutableStateOf(false)

    val currentPage: Int get() = pager.currentPage

    fun toggleChrome() {
        chromeVisible = !chromeVisible
    }

    fun touchChrome() {
        chromeVisible = true
        chromeTouches++
    }

    fun scrollTo(index: Int) {
        scope.launch { pager.scrollToPage(index) }
    }

    fun previous() = scrollTo((currentPage - 1).coerceAtLeast(0))

    fun next(lastIndex: Int) = scrollTo((currentPage + 1).coerceAtMost(lastIndex))

    fun advance(pageCount: Int) {
        scope.launch { pager.animateScrollToPage((currentPage + 1) % pageCount) }
    }
}

@Composable
internal fun rememberMediaFeedState(initialPage: Int, playing: Boolean, pageCount: () -> Int): MediaFeedState {
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage, pageCount = pageCount)
    return remember(pager) { MediaFeedState(pager, scope, playing) }
}
