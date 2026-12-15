# PROJECT VEIL — Architecture Overview

## 1. Architectural Pattern & Package Structure

PROJECT VEIL follows **MVVM + Clean Architecture** with strict separation between UI (`feature/*`), domain contracts (`domain/*`), repository implementations (`data/*`), and security/platform engines (`core/*`):

```
app/src/main/java/com/veil/vault/
├── MainActivity.kt                  # FLAG_SECURE, EdgeToEdge, user activity heartbeat
├── VeilApplication.kt               # ProcessLifecycleOwner background lock, inactivity watchdog, wipe resume
├── di/VeilModules.kt                # Hilt bindings & Provider<Dao> database wiring
├── navigation/
│   ├── VeilRoutes.kt                # Route constants
│   └── VeilNavGraph.kt              # Session-aware navigation & lock enforcement
├── ui/
│   ├── theme/VeilTheme.kt
│   └── components/VeilCommonComponents.kt
├── domain/
│   ├── model/VaultModels.kt
│   └── repository/                  # Interfaces: VaultRepository, SecuritySettingsRepository,
│                                    # BrowserSessionManager, VpnManager, NetworkSecurityManager,
│                                    # ApprovedDeviceRepository, MotionDetectionManager,
│                                    # EmergencyLockManager, WipeManager
├── data/repository/                 # Concrete repository implementations
├── core/
│   ├── crypto/                      # AesGcmCipher, Argon2KeyDerivator, KeyHierarchyManager,
│   │                                # AndroidKeystoreRootKeyStore, VeilEncryptedEnvelope, MemoryCleaner
│   ├── database/                    # VeilDatabase (Room+SQLCipher), VeilDatabaseManager,
│   │                                # DatabasePassphraseProvider, Entities, DAOs, Migrations
│   ├── authentication/              # AuthManager, AuthModels
│   ├── session/                     # SessionManager, VaultKeyMaterial, VaultAccessCapability
│   ├── storage/                     # EncryptedFileStorage (atomic opaque .vblob files)
│   ├── browser/                     # GeckoBrowserSessionManager & BrowserUrlSanitizer
│   ├── decoy/                       # DecoyGameEngine (isolated)
│   ├── vpn/                         # WireGuardVpnManager, VeilVpnForegroundService, AndroidVpnPermissionManager, ConfigValidator, BackendAdapter
│   ├── network/                     # discovery/ (WifiIntelligenceEngine, BluetoothIntelligenceEngine, CompanionDeviceAssociationHelper, OuiVendorLookup),
│   │                                # monitoring/ (SecurityEventEngine), permissions/ (NetworkPermissionManager), security/ (RouterIntegrationAdapter)
│   ├── motion/                      # MotionDetector (linear + adaptive gravity), AndroidMotionDetectionManager, VeilEmergencyLockManager
│   ├── security/                    # TimeProvider, SecurityAuditLogger, SystemDialogInFlightGuard
│   └── wipe/                        # WipeStateStore, VeilWipeManager
└── feature/
    ├── authentication/              # InitialSetupScreen, CredentialSetupScreen, MainAuthScreen, AuthViewModel
    ├── vault/                       # VaultUnlockScreen, VaultHomeScreen, NotesScreen, PhotoGalleryScreen, VaultViewModel
    ├── browser/                     # PrivateBrowserScreen, BrowserSettingsScreen, BrowserViewModel
    ├── decoy/                       # DecoyGameScreen, DecoyGameViewModel
    ├── vpn/                         # VpnDashboardScreen, VpnViewModel
    ├── network/                     # ApprovedDevicesScreen (Ed25519 peers), NetworkAndDevicesViewModel
    ├── networkguardian/             # dashboard/, wifi/, bluetooth/, devices/, threats/, NetworkGuardianViewModel
    └── settings/                    # SecuritySettingsScreen, MotionLockSettingsScreen, MotionDiagnosticsScreen, EmergencyWipeScreen
```

---

## 2. Cryptographic Key Hierarchy

