package com.example.ui.screens

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.example.R
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.VaultViewModel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@Composable
fun VaultApp(
    viewModel: VaultViewModel,
    onShowBiometricPrompt: () -> Unit
) {
    val launchState by viewModel.launchState.collectAsStateWithLifecycle()
    val isUnlocked by viewModel.isUnlocked.collectAsStateWithLifecycle()
    val isSettingUp by viewModel.isSettingUp.collectAsStateWithLifecycle()
    // Kept above the lock: the screens leave while the vault is locked, but where the user was (and an entry
    // being written, see EntryEditorDraft) is there again after unlocking, instead of the home screen.
    val navController = rememberNavController()
    // A NavController saves its back stack only once a NavHost gave it the graph. Recreated while the vault is
    // locked (a rotation on the lock screen: no NavHost), it holds the restored stack without saving it, and the
    // next recreation would lose it. So the stack it was restored from is carried here until it saves its own.
    val carriedNavState = androidx.compose.runtime.saveable.rememberSaveable(
        saver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.MutableState<android.os.Bundle?>, android.os.Bundle>(
            save = { navController.saveState() ?: it.value },
            restore = { androidx.compose.runtime.mutableStateOf(it) }
        )
    ) { androidx.compose.runtime.mutableStateOf<android.os.Bundle?>(null) }
    androidx.compose.runtime.remember(navController) {
        // Before any NavHost: a controller that came back empty takes the carried stack.
        if (navController.saveState() == null) carriedNavState.value?.let { navController.restoreState(it) }
        true
    }
    androidx.compose.runtime.LaunchedEffect(navController) {
        // Each lock: the sync screens' view model ends for good then (LanSyncViewModel.retire), so they are not
        // kept for after the unlock, which returns to the screen under them.
        viewModel.sessionManager.lockEpochs.drop(1).collect {
            navController.popBackStack("lan_sync", inclusive = true)
        }
    }

    if (launchState == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    // Setup stays up until the new vault is open: the master hash is written first, which already reads as
    // "a vault exists", and the lock screen showed for the length of a key derivation.
    if (launchState == com.example.ui.VaultLaunchState.SETUP || isSettingUp) {
        SetupScreen(viewModel)
    } else if (launchState == com.example.ui.VaultLaunchState.UNREADABLE && !isUnlocked) {
        // F17: a settings read error never shows Setup (which would overwrite the vault key).
        VaultUnreadableScreen(onRetry = { viewModel.retryLaunchCheck() })
    } else if (!isUnlocked) {
        LockScreen(viewModel, onShowBiometricPrompt)
    } else {
        val migrationUnreadable by viewModel.migrationUnreadableCount.collectAsStateWithLifecycle()
        migrationUnreadable?.let { count ->
            AlertDialog(
                onDismissRequest = { viewModel.dismissMigrationNotice() },
                title = { Text(stringResource(R.string.migration_partial_title)) },
                text = { Text(stringResource(R.string.migration_partial_message, count)) },
                confirmButton = {
                    TextButton(onClick = { viewModel.dismissMigrationNotice() }) {
                        Text(stringResource(R.string.migration_partial_ok))
                    }
                }
            )
        }
        rememberUpdateController()?.let { UpdateDialogHost(it) }
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        // The state above is empty for the first frame after an unlock or a rotation: the controller's own
        // entry stands in, and with no entry at all the app is about to open its first tab. Otherwise the
        // bottom bar would slide in again every time.
        val currentRoute = (navBackStackEntry ?: navController.currentBackStackEntry)?.destination?.route?.substringBefore("/")
        val showBottomNav = currentRoute == null || currentRoute in TAB_ROUTES
        // A new screen comes in from the end side: the right in left-to-right languages, the left in the others.
        val slideSign = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1
        
        // Short messages from any screen show here as a snackbar, above the navigation bar.
        val snackbarHostState = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }
        val messageScope = androidx.compose.runtime.rememberCoroutineScope()
        val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
        val showMessage: (String) -> Unit = androidx.compose.runtime.remember(snackbarHostState, messageScope) {
            { message ->
                if (viewModel.isUnlocked.value) {
                    messageScope.launch {
                        // The newest message replaces the one showing: a queue of old ones would say stale things.
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(message)
                    }
                } else {
                    // The vault locked meanwhile: these screens (and this snackbar) are about to leave, so the
                    // message ("the vault locked before the file was chosen") goes out as a toast.
                    android.widget.Toast.makeText(appContext, message, android.widget.Toast.LENGTH_LONG).show()
                }
                Unit
            }
        }
        androidx.compose.runtime.CompositionLocalProvider(com.example.ui.LocalShowMessage provides showMessage) {
        Scaffold(
            // Above the keyboard when it is open (the search field), not behind it.
            snackbarHost = { androidx.compose.material3.SnackbarHost(snackbarHostState, modifier = Modifier.imePadding()) },
            bottomBar = {
                // Slides away and back with the screen change, so the content doesn't jump by the bar's height.
                androidx.compose.animation.AnimatedVisibility(
                    visible = showBottomNav,
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(NAV_MS)) +
                        androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(NAV_MS)),
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(NAV_MS)) +
                        androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(NAV_MS))
                ) {
                    VaultBottomNavigation(navController = navController, currentRoute = currentRoute)
                }
            }
        ) { paddingValues ->
            // The system bars' space is given out here, once: marked as used, so the screens inside (their own
            // top bars and systemBarsPadding) don't add it a second time.
            Box(modifier = Modifier.padding(paddingValues).consumeWindowInsets(paddingValues).fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = "dashboard",
                    // Short Material transitions in place of the library's long cross-fade: tabs fade through
                    // each other, a screen opened from another slides in along the reading direction and back
                    // out again. With "Remove animations" on in Android's settings they don't run at all (the
                    // system's animation scale applies to them).
                    enterTransition = {
                        if (isTabSwitch()) fadeIn(tween(NAV_MS, delayMillis = NAV_FADE_OUT_MS))
                        else slideInHorizontally(tween(NAV_MS)) { slideSign * it / NAV_SLIDE_PART } + fadeIn(tween(NAV_MS))
                    },
                    exitTransition = {
                        if (isTabSwitch()) fadeOut(tween(NAV_FADE_OUT_MS))
                        else slideOutHorizontally(tween(NAV_MS)) { -slideSign * it / NAV_SLIDE_PART } + fadeOut(tween(NAV_FADE_OUT_MS))
                    },
                    popEnterTransition = {
                        if (isTabSwitch()) fadeIn(tween(NAV_MS, delayMillis = NAV_FADE_OUT_MS))
                        else slideInHorizontally(tween(NAV_MS)) { -slideSign * it / NAV_SLIDE_PART } + fadeIn(tween(NAV_MS))
                    },
                    popExitTransition = {
                        if (isTabSwitch()) fadeOut(tween(NAV_FADE_OUT_MS))
                        else slideOutHorizontally(tween(NAV_MS)) { slideSign * it / NAV_SLIDE_PART } + fadeOut(tween(NAV_FADE_OUT_MS))
                    }
                ) {
                    composable("dashboard") {
                        DashboardScreen(viewModel, navController)
                    }
                    composable("add_entry") {
                        PasswordEntryScreen(viewModel = viewModel, navController = navController, entryId = null)
                    }
                    composable("recycle_bin") {
                        RecycleBinScreen(viewModel = viewModel, navController = navController)
                    }
                    composable(ENTRY_DETAILS_ROUTE) { backStackEntry ->
                        val id = backStackEntry.arguments?.getString("entryId")?.toIntOrNull()
                        PasswordDetailsScreen(viewModel = viewModel, navController = navController, entryId = id)
                    }
                    composable("edit_entry/{entryId}") { backStackEntry ->
                        val id = backStackEntry.arguments?.getString("entryId")?.toIntOrNull()
                        PasswordEntryScreen(viewModel = viewModel, navController = navController, entryId = id)
                    }
                    composable("settings") {
                        SettingsScreen(viewModel, navController)
                    }
                    composable("security") {
                        SecurityScreen(viewModel, navController)
                    }
                    composable("weak_passwords") {
                        WeakPasswordsScreen(viewModel, navController)
                    }
                    composable("reused_passwords") {
                        ReusedPasswordsScreen(viewModel, navController)
                    }
                    composable("missing_passwords") {
                        MissingPasswordsScreen(viewModel, navController)
                    }
                    composable("generator") {
                        PasswordGeneratorScreen(navController, viewModel)
                    }
                    composable("lan_sync") {
                        val context = androidx.compose.ui.platform.LocalContext.current
                        val app = context.applicationContext as com.example.VaultPassApplication
                        val lanSyncViewModel: com.example.ui.sync.LanSyncViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
                            factory = com.example.ui.sync.LanSyncViewModelFactory(
                                pairedDeviceRepository = app.container.pairedDeviceRepository,
                                lanDiscoveryManager = app.container.lanDiscoveryManager,
                                lanSocketTransport = app.container.lanSocketTransport,
                                vaultRepository = app.container.vaultRepository,
                                isVaultUnlocked = viewModel.isUnlocked
                            )
                        )
                        com.example.ui.sync.LanSyncScreen(
                            viewModel = lanSyncViewModel,
                            onNavigateBack = { navController.popBackStack() },
                            onNavigateToScanner = { navController.navigate("sync_scanner") },
                            onNavigateToReview = { navController.navigate("sync_review") }
                        )
                    }
                    composable("sync_scanner") {
                        val context = androidx.compose.ui.platform.LocalContext.current
                        val app = context.applicationContext as com.example.VaultPassApplication
                        com.example.ui.sync.CameraQrScanScreen(
                            lanSocketTransport = app.container.lanSocketTransport,
                            lanDiscoveryManager = app.container.lanDiscoveryManager,
                            onNavigateBack = { navController.popBackStack() },
                            onPairingSuccess = { navController.popBackStack() }
                        )
                    }
                    composable("sync_review") {
                        val context = androidx.compose.ui.platform.LocalContext.current
                        val app = context.applicationContext as com.example.VaultPassApplication
                        val parentEntry: androidx.navigation.NavBackStackEntry? = androidx.compose.runtime.remember(navController) {
                            try {
                                navController.getBackStackEntry("lan_sync")
                            } catch (_: Exception) {
                                null
                            }
                        }
                        val lanSyncViewModel: com.example.ui.sync.LanSyncViewModel = if (parentEntry != null) {
                            androidx.lifecycle.viewmodel.compose.viewModel(
                                viewModelStoreOwner = parentEntry,
                                factory = com.example.ui.sync.LanSyncViewModelFactory(
                                    pairedDeviceRepository = app.container.pairedDeviceRepository,
                                    lanDiscoveryManager = app.container.lanDiscoveryManager,
                                    lanSocketTransport = app.container.lanSocketTransport,
                                    vaultRepository = app.container.vaultRepository,
                                    isVaultUnlocked = viewModel.isUnlocked
                                )
                            )
                        } else {
                            androidx.lifecycle.viewmodel.compose.viewModel(
                                factory = com.example.ui.sync.LanSyncViewModelFactory(
                                    pairedDeviceRepository = app.container.pairedDeviceRepository,
                                    lanDiscoveryManager = app.container.lanDiscoveryManager,
                                    lanSocketTransport = app.container.lanSocketTransport,
                                    vaultRepository = app.container.vaultRepository,
                                    isVaultUnlocked = viewModel.isUnlocked
                                )
                            )
                        }
                        com.example.ui.sync.SyncReviewScreen(
                            viewModel = lanSyncViewModel,
                            onNavigateBack = { navController.popBackStack() },
                            onSyncCompleted = { navController.popBackStack("lan_sync", inclusive = false) }
                        )
                    }
                }
            }
        }
        } // LocalShowMessage
    }
}

