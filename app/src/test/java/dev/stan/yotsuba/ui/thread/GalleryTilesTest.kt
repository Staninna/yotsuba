package dev.stan.yotsuba.ui.thread

import dev.stan.yotsuba.file
import dev.stan.yotsuba.post
import dev.stan.yotsuba.with
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The gallery shows a reposted file once, on its first post, with the repost count, and
 * narrows to the files whose name contains the query.
 */
class GalleryTilesTest {

    @Test fun `reposts fold into the first post and files without an MD5 stand alone`() {
        val md5s = mapOf(100L to "aaa", 101L to "bbb", 102L to "aaa", 103L to null, 104L to null, 105L to "aaa")
        val posts = md5s.map { (no, md5) -> post(no).with(file(no, md5 = md5)) } + post(106)
        val tiles = galleryTiles(posts, GalleryFilter.ALL, boardAllowsAudio = false)
        assertEquals(listOf(100L, 101L, 103L, 104L), tiles.map { it.post.no })
        assertEquals(listOf(3, 1, 1, 1), tiles.map { it.copies })
    }

    @Test fun `the query matches file names in any case and blank matches all`() {
        val named = listOf("Cat_01" to 100L, "dog" to 101L, "wildcat" to 102L).map { (name, no) -> post(no).with(file(no, name)) }
        fun nos(query: String) = galleryTiles(named, GalleryFilter.ALL, boardAllowsAudio = false, query).map { it.post.no }
        assertEquals(listOf(100L, 102L), nos("CAT"))
        assertEquals(listOf(100L, 101L, 102L), nos(""))
        assertEquals(emptyList<Long>(), nos("bird"))
    }

    @Test fun `the filters tell pictures, videos and sound apart`() {
        val posts = listOf(
            post(1).with(file(1)),
            post(2).with(file(2, ext = ".webm")),
            post(3).with(file(3, ext = ".webm").copy(soundUrl = "https://files.catbox.moe/a.mp3")),
        )
        fun nos(filter: GalleryFilter, audio: Boolean) = galleryTiles(posts, filter, audio).map { it.post.no }
        assertEquals(listOf(1L), nos(GalleryFilter.IMAGES, audio = true))
        assertEquals(listOf(2L, 3L), nos(GalleryFilter.VIDEOS, audio = true))
        assertEquals(listOf(2L, 3L), nos(GalleryFilter.WITH_SOUND, audio = true))
        assertEquals(listOf(3L), nos(GalleryFilter.WITH_SOUND, audio = false))
        assertEquals(listOf(2L), nos(GalleryFilter.SILENT, audio = false))
    }
}
