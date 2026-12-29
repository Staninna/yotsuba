package dev.stan.yotsuba.domain.text

import dev.stan.yotsuba.domain.model.PostAnnotation
import dev.stan.yotsuba.domain.model.PostStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlainLinksTest {
    private fun read(html: String) = PostHtmlParser.parse(html).withLinks()

    private fun linksIn(html: String) = read(html).segments.mapNotNull { (it.annotation as? PostAnnotation.Link)?.url }

    @Test fun `an address 4chan broke up is one link and reads as before`() {
        val html = "listen<br>https://www.youtube.com/watch?v=1Bv<wbr>s-lM4F7E&amp;list=RD1Bvs-lM4F7E<br>https://youtu.be/6c1BThu95d8<wbr><br>end"
        assertEquals(listOf("https://www.youtube.com/watch?v=1Bvs-lM4F7E&list=RD1Bvs-lM4F7E", "https://youtu.be/6c1BThu95d8"), linksIn(html))
        assertEquals(PostHtmlParser.parse(html).plainText, read(html).plainText)
    }

    @Test fun `the sentence around an address is not part of it`() {
        assertEquals(listOf("https://a.org/x"), linksIn("see https://a.org/x."))
        assertEquals(listOf("https://a.org/x"), linksIn("(see https://a.org/x)"))
        assertEquals(listOf("https://a.org/x"), linksIn("[https://a.org/x], &quot;https&quot;"))
        assertEquals(listOf("https://a.org/x", "http://b.org"), linksIn("&quot;https://a.org/x&quot; or http://b.org?!"))
        assertEquals(listOf("https://en.wikipedia.org/wiki/Bus_(film)"), linksIn("(https://en.wikipedia.org/wiki/Bus_(film))"))
        assertEquals(listOf("https://a.org/?q=1&b=2#top"), linksIn("https://a.org/?q=1&amp;b=2#top"))
    }

    @Test fun `greentext and spoilers keep what they are`() {
        val quote = read("<span class=\"quote\">&gt;https://a.org/x</span>").segments
        assertEquals(listOf(">", "https://a.org/x"), quote.map { it.text })
        assertTrue(quote.all { PostStyle.GREENTEXT in it.styles })
        val spoiler = read("<s>look https://a.org/x now</s>").segments
        assertEquals(3, spoiler.size)
        assertTrue(spoiler.all { it.spoilerId == 0 })
        assertEquals(PostAnnotation.Link("https://a.org/x"), spoiler[1].annotation)
        assertEquals(PostAnnotation.Spoiler(0), spoiler[2].annotation)
    }

    @Test fun `an address without https is a link when it has a known ending and a path`() {
        assertEquals(
            listOf("https://youtube.com/watch?v=OpxTjkrW19I", "https://www.instagram.com/_yujin_an/", "https://x.com/IVE_twt"),
            linksIn("More of this?  youtube.com/watch?v=OpxTjkrW19I<br>www.instagram.com/_yujin_an/, (x.com/IVE_twt)"),
        )
        assertEquals(emptyList<String>(), linksIn("and/or node.js/express youtube.com me@a.com/x /mu/ 24/7 ~/a.com/b"))
        assertEquals(listOf("https://a.org/?to=b.com/x"), linksIn("https://a.org/?to=b.com/x"))
        assertEquals(listOf("https://a.io/?to=http://b.com/x"), linksIn("a.io/?to=http://b.com/x"))
    }

    @Test fun `what is a link already, or none at all, stays`() {
        val real = PostHtmlParser.parse("<a href=\"https://a.org/y\">https://a.org/x</a>")
        assertEquals(real, real.withLinks())
        val plain = PostHtmlParser.parse("ftp and https are words")
        assertSame(plain, plain.withLinks())
        assertEquals(emptyList<String>(), linksIn("https:// and http://... and a://b"))
    }
}
