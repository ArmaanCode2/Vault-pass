package com.example

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.example.domain.models.VaultEntry
import com.example.security.VaultSessionManager
import com.example.ui.VaultViewModel
import com.example.ui.screens.DashboardScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Vault tab: entries from A to Z, a copy button on each row, and what it shows with nothing to list. */
// A phone-sized window: on Robolectric's small default one the first row sits under the add button.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp")
class HomeScreenTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: VaultPassApplication
    private lateinit var viewModel: VaultViewModel

    private val repo get() = app.container.vaultRepository

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext<Context>() as VaultPassApplication
        VaultSessionManager.resetForTesting()
        withContext(Dispatchers.IO) { app.container.appDatabase.clearAllTables() }
        viewModel = VaultViewModel(app.container.vaultRepository, app.container.settingsRepository)
        viewModel.lock()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        viewModel.setupMasterPasswordSync("MasterPassword123!")
        assertTrue("Vault unlocked for tests", viewModel.isUnlocked.first())
        viewModel.updateSearchQuery("")
    }

    private fun insert(vararg entries: VaultEntry) = runBlocking { entries.forEach { repo.insertEntry(it) } }

    private fun showHome() {
        composeTestRule.setContent { DashboardScreen(viewModel = viewModel, navController = rememberNavController()) }
    }

    /**
     * Waits for [condition], letting queued work run in between: the screen's own coroutines (the test's
     * dispatcher) and the main thread's (the view model's flows).
     */
    private fun waitFor(condition: () -> Boolean) = composeTestRule.waitUntil(5_000) {
        composeTestRule.waitForIdle()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        condition()
    }

    private fun waitForText(text: String) = waitFor { composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun entriesAreListedFromAToZ_whateverTheirCase() {
        insert(
            VaultEntry(title = "zeta", username = "z", password = "p1"),
            VaultEntry(title = "Alpha", username = "a", password = "p2"),
            VaultEntry(title = "mango", username = "m", password = "p3")
        )
        showHome()
        waitFor { viewModel.dashboardEntries.value?.size == 3 }
        assertEquals(listOf("Alpha", "mango", "zeta"), viewModel.dashboardEntries.value!!.map { it.title })
        composeTestRule.onNodeWithText("All items").assertExists()
    }

    @Test
    fun theCopyButton_copiesThePasswordWithoutOpeningTheEntry() {
        insert(VaultEntry(title = "GitHub", username = "octo", password = "Row-Copy-Pw-7"))
        showHome()
        waitForText("GitHub")

        composeTestRule.onNodeWithContentDescription("Copy password of GitHub").performClick()

        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        waitFor { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == "Row-Copy-Pw-7" }
        // Through the clipboard scheduler: marked as VaultPass's own and as sensitive, so it gets cleared.
        val extras = clipboard.primaryClipDescription!!.extras!!
        assertTrue(extras.getBoolean(com.example.security.ClipboardClearScheduler.EXTRA_VAULTPASS_CLIP))
        assertTrue(extras.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE))
    }

    @Test
    fun back_clearsASearchFirst() {
        insert(VaultEntry(title = "GitHub", username = "octo", password = "pw"), VaultEntry(title = "Bank", username = "me", password = "pw"))
        showHome()
        waitForText("Bank")
        composeTestRule.onNode(hasText("Search vault…").and(hasSetTextAction())).performTextInput("git")
        waitFor { composeTestRule.onAllNodesWithText("Bank").fetchSemanticsNodes().isEmpty() }

        composeTestRule.runOnUiThread { composeTestRule.activity.onBackPressedDispatcher.onBackPressed() }

        waitForText("Bank")
        assertEquals("", viewModel.searchQuery.value)
        assertTrue("Still on the Vault tab", !composeTestRule.activity.isFinishing)
    }

    @Test
    fun anEntryWithoutAPassword_hasNoCopyButton() {
        insert(VaultEntry(title = "Note only", username = "", password = ""))
        showHome()
        waitForText("Note only")
        composeTestRule.onAllNodesWithContentDescription("Copy password of Note only").assertCountEquals(0)
    }

    @Test
    fun anEmptyVault_saysSoAndOffersToAddAnEntry() {
        showHome()
        waitForText("Your vault is empty")
        composeTestRule.onNodeWithText("Add Entry").assertExists()
        composeTestRule.onAllNodesWithText("All items").assertCountEquals(0)
    }

    @Test
    fun aSearchWithoutAMatch_saysSoInsteadOfAnEmptyVault() {
        insert(VaultEntry(title = "GitHub", username = "octo", password = "pw"))
        showHome()
        waitForText("GitHub")

        composeTestRule.onNode(hasText("Search vault…").and(hasSetTextAction())).performTextInput("zzz")
        waitForText("No entries match “zzz”")
        composeTestRule.onAllNodesWithText("Your vault is empty").assertCountEquals(0)

        composeTestRule.onNodeWithText("Clear Search").performClick()
        waitForText("GitHub")
        assertEquals("", viewModel.searchQuery.value)
    }

    @Test
    fun favouriteCards_showNoMadeUpCategory() {
        insert(VaultEntry(title = "Bank", username = "me", password = "pw", category = "Card", isFavorite = true))
        showHome()
        waitForText("Favorites")
        composeTestRule.onAllNodesWithText("Personal").assertCountEquals(0)
    }
}
