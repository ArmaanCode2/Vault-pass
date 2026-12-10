package com.example.sync

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.example.VaultPassApplication
import com.example.domain.sync.diff.SyncDiffResult
import com.example.domain.sync.models.SyncFrame
import com.example.network.sync.AndroidPairKeyProtector
import com.example.network.sync.LanDiscoveryManager
import com.example.network.sync.LanSocketTransport
import com.example.repository.PairedDeviceRepository
import com.example.security.CryptoManager
import com.example.ui.sync.LanSyncScreen
import com.example.ui.sync.LanSyncViewModel
import com.example.ui.sync.SyncReviewScreen
import com.vaultpass.synccore.SyncCrypto
import com.vaultpass.synccore.SyncError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * The sync screens and a running sync: a configuration change doesn't cancel it (leaving does),
 * and system back on the review asks first instead of bouncing back to the review.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LanSyncScreensTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val port = 54911

    private lateinit var app: VaultPassApplication
    private lateinit var ioScope: CoroutineScope
    private lateinit var transport: LanSocketTransport
    private lateinit var discovery: LanDiscoveryManager
    private lateinit var repository: PairedDeviceRepository
    private lateinit var protector: AndroidPairKeyProtector
    private val unlocked = MutableStateFlow(true)

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        repository = app.container.pairedDeviceRepository
        repository.clearAllPairedDevices()
        protector = AndroidPairKeyProtector(
            CryptoManager(app.container.settingsRepository).apply { injectSoftwareDek(SyncCrypto.randomBytes(32)) }
        )
        ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        transport = LanSocketTransport(
            context = app,
            localDeviceId = "phone-screens",
            localDeviceName = "Pixel Screens",
            pairedDeviceRepository = repository,
            scope = ioScope,
            pairKeyProtector = protector,
            listenPort = port
        )
        // A cancelled scope: discovery binds its socket but never broadcasts from a test.
        discovery = LanDiscoveryManager(
            context = app,
            deviceId = "phone-screens",
            deviceName = "Pixel Screens",
            scope = CoroutineScope(Job().apply { cancel() })
        )
    }

    @After
    fun tearDown() {
        transport.stopServer()
        discovery.stop()
        ioScope.cancel()
    }

    @Test
    fun aConfigurationChange_doesntCancelTheRunningSync() {
        val key = runBlocking { pairTestDesktop(repository, protector, "desktop-1", "Work PC") }
        val viewModel = newViewModel()
        var showScreen by mutableStateOf(true)
        composeTestRule.setContent {
            if (showScreen) LanSyncScreen(viewModel, onNavigateBack = {}, onNavigateToScanner = {}, onNavigateToReview = {})
        }

        ScriptedDesktop.connect(port, key).use { desktop ->
            val fromPhone = desktop.collectInBackground()
            acceptSyncFrom(desktop, viewModel)

            // Android marks the activity as changing configurations before a rotation tears the screen down.
            val activity = composeTestRule.activity
            ReflectionHelpers.setField(activity, "mChangingConfigurations", true)
            try {
                showScreen = false
                composeTestRule.waitForIdle()
                settle(500)
                assertTrue("A rotation is not leaving the sync", viewModel.isSyncing.value)
                assertTrue(transport.isConnected)
                assertTrue("The desktop is not told the sync was cancelled", fromPhone.none { it is SyncFrame.CancelSync })
            } finally {
                ReflectionHelpers.setField(activity, "mChangingConfigurations", false)
            }
        }
    }

    @Test
    fun leavingTheSyncScreen_stillCancelsTheRunningSync() {
        val key = runBlocking { pairTestDesktop(repository, protector, "desktop-1", "Work PC") }
        val viewModel = newViewModel()
        var showScreen by mutableStateOf(true)
        composeTestRule.setContent {
            if (showScreen) LanSyncScreen(viewModel, onNavigateBack = {}, onNavigateToScanner = {}, onNavigateToReview = {})
        }

        ScriptedDesktop.connect(port, key).use { desktop ->
            val fromPhone = desktop.collectInBackground()
            acceptSyncFrom(desktop, viewModel)

            showScreen = false
            composeTestRule.waitForIdle()
            assertTrue(waitUntil { !viewModel.isSyncing.value })
            assertTrue(waitUntil { fromPhone.any { it is SyncFrame.CancelSync } })
            assertEquals(SyncError.CANCELLED.code, fromPhone.filterIsInstance<SyncFrame.CancelSync>().first().code)
        }
    }

    @Test
    fun systemBackOnTheReview_asksFirst_insteadOfBouncingBackToIt() {
        val viewModel = newViewModel()
        lateinit var navController: NavHostController
        composeTestRule.setContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = "lan_sync") {
                composable("lan_sync") {
                    LanSyncScreen(
                        viewModel = viewModel,
                        onNavigateBack = { navController.popBackStack() },
                        onNavigateToScanner = {},
                        onNavigateToReview = { navController.navigate("sync_review") }
                    )
                }
                composable("sync_review") {
                    SyncReviewScreen(
                        viewModel = viewModel,
                        onNavigateBack = { navController.popBackStack() },
                        onSyncCompleted = { navController.popBackStack("lan_sync", inclusive = false) }
                    )
                }
            }
        }
        composeTestRule.runOnIdle {
            viewModel.setDiffResultForTesting(
                SyncDiffResult(
                    newRemoteCount = 1,
                    newLocalCount = 0,
                    modifiedCount = 0,
                    unchangedCount = 0,
                    diffItems = emptyList()
                )
            )
        }
        waitForText("Review Synchronization")
        assertEquals(listOf("lan_sync", "sync_review"), routes(navController))

        composeTestRule.runOnIdle { composeTestRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeTestRule.waitForIdle()
        // The same confirmation as the back arrow, and the review is still the screen shown.
        composeTestRule.onNodeWithText("Cancel Synchronization").assertExists()
        assertEquals(listOf("lan_sync", "sync_review"), routes(navController))

        composeTestRule.onNodeWithText("Yes, Cancel").performClick()
        composeTestRule.waitForIdle()
        assertNull(viewModel.diffResult.value)
        assertEquals(listOf("lan_sync"), routes(navController))
        composeTestRule.onNodeWithText("Device Sync").assertExists()
    }

    private fun newViewModel() = LanSyncViewModel(
        pairedDeviceRepository = app.container.pairedDeviceRepository,
        lanDiscoveryManager = discovery,
        lanSocketTransport = transport,
        vaultRepository = app.container.vaultRepository,
        isVaultUnlocked = unlocked
    )

    /** The desktop asks to sync and this phone accepts: the sync runs, and no review is open yet. */
    private fun acceptSyncFrom(desktop: ScriptedDesktop, viewModel: LanSyncViewModel) {
        desktop.send(SyncFrame.SyncRequest("desktop-1", "Work PC"))
        assertTrue(waitUntil { transport.pendingSyncRequest.value != null })
        viewModel.acceptIncomingSync(transport.pendingSyncRequest.value!!)
        assertTrue(waitUntil { viewModel.isSyncing.value })
        assertTrue(transport.isConnected)
    }

    private fun routes(navController: NavHostController): List<String> =
        composeTestRule.runOnIdle { navController.currentBackStack.value.mapNotNull { it.destination.route } }

    private fun waitForText(text: String) {
        composeTestRule.waitUntil(5_000) { composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    /** Runs the main looper for [ms], so a cancel that was going to happen has happened. */
    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            idleMain()
            Thread.sleep(20)
        }
        idleMain()
    }

    private fun waitUntil(timeoutMs: Long = 5000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            idleMain()
            if (condition()) return true
            Thread.sleep(20)
        }
        idleMain()
        return condition()
    }
}
