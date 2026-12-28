package dev.stan.yotsuba.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftTest {
    private val board = Board(
        code = "g", title = "Technology", description = "", worksafe = true, category = BoardCategory.INTERESTS,
        userIds = false, countryFlags = false, boardFlags = false, spoilers = false, webmAudio = false, codeTags = true,
        mathTags = false, sjisTags = false, textOnly = false,
        maxComment = 10, maxFileBytes = 1000, maxVideoBytes = 500,
    )
    private val reply = Draft("g", 1)
    private val thread = Draft("g", Draft.NEW_THREAD)

    private fun file(ext: String, bytes: Long) = DraftFile("/tmp/x", "x", ext, bytes)

    @Test fun `a reply needs words or a file`() {
        assertEquals(DraftProblem.EMPTY, reply.problem(board))
        assertEquals(DraftProblem.EMPTY, reply.copy(comment = " \n").problem(board))
        assertNull(reply.copy(comment = "hi").problem(board))
        assertNull(reply.copy(file = file(".png", 10)).problem(board))
    }

    @Test fun `a new thread needs a file, except on a board without files`() {
        assertEquals(DraftProblem.FILE_NEEDED, thread.copy(comment = "hi").problem(board))
        assertNull(thread.copy(comment = "hi").problem(board.copy(textOnly = true)))
        assertEquals(
            DraftProblem.SUBJECT_NEEDED,
            thread.copy(comment = "hi", file = file(".png", 10)).problem(board.copy(subjectNeeded = true)),
        )
    }

    @Test fun `length is counted in bytes, as 4chan does`() {
        assertNull(reply.copy(comment = "a".repeat(10)).problem(board))
        assertEquals(DraftProblem.COMMENT_TOO_LONG, reply.copy(comment = "é".repeat(6)).problem(board))
        assertNull(reply.copy(comment = "a".repeat(5000)).problem(board.copy(maxComment = 0)))
    }

    @Test fun `videos have a limit of their own`() {
        assertNull(reply.copy(file = file(".png", 1000)).problem(board))
        assertEquals(DraftProblem.FILE_TOO_LARGE, reply.copy(file = file(".png", 1001)).problem(board))
        assertEquals(DraftProblem.FILE_TOO_LARGE, reply.copy(file = file(".webm", 501)).problem(board))
        assertNull(reply.copy(file = file(".webm", 501)).problem(board.copy(maxVideoBytes = 0)))
    }

    @Test fun `a quote gets a line of its own and leaves room to write`() {
        assertEquals(">>123\n", "".quoting(123))
        assertEquals("hello\n>>123\n", "hello".quoting(123))
        assertEquals(">>1\n>>2\n", ">>1\n".quoting(2))
        assertEquals(">>1\n>one\n>two\n", "".quoting(1, "one\n\n  two "))
    }

    @Test fun `a name alone is not a draft`() {
        assertTrue(reply.copy(name = "me", options = "sage").isEmpty)
        assertFalse(reply.copy(comment = "x").isEmpty)
    }

    @Test fun `4chan takes two kinds of video`() {
        assertTrue(isPostable(".WEBM"))
        assertTrue(isPostable(".heic"))
        assertFalse(isPostable(".mov"))
    }
}
