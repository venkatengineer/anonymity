package com.veil.vault.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.veil.vault.ui.theme.VeilMotion
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.veil.vault.core.session.VeilAppState
import com.veil.vault.core.session.VeilAppStateController
import com.veil.vault.feature.authentication.AuthViewModel
import com.veil.vault.feature.authentication.CredentialSetupScreen
import com.veil.vault.feature.authentication.InitialSetupScreen
import com.veil.vault.feature.authentication.MainAuthScreen
import com.veil.vault.feature.browser.BrowserSettingsScreen
import com.veil.vault.feature.browser.BrowserViewModel
import com.veil.vault.feature.browser.PrivateBrowserScreen
import com.veil.vault.feature.decoy.DecoyGameScreen
import com.veil.vault.feature.decoy.DecoyGameViewModel
import com.veil.vault.feature.gallery.PostWipeGalleryScreen
import com.veil.vault.feature.network.ApprovedDevicesScreen
import com.veil.vault.feature.network.NetworkAndDevicesViewModel
import com.veil.vault.feature.networkguardian.NetworkGuardianViewModel
import com.veil.vault.feature.networkguardian.bluetooth.BluetoothGuardianScreen
import com.veil.vault.feature.networkguardian.dashboard.NetworkGuardianDashboardScreen
import com.veil.vault.feature.networkguardian.devices.DeviceSelectionScreen
import com.veil.vault.feature.networkguardian.threats.SecurityEventsScreen
import com.veil.vault.feature.networkguardian.wifi.WifiGuardianScreen
import com.veil.vault.feature.settings.EmergencyWipeScreen
import com.veil.vault.feature.settings.MotionDiagnosticsScreen
import com.veil.vault.feature.settings.MotionLockSettingsScreen
import com.veil.vault.feature.settings.SecuritySettingsScreen
import com.veil.vault.feature.settings.SecuritySettingsViewModel
import com.veil.vault.feature.vault.NotesScreen
import com.veil.vault.feature.vault.PhotoGalleryScreen
import com.veil.vault.feature.vault.VaultHomeScreen
import com.veil.vault.feature.vault.VaultUnlockScreen
import com.veil.vault.feature.vault.VaultViewModel
import com.veil.vault.feature.vpn.VpnDashboardScreen
import com.veil.vault.feature.vpn.VpnViewModel

