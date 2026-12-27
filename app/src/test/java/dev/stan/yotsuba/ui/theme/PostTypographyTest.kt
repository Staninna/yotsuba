package dev.stan.yotsuba.ui.theme

import androidx.compose.ui.unit.em
import dev.stan.yotsuba.domain.model.FontSize
import dev.stan.yotsuba.domain.model.LineSpacing
import org.junit.Assert.assertEquals
import org.junit.Test

/** The text size and spacing settings, on posts only. */
class PostTypographyTest {

    @Test fun `every style in a post grows by the same factor`() {
        val normal = postTypography(FontSize.DEFAULT, LineSpacing.DEFAULT)
        val large = postTypography(FontSize.LARGE, LineSpacing.DEFAULT)
        listOf(normal.titleMedium to large.titleMedium, normal.bodyMedium to large.bodyMedium, normal.labelMedium to large.labelMedium)
            .forEach { (from, to) -> assertEquals(from.fontSize.value * FontSize.LARGE.scale, to.fontSize.value, 0.01f) }
    }

    @Test fun `the line height follows the text size`() {
        LineSpacing.entries.forEach { spacing ->
            assertEquals(spacing.em.em, postTypography(FontSize.SMALL, spacing).bodyMedium.lineHeight)
            assertEquals(spacing.em.em, postTypography(FontSize.EXTRA_LARGE, spacing).bodyMedium.lineHeight)
        }
    }
}
