# PROJECT VEIL — Security Architecture, Threat Model & Audit Summary

## 1. Threat Model & Security Goals

PROJECT VEIL is designed to protect sensitive user notes, photos, and local browsing sessions against:
- **Unauthorized local access / device seizure when locked:** Encrypted database (SQLCipher), encrypted `.vblob` payloads, Android Keystore wrapping, `FLAG_SECURE`, and backup exclusion.
- **Coerced unlock or casual inspection:** Independent `BROWSER`, `GAME`, `WIPE`, and `VAULT` passwords; non-enumerable generic launch authentication failure; isolated decoy game; durable emergency wipe.
- **Passive local network & tracker profiling:** Ephemeral GeckoView private mode with strict tracking protection, HTTPS-only enforcement, and explicit WireGuard VPN + DNS leak protection configuration.
- **Physical snatch / sudden theft while unlocked:** `SensorManager`-driven motion emergency lock and configurable background/inactivity auto-lock.

---

## 2. Cryptographic & Key-Management Design

- **Password KDF:** RFC 9106 Argon2id (`BouncyCastleArgon2KeyDerivator`, default `32 MiB`, `3 iterations`, `1 lane`, `32-byte` output) with unique 256-bit `SecureRandom` salts per credential.
- **Domain Separation:** HMAC-SHA256 expands Argon2id master material into independent `auth-verifier` and `vault-kek` subkeys so stored verifiers never reveal `Vault-KEK`.
- **Constant-Time Verification & Uniform Launch Evaluation:** `MessageDigest.isEqual` compares verifiers, and `authenticateLaunch` evaluates all three launch slots without short-circuiting.
- **Authenticated Encryption:** AES-256-GCM (`AES/GCM/NoPadding`) with fresh 96-bit `SecureRandom` nonces on every encryption call, 128-bit GCM tags, Associated Authenticated Data (AAD), and versioned `VeilEncryptedEnvelope` headers (`"VEIL" | v1`).
- **Four-Tier Envelope Hierarchy:**
  1. **Android Keystore:** Non-exportable AES-256-GCM keys (`StrongBox` preferred on API 28+, graceful `TEE` fallback, reported honestly via `KeyHardwareBacking`).
  2. **Application Root Key (ARK):** 256-bit random AES key wrapped by Android Keystore.
  3. **Vault Master Key (VMK):** 256-bit random AES key dual-wrapped under `Vault-KEK` (inner) and `ARK` (outer).
  4. **Per-Item DEKs:** Unique 256-bit random AES keys wrapped by `VMK` for each note and photo.

---

## 3. Vault, Browser, VPN & Device Isolation

- **Vault Isolation:** Launch credentials (`BROWSER`, `GAME`, `WIPE`) never unlock `VMK` or issue a `VaultAccessCapability`. Every `VaultRepository` call validates the capability against `SessionManager.withAuthorizedVaultKey(...)`.
- **No Plaintext Thumbnails or Cache:** Photos are read via Photo Picker/SAF directly into memory, encrypted with a per-photo DEK, written atomically (`tmp` + `fd.sync()` + rename) as opaque `.vblob` files, and decoded only in RAM while unlocked.
- **Browser Isolation:** GeckoView runs with `usePrivateMode(true)`, ephemeral `contextId`, `remoteDebuggingEnabled(false)`, `aboutConfigEnabled(false)`, and `BrowserUrlSanitizer` blocking `file://`, `content://`, and `javascript:` schemes. Downloads are blocked by default with an external-export warning.
- **VPN & DNS Protection:** WireGuard client private keys are encrypted under `ARK` (isolated from `VMK`). `WireGuardConfigValidator` enforces explicit trusted endpoints, Curve25519 keys, explicit tunnel DNS servers when DNS protection is active, and checks IPv6 `::/0` coverage. Unexpected drops immediately clear `isTrafficProtected`.
- **Approved Devices:** Peer verification uses `Ed25519` / `ECDSA` challenge-response signatures (`DeviceChallengeAuthenticator`), never trusting spoofable Bluetooth names or MAC addresses.

