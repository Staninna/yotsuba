package dev.stan.yotsuba.data.vault

import dev.stan.yotsuba.domain.model.PostAnnotation
import dev.stan.yotsuba.domain.model.PostSegment
import dev.stan.yotsuba.domain.model.PostText
import dev.stan.yotsuba.file
import dev.stan.yotsuba.post
import dev.stan.yotsuba.thread
import dev.stan.yotsuba.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredThreadTest {
    private val body = PostText(listOf(PostSegment(">>100", annotation = PostAnnotation.QuotelinkSameThread(100)), PostSegment("\nyes")))
    private val live = thread(
        post(100).copy(subject = "A subject", posterId = "abc", countryCode = "NL").with(file(100, "cat")),
        post(101, 100).copy(body = body, tripcode = "!abc"),
    )

    @Test fun `a thread survives the round trip with its markup, files and quotes`() {
        val back = StoredThread.decode(StoredThread.of(live, takenAt = 5).encode())
        assertEquals(5, back.takenAt)
        assertEquals(live.copy(offlineCopy = true), back.toDetails())
    }

    @Test fun `a file from 2-4-0 reads with the same classes`() {
        val old = """{"board":"g","threadNo":100,"future":1,"posts":[
            {"no":100,"isOp":true,"name":"Anonymous","subject":"A subject","timeSeconds":9,
             "body":{"segments":[{"text":"hello"}]},
             "file":{"filename":"cat","ext":".jpg","url":"https://i.4cdn.org/g/1.jpg","thumbnailUrl":"https://i.4cdn.org/g/1s.jpg"}},
            {"no":101,"quotedPostNos":[100],"body":{"segments":[{"text":">>100","annotation":
             {"type":"dev.stan.yotsuba.domain.model.PostAnnotation.QuotelinkSameThread","postNo":100}}]}}]}"""
        val details = StoredThread.json.decodeFromString<StoredThread>(old).toDetails()
        assertEquals("hello", details.posts[0].body.plainText)
        // The class names are in those files: moving one of these classes would break them.
        assertEquals(PostAnnotation.QuotelinkSameThread(100), details.posts[1].body.segments[0].annotation)
        assertEquals("cat.jpg", details.posts[0].presentMedia?.displayName)
        assertEquals(listOf(101L), details.backlinks[100])
        assertTrue(details.offlineCopy)
    }

    @Test fun `a later reading adds to the copy and takes nothing away`() {
        val first = StoredThread.of(live, takenAt = 5).copy(archived = true)
        // 4chan dropped 100's file and deleted 101 since.
        val second = StoredThread.of(thread(post(100, text = "edited"), post(102)), takenAt = 9)
        val merged = first.mergedWith(second)
        assertEquals(listOf(100L, 101L, 102L), merged.posts.map { it.no })
        assertEquals("edited", merged.posts[0].body.plainText)
        assertEquals("cat", merged.posts[0].file?.filename)
        assertEquals(9, merged.takenAt)
        assertTrue(merged.archived)
        assertEquals("the older one never wins the date", 9, second.mergedWith(first).takenAt)
    }

    @Test fun `the title is the subject, else the first line, else the address`() {
        fun title(subject: String?, text: String) = StoredThread.of(thread(post(1, text = text).copy(subject = subject)), 0).title
        assertEquals("Subject", title("Subject", "text"))
        assertEquals("first line", title(" ", "\nfirst line\nsecond"))
        assertEquals("/g/1", title(null, ""))
        assertEquals(120, title(null, "x".repeat(500)).length)
    }
}
