# PROJECT VEIL — Physical Hardware Validation Checklist

> **Pre-hardware status:** Host JVM unit, Room migration, persistence-across-restart, permission, and Compose UI suites pass (`48/48` tests). Because `adb devices -l` reported no connected Android phone in the build environment, run every check below on a physical `arm64-v8a` handset before shipping.

---

## 1. Target Device & Environment Matrix

| Item | Verification Target |
| :--- | :--- |
| **App Package** | `com.veil.vault` (`versionCode 1`, `versionName 1.0.0`, `minSdk 26`, `targetSdk 36`, `arm64-v8a`) |
| **Test Devices Recommended** | One Android 13–16 device (API 33–36, runtime `NEARBY_WIFI_DEVICES` + `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT`) and optionally one Android 10–11 device (API 29–30, Location-gated BT/Wi-Fi + SELinux `/proc/net/arp` behavior) |
| **System Prerequisites** | Wi-Fi enabled & connected to a private test AP; Location Services toggle ON for Wi-Fi SSID/AP testing; Bluetooth radio ON with at least one paired device and one nearby unpaired BLE device; optional test WireGuard `.conf` endpoint |

Record before testing:
```bash
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb shell getprop ro.product.model
```

---

## 2. Permission Matrix & Denial / Revocation Tests

1. **Initial Setup & Stealth Entry:**
   - Install APK (`adb install -r app-debug.apk` or signed release APK).
   - Configure 4 unique 4-digit PINs (`BROWSER`, `GAME`, `WIPE`, `VAULT`).
   - Relaunch app -> confirm it opens directly to `Prism Merge 2048` (`DECOY_GAME`) with no PIN prompt.
   - Tap puzzle icon **3 times** -> enter `BROWSER` PIN -> open **Network Guardian** from browser menu.

2. **Wi-Fi Permissions (Rationale -> Denial -> Settings -> Grant):**
   - Enter **Wi-Fi Guardian**.
   - [ ] Verify `"Wi-Fi Permission Required"` banner + explanation appear BEFORE Android OS prompt.
   - [ ] Tap **Request Access** -> **Continue** -> **Deny** on Android permission dialog -> confirm app shows denial message (and `PERMISSION_REVOKED` event logged cleanly), does **not** crash, and does **not** jump back to `DECOY_GAME` mid-dialog.
   - [ ] Deny twice (permanent denial) -> tap **App Settings** -> verify Android App Info opens without background lock glitch -> enable Location / Nearby Wi-Fi Devices -> press Back -> confirm `WifiGuardianScreen` immediately reflects granted state on `ON_RESUME`.

3. **Bluetooth Permissions (Rationale -> Denial -> Grant):**
   - Enter **Bluetooth Guardian**.
   - [ ] Confirm Android 12+ requests `BLUETOOTH_SCAN` & `BLUETOOTH_CONNECT` (no unnecessary GPS prompt) and Android 6–11 requests `ACCESS_FINE_LOCATION`.
   - [ ] Test **Deny -> App Settings -> Allow -> Return** flow identically.

4. **Runtime Permission Revocation:**
   - While in Network Guardian or after leaving screens, revoke **Location** or **Nearby Devices** from Android System Settings -> return to VEIL -> re-authenticate -> open Network Guardian -> confirm revoked permission banner returns immediately and a `PERMISSION_REVOKED` security event is recorded.

---

## 3. Wi-Fi & Local Network Discovery Verification

1. **Network Metadata Extraction:**
   - [ ] Confirm displayed **SSID**, **BSSID**, **Local IP / Prefix**, **Gateway IP**, **DNS Servers**, **Band (MHz)**, **Link Speed (Mbps)**, and **Security (`WPA3-SAE` / `WPA2-PSK` / `OPEN`)** match Android Wi-Fi settings & router DHCP.
   - [ ] Disable System Location Services toggle -> verify alert `"System Location Services Disabled"` appears cleanly and re-enabling restores SSID.

2. **Nearby AP Scan & Throttling:**
   - [ ] Tap **Scan Nearby APs** -> verify button shows `"Scanning APs..."` loading state and populates real nearby APs sorted by signal dBm (no duplicates).
   - [ ] Trigger >4 scans within 2 minutes -> confirm Android OS throttling message is surfaced gracefully without crashes or false alerts.

3. **Local LAN Device Discovery & Stop Controls:**
   - [ ] Tap **Discover LAN Devices** -> confirm Default Gateway, mDNS (`_http`, `_ipp`, `_smb`, `_ssh`, `_googlecast`, `_airplay`), and reachable `/24` LAN peers appear.
   - [ ] Inspect peer with restricted ARP (`Android 10+`) -> confirm `MAC: Restricted by Android SELinux` (never fabricated).
   - [ ] Start a scan and tap **Stop Scan** mid-run -> confirm scan cancels immediately, status reads `"Local device scan stopped by user."`, and stays stopped.