```
Android Keystore (Non-exportable AES-256-GCM wrapping key; StrongBox/TEE when available)
  ├── veil_keystore_db_wrapping_key_v1  ──wraps──▶ SQLCipher 256-bit DB Passphrase (filesDir/veil_keystore/db_key.bin)
  └── veil_keystore_root_wrapping_key_v1
        └── wraps ──▶ Application Root Key (ARK, 256-bit random AES key, stored wrapped in key_registry)
                        ├── wraps ──▶ VPN Client Private Key (vpn_configs.encryptedClientPrivateKey)
                        └── outer-wraps ──▶ [Vault-KEK (Argon2id + HKDF from VAULT password)]
                                              └── inner-wraps ──▶ Vault Master Key (VMK, 256-bit random)
                                                                    └── wraps ──▶ Per-Item DEK (256-bit random)
                                                                                    ├── encryptedFilename
                                                                                    ├── encryptedMetadata
                                                                                    └── .vblob payload file
```

### Why Dual-Layer Wrapping on VMK?
1. Device extraction without Android Keystore cannot unwrap `ARK`, blocking access to the outer VMK layer.
2. Runtime compromise after a `BROWSER` or `GAME` login (even with `ARK` available) cannot unwrap the inner VMK layer because `Vault-KEK` is derived strictly from the independent `VAULT` password.

---

## 3. Authentication & Session Boundaries

1. **Disguised Entry & 3-Tap Numpad Trigger:**
   - Once all 4 PINs are configured, app startup lands directly on `DecoyGameScreen` (`DECOY_GAME`) without prompting for a PIN.
   - Tapping the puzzle icon in `DecoyGameScreen`'s top bar 3 times within 2.5 seconds opens the 4-digit numeric PIN pad (`MAIN_AUTH`).
2. **Numpad & Isolation Routing (`AuthManager.authenticatePinEntry`, `authenticateLaunch`, `unlockVault`):**
   - Evaluates Argon2id + constant-time `MessageDigest.isEqual` across all credential slots without short-circuiting.
   - `BROWSER`, `GAME`, and `WIPE` PINs issue only an `AppSessionToken` (`LaunchRoute`) and keep `VaultSessionState` strictly `Locked`.
   - `VAULT` PIN independently derives `Vault-KEK`, unwraps `VMK`, and issues `VaultAccessCapability` via `SessionManager.unlockVault(...)`.
3. **Capability & Centralized State Enforcement (`VeilAppStateController`):**
   - `VeilAppStateController` owns the authoritative `VeilAppState` state machine: `FIRST_RUN_SETUP`, `DECOY_GAME`, `AUTHENTICATION`, `PRIVATE_BROWSER`, `VAULT_LOCKED`, `VAULT_UNLOCKED`, `WIPE_PENDING`, `POST_WIPE_GALLERY`.
   - Every `VaultRepository` operation requires a live `VaultAccessCapability` checked inside `SessionManager.withAuthorizedVaultKey(...)`.
   - Leaving the app (`VeilApplication.onStop`), inactivity timeout, or Motion Lock revokes `VaultAccessCapability`, wipes `VaultKeyMaterial` in RAM, clears `VaultViewModel` state, suspends or clears the browser session per policy, and returns navigation to `DECOY_GAME`.
   - Emergency Wipe transitions `WIPE_PENDING -> POST_WIPE_GALLERY` only after `verifyCleanup()` confirms zero remaining key aliases, blobs, DB files, or app preferences, displaying harmless locally bundled sample photos in `PostWipeGalleryScreen`.

---

## 4. Database Lifecycle & Wipe Integration

`VeilDatabaseManager` owns the Room + SQLCipher `VeilDatabase` handle, and singleton services receive `Provider<Dao>` from Hilt. When `VeilWipeManager` runs:
1. `WipeStateStore` atomically writes `WIPE_PENDING` outside Room (`filesDir/veil_wipe_state/wipe_state.marker`).
2. Active sessions, motion sensors, browser sessions, and WireGuard tunnels are terminated.
3. Android Keystore aliases are deleted, `.vblob` files are wiped, `VeilDatabaseManager.closeAndDeleteDatabaseFiles()` closes the SQLite pool and deletes `.db` / `-wal` / `-shm` / `db_key.bin`.
4. All caches/preferences are cleared, cleanup is verified, and the marker is cleared to reset to `InitialSetupScreen`.
