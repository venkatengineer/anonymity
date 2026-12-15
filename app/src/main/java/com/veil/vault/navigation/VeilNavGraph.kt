package com.veil.vault.navigation

import androidx.compose.runtime.Composable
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
import com.veil.vault.core.authentication.CredentialSetupStatus
import com.veil.vault.core.session.AppSessionState
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VaultSessionState
import com.veil.vault.domain.repository.EmergencyLockManager
import com.veil.vault.domain.repository.WipeManager
import com.veil.vault.feature.authentication.AuthViewModel
import com.veil.vault.feature.authentication.CredentialSetupScreen
import com.veil.vault.feature.authentication.InitialSetupScreen
import com.veil.vault.feature.authentication.MainAuthScreen
import com.veil.vault.feature.browser.BrowserSettingsScreen
import com.veil.vault.feature.browser.BrowserViewModel
import com.veil.vault.feature.browser.PrivateBrowserScreen
import com.veil.vault.feature.decoy.DecoyGameScreen
import com.veil.vault.feature.decoy.DecoyGameViewModel
import com.veil.vault.feature.network.ApprovedDevicesScreen
import com.veil.vault.feature.network.NetworkAndDevicesViewModel
import com.veil.vault.feature.network.NetworkSecurityScreen
import com.veil.vault.feature.settings.EmergencyWipeScreen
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
    initialSetupStatus: CredentialSetupStatus,
    initialWipePending: Boolean,
    sessionManager: SessionManager,
    emergencyLockManager: EmergencyLockManager,
    wipeManager: WipeManager
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val vaultSessionState by sessionManager.vaultSessionState.collectAsStateWithLifecycle()
    val appSessionState by sessionManager.appSessionState.collectAsStateWithLifecycle()
    var autoTriggerWipe by remember { mutableStateOf(initialWipePending) }

    // After setup is complete, opening the app goes straight to the Decoy Game without a password
    val startDestination = when {
        initialWipePending -> VeilRoutes.EMERGENCY_WIPE
        !initialSetupStatus.isSetupComplete -> VeilRoutes.INITIAL_SETUP
        else -> VeilRoutes.DECOY_GAME
    }

    // Immediately bounce away from protected Vault screens when Vault locks
    LaunchedEffect(vaultSessionState, currentRoute) {
        if (vaultSessionState is VaultSessionState.Locked &&
            currentRoute in setOf(VeilRoutes.VAULT_HOME, VeilRoutes.VAULT_NOTES, VeilRoutes.VAULT_PHOTOS)
        ) {
            val target = if (appSessionState is AppSessionState.Authenticated) {
                VeilRoutes.VAULT_UNLOCK
            } else {
                VeilRoutes.DECOY_GAME
            }
            navController.navigate(target) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    // Enforce AppSession / VaultSession boundary across protected Phase 1 & Phase 2 destinations
    LaunchedEffect(appSessionState, vaultSessionState, currentRoute) {
        val publicOrCoverRoutes = setOf(
            VeilRoutes.INITIAL_SETUP,
            VeilRoutes.CREDENTIAL_SETUP,
            VeilRoutes.DECOY_GAME,
            VeilRoutes.MAIN_AUTH,
            VeilRoutes.EMERGENCY_WIPE
        )
        val hasAnyActiveAuth = appSessionState is AppSessionState.Authenticated ||
            vaultSessionState is VaultSessionState.Unlocked
        if (!hasAnyActiveAuth &&
            currentRoute != null &&
            currentRoute !in publicOrCoverRoutes
        ) {
            navController.navigate(VeilRoutes.DECOY_GAME) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    // Enforce emergency lock events (e.g. motion-triggered emergency lock): hide sensitive UI and return to cover
    LaunchedEffect(Unit) {
        emergencyLockManager.lockEvents.collect {
            if (!wipeManager.isWipePending()) {
                navController.navigate(VeilRoutes.DECOY_GAME) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination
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
                    navController.navigate(VeilRoutes.DECOY_GAME) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onEmergencyWipe = {
                    autoTriggerWipe = true
                    navController.navigate(VeilRoutes.EMERGENCY_WIPE) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }

        composable(VeilRoutes.DECOY_GAME) {
            val decoyVm: DecoyGameViewModel = hiltViewModel()
            DecoyGameScreen(
                viewModel = decoyVm,
                onOpenSecretAuth = {
                    navController.navigate(VeilRoutes.MAIN_AUTH) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(VeilRoutes.MAIN_AUTH) {
            val authVm: AuthViewModel = hiltViewModel()
            MainAuthScreen(
                viewModel = authVm,
                onAuthenticatedBrowser = {
                    navController.navigate(VeilRoutes.BROWSER) {
                        popUpTo(VeilRoutes.DECOY_GAME) { inclusive = false }
                    }
                },
                onAuthenticatedGame = {
                    navController.navigate(VeilRoutes.DECOY_GAME) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onAuthenticatedVault = {
                    navController.navigate(VeilRoutes.VAULT_HOME) {
                        popUpTo(VeilRoutes.DECOY_GAME) { inclusive = false }
                    }
                },
                onAuthenticatedWipe = {
                    autoTriggerWipe = true
                    navController.navigate(VeilRoutes.EMERGENCY_WIPE) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onBackToGame = {
                    navController.popBackStack(VeilRoutes.DECOY_GAME, inclusive = false)
                }
            )
        }

        composable(VeilRoutes.BROWSER) {
            val browserVm: BrowserViewModel = hiltViewModel()
            PrivateBrowserScreen(
                viewModel = browserVm,
                onOpenBrowserSettings = { navController.navigate(VeilRoutes.BROWSER_SETTINGS) },
                onOpenVaultUnlock = { navController.navigate(VeilRoutes.VAULT_UNLOCK) },
                onOpenVpn = { navController.navigate(VeilRoutes.VPN_DASHBOARD) },
                onOpenNetworkSecurity = { navController.navigate(VeilRoutes.NETWORK_SECURITY) },
                onOpenSecuritySettings = { navController.navigate(VeilRoutes.SECURITY_SETTINGS) },
                onSessionEnded = {
                    navController.navigate(VeilRoutes.DECOY_GAME) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }

        composable(VeilRoutes.BROWSER_SETTINGS) {
            val browserEntry = remember(it) { navController.getBackStackEntry(VeilRoutes.BROWSER) }
            val browserVm: BrowserViewModel = hiltViewModel(browserEntry)
            BrowserSettingsScreen(
                viewModel = browserVm,
                onBack = { navController.popBackStack() },
                onSessionEnded = {
                    navController.navigate(VeilRoutes.DECOY_GAME) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }

        composable(VeilRoutes.VAULT_UNLOCK) {
            val vaultVm: VaultViewModel = hiltViewModel()
            VaultUnlockScreen(
                viewModel = vaultVm,
                onBack = { navController.popBackStack() },
                onVaultUnlocked = {
                    navController.navigate(VeilRoutes.VAULT_HOME) {
                        popUpTo(VeilRoutes.VAULT_UNLOCK) { inclusive = true }
                    }
                }
            )
        }

        composable(VeilRoutes.VAULT_HOME) {
            val vaultVm: VaultViewModel = hiltViewModel()
            VaultHomeScreen(
                viewModel = vaultVm,
                onOpenNotes = { navController.navigate(VeilRoutes.VAULT_NOTES) },
                onOpenPhotos = { navController.navigate(VeilRoutes.VAULT_PHOTOS) },
                onOpenSecuritySettings = { navController.navigate(VeilRoutes.SECURITY_SETTINGS) },
                onLocked = {
                    navController.navigate(VeilRoutes.DECOY_GAME) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }

        composable(VeilRoutes.VAULT_NOTES) {
            val vaultVm: VaultViewModel = hiltViewModel()
            NotesScreen(
                viewModel = vaultVm,
                onBack = { navController.popBackStack() },
                onLocked = {
                    navController.navigate(VeilRoutes.DECOY_GAME) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }

        composable(VeilRoutes.VAULT_PHOTOS) {
            val vaultVm: VaultViewModel = hiltViewModel()
            PhotoGalleryScreen(
                viewModel = vaultVm,
                onBack = { navController.popBackStack() },
                onLocked = {
                    navController.navigate(VeilRoutes.DECOY_GAME) {
                        popUpTo(0) { inclusive = true }
                    }
                }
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
            val netVm: NetworkAndDevicesViewModel = hiltViewModel()
            NetworkSecurityScreen(
                viewModel = netVm,
                onBack = { navController.popBackStack() },
                onOpenApprovedDevices = { navController.navigate(VeilRoutes.APPROVED_DEVICES) }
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
                onBack = { navController.popBackStack() }
            )
        }

        composable(VeilRoutes.EMERGENCY_WIPE) {
            val settingsVm: SecuritySettingsViewModel = hiltViewModel()
            EmergencyWipeScreen(
                viewModel = settingsVm,
                autoTriggeredByWipeCredential = autoTriggerWipe,
                onBack = if (!autoTriggerWipe) {
                    { navController.popBackStack() }
                } else null,
                onResetToInitialSetup = {
                    autoTriggerWipe = false
                    navController.navigate(VeilRoutes.INITIAL_SETUP) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }
    }
}
