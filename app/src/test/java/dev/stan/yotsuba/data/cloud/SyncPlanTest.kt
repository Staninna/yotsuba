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
    ) = planSync(media, remoteMedia, threads, remoteThreads, deleting)

    private val nothing = SyncPlan(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())

    @Test fun `when both sides agree there is nothing to do`() {
        assertEquals(nothing, plan())
        assertEquals(nothing, plan(listOf(LocalObject("a", true, 100)), mapOf("a" to 140), setOf("t"), setOf("t")))
        // Waiting to be uploaded is not a disagreement.
        assertEquals(nothing, plan(listOf(LocalObject("a", false, 100))))
    }

    @Test fun `what the server lost or only half has goes up again`() {
        val media = listOf(LocalObject("gone", true, 100), LocalObject("half", true, 100), LocalObject("fine", true, 100))
        val p = plan(media, mapOf("half" to 60, "fine" to 140), threads = setOf("t"))
        assertEquals(nothing.copy(uploadAgain = listOf("gone", "half"), threadsToUploadAgain = listOf("t")), p)
    }

    @Test fun `an upload the phone never heard back from counts when it is whole`() {
        val media = listOf(LocalObject("whole", false, 100), LocalObject("half", false, 100))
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
