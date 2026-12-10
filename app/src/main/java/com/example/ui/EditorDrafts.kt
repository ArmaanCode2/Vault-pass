package com.example.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.models.CustomField
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * What the entry editor holds while the user types. It lives in memory only, in a view model scoped to the editor's
 * place in the navigation (or to the activity when the screen is shown on its own): it survives a rotation and a
 * lock, so the editor shows the same values when it comes back, and is gone once the editor is closed. Nothing of an
 * entry is written to the saved instance state, which the system keeps after the vault locks. After the process was
 * killed the editor starts again from the stored entry.
 *
 * Under a locked vault only what the user typed is kept: a draft without unsaved changes is a copy of the stored
 * entry, and is emptied when the vault locks ([clearOnLockWhenUnchanged]).
 */
class EntryEditorDraft : ViewModel() {
    /** Identifies this editor's save in [VaultViewModel]. */
    val saveToken: String = java.util.UUID.randomUUID().toString()

    /** The entry whose values the fields below hold; null until it was loaded (always null for a new entry). */
    var loadedEntryId by mutableStateOf<Int?>(null)

    var title by mutableStateOf("")
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    var website by mutableStateOf("")
    var notes by mutableStateOf("")
    var category by mutableStateOf("Personal")
    var isFavorite by mutableStateOf(false)
    var customFields by mutableStateOf(emptyList<CustomField>())
    var extraWebsites by mutableStateOf(emptyList<String>())
    var totpUri by mutableStateOf("")
    var keptReserved by mutableStateOf(emptyList<CustomField>())
    var tags by mutableStateOf(emptyList<String>())
    var newTagText by mutableStateOf("")

    /** Whether the fields differ from the stored entry (for a new entry: hold anything). Kept current by the editor. */
    var hasUnsavedChanges = false

    private var lockWatch: Job? = null

    /**
     * From now on, each time the vault locks ([lockEpochs] counts the locks), a draft without unsaved changes is
     * emptied: the editor loads the entry again after the unlock. One with unsaved changes stays as it is.
     */
    fun clearOnLockWhenUnchanged(lockEpochs: StateFlow<Long>) {
        if (lockWatch != null) return
        lockWatch = viewModelScope.launch {
            lockEpochs.drop(1).collect { if (!hasUnsavedChanges) clear() }
        }
    }

    private fun clear() {
        loadedEntryId = null
        title = ""
        username = ""
        password = ""
        website = ""
        notes = ""
        category = "Personal"
        isFavorite = false
        customFields = emptyList()
        extraWebsites = emptyList()
        totpUri = ""
        keptReserved = emptyList()
        tags = emptyList()
        newTagText = ""
    }
}

/**
 * The text an autofill screen (generate or save) holds while it is open, kept out of the saved instance state for the
 * same reason as [EntryEditorDraft]. Scoped to the autofill activity: it survives a rotation and ends with the screen.
 */
class AutofillScreenDraft : ViewModel() {
    var password by mutableStateOf<String?>(null)
    var title by mutableStateOf<String?>(null)
    var username by mutableStateOf<String?>(null)
}
