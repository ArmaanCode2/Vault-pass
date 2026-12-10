package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.example.domain.exportimport.ImportFile
import com.example.domain.models.CustomField
import com.example.domain.models.EntryPasskeys
import com.example.domain.models.PasskeyRecord
import com.example.domain.models.VaultEntry
import com.example.domain.security.SecurityAnalyzer
import com.example.security.VaultSessionManager
import com.example.service.AppSignatureCheck
import com.example.service.VaultAutofillService
import com.example.ui.AuthResult
import com.example.ui.EntryEditorDraft
import com.example.ui.VaultViewModel
import com.example.ui.screens.LockScreen
import com.example.ui.screens.PasswordDetailsScreen
import com.example.ui.screens.PasswordEntryScreen
import com.example.ui.screens.VaultApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The vault, editor and lock-screen bugs fixed in phase 1 of the December 2026 plan. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase1BugFixesTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: VaultPassApplication
    private lateinit var viewModel: VaultViewModel

    private val repo get() = app.container.vaultRepository
    private val settings get() = app.container.settingsRepository
    private val dao get() = app.container.appDatabase.vaultDao()
    private val master = "MasterPassword123!"

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext<Context>() as VaultPassApplication
        VaultSessionManager.resetForTesting()
        withContext(Dispatchers.IO) { app.container.appDatabase.clearAllTables() }
        viewModel = VaultViewModel(app.container.vaultRepository, app.container.settingsRepository)
        viewModel.lock()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        viewModel.setupMasterPasswordSync(master)
        assertTrue("Vault unlocked for tests", viewModel.isUnlocked.first())
        settings.resetFailedAttempts()
        settings.setHidePasswordsByDefault(true)
    }

    @After
    fun tearDown() = runBlocking {
        settings.resetFailedAttempts()
        settings.setHidePasswordsByDefault(true)
    }

    private fun insert(entry: VaultEntry): VaultEntry = runBlocking {
        repo.insertEntry(entry)
        repo.decryptedEntries.value.first { it.title == entry.title }
    }

    private fun waitForText(text: String) {
        composeTestRule.waitUntil(5_000) { composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Waits for [condition], letting the main thread's queued work (the view model's flows) run in between. */
    private fun waitFor(condition: () -> Boolean) = composeTestRule.waitUntil(5_000) {
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        condition()
    }

    private fun waitForField(text: String) {
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodes(hasText(text).and(hasSetTextAction())).fetchSemanticsNodes().isNotEmpty()
        }
    }

    // The auto-lock used to throw away a half-written entry: the editor and its place in the app went with the lock.
    @Test
    fun lockingWhileWritingAnEntry_keepsWhatWasTyped() {
        composeTestRule.setContent { VaultApp(viewModel = viewModel, onShowBiometricPrompt = {}) }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithContentDescription("Add Entry").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription("Add Entry").performClick()
        waitForText("New Entry")
        composeTestRule.onNode(hasText("e.g. My Bank", substring = true)).performTextInput("Half written")
        waitForField("Half written")

        composeTestRule.runOnIdle { viewModel.lock() }
        waitForText("Vault Locked")
        assertTrue(
            "Nothing of the entry shows while locked",
            composeTestRule.onAllNodesWithText("Half written").fetchSemanticsNodes().isEmpty()
        )

        assertEquals(AuthResult.SUCCESS, runBlocking { viewModel.unlockWithPassword(master) })
        waitForField("Half written")
        composeTestRule.onNodeWithText("New Entry").assertExists()
    }

    // A rotation on the lock screen recreates everything while no screen is shown: twice in a row lost the place.
    @Test
    fun rotatingTwiceOnTheLockScreen_stillKeepsWhatWasTyped() {
        val restoration = StateRestorationTester(composeTestRule)
        restoration.setContent { VaultApp(viewModel = viewModel, onShowBiometricPrompt = {}) }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithContentDescription("Add Entry").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription("Add Entry").performClick()
        waitForText("New Entry")
        composeTestRule.onNode(hasText("e.g. My Bank", substring = true)).performTextInput("Kept through rotations")
        waitForField("Kept through rotations")

        composeTestRule.runOnIdle { viewModel.lock() }
        waitForText("Vault Locked")
        restoration.emulateSavedInstanceStateRestore()
        waitForText("Vault Locked")
        restoration.emulateSavedInstanceStateRestore()
        waitForText("Vault Locked")

        assertEquals(AuthResult.SUCCESS, runBlocking { viewModel.unlockWithPassword(master) })
        waitForField("Kept through rotations")
    }

    // Under a locked vault the editor keeps what was typed, not an untouched copy of the stored entry.
    @Test
    fun aDraftWithoutChanges_isEmptiedWhenTheVaultLocks() {
        val locks = kotlinx.coroutines.flow.MutableStateFlow(0L)
        val untouched = EntryEditorDraft().apply {
            loadedEntryId = 7
            password = "stored-password"
            totpUri = "otpauth://totp/x?secret=ABC"
            clearOnLockWhenUnchanged(locks)
        }
        val edited = EntryEditorDraft().apply {
            loadedEntryId = 8
            password = "typed-password"
            hasUnsavedChanges = true
            clearOnLockWhenUnchanged(locks)
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals("Nothing happens before a lock", "stored-password", untouched.password)

        locks.value = 1L
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        assertEquals("", untouched.password)
        assertEquals("", untouched.totpUri)
        assertNull("The editor loads the entry again after the unlock", untouched.loadedEntryId)
        assertEquals("typed-password", edited.password)
        assertEquals(8, edited.loadedEntryId)
    }

    // What the editor holds must stay in memory: the saved instance state is kept by the system after a lock.
    @Test
    fun theEditor_putsNothingOfTheEntryInTheSavedState() {
        val entry = insert(
            VaultEntry(
                title = "Mail-Title-77",
                username = "me-77@example.com",
                password = "s3cret-Pass-77",
                website = "site-77.example.com",
                notes = "private note 77",
                customFields = listOf(CustomField("PIN", "pin-9911-77")),
                tags = listOf("tag-77")
            )
        )
        val registry = SaveableStateRegistry(restoredValues = null) { true }
        composeTestRule.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                PasswordEntryScreen(viewModel = viewModel, navController = rememberNavController(), entryId = entry.id)
            }
        }
        waitForField("Mail-Title-77")

        val saved = composeTestRule.runOnIdle { registry.performSave().toString() }
        listOf("Mail-Title-77", "me-77@example.com", "s3cret-Pass-77", "site-77.example.com", "private note 77", "pin-9911-77", "tag-77")
            .forEach { secret -> assertFalse("\"$secret\" is in the saved state", saved.contains(secret)) }
    }

    // A second tap on Save, after the first save finished and before the screen closed, added the entry again.
    @Test
    fun savingTwice_addsTheEntryOnce() {
        composeTestRule.setContent {
            PasswordEntryScreen(viewModel = viewModel, navController = rememberNavController(), entryId = null)
        }
        composeTestRule.onNode(hasText("e.g. My Bank", substring = true)).performTextInput("Only once")
        waitForField("Only once")

        composeTestRule.onNodeWithText("Save").performClick()
        composeTestRule.waitUntil(5_000) { runBlocking { dao.countAllEntities() } == 1 }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Save").performClick()
        try {
            composeTestRule.waitUntil(1_500) { runBlocking { dao.countAllEntities() } > 1 }
        } catch (expected: ComposeTimeoutException) {
            // No second entry appeared.
        }
        assertEquals(1, runBlocking { dao.countAllEntities() })
    }

    @Test
    fun hidePasswordsOff_showsThePasswordInDetails() {
        runBlocking { settings.setHidePasswordsByDefault(false) }
        val entry = insert(VaultEntry(title = "Shown", username = "me", password = "Visible-Pw-41"))
        composeTestRule.setContent {
            // The view model reads the setting ahead; the screen opens once it has it, as in the app.
            val hide by viewModel.hidePasswordsByDefault.collectAsState()
            if (!hide) PasswordDetailsScreen(viewModel = viewModel, navController = rememberNavController(), entryId = entry.id)
        }
        waitForText("Shown")
        waitForText("Visible-Pw-41")
    }

    @Test
    fun hidePasswordsOn_keepsThePasswordMaskedInDetails() {
        val entry = insert(VaultEntry(title = "Masked", username = "me", password = "Hidden-Pw-42"))
        composeTestRule.setContent {
            PasswordDetailsScreen(viewModel = viewModel, navController = rememberNavController(), entryId = entry.id)
        }
        waitForText("Masked")
        composeTestRule.waitForIdle()
        assertTrue(composeTestRule.onAllNodesWithText("Hidden-Pw-42").fetchSemanticsNodes().isEmpty())
    }

    // Tapping Unlock with nothing typed counted as a wrong password, so five taps started a lockout.
    @Test
    fun anEmptyPassword_isNotAFailedAttempt() = runBlocking {
        viewModel.lock()
        repeat(6) { assertEquals(AuthResult.INVALID_PASSWORD, viewModel.unlockWithPassword("")) }
        assertEquals(0, settings.authLockoutState.first().attempts)
        assertEquals(AuthResult.SUCCESS, viewModel.unlockWithPassword(master))
    }

    @Test
    fun theUnlockButton_isOffUntilSomethingIsTyped() {
        composeTestRule.runOnIdle { viewModel.lock() }
        composeTestRule.setContent { LockScreen(viewModel = viewModel, onShowBiometricPrompt = {}) }
        composeTestRule.onNodeWithText("Unlock").assertIsNotEnabled()
        composeTestRule.onNode(hasSetTextAction()).performTextInput("x")
        composeTestRule.onNodeWithText("Unlock").assertIsEnabled()
    }

    // A login that is only a passkey is left out of the password count; the score card compared that count with the
    // number of rows and stayed on "Analyzing..." for good.
    @Test
    fun aPasskeyOnlyEntry_doesNotLeaveTheScoreAnalyzing() {
        insert(VaultEntry(title = "Mail", username = "me", password = "Str0ng&Long-Passw0rd!"))
        insert(
            VaultEntry(
                title = "Passkey site",
                username = "me",
                website = "https://example.com",
                customFields = EntryPasskeys.withPasskey(
                    emptyList(),
                    PasskeyRecord(credentialId = "Y3JlZA", rpId = "example.com", userHandle = "dQ", keyValue = "AA")
                )
            )
        )
        composeTestRule.setContent {
            val stats by viewModel.securityStats.collectAsState()
            Text(stats?.securityStatus ?: "none")
        }
        waitFor {
            viewModel.securityStats.value?.let { it.totalPasswords == 1 && it.securityStatus != "Analyzing..." } == true
        }
        // It stays settled: no further recalculation flips it back.
        runBlocking { viewModel.awaitSecurityStatsRecalculation() }
        composeTestRule.waitForIdle()
        assertEquals(1, viewModel.securityStats.value?.totalPasswords)
        assertFalse(viewModel.securityStats.value?.securityStatus == "Analyzing...")
    }

    // A change that doesn't go through this view model (a sync, an autofill update) left the counts as they were.
    @Test
    fun aPasswordChangedOutsideTheViewModel_updatesTheCounts() {
        val entry = insert(VaultEntry(title = "Mail", username = "me", password = "Str0ng&Long-Passw0rd!"))
        composeTestRule.setContent {
            val stats by viewModel.securityStats.collectAsState()
            Text(stats?.securityStatus ?: "none")
        }
        waitFor {
            viewModel.securityStats.value?.let { it.totalPasswords == 1 && it.weakPasswordCount == 0 } == true
        }

        runBlocking { repo.updateEntry(entry.copy(password = "123456", timestamp = System.currentTimeMillis())) }
        waitFor { viewModel.securityStats.value?.weakPasswordCount == 1 }
    }

    // Any file "decoded" as a backup (Android's Base64 skips what it doesn't know), so a photo or an empty file got
    // a password prompt and then "incorrect password".
    @Test
    fun import_onlyARealBackupAsksForAPassword() {
        val backup = android.util.Base64.encodeToString(
            com.example.security.CryptoManager.encryptBackup("[]", "backup-password"),
            android.util.Base64.NO_WRAP
        )
        assertTrue(ImportFile.classify(backup) is ImportFile.Encrypted)
        assertTrue(
            "Line breaks added on the way are fine",
            ImportFile.classify(backup.chunked(76).joinToString("\r\n") + "\n") is ImportFile.Encrypted
        )
        assertTrue(ImportFile.classify("[]") is ImportFile.Plain)
        assertTrue(ImportFile.classify("\uFEFF{\"entries\":[]}") is ImportFile.Plain)
        assertEquals(ImportFile.Unrecognized, ImportFile.classify(""))
        assertEquals(ImportFile.Unrecognized, ImportFile.classify("   \n"))
        assertEquals("A photo", ImportFile.Unrecognized, ImportFile.classify("\u00ff\u00d8\u00ff\u00e0 JFIF \u0000\u0001 binary"))
        assertEquals("Base64, but too short to be a backup", ImportFile.Unrecognized, ImportFile.classify("aGVsbG8="))
        assertEquals("Text that only looks like Base64 in parts", ImportFile.Unrecognized, ImportFile.classify("Meeting notes, 12 March"))
    }

    @Test
    fun import_refusesAFileOverTheLimit() {
        assertEquals("abc", ImportFile.readText("abc".byteInputStream(), maxBytes = 3))
        assertNull(ImportFile.readText("abcd".byteInputStream(), maxBytes = 3))
    }

    // An app whose signing certificate can't be read got a login matched by its androidapp:// website without the
    // first-use question, and nothing is ever pinned for it.
    @Test
    fun anAppWhoseSignerCantBeRead_isAskedFirstLikeANewApp() {
        assertTrue(AppSignatureCheck.isFirstUse(null, AppSignatureCheck.Result.OK))
        assertTrue(AppSignatureCheck.isFirstUse(null, AppSignatureCheck.Result.UNKNOWN))
        assertFalse(AppSignatureCheck.isFirstUse("pinned-certificate", AppSignatureCheck.Result.OK))
        assertFalse(AppSignatureCheck.isFirstUse(null, AppSignatureCheck.Result.CHANGED))
    }

    // A two-factor suggestion filled its entry whenever it was used, even after the app had been unlinked.
    @Test
    fun aTwoFactorSuggestion_isCheckedAgainWhenItIsUsed() = runBlocking {
        val shop = "com.example.shop"
        val linked = insert(VaultEntry(title = "Shop", username = "me", password = "pw-1"))
        assertTrue(repo.linkAutofillApp(shop, linked.syncId))
        assertTrue(VaultAutofillService.stillMatches(app, repo, linked, shop, null, null))
        repo.unlinkAutofillApp(shop, linked.syncId)
        assertFalse("Unlinked since", VaultAutofillService.stillMatches(app, repo, linked, shop, null, null))

        val byWebsite = insert(VaultEntry(title = "Shop app", username = "me", password = "pw-2", website = "androidapp://$shop"))
        assertTrue(VaultAutofillService.stillMatches(app, repo, byWebsite, shop, null, null))
        assertFalse(
            "Its website no longer names the app",
            VaultAutofillService.stillMatches(app, repo, byWebsite.copy(website = "https://example.org"), shop, null, null)
        )
        assertFalse(
            "A page only counts from a verified browser",
            VaultAutofillService.stillMatches(app, repo, byWebsite, shop, "example.org", null)
        )
    }

    @Test
    fun aRowThatCantBeDecrypted_isNotCountedAsAMissingPassword() {
        val stats = SecurityAnalyzer.analyze(
            listOf(
                VaultEntry(id = 1, title = "Mail", username = "me", password = "Str0ng&Long-Passw0rd!"),
                VaultEntry(id = 2, title = "Decryption Failed", isDecryptionFailed = true)
            )
        )
        assertEquals(1, stats.totalPasswords)
        assertEquals(0, stats.missingPasswords)
    }

    // The key handed over by the biometric prompt stayed in memory after the vault was opened with it.
    @Test
    fun theBiometricKey_isWipedOnceTheVaultIsOpen() = runBlocking {
        val dek = repo.getSoftwareDek()!!
        viewModel.lock()
        assertTrue(viewModel.unlockWithBiometrics(dek))
        assertTrue("Vault open", viewModel.isUnlocked.first())
        assertTrue("The caller's copy is zero-filled", dek.all { it == 0.toByte() })
        assertEquals("The vault still decrypts", true, repo.getSoftwareDek()?.any { it != 0.toByte() })
    }
}