// Screen changes: how long the incoming screen takes, how fast the outgoing one fades, and how far a screen
// slides (a part of the width).
private const val NAV_MS = 220
private const val NAV_FADE_OUT_MS = 90
private const val NAV_SLIDE_PART = 8
private val TAB_ROUTES = setOf("dashboard", "security", "generator", "settings")

/** From one bottom-bar tab to another (they sit side by side: neither is "in front"). */
private fun androidx.compose.animation.AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.isTabSwitch(): Boolean =
    initialState.destination.route in TAB_ROUTES && targetState.destination.route in TAB_ROUTES

@Composable
private fun VaultUnreadableScreen(onRetry: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Default.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                stringResource(R.string.vault_unreadable_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                stringResource(R.string.vault_unreadable_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(onClick = onRetry) {
                Text(stringResource(R.string.vault_unreadable_retry))
            }
        }
    }
}

@Composable
fun VaultBottomNavigation(navController: NavController, currentRoute: String?) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 8.dp
    ) {
        NavigationBarItem(
            selected = currentRoute == "dashboard",
            onClick = {
                navController.navigate("dashboard") {
                    popUpTo(navController.graph.startDestinationId) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            },
            icon = { Icon(Icons.Default.Lock, contentDescription = stringResource(R.string.nav_vault)) },
            label = { Text(stringResource(R.string.nav_vault)) }
        )
        NavigationBarItem(
            selected = currentRoute == "security",
            onClick = {
                navController.navigate("security") {
                    popUpTo(navController.graph.startDestinationId) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            },
            icon = { Icon(Icons.Default.Shield, contentDescription = stringResource(R.string.nav_security)) },
            label = { Text(stringResource(R.string.nav_security)) }
        )
        NavigationBarItem(
            selected = currentRoute == "generator",
            onClick = {
                navController.navigate("generator") {
                    popUpTo(navController.graph.startDestinationId) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            },
            icon = { Icon(Icons.Default.VpnKey, contentDescription = stringResource(R.string.nav_generator)) },
            label = { Text(stringResource(R.string.nav_generator)) }
        )
        NavigationBarItem(
            selected = currentRoute == "settings",
            onClick = {
                navController.navigate("settings") {
                    popUpTo(navController.graph.startDestinationId) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            },
            icon = { Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings_title)) },
            label = { Text(stringResource(R.string.settings_title)) }
        )
    }
}
