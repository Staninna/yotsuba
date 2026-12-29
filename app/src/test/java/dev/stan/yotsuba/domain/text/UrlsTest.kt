package dev.stan.yotsuba.domain.text

import dev.stan.yotsuba.domain.text.Urls.InternalLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlsTest {
    @Test fun `media urls`() {
        assertEquals("https://i.4cdn.org/g/1755640000123s.jpg", Urls.thumbnail("g", 1755640000123L))
        assertEquals("https://i.4cdn.org/g/1755640000123.webm", Urls.fullMedia("g", 1755640000123L, ".webm"))
    }

    @Test fun `protocol-relative board link routes to catalog`() {
        assertEquals(InternalLink.Catalog("wsr"), Urls.parseInternal("//boards.4chan.org/wsr/"))
    }

    @Test fun `https board link routes to catalog`() {
        assertEquals(InternalLink.Catalog("biz"), Urls.parseInternal("https://boards.4chan.org/biz/"))
    }

    @Test fun `thread link routes to thread`() {
        assertEquals(
            InternalLink.Thread("g", 109593884L, 109593885L),
            Urls.parseInternal("https://boards.4chan.org/g/thread/109593884#p109593885"),
        )
    }

    @Test fun `catalog search link carries the search term`() {
        assertEquals(
            InternalLink.Catalog("g", "s=lmg".removePrefix("s=")),
            Urls.parseInternal("//boards.4chan.org/g/catalog#s=lmg"),
        )
    }

    @Test fun `a catalog fragment that is not a search opens the plain catalog`() {
        assertEquals(InternalLink.Catalog("g"), Urls.parseInternal("https://boards.4chan.org/g/catalog#top"))
        assertEquals(InternalLink.Catalog("g"), Urls.parseInternal("https://boards.4chan.org/g/catalog#s="))
    }

    @Test fun `4channel host also internal`() {
        assertEquals(InternalLink.Catalog("po"), Urls.parseInternal("https://boards.4channel.org/po/"))
    }

    @Test fun `board link without trailing slash routes to catalog`() {
        assertEquals(InternalLink.Catalog("g"), Urls.parseInternal("https://boards.4chan.org/g"))
    }

    @Test fun `multi-segment board path stays external`() {
        assertNull(Urls.parseInternal("https://boards.4chan.org/g/archive"))
    }

    @Test fun `other hosts are external`() {
        assertNull(Urls.parseInternal("https://example.com/g/thread/1"))
        assertNull(Urls.parseInternal("https://i.4cdn.org/g/123.jpg"))
    }

    @Test fun `domain extraction`() {
        assertEquals("example.com", Urls.domainOf("https://example.com/x?y=1"))
        assertEquals("boards.4chan.org", Urls.domainOf("//boards.4chan.org/wsr/"))
    }

    @Test fun `youtube links, and nothing that only looks like one`() {
        listOf(
            "https://www.youtube.com/watch?v=abc", "https://youtube.com/shorts/abc", "http://m.youtube.com/watch?v=abc",
            "https://music.youtube.com/watch?v=abc", "https://youtu.be/abc?t=10", "https://YouTu.be/abc", "//youtu.be/abc",
        ).forEach { assertTrue(it, Urls.isYouTube(it)) }
        listOf(
            "https://notyoutube.com/watch?v=abc", "https://youtube.com.example.org/abc", "https://example.com/?u=https://youtu.be/abc",
            "https://www.youtu.be.example.org/", "youtu.be/abc", "not a link",
        ).forEach { assertFalse(it, Urls.isYouTube(it)) }
    }
}
