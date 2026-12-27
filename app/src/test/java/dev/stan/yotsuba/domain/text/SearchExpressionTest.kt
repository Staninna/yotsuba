package dev.stan.yotsuba.domain.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchExpressionTest {

    @Test fun `every word becomes the start of a word to find`() {
        assertEquals("\"think*\" \"pad*\"", searchExpression("think  pad"))
        assertEquals("\"café*\"", searchExpression("café"))
        assertEquals("\"日本*\"", searchExpression("日本"))
    }

    @Test fun `the index's own operators are only text`() {
        assertEquals("\"a*\" \"OR*\" \"b*\"", searchExpression("a OR -b"))
        assertEquals("\"said*\" \"no*\"", searchExpression("\"said: no*\""))
        assertEquals("\"IMG*\" \"2307*\" \"jpg*\"", searchExpression("IMG_2307.jpg"))
    }

    @Test fun `without a letter or a digit there is nothing to look for`() {
        assertNull(searchExpression(""))
        assertNull(searchExpression(" \"*\" - "))
    }
}
