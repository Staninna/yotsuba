package dev.stan.yotsuba.ui.thread

import dev.stan.yotsuba.domain.model.Filter
import dev.stan.yotsuba.domain.model.FilterAction
import dev.stan.yotsuba.domain.model.FilterMatcher
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.post
import dev.stan.yotsuba.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the thread screen lists, from the posts and what the user did. */
class ThreadRowsTest {
    private val five = thread(post(100), post(101), post(102), post(103), post(104))

    /** One word per row: a post's number, indented by a dot a level, or what the row stands for. */
    private fun shape(details: ThreadDetails, session: Session = Session(), vararg filters: Filter) =
        threadRows(details, session, filterVerdicts(details.posts, FilterMatcher(filters.toList()))).joinToString(" ") {
            when (it) {
                is ThreadRow.Post -> ".".repeat(it.depth) + it.post.no
                is ThreadRow.EarlierPosts -> "earlier:${it.count}"
                is ThreadRow.NewPostsDivider -> "new:${it.count}"
                is ThreadRow.MoreReplies -> "more:${it.count}"
                is ThreadRow.Filtered -> "filtered:${it.postNo}"
            }
        }

    @Test fun `read posts fold under the OP`() {
        assertEquals("100 101 102 103 104", shape(five))
        assertEquals("100 earlier:2 103 104", shape(five, Session(readMark = 102, readPosts = ReadPosts.COLLAPSED)))
        assertEquals("100 103 104", shape(five, Session(readMark = 102, readPosts = ReadPosts.HIDDEN)))
        assertEquals("100 101 102 103 104", shape(five, Session(readMark = 102, readPosts = ReadPosts.SHOWN)))
    }

    @Test fun `the divider follows the last old post, or the fold that swallowed it`() {
        assertEquals("100 101 102 new:2 103 104", shape(five, Session(newPostsAfter = 102L to 2)))
        val folded = Session(readMark = 103, readPosts = ReadPosts.COLLAPSED, newPostsAfter = 102L to 2)
        assertEquals("100 earlier:3 new:2 104", shape(five, folded))
    }

    @Test fun `a poster ID leaves only its posts and the OP`() {
        val t = thread(post(100), post(101).copy(posterId = "abc"), post(102).copy(posterId = "xyz"))
        assertEquals("100 101", shape(t, Session(filterPosterId = "abc")))
    }

    @Test fun `filters hide, stub or fade, but never the OP`() {
        val t = thread(post(100, text = "spam"), post(101, text = "spam"), post(102))
        fun filter(action: FilterAction) = Filter(id = "f", pattern = "spam", action = action)
        assertEquals("100 102", shape(t, Session(), filter(FilterAction.HIDE)))
        assertEquals("100 filtered:101 102", shape(t, Session(), filter(FilterAction.STUB)))
        assertEquals("100 101 102", shape(t, Session(expandedFiltered = setOf(101)), filter(FilterAction.STUB)))
        assertEquals("100 101 102", shape(t, Session(), filter(FilterAction.FADE)))
    }

    @Test fun `the tree nests replies under what they answer`() {
        val t = thread(post(100), post(101, 100), post(102, 101), post(103), post(104, 101))
        assertEquals("100 .101 ..102 ..104 103", shape(t, Session(treeView = true)))
    }

    @Test fun `past the deepest indent the rest folds until asked for`() {
        val chain = thread(post(100), *(101L..107L).map { post(it, it - 1) }.toTypedArray())
        val tree = Session(treeView = true)
        assertEquals("100 .101 ..102 ...103 ....104 more:3", shape(chain, tree))
        assertEquals("100 .101 ..102 ...103 ....104 ....105 ....106 ....107", shape(chain, tree.copy(expandedTails = setOf(104))))
    }

    @Test fun `a reply to a hidden post moves up under the nearest one still shown`() {
        val t = thread(post(100), post(101, 100, text = "spam"), post(102, 101))
        assertEquals("100 .102", shape(t, Session(treeView = true), Filter(id = "f", pattern = "spam", action = FilterAction.HIDE)))
    }

    @Test fun `quotes of the OP and of your own posts are labelled, and answers to you found`() {
        val t = thread(post(100), post(101, 100), post(102, 101), post(103, 101))
        assertEquals(mapOf(100L to QuoteLabel.OP, 101L to QuoteLabel.YOU), quoteLabels(t, setOf(101)))
        assertEquals(listOf(102L, 103L), repliesToMe(t.posts, setOf(101)))
        assertEquals(listOf(102L), repliesToMe(t.posts, setOf(101, 103)))
        assertEquals(emptyList<Long>(), repliesToMe(t.posts, emptySet()))
    }

    @Test fun `search looks at the text and the subject`() {
        val posts = listOf(post(1, text = "A ThinkPad"), post(2), post(3).copy(subject = "thinkpad general"))
        assertEquals(listOf(1L, 3L), searchMatches(posts, "thinkpad"))
        assertEquals(emptyList<Long>(), searchMatches(posts, " "))
        assertEquals(emptyList<Long>(), searchMatches(posts, null))
    }

    // The quote preview.

    private val own = ThreadKey("g", 100)
    private fun path(vararg refs: PreviewRef) = Session(previewPath = refs.toList())

    @Test fun `a post of this thread shows between what it quotes and what quotes it`() {
        val t = thread(post(100), post(101, 100), post(102, 101))
        assertNull(previewSheet(own, t, Session()))
        val sheet = previewSheet(own, t, path(PreviewRef("g", 100, 101))) as PreviewSheet.Post
        assertEquals(101L, sheet.focus.no)
        assertEquals(listOf(100L), sheet.parents.map { it.no })
        assertEquals(listOf(102L), sheet.replies.map { it.post.no })
        assertNull(sheet.ghost)
    }

    @Test fun `a post from elsewhere waits for its thread and then shows it`() {
        val t = thread(post(100))
        val ref = PreviewRef("g", 200, 201)
        val open = path(ref)
        assertTrue(previewSheet(own, t, open) is PreviewSheet.Loading)
        fun with(state: GhostState) = previewSheet(own, t, open.copy(ghosts = mapOf(ref.key to state)))
        assertTrue(with(GhostState.Loading) is PreviewSheet.Loading)
        assertEquals(NetworkError.Offline, (with(GhostState.Failed(NetworkError.Offline)) as PreviewSheet.Missing).error)
        val found = with(GhostState.Loaded(thread(post(200), post(201, 200)))) as PreviewSheet.Post
        assertEquals(201L, found.focus.no)
        assertEquals(GhostSource.Live, found.ghost?.source)
        // A copy that lacks the post is no better than none.
        assertTrue(with(GhostState.Loaded(thread(post(200)))) is PreviewSheet.Missing)
    }
}
