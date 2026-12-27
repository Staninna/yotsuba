package dev.stan.yotsuba.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class BoardCodesTest {
    @Test fun `any way of writing a list of boards will do`() {
        val expected = setOf("g", "v", "3")
        listOf("g, v, 3", "/g/ /v/ /3/", "G,V,3,", "g v  3").forEach { assertEquals(it, expected, boardCodes(it)) }
        assertEquals(emptySet<String>(), boardCodes(" / "))
    }
}
