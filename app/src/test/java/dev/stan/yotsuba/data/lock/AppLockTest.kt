package dev.stan.yotsuba.data.lock

import dev.stan.yotsuba.domain.model.Settings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppLockTest {
    private val dispatcher = StandardTestDispatcher()
    private var now = 1_000L

    private fun settle() = dispatcher.scheduler.advanceUntilIdle()

    private fun lock(settings: MutableStateFlow<Settings>) = AppLock(settings, TestScope(dispatcher), now = { now })
    private fun lock(on: Boolean, delaySeconds: Int = 0) =
        lock(MutableStateFlow(Settings(appLock = on, appLockDelaySeconds = delaySeconds))).also { settle() }

    private fun AppLock.leaveFor(millis: Long) {
        onAppStop()
        now += millis
        onAppStart()
    }

    @Test fun `not ready until the settings have been read once`() {
        val lock = lock(MutableStateFlow(Settings(appLock = true)))
        assertFalse(lock.ready.value)
        assertFalse(lock.locked.value)
        settle()
        assertTrue(lock.ready.value)
    }

    @Test fun `a fresh process starts locked exactly when the setting is on`() {
        assertTrue(lock(on = true).locked.value)
        assertFalse(lock(on = false).locked.value)
    }

    @Test fun `with no delay, leaving and coming back locks right away`() {
        val lock = lock(on = true)
        lock.unlock()
        assertFalse(lock.locked.value)
        lock.leaveFor(0)
        assertTrue(lock.locked.value)
    }

    @Test fun `with a delay, a short trip away does not lock but a long one does`() {
        val lock = lock(on = true, delaySeconds = 30)
        lock.unlock()
        lock.leaveFor(29_999)
        assertFalse(lock.locked.value)
        lock.leaveFor(30_000)
        assertTrue(lock.locked.value)
    }

    @Test fun `the first start of a process never locks on its own`() {
        val lock = lock(on = true)
        lock.unlock()
        lock.onAppStart()
        assertFalse(lock.locked.value)
    }

    @Test fun `with the lock off, leaving and coming back never locks`() {
        val lock = lock(on = false)
        lock.leaveFor(1_000_000)
        assertFalse(lock.locked.value)
    }

    @Test fun `turning the setting on later takes effect on the next return`() {
        val settings = MutableStateFlow(Settings(appLock = false))
        val lock = lock(settings).also { settle() }
        settings.value = Settings(appLock = true)
        settle()
        assertFalse(lock.locked.value)
        lock.leaveFor(0)
        assertTrue(lock.locked.value)
    }
}