4. **Trusted Wi-Fi & Gateway Change Event:**
   - [ ] Tap **Trust Current Network** -> verify badge switches to `TRUSTED` and appears in **Trusted Networks**.
   - [ ] Switch to a hotspot/second router with different SSID/gateway -> verify `WIFI_NETWORK_CHANGED` and `GATEWAY_CHANGED` events appear in **Security Event Log**.

---

## 4. Bluetooth Discovery Verification

1. **Adapter States & Radio Toggles:**
   - [ ] Turn Android Bluetooth OFF -> verify `"OFF"` pill and `"Enable Bluetooth in Android Settings"` button.
   - [ ] Turn Bluetooth ON -> verify bonded devices load under `Paired / Connected on Android` and remain `UNKNOWN` in VEIL (`TRUSTED = 0`).

2. **Active BLE + Classic Scan & Cancellation:**
   - [ ] Tap **Scan Nearby BT** -> confirm status switches to `SCANNING`, real nearby BLE beacons/devices populate with live **RSSI dBm**, **Radio Type (`BLE`/`CLASSIC`/`DUAL`)**, and GATT UUIDs.
   - [ ] Confirm **Stop BT Scan** stops scanning immediately and scan auto-stops at 12 seconds.

3. **CompanionDeviceManager & Explicit Pairing:**
   - [ ] Tap any nearby device -> inspect **Device Details** dialog (`trust vs paired vs connected vs VEIL-associated vs crypto-verified` security note).
   - [ ] Tap **Associate** -> verify Android's `CompanionDeviceManager` chooser launches without prematurely locking VEIL.
   - [ ] Tap **Pair** -> verify confirmation dialog appears before `createBond()` executes.

---

## 5. Device Selection, Trust Persistence & Restart Verification

1. **Discovery -> Multi-Selection -> Trust -> Persistence:**
   - [ ] Open **Multi-Select** (`DeviceSelectionScreen`).
   - [ ] Verify newly discovered Wi-Fi & Bluetooth devices all display `UNKNOWN`.
   - [ ] Select 1 Wi-Fi host + 1 Bluetooth device individually using checkboxes (leave other unknown devices unchecked).
   - [ ] Tap **Trust Selected (2)** -> confirm confirmation dialog appears -> tap **Confirm**.
   - [ ] Confirm trusted items move into Trusted sections while unchecked peers remain `UNKNOWN`.

2. **Force-Stop & Cold Restart Restoration:**
   - Force-stop the app or reboot the phone -> relaunch VEIL -> triple-tap puzzle -> enter `BROWSER` PIN -> re-open Network Guardian / Wi-Fi / Bluetooth.
   - [ ] Confirm **Trusted Networks** (`Trust Current Network`) and **Trusted Devices** still show as `TRUSTED` immediately after restart (via encrypted SQLCipher DB `version = 2`).
   - [ ] Untrust one device -> confirm confirmation dialog -> force-stop & relaunch -> verify device remains `UNKNOWN`.

---

## 6. Motion Lock & WireGuard VPN Hardware Verification

- [ ] **Motion Lock:** Enable Motion Lock -> open **Motion Diagnostics** -> verify real `TYPE_ACCELEROMETER`, `TYPE_GYROSCOPE` / `TYPE_LINEAR_ACCELERATION` live X/Y/Z readings advance (`Callbacks > 0`) -> verify walking does not lock -> test **Test Motion Detection** shake -> verify app locks back to `DECOY_GAME` without wiping data.
- [ ] **WireGuard VPN:** Import valid `.conf` in **VPN Dashboard** -> grant `VpnService.prepare()` consent dialog -> verify `VeilVpnForegroundService` notification appears, **Handshake Verified** shows timestamp, public IP/DNS reflect tunnel, and **Disconnect** clears `Protected`.

---

## 7. Logcat Troubleshooting Commands

Verify structured logs never leak PINs, private keys, or decrypted vault payloads:

```bash
# Stream VEIL security, permission, Wi-Fi, Bluetooth, Motion, and VPN logs
adb logcat -v time VeilSecurity:D *:S

# Inspect Android Wi-Fi & NSD service diagnostics alongside VEIL
adb logcat -v time VeilSecurity:D WifiService:W NsdService:W BluetoothAdapter:W *:S

# Verify WireGuard GoBackend tunnel & handshake events
adb logcat -v time WireGuard/GoBackend:D VeilSecurity:D *:S
```
