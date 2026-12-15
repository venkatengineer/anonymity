# PROJECT VEIL — Anonymous Privacy Vault (V1.0)

**Tagline:** *Your privacy. Your control.*

PROJECT VEIL is a native Android privacy and encrypted vault application built with Kotlin, Jetpack Compose, MVVM, and Clean Architecture. It combines four independent credential-routed entry paths, hardware-backed envelope encryption, an isolated GeckoView private browser, a WireGuard VPN management layer, cryptographic peer-device verification, motion-triggered emergency locking, and a durable emergency data-wipe state machine.

---

## Technology Stack

- **Platform:** Native Android (`minSdk = 26`, `targetSdk = 36`, `compileSdk = 37`, `arm64-v8a`)
- **Language & Async:** Kotlin (`2.2.10`), Kotlin Coroutines & Flow (`1.11.0`)
- **UI:** Jetpack Compose (BOM `2026.06.01`), Material 3, Navigation Compose (`2.10.2`)
- **Architecture:** MVVM + Clean Architecture + Hilt (`2.61`)
- **Encrypted Database:** Room (`2.8.5`) + SQLCipher Android (`4.21.0`)
- **Cryptography:**
  - Authenticated Encryption: AES-256-GCM (96-bit `SecureRandom` nonces, AAD, versioned envelopes)
  - Password KDF: RFC 9106 Argon2id via BouncyCastle (`bcprov-jdk18on:1.87`) + HMAC-SHA256 domain separation
  - Key Protection: Android Keystore (StrongBox / TEE where available)
- **Private Browser:** Mozilla GeckoView (`geckoview-arm64-v8a:146.0.20251217121356`)
- **VPN:** WireGuard Android Tunnel (`com.wireguard.android:tunnel:1.0.20260102`) & Android `VpnService`
- **Build System:** Gradle Kotlin DSL (`Gradle 9.3.1`, `AGP 9.1.1`, `KSP 2.3.15`)

---

## Feature Summary

### Phase 1 — Core & Secure Storage
- **Four Independent 4-Digit Numeric PINs:** `BROWSER`, `GAME`, `WIPE`, and `VAULT` (4 digits `0-9` each) with unique 256-bit salts, Argon2id verifiers, constant-time comparisons, duplicate-PIN rejection, and persistent exponential-backoff throttling.
- **Disguised Decoy Launch & 3-Tap Trigger:** After setup, launching the app opens directly into the Decoy Game with no password prompt. Tapping the puzzle icon in the game's top bar 3 times opens the numeric PIN pad to route to **Vault**, **Browser**, **Decoy Game**, or **Full Delete (Emergency Wipe)**.
- **Independent Vault Access:** Browser/Game/Wipe PINs never unlock the Vault. Unlocking the Vault requires the independent Vault PIN and derives a separate Argon2id-backed KEK layer on top of Android Keystore.
- **Envelope Encryption Key Hierarchy:** `Android Keystore -> Application Root Key (ARK) -> Vault Master Key (VMK) -> Individual Per-Item DEKs`.
- **Encrypted Notes & Photos:** Create/read/edit/delete encrypted notes; import photos via Photo Picker or Storage Access Framework; encrypt bytes before writing opaque `.vblob` files to app-private storage; decrypt only in RAM when unlocked (no plaintext disk thumbnails or cache files).
- **SQLCipher Database:** Encrypted Room database with versioned schema export and no destructive migration fallback.
- **Capability-Based Session Lifecycle:** Short-lived `VaultAccessCapability` tokens, explicit locking, configurable inactivity auto-lock, and automatic lock on backgrounding.

### Phase 2 — Privacy & Security Features
- **Private GeckoView Browser:** Ephemeral private-mode tabs, strict Enhanced Tracking Protection, Global Privacy Control, HTTPS-only enforcement, unsafe URI scheme blocking (`file://`, `content://`, `javascript:`), and full cookie/cache/storage termination cleanup.
- **Decoy Mini-Game:** Standalone, isolated 4x4 merge puzzle (`Prism Merge 2048`) with haptics and zero access to Vault, Browser, or VPN state.
- **WireGuard VPN & Network Protection:** Explicit trusted WireGuard endpoint configuration, Curve25519 keypair generation, ARK-encrypted client private key storage, DNS leak validation, IPv6 tunnel coverage check, unexpected-disconnect detection, and Android Always-on / Lockdown guidance.
- **Wi-Fi & Bluetooth Security:** On-demand runtime permission workflows, network transition alerts, approved-SSID advisory list, and honest OS limitation disclosures.
- **Approved Device Registry:** Cryptographic `Ed25519` / `ECDSA` challenge-response peer verification (never trusting MAC addresses or Bluetooth names) with approve/revoke/remove controls.
- **Motion-Triggered Emergency Lock:** `SensorManager` accelerometer + gyroscope sliding-window spike classifier with configurable sensitivity and cooldown. Locks sessions non-destructively without triggering data wipe.
- **Emergency Application-Data Wipe:** Durable, crash-resilient 12-stage state machine (`WipeStateStore` marker outside SQLCipher) performing cryptographic erasure + deletion of all VEIL-owned keys, blobs, browser/game data, VPN/device configs, databases, and preferences.

---

## Build & Setup Instructions

### Prerequisites
- JDK 17+
- Android SDK (`compileSdk 37`, `build-tools 36.0.0`)
- `local.properties` pointing to your Android SDK:
  ```properties
  sdk.dir=/path/to/android-sdk
  ```

### Build Debug APK
```bash
./gradlew assembleDebug
```

### Run Automated Tests
```bash
./gradlew testDebugUnitTest
```

### Build Signed Release APK
Release signing credentials are never committed to version control. Supply them via environment variables or a gitignored `keystore.properties` file at the project root:
```bash
export VEIL_KEYSTORE_PATH=/path/to/veil-release.jks
export VEIL_KEYSTORE_PASSWORD=your_store_password
export VEIL_KEY_ALIAS=veil_release
export VEIL_KEY_PASSWORD=your_key_password
./gradlew assembleRelease
```

---

## Important Security & Anonymity Limitations

- **No absolute anonymity claim:** Private browsing isolates local device artifacts and blocks known trackers, and a WireGuard VPN encrypts traffic to your configured endpoint, but websites, ISPs, or your chosen VPN provider can still observe metadata/destination traffic depending on your threat model.
- **Android storage & backup caveats:** Emergency Wipe performs cryptographic erasure and deletes all VEIL-owned app-private files, but no unprivileged Android app can erase external cloud backups, files previously exported outside VEIL, or physical flash wear-leveling blocks.
- **OS connectivity boundaries:** Standard Android apps cannot override router firewalls, silently force-disable Bluetooth on Android 13+, or block unknown Wi-Fi devices at the OS level.

See [ARCHITECTURE.md](ARCHITECTURE.md), [SECURITY.md](SECURITY.md), [TESTING.md](TESTING.md), and [PRIVACY.md](PRIVACY.md) for full details.
