package dev.stan.yotsuba.ui.thread

import dev.stan.yotsuba.domain.model.ArchiveSource
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.post
import dev.stan.yotsuba.thread
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The lookup order for a ghost post: held copy, vault, live, archive; each only if it has the post. */
class GhostResolverTest {
    private val ghost = thread(post(200), post(201))
    private val gone = DataResult.Failure(NetworkError.NotFound)

    private val asked = mutableListOf<String>()
    private var saved: ThreadDetails? = null
    private var live: DataResult<ThreadDetails> = gone
    private var archived: DataResult<ThreadDetails> = gone

    private val resolver = GhostResolver(
        saved = { _, _ -> saved },
        live = { _, _ -> asked += "live"; live },
        archived = { _, _ -> asked += "archive"; archived },
    )

    private suspend fun resolve(held: ThreadDetails? = null, skipLive: Boolean = false) =
        resolver.resolve("b", 200, 201, held, skipLive)

    @Test fun `a held copy or one in the vault answers without touching the network`() = runTest {
        assertEquals(DataResult.Success(ghost), resolve(held = ghost))
        saved = ghost.copy(offlineCopy = true)
        assertEquals(DataResult.Success(saved), resolve())
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun `nothing in the vault asks the live thread`() = runTest {
        live = DataResult.Success(ghost)
        assertEquals(live, resolve())
        assertEquals(listOf("live"), asked)
    }

    @Test fun `a live 404 falls through to the archive`() = runTest {
        archived = DataResult.Success(ghost.copy(archive = ArchiveSource.B4K))
        assertEquals(archived, resolve())
        assertEquals(listOf("live", "archive"), asked)
    }

    @Test fun `nothing anywhere is not found`() = runTest {
        assertEquals(gone, resolve())
        assertEquals(listOf("live", "archive"), asked)
    }

    @Test fun `a deadlink skips the live thread`() = runTest {
        archived = DataResult.Success(ghost.copy(archive = ArchiveSource.DESU))
        assertEquals(archived, resolve(skipLive = true))
        assertEquals(listOf("archive"), asked)
    }

    @Test fun `a copy without the post is passed over`() = runTest {
        saved = thread(post(200))
        live = DataResult.Success(ghost)
        assertEquals(live, resolve(held = thread(post(200))))
    }

    @Test fun `a live failure other than 404 is reported and the archive is not asked`() = runTest {
        live = DataResult.Failure(NetworkError.Offline)
        assertEquals(live, resolve())
        assertEquals(listOf("live"), asked)
    }
}
