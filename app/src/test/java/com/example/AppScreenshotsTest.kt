package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.example.domain.models.CustomField
import com.example.domain.models.VaultEntry
import com.example.security.VaultSessionManager
import com.example.ui.VaultViewModel
import com.example.ui.screens.LockScreen
import com.example.ui.screens.PasswordDetailsScreen
import com.example.ui.screens.PasswordEntryScreen
import com.example.ui.screens.PasswordGeneratorScreen
import com.example.ui.screens.SecurityScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VaultApp
import com.example.ui.theme.AccentColor
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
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
import org.robolectric.annotation.GraphicsMode

/**
 * Pictures of the main screens in the app's themes, for looking at a design change before and after. They are
 * written to `app/build/outputs/roborazzi/screens/` and only when asked for:
 * `./gradlew testDebugUnitTest --tests "com.example.AppScreenshotsTest" -Proborazzi.test.record=true`.
 * Nothing is compared and no picture is kept in the repository; a normal test run skips this.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-hdpi")
class AppScreenshotsTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: VaultPassApplication
    private lateinit var viewModel: VaultViewModel

    private enum class Screen { LOCK, HOME, DETAILS, EDITOR, SETTINGS, GENERATOR, SECURITY }
    private enum class Theme { LIGHT, DARK, AMOLED }
    private data class Shot(
        val screen: Screen,
        val theme: Theme,
        val accent: AccentColor = AccentColor.BLUE,
        val textSize: com.example.ui.theme.FontSize = com.example.ui.theme.FontSize.DEFAULT
    ) {
        val fileName
            get() = "${screen.name.lowercase()}_${theme.name.lowercase()}_${accent.name.lowercase()}" +
                (if (textSize == com.example.ui.theme.FontSize.DEFAULT) "" else "_${textSize.name.lowercase()}") + ".png"
    }

    private val shots = listOf(
        Shot(Screen.LOCK, Theme.LIGHT),
        Shot(Screen.LOCK, Theme.DARK),
        Shot(Screen.HOME, Theme.LIGHT),
        Shot(Screen.HOME, Theme.DARK),
        Shot(Screen.HOME, Theme.AMOLED),
        Shot(Screen.HOME, Theme.LIGHT, AccentColor.GREEN),
        Shot(Screen.HOME, Theme.DARK, AccentColor.ORANGE),
        Shot(Screen.DETAILS, Theme.LIGHT),
        Shot(Screen.DETAILS, Theme.DARK),
        Shot(Screen.DETAILS, Theme.LIGHT, AccentColor.ORANGE),
        Shot(Screen.EDITOR, Theme.LIGHT),
        Shot(Screen.EDITOR, Theme.DARK),
        Shot(Screen.SETTINGS, Theme.LIGHT),
        Shot(Screen.SETTINGS, Theme.DARK),
        Shot(Screen.GENERATOR, Theme.DARK),
        Shot(Screen.SECURITY, Theme.LIGHT),
        // The largest text size of the Appearance card
        Shot(Screen.HOME, Theme.LIGHT, textSize = com.example.ui.theme.FontSize.LARGEST),
        Shot(Screen.DETAILS, Theme.LIGHT, textSize = com.example.ui.theme.FontSize.LARGEST),
        Shot(Screen.EDITOR, Theme.DARK, textSize = com.example.ui.theme.FontSize.LARGEST),
        Shot(Screen.LOCK, Theme.LIGHT, textSize = com.example.ui.theme.FontSize.LARGEST),
        // The smallest text size, and the remaining theme and accent combinations of the final pass
        Shot(Screen.HOME, Theme.DARK, textSize = com.example.ui.theme.FontSize.SMALL),
        Shot(Screen.SETTINGS, Theme.AMOLED, AccentColor.GREEN),
        Shot(Screen.DETAILS, Theme.AMOLED, AccentColor.RED),
        Shot(Screen.EDITOR, Theme.LIGHT, AccentColor.PURPLE),
        Shot(Screen.SECURITY, Theme.DARK, AccentColor.RED),
        Shot(Screen.GENERATOR, Theme.LIGHT, AccentColor.ORANGE, com.example.ui.theme.FontSize.LARGEST),
    )

    @Before
    fun setUp() = runBlocking {
        // Skipped (not run and passed) unless pictures were asked for.
        org.junit.Assume.assumeTrue(System.getProperty("roborazzi.test.record") == "true")
        app = ApplicationProvider.getApplicationContext<Context>() as VaultPassApplication
        VaultSessionManager.resetForTesting()
        withContext(Dispatchers.IO) { app.container.appDatabase.clearAllTables() }
        viewModel = VaultViewModel(app.container.vaultRepository, app.container.settingsRepository)
        viewModel.lock()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        viewModel.setupMasterPasswordSync("MasterPassword123!")
        assertTrue("Vault unlocked for tests", viewModel.isUnlocked.first())
    }

    @Test
    fun captureScreens() {
        val repo = app.container.vaultRepository
        val detailsId = runBlocking {
            repo.insertEntry(
                VaultEntry(
                    title = "Example Mail",
                    username = "sample.user@example.com",
                    password = "Sample-Passw0rd!-For-Pictures",
                    website = "mail.example.com",
                    notes = "A sample entry for the pictures.",
                    customFields = listOf(CustomField("Recovery code", "1234-5678")),
                    isFavorite = true
                )
            )
            repo.insertEntry(VaultEntry(title = "Example Bank", username = "sample.user", password = "123456", website = "bank.example.com", isFavorite = true))
            repo.insertEntry(VaultEntry(title = "Example Shop", username = "sample.user@example.com", password = "123456", website = "shop.example.com"))
            repo.insertEntry(VaultEntry(title = "Example Forum", username = "sample_user", password = "Another-Long&Strong-1", website = "forum.example.com"))
            repo.insertEntry(VaultEntry(title = "Example Wi-Fi", username = "", password = "", website = ""))
            repo.decryptedEntries.value.first { it.title == "Example Mail" }.id
        }
        viewModel.recalculateSecurityStats()
        runBlocking { viewModel.awaitSecurityStatsRecalculation() }

        var shot by mutableStateOf<Shot?>(null)
        composeTestRule.setContent {
            val current = shot ?: return@setContent
            key(current) {
                MyApplicationTheme(
                    darkTheme = current.theme != Theme.LIGHT,
                    amoled = current.theme == Theme.AMOLED,
                    accentColor = current.accent,
                    fontSize = current.textSize
                ) {
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        when (current.screen) {
                            Screen.LOCK -> LockScreen(viewModel = viewModel, onShowBiometricPrompt = {})
                            Screen.HOME -> VaultApp(viewModel = viewModel, onShowBiometricPrompt = {})
                            Screen.DETAILS -> PasswordDetailsScreen(viewModel = viewModel, navController = rememberNavController(), entryId = detailsId)
                            Screen.EDITOR -> PasswordEntryScreen(viewModel = viewModel, navController = rememberNavController(), entryId = detailsId)
                            Screen.SETTINGS -> SettingsScreen(viewModel, rememberNavController())
                            Screen.GENERATOR -> PasswordGeneratorScreen(rememberNavController(), viewModel)
                            Screen.SECURITY -> SecurityScreen(viewModel, rememberNavController())
                        }
                    }
                }
            }
        }

        for (next in shots) {
            composeTestRule.runOnIdle { shot = next }
            composeTestRule.waitUntil(10_000) {
                when (next.screen) {
                    Screen.HOME -> composeTestRule.onAllNodesWithContentDescription("Add Entry").fetchSemanticsNodes().isNotEmpty()
                    Screen.DETAILS, Screen.EDITOR -> composeTestRule.onAllNodesWithText("Example Mail").fetchSemanticsNodes().isNotEmpty()
                    else -> true
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onRoot().captureRoboImage("build/outputs/roborazzi/screens/${next.fileName}")
        }
    }
}
