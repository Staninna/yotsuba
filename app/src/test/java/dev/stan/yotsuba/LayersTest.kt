package dev.stan.yotsuba

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `domain` imports nothing from the rest of the app and `data` nothing from `ui`. Walks the
 * source tree so a stray import fails here, not in review.
 */
class LayersTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/dev/stan/yotsuba") }
        .first { it.isDirectory }

    private fun imports(layer: String, vararg banned: String) = File(root, layer).walkTopDown()
        .filter { it.extension == "kt" }
        .flatMap { file ->
            file.readLines()
                .filter { line -> banned.any { line.startsWith("import $it") } }
                .map { "${file.relativeTo(root)}: $it" }
        }
        .toList()

    @Test
    fun `domain stands on its own`() {
        val app = "dev.stan.yotsuba"
        assertEquals(emptyList<String>(), imports("domain", "$app.data", "$app.ui", "$app.R", "android.", "androidx."))
    }

    @Test
    fun `data knows nothing about screens`() {
        assertEquals(emptyList<String>(), imports("data", "dev.stan.yotsuba.ui", "androidx.compose"))
    }
}