@Composable
fun VeilNavGraph(
    initialAppState: VeilAppState,
    appStateController: VeilAppStateController
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val appState by appStateController.appState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navAnimMs = remember(context) {
        if (VeilMotion.isReducedMotion(context)) 0 else VeilMotion.NAV_MS
    }
    var autoTriggerWipe by remember {
        mutableStateOf(initialAppState == VeilAppState.WIPE_PENDING)
    }

    fun safePopFrom(expectedRoute: String) {
        if (navController.currentDestination?.route == expectedRoute) {
            navController.popBackStack()
        }
    }

    val startDestination = when (initialAppState) {
        VeilAppState.FIRST_RUN_SETUP -> VeilRoutes.INITIAL_SETUP
        VeilAppState.DECOY_GAME -> VeilRoutes.DECOY_GAME
        VeilAppState.AUTHENTICATION -> VeilRoutes.MAIN_AUTH
        VeilAppState.PRIVATE_BROWSER -> VeilRoutes.BROWSER
        VeilAppState.VAULT_LOCKED -> VeilRoutes.VAULT_UNLOCK
        VeilAppState.VAULT_UNLOCKED -> VeilRoutes.VAULT_HOME
        VeilAppState.WIPE_PENDING -> VeilRoutes.EMERGENCY_WIPE
        VeilAppState.POST_WIPE_GALLERY -> VeilRoutes.POST_WIPE_GALLERY
    }

    // Authoritative state-to-navigation projection: prevents stale destinations or unauthorized backstacks
    LaunchedEffect(appState, currentRoute) {
        val allowedRoutes = when (appState) {
            VeilAppState.FIRST_RUN_SETUP -> setOf(VeilRoutes.INITIAL_SETUP, VeilRoutes.CREDENTIAL_SETUP)
            VeilAppState.DECOY_GAME -> setOf(VeilRoutes.DECOY_GAME)
            VeilAppState.AUTHENTICATION -> setOf(VeilRoutes.MAIN_AUTH)
            VeilAppState.PRIVATE_BROWSER -> setOf(
                VeilRoutes.BROWSER,
                VeilRoutes.BROWSER_SETTINGS,
                VeilRoutes.VPN_DASHBOARD,
                VeilRoutes.NETWORK_SECURITY,
                VeilRoutes.NETWORK_GUARDIAN_WIFI,
                VeilRoutes.NETWORK_GUARDIAN_BLUETOOTH,
                VeilRoutes.NETWORK_GUARDIAN_SELECTION,
                VeilRoutes.NETWORK_GUARDIAN_EVENTS,
                VeilRoutes.APPROVED_DEVICES,
                VeilRoutes.SECURITY_SETTINGS,
                VeilRoutes.MOTION_LOCK_SETTINGS,
                VeilRoutes.MOTION_DIAGNOSTICS,
                VeilRoutes.EMERGENCY_WIPE
            )
            VeilAppState.VAULT_LOCKED -> setOf(VeilRoutes.VAULT_UNLOCK)
            VeilAppState.VAULT_UNLOCKED -> setOf(
                VeilRoutes.VAULT_HOME,
                VeilRoutes.VAULT_NOTES,
                VeilRoutes.VAULT_PHOTOS,
                VeilRoutes.VPN_DASHBOARD,
                VeilRoutes.NETWORK_SECURITY,
                VeilRoutes.NETWORK_GUARDIAN_WIFI,
                VeilRoutes.NETWORK_GUARDIAN_BLUETOOTH,
                VeilRoutes.NETWORK_GUARDIAN_SELECTION,
                VeilRoutes.NETWORK_GUARDIAN_EVENTS,
                VeilRoutes.APPROVED_DEVICES,
                VeilRoutes.SECURITY_SETTINGS,
                VeilRoutes.MOTION_LOCK_SETTINGS,
                VeilRoutes.MOTION_DIAGNOSTICS,
                VeilRoutes.EMERGENCY_WIPE
            )
            VeilAppState.WIPE_PENDING -> setOf(VeilRoutes.EMERGENCY_WIPE)
            VeilAppState.POST_WIPE_GALLERY -> setOf(VeilRoutes.POST_WIPE_GALLERY)
        }

        if (currentRoute != null && currentRoute !in allowedRoutes) {
            val target = when (appState) {
                VeilAppState.FIRST_RUN_SETUP -> VeilRoutes.INITIAL_SETUP
                VeilAppState.DECOY_GAME -> VeilRoutes.DECOY_GAME
                VeilAppState.AUTHENTICATION -> VeilRoutes.MAIN_AUTH
                VeilAppState.PRIVATE_BROWSER -> VeilRoutes.BROWSER
                VeilAppState.VAULT_LOCKED -> VeilRoutes.VAULT_UNLOCK
                VeilAppState.VAULT_UNLOCKED -> VeilRoutes.VAULT_HOME
                VeilAppState.WIPE_PENDING -> VeilRoutes.EMERGENCY_WIPE
                VeilAppState.POST_WIPE_GALLERY -> VeilRoutes.POST_WIPE_GALLERY
            }
            navController.navigate(target) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = {
            fadeIn(animationSpec = tween(navAnimMs, easing = VeilMotion.StandardEasing)) +
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                    animationSpec = tween(navAnimMs, easing = VeilMotion.StandardEasing),
                    initialOffset = { it / 8 }
                )
        },
        exitTransition = {
            fadeOut(animationSpec = tween(navAnimMs, easing = VeilMotion.StandardEasing))
        },
        popEnterTransition = {
            fadeIn(animationSpec = tween(navAnimMs, easing = VeilMotion.StandardEasing)) +
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = tween(navAnimMs, easing = VeilMotion.StandardEasing),
                    initialOffset = { it / 8 }
                )
        },
        popExitTransition = {
            fadeOut(animationSpec = tween(navAnimMs, easing = VeilMotion.StandardEasing))
        }
    ) {
        composable(VeilRoutes.INITIAL_SETUP) {
            InitialSetupScreen(
                onBeginSetup = { navController.navigate(VeilRoutes.CREDENTIAL_SETUP) }
            )
        }

        composable(VeilRoutes.CREDENTIAL_SETUP) {
            val authVm: AuthViewModel = hiltViewModel()
            CredentialSetupScreen(
                viewModel = authVm,
                onBack = { navController.popBackStack() },
                onSetupComplete = {
                    // Driven by VeilAppStateController -> DECOY_GAME
                },
                onEmergencyWipe = {
                    autoTriggerWipe = true
                }
            )
        }

        composable(VeilRoutes.DECOY_GAME) {
            val decoyVm: DecoyGameViewModel = hiltViewModel()
            DecoyGameScreen(
                viewModel = decoyVm,
                onOpenSecretAuth = {
                    appStateController.onDecoyTripleTap()
                }
            )
        }

        composable(VeilRoutes.MAIN_AUTH) {
            val authVm: AuthViewModel = hiltViewModel()
            BackHandler {
                appStateController.onCancelAuthentication()
            }
            MainAuthScreen(
                viewModel = authVm,
                onAuthenticatedWipe = {
                    autoTriggerWipe = true
                },
                onBackToGame = {
                    appStateController.onCancelAuthentication()
                }
            )
        }

        composable(VeilRoutes.BROWSER) {
            val browserVm: BrowserViewModel = hiltViewModel()
            val browserState by browserVm.state.collectAsStateWithLifecycle()
            BackHandler {
                val activeTab = browserState.tabs.firstOrNull { it.tabId == browserState.activeTabId }
                if (activeTab?.canGoBack == true) {
                    browserVm.goBack()
                } else {
                    browserVm.exitBrowserToDecoy()
                }
            }
            PrivateBrowserScreen(
                viewModel = browserVm,
                onOpenBrowserSettings = { navController.navigate(VeilRoutes.BROWSER_SETTINGS) },
                onOpenVaultUnlock = { appStateController.onRequestVaultUnlockFromBrowser() },
                onOpenVpn = { navController.navigate(VeilRoutes.VPN_DASHBOARD) },
                onOpenNetworkSecurity = { navController.navigate(VeilRoutes.NETWORK_SECURITY) },
                onOpenSecuritySettings = { navController.navigate(VeilRoutes.SECURITY_SETTINGS) },
                onSessionEnded = {
                    // Driven by browserVm.terminateAndLock -> appStateController.onBrowserSessionEnded()
                }
            )
        }

        composable(VeilRoutes.BROWSER_SETTINGS) {
            val browserEntry = remember(it) { navController.getBackStackEntry(VeilRoutes.BROWSER) }
            val browserVm: BrowserViewModel = hiltViewModel(browserEntry)
            BrowserSettingsScreen(
                viewModel = browserVm,
                onBack = { navController.popBackStack() },
                onSessionEnded = { }
            )
        }

        composable(VeilRoutes.VAULT_UNLOCK) {
            val vaultVm: VaultViewModel = hiltViewModel()
            BackHandler {
                appStateController.onReturnToBrowserFromVaultLocked()
            }
            VaultUnlockScreen(
                viewModel = vaultVm,
                onBack = { appStateController.onReturnToBrowserFromVaultLocked() },
                onVaultUnlocked = {
                    // Driven by VeilAppStateController -> VAULT_UNLOCKED
                }
            )
        }

        composable(VeilRoutes.VAULT_HOME) {
            val vaultVm: VaultViewModel = hiltViewModel()
            BackHandler {
                appStateController.onBackFromVaultUnlocked()
            }
            VaultHomeScreen(
                viewModel = vaultVm,
                onOpenNotes = { navController.navigate(VeilRoutes.VAULT_NOTES) },
                onOpenPhotos = { navController.navigate(VeilRoutes.VAULT_PHOTOS) },
                onOpenSecuritySettings = { navController.navigate(VeilRoutes.SECURITY_SETTINGS) },
                onLocked = {
                    // Driven by vaultVm.lockVault() -> appStateController.onVaultLocked()
                }
            )
        }

        composable(VeilRoutes.VAULT_NOTES) {
            val vaultEntry = remember(it) {
                runCatching { navController.getBackStackEntry(VeilRoutes.VAULT_HOME) }.getOrNull()
            }
            val vaultVm: VaultViewModel = if (vaultEntry != null) hiltViewModel(vaultEntry) else hiltViewModel()
            NotesScreen(
                viewModel = vaultVm,
                onBack = { safePopFrom(VeilRoutes.VAULT_NOTES) },
                onLocked = { }
            )
        }

        composable(VeilRoutes.VAULT_PHOTOS) {
            val vaultEntry = remember(it) {
                runCatching { navController.getBackStackEntry(VeilRoutes.VAULT_HOME) }.getOrNull()
            }
            val vaultVm: VaultViewModel = if (vaultEntry != null) hiltViewModel(vaultEntry) else hiltViewModel()
            PhotoGalleryScreen(
                viewModel = vaultVm,
                onBack = { safePopFrom(VeilRoutes.VAULT_PHOTOS) },
                onLocked = { }
            )
        }

        composable(VeilRoutes.VPN_DASHBOARD) {
            val vpnVm: VpnViewModel = hiltViewModel()
            VpnDashboardScreen(
                viewModel = vpnVm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(VeilRoutes.NETWORK_SECURITY) {
            val guardianVm: NetworkGuardianViewModel = hiltViewModel()
            NetworkGuardianDashboardScreen(
                viewModel = guardianVm,
                onBack = { navController.popBackStack() },
                onOpenWifi = { navController.navigate(VeilRoutes.NETWORK_GUARDIAN_WIFI) },
                onOpenBluetooth = { navController.navigate(VeilRoutes.NETWORK_GUARDIAN_BLUETOOTH) },
                onOpenDeviceSelection = { navController.navigate(VeilRoutes.NETWORK_GUARDIAN_SELECTION) },
                onOpenSecurityEvents = { navController.navigate(VeilRoutes.NETWORK_GUARDIAN_EVENTS) },
                onOpenApprovedCryptoPeers = { navController.navigate(VeilRoutes.APPROVED_DEVICES) }
            )
        }

        composable(VeilRoutes.NETWORK_GUARDIAN_WIFI) {
            val parentEntry = remember(it) {
                runCatching { navController.getBackStackEntry(VeilRoutes.NETWORK_SECURITY) }.getOrNull()
            }
            val guardianVm: NetworkGuardianViewModel = if (parentEntry != null) hiltViewModel(parentEntry) else hiltViewModel()
            WifiGuardianScreen(
                viewModel = guardianVm,
                onBack = { navController.popBackStack() },
                onOpenDeviceSelection = { navController.navigate(VeilRoutes.NETWORK_GUARDIAN_SELECTION) }
            )
        }

        composable(VeilRoutes.NETWORK_GUARDIAN_BLUETOOTH) {
            val parentEntry = remember(it) {
                runCatching { navController.getBackStackEntry(VeilRoutes.NETWORK_SECURITY) }.getOrNull()
            }
            val guardianVm: NetworkGuardianViewModel = if (parentEntry != null) hiltViewModel(parentEntry) else hiltViewModel()
            BluetoothGuardianScreen(
                viewModel = guardianVm,
                onBack = { navController.popBackStack() },
                onOpenDeviceSelection = { navController.navigate(VeilRoutes.NETWORK_GUARDIAN_SELECTION) }
            )
        }

        composable(VeilRoutes.NETWORK_GUARDIAN_SELECTION) {
            val parentEntry = remember(it) {
                runCatching { navController.getBackStackEntry(VeilRoutes.NETWORK_SECURITY) }.getOrNull()
            }
            val guardianVm: NetworkGuardianViewModel = if (parentEntry != null) hiltViewModel(parentEntry) else hiltViewModel()
            DeviceSelectionScreen(
                viewModel = guardianVm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(VeilRoutes.NETWORK_GUARDIAN_EVENTS) {
            val parentEntry = remember(it) {
                runCatching { navController.getBackStackEntry(VeilRoutes.NETWORK_SECURITY) }.getOrNull()
            }
            val guardianVm: NetworkGuardianViewModel = if (parentEntry != null) hiltViewModel(parentEntry) else hiltViewModel()
            SecurityEventsScreen(
                viewModel = guardianVm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(VeilRoutes.APPROVED_DEVICES) {
            val netVm: NetworkAndDevicesViewModel = hiltViewModel()
            ApprovedDevicesScreen(
                viewModel = netVm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(VeilRoutes.SECURITY_SETTINGS) {
            val settingsVm: SecuritySettingsViewModel = hiltViewModel()
            SecuritySettingsScreen(
                viewModel = settingsVm,
                onBack = { navController.popBackStack() },
                onOpenVpn = { navController.navigate(VeilRoutes.VPN_DASHBOARD) },
                onOpenNetworkSecurity = { navController.navigate(VeilRoutes.NETWORK_SECURITY) },
                onOpenApprovedDevices = { navController.navigate(VeilRoutes.APPROVED_DEVICES) },
                onOpenMotionLock = { navController.navigate(VeilRoutes.MOTION_LOCK_SETTINGS) },
                onOpenEmergencyWipe = {
                    autoTriggerWipe = false
                    navController.navigate(VeilRoutes.EMERGENCY_WIPE)
                }
            )
        }

        composable(VeilRoutes.MOTION_LOCK_SETTINGS) {
            val settingsVm: SecuritySettingsViewModel = hiltViewModel()
            MotionLockSettingsScreen(
                viewModel = settingsVm,
                onBack = { navController.popBackStack() },
                onOpenDiagnostics = { navController.navigate(VeilRoutes.MOTION_DIAGNOSTICS) }
            )
        }

        composable(VeilRoutes.MOTION_DIAGNOSTICS) {
            val settingsVm: SecuritySettingsViewModel = hiltViewModel()
            MotionDiagnosticsScreen(
                viewModel = settingsVm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(VeilRoutes.EMERGENCY_WIPE) {
            val settingsVm: SecuritySettingsViewModel = hiltViewModel()
            BackHandler(enabled = autoTriggerWipe || appState == VeilAppState.WIPE_PENDING) {
                // Keep wipe completion active; do not exit mid-wipe.
            }
            EmergencyWipeScreen(
                viewModel = settingsVm,
                autoTriggeredByWipeCredential = autoTriggerWipe,
                onBack = if (!autoTriggerWipe) {
                    { navController.popBackStack() }
                } else null
            )
        }

        composable(VeilRoutes.POST_WIPE_GALLERY) {
            PostWipeGalleryScreen(
                onResetToSetup = {
                    autoTriggerWipe = false
                    appStateController.onResetFromPostWipeToFirstRun()
                }
            )
        }
    }
}
