package dev.stan.yotsuba.ui.browse

import dev.stan.yotsuba.domain.model.Board
import dev.stan.yotsuba.domain.model.BoardCategory
import dev.stan.yotsuba.domain.model.BoardCategory.INTERESTS
import dev.stan.yotsuba.domain.model.BoardCategory.JAPANESE_CULTURE
import dev.stan.yotsuba.domain.model.BoardCategory.VIDEO_GAMES
import dev.stan.yotsuba.domain.model.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoardsContentTest {
    private fun board(code: String, category: BoardCategory = INTERESTS, title: String = code.uppercase()) = Board(
        code = code, title = title, description = "", worksafe = true, category = category,
        userIds = false, countryFlags = false, boardFlags = false, spoilers = false,
        webmAudio = false, codeTags = false, mathTags = false, sjisTags = false, textOnly = false,
    )

    private fun BoardsContent.codes() = sections.flatMap { it.rows }.map { it.board.code }

    @Test fun `boards sit under their categories in 4chan's order`() {
        val all = listOf(board("g"), board("a", JAPANESE_CULTURE), board("v", VIDEO_GAMES), board("m", JAPANESE_CULTURE))
        val content = boardsContent(all, Settings(), "", editing = false)
        assertEquals(listOf(JAPANESE_CULTURE, VIDEO_GAMES, INTERESTS), content.sections.map { it.category })
        assertEquals(listOf("a", "m", "v", "g"), content.codes())
    }

    @Test fun `a search puts code matches over title matches, and the best category first`() {
        val all = listOf(
            board("a", JAPANESE_CULTURE, "Anime & Manga"), board("gif", title = "Adult GIF"),
            board("g", title = "Technology"), board("vg", title = "Video Game Generals"),
        )
        fun search(query: String) = boardsContent(all, Settings(), query, editing = false)
        assertEquals(listOf("g", "gif", "vg", "a"), search("g").codes())
        assertEquals("g", search("/g/").codes().first())
        assertEquals(listOf("g"), search("TECH").codes())
        assertEquals(listOf(INTERESTS, JAPANESE_CULTURE), search("g").sections.map { it.category })
        assertEquals(emptyList<String>(), search("zzz").codes())
    }

    @Test fun `hidden boards show only while editing`() {
        val all = listOf(board("g"), board("v"))
        val settings = Settings(hiddenBoards = setOf("v"))
        assertEquals(listOf("g"), boardsContent(all, settings, "", editing = false).codes())
        val rows = boardsContent(all, settings, "", editing = true).sections.single().rows
        assertEquals(listOf("g" to true, "v" to false), rows.map { it.board.code to it.visible })
    }

    @Test fun `favourites keep the user's order and skip boards that are gone`() {
        val settings = Settings(favouriteBoards = linkedSetOf("v", "gone", "g"))
        val content = boardsContent(listOf(board("a"), board("g"), board("v")), settings, "", editing = false)
        assertEquals(listOf("v", "g"), content.favourites.map { it.code })
        assertEquals(listOf(false, true, true), content.sections.single().rows.map { it.favourite })
    }

    @Test fun `a category is shown, hidden, or some of each`() {
        val all = listOf(board("a", JAPANESE_CULTURE), board("m", JAPANESE_CULTURE), board("g"))
        assertEquals(true, categoryShown(JAPANESE_CULTURE, all, setOf("g")))
        assertNull(categoryShown(JAPANESE_CULTURE, all, setOf("m")))
        assertEquals(false, categoryShown(JAPANESE_CULTURE, all, setOf("a", "m")))
    }
}
