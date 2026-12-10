package com.example

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.domain.exportimport.ImportFile
import com.example.domain.models.CustomField
import com.example.domain.models.VaultEntry
import com.example.security.CryptoManager
import com.example.security.VaultSessionManager
import com.example.ui.VaultViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The way from VaultPass 2.6.3 to this version when it can't be installed over 2.6.3 (the changelog says 2.6.3 was
 * signed with another key): export a backup, uninstall, install this version and restore. Each of the three files
 * 2.6.3 could export must come back whole.
 *
 * The three writers below are 2.6.3's own (commit f282754, `VaultViewModel.generate…ExportPayload` and
 * `CryptoManager.encryptBackup`), copied here so that the files have the shape 2.6.3 wrote, not today's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupFrom263RestoreTest {

    private lateinit var app: VaultPassApplication
    private lateinit var viewModel: VaultViewModel

    // A vault as 2.6.3 could hold it: every field it had, text that needs escaping, and two entries of one name.
    private val vault = listOf(
        VaultEntry(
            title = "Example Mail", username = "sample.user@example.com", password = "Pa\$\$w0rd \"quoted\" \\ é 密码",
            website = "mail.example.com", notes = "First line\nSecond line", category = "Work",
            tags = listOf("mail", "work"), customFields = listOf(CustomField("Recovery code", "1234-5678"), CustomField("PIN", "0042")),
            isFavorite = true
        ),
        VaultEntry(title = "Example Mail", username = "second@example.com", password = "another-Pw-2"),
        VaultEntry(title = "Wi-Fi", username = "", password = "only a password"),
        VaultEntry(title = "Note only", username = "", password = "", notes = "No login here")
    )

    private fun json263(entries: List<VaultEntry>): String {
        val titleCounts = mutableMapOf<String, Int>()
        return buildJsonObject {
            for (entry in entries) {
                var finalTitle = entry.title
                var count = titleCounts[finalTitle] ?: 0
                if (count > 0) {
                    do {
                        count++
                        finalTitle = "${entry.title} ($count)"
                    } while (titleCounts.containsKey(finalTitle))
                }
                titleCounts[finalTitle] = count.takeIf { it > 0 } ?: 1
                putJsonArray(finalTitle) {
                    add(entry.username)
                    add(entry.password)
                    addJsonObject {
                        put("title", entry.title)
                        put("originalTitle", entry.title)
                        if (entry.isFavorite) put("isFavorite", true)
                        if (entry.website.isNotEmpty()) put("website", entry.website)
                        if (entry.category != "Personal") put("category", entry.category)
                        if (entry.notes.isNotEmpty()) put("notes", entry.notes)
                        if (entry.tags.isNotEmpty()) putJsonArray("tags") { entry.tags.forEach { add(it) } }
                        if (entry.customFields.isNotEmpty()) putJsonObject("customFields") { entry.customFields.forEach { put(it.key, it.value) } }
                    }
                }
            }
        }.toString()
    }

    private fun txt263(entries: List<VaultEntry>): String {
        val builder = StringBuilder()
        for (entry in entries) {
            builder.appendLine("Title: ${entry.title}")
            builder.appendLine()
            builder.appendLine("Username:")
            builder.appendLine(entry.username)
            builder.appendLine()
            builder.appendLine("Password:")
            builder.appendLine(entry.password)
            builder.appendLine()
            if (entry.isFavorite) { builder.appendLine("Favorite:"); builder.appendLine("Yes"); builder.appendLine() }
            if (entry.website.isNotEmpty()) { builder.appendLine("Website:"); builder.appendLine(entry.website); builder.appendLine() }
            if (entry.notes.isNotEmpty()) { builder.appendLine("Notes:"); builder.appendLine(entry.notes); builder.appendLine() }
            if (entry.category != "Personal") { builder.appendLine("Category:"); builder.appendLine(entry.category); builder.appendLine() }
            if (entry.tags.isNotEmpty()) { builder.appendLine("Tags:"); builder.appendLine(entry.tags.joinToString(", ")); builder.appendLine() }
            for (field in entry.customFields) { builder.appendLine("${field.key}:"); builder.appendLine(field.value); builder.appendLine() }
            builder.appendLine("---")
            builder.appendLine()
        }
        return builder.toString()
    }

    private fun vpex263(payload: String, password: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val kek = com.example.security.PasswordHashHelper.deriveMasterKey(password, Base64.encodeToString(salt, Base64.NO_WRAP))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(128, iv))
        return Base64.encodeToString(salt + iv + cipher.doFinal(payload.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext<Context>() as VaultPassApplication
        VaultSessionManager.resetForTesting()
        withContext(Dispatchers.IO) { app.container.appDatabase.clearAllTables() }
        viewModel = VaultViewModel(app.container.vaultRepository, app.container.settingsRepository)
        viewModel.lock()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        // A newly installed app: the vault is set up, then the backup is restored into it.
        viewModel.setupMasterPasswordSync("MasterPassword123!")
        assertTrue("Vault unlocked for tests", viewModel.isUnlocked.first())
    }

    /** What the user gets back, without what a restore sets anew (row id, time, sync id). */
    private data class Kept(
        val title: String, val username: String, val password: String, val website: String, val notes: String,
        val category: String, val tags: List<String>, val customFields: List<CustomField>, val isFavorite: Boolean
    )

    private fun VaultEntry.kept() = Kept(title, username, password, website, notes, category, tags, customFields, isFavorite)

    /** The Settings screen's steps for a picked file: sort it out, decrypt a backup, parse, add to the vault. */
    private fun restore(fileContent: String, backupPassword: String? = null): List<Kept> = runBlocking {
        val text = when (val file = ImportFile.classify(fileContent)) {
            is ImportFile.Plain -> file.text
            is ImportFile.Encrypted -> CryptoManager.decryptBackup(file.bytes, backupPassword!!) ?: error("The backup did not decrypt")
            ImportFile.Unrecognized -> error("The file was not recognised as a VaultPass export")
        }
        val (entries, invalid) = viewModel.decodeImportPayload(text)
        assertEquals("Entries the import refused", 0, invalid)
        viewModel.addEntries(entries)
        // Read back from the database, decrypted again, not from what was just parsed.
        viewModel.getAllEntriesDecrypted().filter { !it.isDeleted }.map { it.kept() }
    }

    private val expected get() = vault.map { it.kept() }.sortedBy { it.toString() }

    @Test
    fun aJsonExportFrom263_comesBackWhole() {
        assertEquals(expected, restore(json263(vault)).sortedBy { it.toString() })
    }

    @Test
    fun anEncryptedBackupFrom263_comesBackWhole() {
        val restored = restore(vpex263(json263(vault), "Backup-Password-2026"), "Backup-Password-2026")
        assertEquals(expected, restored.sortedBy { it.toString() })
    }

    @Test
    fun aTextExportFrom263_comesBackWhole() {
        assertEquals(expected, restore(txt263(vault)).sortedBy { it.toString() })
    }
}
