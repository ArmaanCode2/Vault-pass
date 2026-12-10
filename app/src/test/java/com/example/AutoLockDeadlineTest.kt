package com.example

import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.example.repository.SettingsRepository
import com.example.security.DeviceClock
import com.example.security.VaultSessionManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * F12: the auto-lock deadline is measured on elapsed realtime, which keeps counting while the
 * device sleeps. The fake clock below advances without the main looper, as in deep sleep.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoLockDeadlineTest {

    private class FakeClock(var elapsed: Long) : DeviceClock {
        override fun elapsedRealtime(): Long = elapsed
        override fun bootCount(): Int? = null
    }

    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }

    private lateinit var app: VaultPassApplication
    private lateinit var clock: FakeClock
    private lateinit var session: VaultSessionManager
    private var timeoutMs = 60_000L

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        clock = FakeClock(elapsed = 1_000_000L)
        VaultSessionManager.resetForTesting()
        session = VaultSessionManager(
            SettingsRepository(app, clock),
            app.container.cryptoManager,
            app.container.vaultRepository,
            autoLockTimeoutMs = { timeoutMs }
        )
        assertTrue(session.openVault(ByteArray(32) { 7 }, session.currentLockEpoch()))
    }

    @After
    fun tearDown() {
        session.lock()
        // Each manager watches the app's lifecycle: one left behind would react to later tests' screens.
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.removeObserver(session)
        VaultSessionManager.resetForTesting()
    }

    private val unlocked get() = session.isUnlocked.value

    @Test
    fun sleepPastTheTimeout_locksOnReturn() {
        session.onStop(owner)
        ShadowLooper.idleMainLooper()

        clock.elapsed += TimeUnit.HOURS.toMillis(2) // asleep: the timer's delay doesn't advance
        assertTrue("still unlocked before the user returns", unlocked)

        session.onStart(owner)
        assertFalse("a deadline that passed in sleep locks on return", unlocked)
    }

    @Test
    fun wakeAfterTheDeadline_locksWithinSecondsWithoutReturning() {
        session.onStop(owner)
        ShadowLooper.idleMainLooper()

        clock.elapsed += TimeUnit.HOURS.toMillis(2) // asleep
        ShadowLooper.idleMainLooper(5, TimeUnit.SECONDS) // a few seconds awake, app still in the background
        assertFalse("the key must not stay loaded for the rest of the timeout", unlocked)
    }

    @Test
    fun never_doesNotLock() {
        timeoutMs = -1L
        session.onStop(owner)
        ShadowLooper.idleMainLooper()

        clock.elapsed += TimeUnit.HOURS.toMillis(2)
        ShadowLooper.idleMainLooper(5, TimeUnit.MINUTES)
        assertFalse(session.lockIfExpired())
        session.onStart(owner)
        assertTrue(unlocked)
    }

    @Test
    fun backgroundUseAfterTheDeadline_locksFirst() {
        session.onStop(owner)
        ShadowLooper.idleMainLooper()

        clock.elapsed += 30_000L
        assertFalse("not due yet", session.lockIfExpired())
        assertTrue(unlocked)

        clock.elapsed += 31_000L
        assertTrue("due: autofill's check locks", session.lockIfExpired())
        assertFalse(unlocked)
    }

    @Test
    fun quickReturn_noTimerStartsAfterIt() {
        session.onStop(owner)
        session.onStart(owner) // back before the timer read the setting
        ShadowLooper.idleMainLooper()

        clock.elapsed += TimeUnit.MINUTES.toMillis(2)
        ShadowLooper.idleMainLooper(2, TimeUnit.MINUTES)
        assertTrue("a stale timer must not lock the vault in the foreground", unlocked)
    }

    @Test
    fun awake_timerStillLocks() {
        session.onStop(owner)
        ShadowLooper.idleMainLooper()

        clock.elapsed += 61_000L
        ShadowLooper.idleMainLooper(61, TimeUnit.SECONDS)
        assertFalse(unlocked)
    }

    @Test
    fun returnBeforeTheDeadline_staysUnlocked() {
        session.onStop(owner)
        ShadowLooper.idleMainLooper()

        clock.elapsed += 30_000L
        session.onStart(owner)
        assertTrue(unlocked)
        assertFalse("the deadline is dropped on return", session.lockIfExpired())
    }

    @Test
    fun immediately_locksOnStop() {
        timeoutMs = 0L
        session.onStop(owner)
        ShadowLooper.idleMainLooper()
        assertFalse(unlocked)
    }

    // F27: a system file picker keeps the vault unlocked for a grace period, not for as long as it stays open.

    @Test
    fun leavingFromAPicker_locksAfterTheGracePeriod() {
        session.setPerformingSystemOperation(true)
        session.onStop(owner)
        ShadowLooper.idleMainLooper()

        clock.elapsed += TimeUnit.MINUTES.toMillis(4)
        assertFalse("the picker gets its grace period, longer than the 1-minute setting", session.lockIfExpired())

        clock.elapsed += TimeUnit.MINUTES.toMillis(2)
        assertTrue(session.lockIfExpired())
        assertFalse(unlocked)
    }

    @Test
    fun immediately_withAPickerOpen_waitsForTheGracePeriod() {
        timeoutMs = 0L
        session.setPerformingSystemOperation(true)
        session.handleActivityStopped()
        session.onStop(owner)
        ShadowLooper.idleMainLooper()
        assertTrue("opening the picker doesn't lock", unlocked)

        clock.elapsed += VaultSessionManager.SYSTEM_OPERATION_GRACE_MS + 1
        assertTrue(session.lockIfExpired())
    }

    @Test
    fun never_withAPickerOpen_staysNever() {
        timeoutMs = -1L
        session.setPerformingSystemOperation(true)
        session.onStop(owner)
        ShadowLooper.idleMainLooper()

        clock.elapsed += TimeUnit.HOURS.toMillis(2)
        assertFalse(session.lockIfExpired())
        assertTrue(unlocked)
    }

    @Test
    fun anotherVaultPassScreenStarting_doesNotEndThePickerGrace() {
        // E.g. the autofill screen opened from another app while the picker is still open: only the
        // main screen coming back ends the grace (MainActivity.onStart, see MainActivityLifecycleTest).
        session.setPerformingSystemOperation(true)
        session.onStart(owner)
        assertTrue(session.getPerformingSystemOperation())
    }

    @Test
    fun aLongerSettingWithAPickerOpen_isNotShortened() {
        timeoutMs = TimeUnit.MINUTES.toMillis(15)
        session.setPerformingSystemOperation(true)
        session.onStop(owner)
        ShadowLooper.idleMainLooper()

        clock.elapsed += TimeUnit.MINUTES.toMillis(6)
        ShadowLooper.idleMainLooper(6, TimeUnit.MINUTES)
        assertTrue("the 15-minute setting applies, not the 5-minute floor", unlocked)

        clock.elapsed += TimeUnit.MINUTES.toMillis(10)
        ShadowLooper.idleMainLooper(10, TimeUnit.MINUTES)
        assertFalse("the running timer locks once the setting's time is up", unlocked)
    }

    // F24: a rotation stops the activity only to start it again.

    @Test
    fun immediately_aRotationDoesNotLock_leavingDoes() {
        timeoutMs = 0L
        session.handleActivityStopped(changingConfigurations = true)
        ShadowLooper.idleMainLooper()
        assertTrue(unlocked)

        session.handleActivityStopped(changingConfigurations = false)
        ShadowLooper.idleMainLooper()
        assertFalse(unlocked)
    }

    @Test
    fun theGracePeriodIsFiveMinutes() {
        assertEquals(TimeUnit.MINUTES.toMillis(5), VaultSessionManager.SYSTEM_OPERATION_GRACE_MS)
    }
}
