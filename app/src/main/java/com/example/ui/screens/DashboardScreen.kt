package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.example.R
import com.example.domain.models.VaultListEntry
import com.example.ui.VaultViewModel
import com.example.ui.rememberShowMessage
import kotlinx.coroutines.launch

/**
 * The Vault tab. The search field is always there, at the top of the list. Without a search it is followed by the
 * score card, the favourites and every entry from A to Z; with one, by the matching entries only. Each row opens its
 * entry, and its copy button puts the password on the clipboard without opening it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DashboardScreen(viewModel: VaultViewModel, navController: NavController) {
    val entriesState by viewModel.dashboardEntries.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()

    val securityStats by viewModel.securityStats.collectAsStateWithLifecycle()
    // Entries in the vault, whatever the search: "empty vault" is decided from this, not from the filtered list
    // (which is empty for a moment after a search without a match is cleared).
    val entryCount by viewModel.entryCount.collectAsStateWithLifecycle()
    val updateController = rememberUpdateController()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Back first clears a search, as the search view did; only then does it leave the app.
    androidx.activity.compose.BackHandler(enabled = searchQuery.isNotBlank()) { viewModel.updateSearchQuery("") }
    // A changed search shows its first matches: the list goes back to the top.
    LaunchedEffect(searchQuery) { listState.scrollToItem(0) }

    val keyboardController = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val showMessage = rememberShowMessage()
    val noPasswordMessage = stringResource(R.string.dashboard_copy_no_password)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.lock() }) {
                        Icon(Icons.Default.Lock, contentDescription = stringResource(R.string.dashboard_action_lock_vault))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { navController.navigate("add_entry") },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = MaterialTheme.shapes.large
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.dashboard_action_add_entry))
            }
        }
    ) { paddingValues ->
        val entries = entriesState
        val totalEntries = entryCount
        // Still decrypting: neither "empty" nor "no results" is known yet.
        if (entries == null || totalEntries == null) {
            Box(modifier = Modifier.padding(paddingValues).fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        val searching = searchQuery.isNotBlank()

        val favorites = if (searching) emptyList() else entries.filter { it.isFavorite }
        // Where the list's title sits: after the search field, the update offer, the score card and the favourites.
        val listTitleIndex = 1 + (if (updateController != null) 1 else 0) + 1 + (if (favorites.isNotEmpty()) 2 else 0)

        LazyColumn(
            state = listState,
            modifier = Modifier.padding(paddingValues).fillMaxSize(),
            contentPadding = PaddingValues(bottom = 88.dp)
        ) {
            // The search field stays at the top while the list scrolls under it.
            stickyHeader(key = "search") {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
                    VaultSearchField(
                        query = searchQuery,
                        onQueryChange = { viewModel.updateSearchQuery(it) },
                        // Search shows the results: keep the query, just hide the keyboard (F29).
                        onSearch = { keyboardController?.hide() },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                    )
                }
            }

            if (!searching) {
                // In-app update offer (only in builds with an update feed)
                if (updateController != null) {
                    item(key = "update") {
                        UpdateBanner(updateController, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
                    }
                }

                // Security score, with the password counts in the same card
                item(key = "score") {
                    SecurityScoreCard(
                        score = securityStats?.securityScore,
                        status = securityStats?.securityStatus,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)
                    ) {
                        ScoreCountsRow(
                            total = securityStats?.totalPasswords ?: 0,
                            weak = securityStats?.weakPasswordCount ?: 0,
                            reused = securityStats?.reusedPasswordCount ?: 0,
                            // "Total" goes to what it counts: the list of all entries.
                            onTotalClick = { scope.launch { listState.animateScrollToItem(listTitleIndex) } },
                            onWeakClick = { navController.navigate("weak_passwords") },
                            onReusedClick = { navController.navigate("reused_passwords") }
                        )
                    }
                }

                // Favorites
                if (favorites.isNotEmpty()) {
                    item(key = "favorites_title") {
                        SectionTitle(stringResource(R.string.dashboard_favorites))
                    }
                    item(key = "favorites") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(favorites, key = { "fav_${it.id}" }) { fav ->
                                FavoriteCard(fav) { navController.navigate("entry_details/${fav.id}") }
                            }
                        }
                    }
                }
            }

            when {
                // No entry at all: the first thing to do is add one.
                totalEntries == 0 -> item(key = "empty") {
                    ListMessage(
                        icon = Icons.Default.Lock,
                        title = stringResource(R.string.dashboard_vault_empty),
                        text = stringResource(R.string.dashboard_empty_hint),
                        actionLabel = stringResource(R.string.dashboard_action_add_entry),
                        onAction = { navController.navigate("add_entry") }
                    )
                }
                // Nothing matches the search: say so, and offer the way out.
                entries.isEmpty() && searching -> item(key = "no_results") {
                    ListMessage(
                        icon = Icons.Default.SearchOff,
                        title = stringResource(R.string.dashboard_no_results, searchQuery.trim()),
                        actionLabel = stringResource(R.string.dashboard_clear_search),
                        onAction = { viewModel.updateSearchQuery("") }
                    )
                }
                // The list is being worked out again (a search was just cleared): nothing to say for that moment.
                entries.isEmpty() -> Unit
                else -> {
                    item(key = "list_title") {
                        SectionTitle(
                            if (searching) stringResource(R.string.dashboard_search_results_for, searchQuery.trim())
                            else stringResource(R.string.dashboard_all_items)
                        )
                    }
                    items(entries, key = { it.id }) { entry ->
                        EntryRow(
                            entry = entry,
                            onOpen = { navController.navigate("entry_details/${entry.id}") },
                            onCopyPassword = {
                                viewModel.copyEntryPassword(context, entry.id) { showMessage(noPasswordMessage) }
                            }
                        )
                    }
                }
            }
        }
    }
}

/** The search field of the Vault tab: a rounded field with a clear button once something is typed. */
@Composable
private fun VaultSearchField(query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit, modifier: Modifier = Modifier) {
    TextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.dashboard_search_placeholder)) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.dashboard_clear_search))
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)
    )
}

@Composable
private fun FavoriteCard(entry: VaultListEntry, onOpen: () -> Unit) {
    Card(
        modifier = Modifier
            .width(120.dp)
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onOpen),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(12.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                val initial = entry.title.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                Text(initial, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** One entry of the list: tap the row to open it, tap the copy button for its password. */
@Composable
private fun EntryRow(entry: VaultListEntry, onOpen: () -> Unit, onCopyPassword: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(40.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.secondary),
                contentAlignment = Alignment.Center
            ) {
                val initial = entry.title.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                Text(initial, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondary)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (entry.username.isNotBlank()) {
                    Text(entry.username, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // Only where there is a password to copy; the row keeps its height either way.
            if (entry.hasPassword) {
                IconButton(onClick = onCopyPassword) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = stringResource(R.string.dashboard_copy_password, entry.title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Spacer(modifier = Modifier.size(48.dp))
            }
        }
    }
}

/** What the list says when it has nothing to show: an empty vault, or a search without a match. */
@Composable
private fun ListMessage(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    actionLabel: String,
    onAction: () -> Unit,
    text: String? = null
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
        Spacer(modifier = Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (text != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(modifier = Modifier.height(24.dp))
        FilledTonalButton(onClick = onAction) { Text(actionLabel) }
    }
}
