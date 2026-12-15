# PROJECT VEIL — Privacy Policy & Data Handling

## 1. Data Collected & Stored Locally

PROJECT VEIL contains **no analytics SDKs, crash telemetry reporters, ad networks, or cloud sync services**. All data stays locally on the device under app-private storage unless the user explicitly connects to external hosts via the Private Browser or WireGuard VPN.

| Data Category | Storage Location | Protection | Retention / Deletion |
| :--- | :--- | :--- | :--- |
| Credential salts, verifiers, KDF params | SQLCipher `credentials` table | Random 256-bit salt + Argon2id + HMAC-SHA256 | Deleted on Emergency Wipe |
| Encrypted notes & photos | `filesDir/vault_blobs/<uuid>.vblob` + SQLCipher `vault_items` | Per-item 256-bit DEK + AES-256-GCM + AAD | Deleted per item or on Emergency Wipe |
| Key registry | SQLCipher `key_registry` | Wrapped by AndroidKeyStore / ARK / Vault-KEK | Cryptographically erased on Emergency Wipe |
| WireGuard profile & client key | SQLCipher `vpn_configs` | Client private key additionally encrypted with ARK | Deleted on Emergency Wipe |
| Approved peer public keys | SQLCipher `approved_devices` | Encrypted inside SQLCipher DB | Revoked/removed by user or Emergency Wipe |
| Browser cookies, cache, DOM storage | GeckoView ephemeral private session | Isolated `contextId`, private mode | Cleared on session exit, emergency lock, or wipe |
| Decoy game best score | `veil_decoy_game_prefs` | Isolated from Vault | Cleared on Emergency Wipe |

## 2. Network Communication

- **Vault Core:** Offline; performs zero network requests.
- **Private Browser:** Connects only to URLs/search queries entered by the user (HTTPS-Only enabled by default, Strict Tracking Protection, Global Privacy Control).
- **WireGuard VPN:** Connects only to the user's explicitly configured WireGuard server endpoint. No built-in or hardcoded third-party VPN servers exist.

## 3. Permissions & Justification

- `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`: Required for Private Browser navigation, WireGuard VPN tunneling, NSD/mDNS discovery, and network/VPN drop detection.
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`: Supports user-visible `VeilVpnForegroundService` lifecycle status notifications.
- `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `NEARBY_WIFI_DEVICES` (`neverForLocation`), `ACCESS_LOCAL_NETWORK` (API 37+): Requested **only** with pre-prompt rationale when the user inspects Wi-Fi or local network devices.
- `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_CONNECT` (API 31+; Location fallback on API 26..30): Requested **only** with rationale when the user enters Bluetooth Guardian.
- **Not requested:** No `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `CAMERA`, `RECORD_AUDIO`, or `READ_CONTACTS`. Photo import uses Android Photo Picker and Storage Access Framework.

## 4. Backup Policy

`android:allowBackup="false"`, `fullBackupContent`, and `dataExtractionRules` explicitly exclude `root`, `file`, `database`, `sharedpref`, and `external` domains from Android Auto Backup and device-to-device transfers.

## 5. Data Deletion Behavior

- Deleting individual notes/photos performs a best-effort zero-overwrite before file deletion and removes the SQLCipher metadata row (including the wrapped DEK).
- Triggering the `WIPE` credential or Emergency Wipe executes cryptographic erasure of root/database keys and deletes all VEIL-owned files, databases, browser/game data, and preferences. External exports or screenshots captured prior to wipe outside VEIL cannot be deleted by the application.