---

## 4. Phase 3 Audit Findings & Resolutions

| Severity | Finding | Resolution |
| :--- | :--- | :--- |
| **Critical** | Singleton services injecting Room DAOs directly could retain closed SQLite pool references after Emergency Wipe recreated the DB. | Switched all singleton DAO consumers (`AuthManager`, `KeyHierarchyManager`, `VaultRepositoryImpl`, `SecuritySettingsRepositoryImpl`, `ApprovedDeviceRepositoryImpl`, `WireGuardVpnManager`) to `Provider<Dao>` backed by `VeilDatabaseManager`. |
| **High** | `VeilEmergencyLockManager.triggerEmergencyLock` locked sessions and navigated out, but did not actively terminate an open GeckoView browser session. | Updated `VeilEmergencyLockManager` to terminate and clear active `BrowserSessionManager` data when `browserAutoClearOnExit` is enabled. |
| **High** | `VeilNavGraph` guarded Vault routes on `VaultSessionState.Locked` but did not globally guard all authenticated Phase 2 routes on `AppSessionState.Unauthenticated`. | Added a global `LaunchedEffect(appSessionState, currentRoute)` guard redirecting any non-public route back to `MAIN_AUTH`. |
| **Medium** | Calling `AuthManager.registerCredential(VAULT, ...)` after initial setup could create a new VMK and orphan existing DEKs. | Guarded `registerCredential(VAULT)` to reject re-registration when an existing VMK + Vault credential exist, enforcing `rotateVaultPassword(...)`. |
| **Low** | `DecoyGameScreen` bottom controls could clip on compact screens (`320x470dp` test viewport). | Added `verticalScroll` and bounded board width (`360.dp`) to `DecoyGameScreen`. |

---

## 5. Known Security Limitations (Explicit Disclosures)

1. **JVM / ART Memory Zeroization:** `MemoryCleaner` overwrites mutable `ByteArray` and `CharArray` buffers in `finally` blocks, but JVM/ART garbage-collector heap compaction may leave prior copies in memory until reclaimed, and Compose `TextField` strings are immutable.
2. **Hardware Keystore Availability:** `StrongBox` depends on device hardware; emulators and older devices fall back to TEE or software-backed Keystore.
3. **Physical Flash & External Copies:** Emergency Wipe performs cryptographic erasure by deleting Android Keystore aliases and unlinking files with best-effort zero overwrite, but cannot guarantee physical flash wear-leveling block erasure, nor can it erase screenshots, cloud backups, or files exported outside VEIL prior to wipe.
4. **Browser & VPN Anonymity:** Private browsing does not hide IP addresses or traffic from websites, ISPs, or network operators. WireGuard VPN encrypts and tunnels traffic only when connected to a real, trusted VPN server; the VPN operator can still observe destination IPs and timing metadata. Always-on / Lockdown fail-closed enforcement depends on Android OS VPN Settings.
5. **Wi-Fi & Bluetooth OS Restrictions:** Standard Android applications cannot block unknown Wi-Fi peers, control router firewalls, or programmatically disable Bluetooth on Android 13+ without user interaction in system settings.
6. **4-Digit Numeric PIN Entropy:** Restricting credentials to 4 numeric digits (`10,000` combinations) trades offline brute-force entropy for fast mobile numpad UX. On-device brute force is mitigated by persistent exponential-backoff throttling (`SecurityConfigEntity`), while offline extraction of the database relies on hardware-backed `AndroidKeyStore` (`ARK` outer-wrapping `VMK` and wrapping the SQLCipher DB passphrase) so attackers without device Keystore hardware cannot evaluate guesses offline.
7. **Sensor Monitoring Lifecycle:** Normal Android apps cannot run continuous `SensorManager` listeners after the OS terminates the app process; motion protection is active while the app is foregrounded and enabled, and must be verified on physical Android handset hardware for device-specific accelerometer/gyroscope tuning.
