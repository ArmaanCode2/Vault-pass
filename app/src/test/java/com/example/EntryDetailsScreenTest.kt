package com.example

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.example.domain.models.VaultEntry
import com.example.security.VaultSessionManager
import com.example.ui.VaultViewModel
import com.example.ui.screens.PasswordDetailsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Entry details: the entry's name is the title, a row copies its value on a tap, and Delete sits in the menu. */
// Real text measuring (native graphics): whether a title fits its line can't be told with Robolectric's stand-in.
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp")
class EntryDetailsScreenTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: VaultPassApplication
    private lateinit var viewModel: VaultViewModel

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
    }

    private fun showDetails(entry: VaultEntry) {
        val repo = app.container.vaultRepository
        val id = runBlocking {
            repo.insertEntry(entry)
            repo.decryptedEntries.value.first { it.title == entry.title }.id
        }
        composeTestRule.setContent {
            PasswordDetailsScreen(viewModel = viewModel, navController = rememberNavController(), entryId = id)
        }
        waitFor { composeTestRule.onAllNodesWithText(entry.title).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitFor(condition: () -> Boolean) = composeTestRule.waitUntil(5_000) {
        composeTestRule.waitForIdle()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        condition()
    }

    @Test
    fun theEntrysName_isTheTopBarsTitle_andShownOnce() {
        showDetails(VaultEntry(title = "Example Mail", username = "me@example.com", password = "pw-1"))
        composeTestRule.onNodeWithTag(com.example.ui.screens.TOP_BAR_TITLE_TAG).assertTextEquals("Example Mail")
        composeTestRule.onAllNodesWithText("Example Mail").assertCountEquals(1)
        // It fits, so it is not repeated below.
        composeTestRule.onAllNodesWithTag(com.example.ui.screens.FULL_TITLE_TAG).assertCountEquals(0)
    }

    @Test
    fun aNameTooLongForTheTopBar_isShownWholeBelowIt() {
        val longName = "Example account with a very long name that cannot fit next to three buttons"
        showDetails(VaultEntry(title = longName, username = "me@example.com", password = "pw-1"))
        // Cut off in the bar, so it is shown whole in the content (for the eye; a screen reader has the bar's).
        waitFor { composeTestRule.onAllNodesWithTag(com.example.ui.screens.FULL_TITLE_TAG).fetchSemanticsNodes().size == 1 }
        composeTestRule.onNodeWithTag(com.example.ui.screens.TOP_BAR_TITLE_TAG).assertTextEquals(longName)
    }

    @Test
    fun tappingAHiddenPasswordRow_copiesThePassword() {
        showDetails(VaultEntry(title = "Example Mail", username = "me@example.com", password = "Row-Tap-Pw-9"))

        // The row itself (its masked value), not the copy button.
        composeTestRule.onNodeWithText("••••••••••••••••").performClick()

        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        waitFor { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == "Row-Tap-Pw-9" }
    }

    @Test
    fun tappingARow_copiesItsValue() {
        showDetails(VaultEntry(title = "Example Mail", username = "me@example.com", password = "pw-1"))

        composeTestRule.onNodeWithText("me@example.com").performClick()

        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        waitFor { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == "me@example.com" }
    }

    @Test
    fun delete_isInTheMenu_notABottomButton() {
        showDetails(VaultEntry(title = "Example Mail", username = "me@example.com", password = "pw-1"))
        composeTestRule.onAllNodesWithText("Delete").assertCountEquals(0)

        composeTestRule.onNodeWithContentDescription("More options").performClick()
        composeTestRule.onNodeWithText("Delete").assertExists()
    }
}
