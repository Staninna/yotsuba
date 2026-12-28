package dev.stan.yotsuba.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncPlanTest {
    private fun plan(
        media: List<LocalObject> = emptyList(),
        remoteMedia: Map<String, Long> = emptyMap(),
        threads: Set<String> = emptySet(),
        remoteThreads: Set<String> = emptySet(),
        deleting: Set<String> = emptySet(),
        restored: Boolean = false,
    ) = planSync(media, remoteMedia, threads, remoteThreads, deleting, restored)

    private fun file(id: String, uploaded: Boolean, onPhone: Boolean = true) = LocalObject(id, uploaded, 100, onPhone)

    private val nothing = SyncPlan(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())

    @Test fun `when both sides agree there is nothing to do`() {
        assertEquals(nothing, plan())
        assertEquals(nothing, plan(listOf(file("a", true)), mapOf("a" to 140), setOf("t"), setOf("t")))
        // Waiting to be uploaded is not a disagreement.
        assertEquals(nothing, plan(listOf(file("a", false))))
    }

    @Test fun `what the server lost or only half has goes up again`() {
        val media = listOf(file("lost", true), file("away", true, onPhone = false), file("half", true), file("fine", true))
        val p = plan(media, mapOf("half" to 60, "fine" to 140), threads = setOf("t"))
        assertEquals(nothing.copy(uploadAgain = listOf("lost", "away", "half"), threadsToUploadAgain = listOf("t")), p)
    }

    @Test fun `after a restore, what the server no longer has was deleted since the backup`() {
        val media = listOf(file("deleted", true, onPhone = false), file("here", true), file("new", false, onPhone = false), file("fine", true))
        val p = plan(media, mapOf("fine" to 140), restored = true)
        assertEquals(nothing.copy(gone = listOf("deleted"), uploadAgain = listOf("here")), p)
    }

    @Test fun `another vault says nothing about this phone's files`() {
        val p = plan(listOf(file("a", true, onPhone = false)), mapOf("theirs" to 140), restored = true)
        assertEquals(nothing.copy(uploadAgain = listOf("a"), adopt = listOf("theirs")), p)
    }

    @Test fun `only an object larger than the file can hold all of it`() {
        assertEquals(listOf(false, false, false, true), listOf(null, 60L, 100L, 140L).map { isWhole(it, 100) })
    }

    @Test fun `an upload the phone never heard back from counts when it is whole`() {
        val media = listOf(file("whole", false), file("half", false))
        assertEquals(nothing.copy(confirmUploaded = listOf("whole")), plan(media, mapOf("whole" to 140, "half" to 60)))
    }

    @Test fun `what only the server has is taken in, unless it is about to be deleted`() {
        val p = plan(
            remoteMedia = mapOf("new" to 10, "leaving" to 10),
            remoteThreads = setOf("t1", "t2"),
            deleting = setOf("m/leaving", "t/t2"),
        )
        assertEquals(nothing.copy(adopt = listOf("new"), threadsToAdopt = listOf("t1")), p)
    }
}
