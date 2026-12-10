package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.security.VaultSessionManager
import com.example.ui.VaultViewModel
import com.example.ui.screens.LockScreen
import com.example.ui.screens.SetupScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Setup's live strength meter and its "can't be recovered" tick box; the lock screen's wording. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp")
class SetupAndLockScreenTest {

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

    private fun waitForText(text: String) = composeTestRule.waitUntil(5_000) {
        composeTestRule.waitForIdle()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeTestRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun setup_ratesThePasswordWhileItIsTyped() {
        composeTestRule.setContent { SetupScreen(viewModel) }
        composeTestRule.onAllNodesWithText("Weak", substring = true).assertCountEquals(0)

        // Long enough, but one of the commonest passwords.
        composeTestRule.onNode(hasText("Master Password").and(hasSetTextAction())).performTextInput("12345678")
        waitForText("Weak")
    }

    @Test
    fun setup_waitsForTheCantBeRecoveredTickBox() {
        composeTestRule.setContent { SetupScreen(viewModel) }
        composeTestRule.onNode(hasText("Master Password").and(hasSetTextAction())).performTextInput("A-Long&Strong-Master-1")
        composeTestRule.onNode(hasText("Confirm Password").and(hasSetTextAction())).performTextInput("A-Long&Strong-Master-1")

        composeTestRule.onNodeWithText("Create Vault").performScrollTo().performClick()
        waitForText("Tick the box above")
        assertFalse("Nothing was started", viewModel.isSettingUp.value)

        composeTestRule.onNodeWithText("I understand", substring = true).performScrollTo().performClick()
        composeTestRule.onNodeWithText("Create Vault").performScrollTo().performClick()
        // Past the tick box now: this test's vault already exists, which is what setup then reports.
        waitForText("A vault already exists")
    }

    @Test
    fun setup_marksAPasswordTooShortToUse_inTheWordsOfItsCheck() {
        composeTestRule.setContent { SetupScreen(viewModel) }
        composeTestRule.onNode(hasText("Master Password").and(hasSetTextAction())).performTextInput("Ab1!x")
        waitForText("Password must be at least 8 characters")
    }

    // The dropdown row Android shows inside other apps carries the accent chosen in the app.
    @Test
    fun autofillSuggestionIcon_isInTheChosenAccent() = runBlocking {
        val settings = app.container.settingsRepository
        try {
            settings.setAccentColor("GREEN")
            com.example.service.AutofillPresentations.forgetIconColor()
            assertEquals(
                com.example.ui.theme.AccentColor.GREEN.light.primary.toArgb(),
                com.example.service.AutofillPresentations.iconColor(app)
            )
        } finally {
            settings.setAccentColor("BLUE")
            com.example.service.AutofillPresentations.forgetIconColor()
        }
    }

    @Test
    fun lockScreen_saysTheVaultIsEncryptedOnThisDevice() {
        composeTestRule.runOnIdle { viewModel.lock() }
        composeTestRule.setContent { LockScreen(viewModel = viewModel, onShowBiometricPrompt = {}) }
        composeTestRule.onNodeWithText("Encrypted on this device").assertExists()
        composeTestRule.onAllNodesWithText("End-to-End", substring = true).assertCountEquals(0)
    }
}
