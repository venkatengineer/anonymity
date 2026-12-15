# PROJECT VEIL — Testing Strategy, Results & Verification Evidence

## 1. Testing Strategy

Automated verification covers cryptographic primitives, key hierarchy isolation, authentication & throttling, session capabilities, encrypted storage, Room persistence, Phase 2 privacy modules (browser URL/cleanup, decoy game, WireGuard VPN & DNS validation, Ed25519 device registry, motion-triggered emergency lock), durable emergency wipe recovery, and Jetpack Compose UI flows.

---

## 2. Test Environment & Commands

- **Test Runner:** JUnit 4 + Robolectric (`4.18.1`, configured at SDK `34` in `app/src/test/resources/robolectric.properties` for JDK 17 compatibility) + Jetpack Compose UI Test + Kotlin Coroutines Test + Truth.
- **Commands:**
  ```bash
  ./gradlew testDebugUnitTest --no-daemon
  ./gradlew assembleRelease --no-daemon
  ```

---

## 3. Observed Automated Test Results

Executed `./gradlew testDebugUnitTest --no-daemon` after all code edits:

| Test Suite | Tests | Failures | Errors | Skipped | Scope Verified |
| :--- | :---: | :---: | :---: | :---: | :--- |
| `com.veil.vault.CryptoAndKeyHierarchyTest` | 6 | 0 | 0 | 0 | Production Argon2id (`32 MiB / 3 iter`), unique salts, AES-256-GCM roundtrip & tampered ciphertext/AAD/key rejection, 500-op nonce uniqueness, corrupted envelope rejection, 4-tier `ARK/VMK/DEK` rotation & key destruction, `MemoryCleaner` |
| `com.veil.vault.AuthAndSessionIsolationTest` | 8 | 0 | 0 | 0 | 4-digit PIN format validation, numpad & launch routing (`BROWSER`/`GAME`/`WIPE`/`VAULT`), cross-role isolation, duplicate-PIN rejection, `CharArray` clearing, exponential-backoff throttling, inactivity auto-lock, background lock, Vault PIN rotation |
| `com.veil.vault.VaultStorageAndDatabaseTest` | 4 | 0 | 0 | 0 | Encrypted notes CRUD & DB persistence across close/reopen, fresh nonce on edit, photo import with opaque `.vblob` & zero plaintext cache, DEK rotation, tampered `.vblob` rejection, `DatabasePassphraseProvider` key wrapping/destruction |
| `com.veil.vault.Phase2PrivacyModulesTest` | 7 | 0 | 0 | 0 | `BrowserUrlSanitizer` scheme blocking (`file://`, `content://`, `javascript:`, HTTP under HTTPS-only), browser cache/Mozilla folder cleanup, decoy game independence & scoring, WireGuard DNS/endpoint validation, encrypted VPN client key storage, unexpected VPN drop & network-loss handling, Ed25519 device challenge/revocation, motion spike filtering & non-destructive emergency lock |
| `com.veil.vault.EmergencyWipeStateMachineTest` | 2 | 0 | 0 | 0 | Full wipe of keys/blobs/DB/browser/game/VPN/devices + unrecoverability of prior encrypted blobs + fresh setup after wipe; interrupted `WIPE_PENDING` auth blocking, crash-resume idempotency, repeated execution |
| `com.veil.vault.VeilUiScreensTest` | 4 | 0 | 0 | 0 | Compose UI rendering and interactions for `InitialSetupScreen`, 4-digit `CredentialSetupScreen`, `MainAuthScreen` numpad routing, and `DecoyGameScreen` 3-tap puzzle icon trigger (asserting `Vault` is absent from decoy UI) |
| **TOTAL** | **31** | **0** | **0** | **0** | **All executed unit, integration, and Compose UI suites passed** |

---

## 4. Release Build & Signature Verification

Executed `./gradlew assembleRelease --no-daemon` with R8 minification (`isMinifyEnabled = true`), resource shrinking (`isShrinkResources = true`), and external signing configuration:
- **Output Artifact:** `app/build/outputs/apk/release/app-release.apk` (`182M`, `arm64-v8a`)
- **Signature Verification (`apksigner verify --verbose --print-certs`):** `Verifies`, APK Signature Scheme v2 (`true`), 1 signer.

---

## 5. Known Test Scope Caveats (Host JVM vs. Physical Device)

- Host JVM unit tests run under Robolectric (`InMemoryRootKeyStore`, `FakeTimeProvider`, `FakeVpnBackendAdapter`, and Room's host SQLite) because `AndroidKeyStore` hardware TEE/StrongBox, native `libsqlcipher.so`, live WireGuard `GoBackend$VpnService` TUN routing, `SensorManager` hardware streams, and live GeckoView rendering require an `arm64-v8a` Android device or emulator (`connectedDebugAndroidTest`).
- `AuthAndSessionIsolationTest`, `VaultStorageAndDatabaseTest`, `EmergencyWipeStateMachineTest`, and `VeilUiScreensTest` use a `1024 KiB / 1 iter` Argon2id test profile for execution speed, while `CryptoAndKeyHierarchyTest.argon2id_productionProfile_derivesDeterministicKeyAndUniqueSaltsDiffer` explicitly tests the production `32 MiB / 3 iter` `BouncyCastleArgon2KeyDerivator` profile.
