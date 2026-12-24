# Synco Feasibility Memo: QR Join & Ephemeral Hotspot

**Date:** 2026-12-24  
**Scope:** Android (`minSdk = 29`, `targetSdk = 35`, `compileSdk = 35`) with iOS listener notes  
**Status:** Design memo (no app source files modified)

## Bottom Line

1. **Yes, both are feasible on Android 10–15 (`minSdk 29`–`targetSdk 35`)** without sharing the host's personal hotspot or real passcode.
2. **Recommended v2 path:** `WifiManager.startLocalOnlyHotspot()` on the host (ephemeral random SSID/passphrase, internet-free, torn down automatically via `LocalOnlyHotspotReservation.close()` on room end) + `WifiNetworkSpecifier` on each listener (transient connection, not saved to system Wi-Fi, one system approval prompt on API 29+).
3. **Key risk to validate early:** Real-device OEM radio behavior and **concurrent client count** (some Android devices/overlays cap `LocalOnlyHotspot` low or drop clients on aggressive power management), plus iOS cannot host a `LocalOnlyHotspot`.

---

## 1. Current Synco Grounding

Inspected files:
- [`androidApp/build.gradle.kts`](file:///c:/Project/Audiorelay_new/androidApp/build.gradle.kts): `minSdk = 29`, `targetSdk = 35`, `compileSdk = 35`.
- [`androidApp/src/main/AndroidManifest.xml`](file:///c:/Project/Audiorelay_new/androidApp/src/main/AndroidManifest.xml):
  - Already has: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `NEARBY_WIFI_DEVICES` (with `android:usesPermissionFlags="neverForLocation"`), `RECORD_AUDIO`, `WAKE_LOCK`, `POST_NOTIFICATIONS`, and foreground service types `mediaProjection|microphone` (`HostAudioService`) and `mediaPlayback` (`ListenerAudioService`).
  - **Missing for ephemeral hotspot + transient join:**
    - `CHANGE_WIFI_STATE` (required for `startLocalOnlyHotspot()`)
    - `CHANGE_NETWORK_STATE` (required for `ConnectivityManager.requestNetwork()` with `WifiNetworkSpecifier`)
    - `ACCESS_FINE_LOCATION` with `android:maxSdkVersion="32"` (required on API 29–32; API 33+ uses the existing `NEARBY_WIFI_DEVICES` + `neverForLocation` flag)
- [`shared/src/commonMain/kotlin/com/synco/protocol/RoomLink.kt`](file:///c:/Project/Audiorelay_new/shared/src/commonMain/kotlin/com/synco/protocol/RoomLink.kt): Already encodes/parses `synco://<host>:<port>?pin=<pin>&name=<percentEncodedName>` (default port `WireProtocol.CONTROL_PORT = 49152`).
- [`androidApp/src/main/java/com/synco/network/NsdDiscovery.kt`](file:///c:/Project/Audiorelay_new/androidApp/src/main/java/com/synco/network/NsdDiscovery.kt): Uses `NsdManager` (`_synco._tcp.`), which works on LAN/Wi-Fi but can fail or lag on hotspot AP isolation / multicast filtering.
- Transport classes: [`TcpControlServer.kt`](file:///c:/Project/Audiorelay_new/androidApp/src/main/java/com/synco/network/TcpControlServer.kt) (`49152`), [`TcpControlClient.kt`](file:///c:/Project/Audiorelay_new/androidApp/src/main/java/com/synco/network/TcpControlClient.kt) (`49152`), [`UdpAudioTransport.kt`](file:///c:/Project/Audiorelay_new/androidApp/src/main/java/com/synco/network/UdpAudioTransport.kt) (`49154`), and UDP clock sync (`49153`).

---

## 2. Primary Recommended Architecture (Android API 29–35)

### Host Side: `WifiManager.startLocalOnlyHotspot()`
- Calling `wifiManager.startLocalOnlyHotspot(callback, handler)` creates an **app-scoped, internet-free SoftAP** with a system-generated random SSID and WPA2/WPA3 passphrase.
- Read credentials from `reservation.softApConfiguration` (API 30+; `reservation.wifiConfiguration` fallback on API 29).
- **Lifecycle:** Hold the `LocalOnlyHotspotReservation` inside `HostAudioService`. When the host taps **End Room** (or `HostAudioService.onDestroy()`), call `reservation.close()` — Android immediately destroys the ephemeral hotspot and drops its temporary credentials.
- **Host IP discovery:** Read the AP interface's IPv4 address via `NetworkInterface.getNetworkInterfaces()` (commonly `192.168.43.1` or `192.168.x.1`, never hardcode `192.168.43.1`) and bind `TcpControlServer` / UDP sockets normally.
- **Bonus:** Because the listener gets the host IP and port directly from the QR payload, it bypasses `NsdDiscovery` / mDNS entirely on hotspot links.

### Listener Side: `WifiNetworkSpecifier` + Socket Binding
- Build a `WifiNetworkSpecifier` with the QR's SSID, passphrase, and (if available) `setBssid(...)` to skip redundant scanning and speed up association.
- Request the link via `ConnectivityManager.requestNetwork(NetworkRequest, callback)` with `NET_CAPABILITY_INTERNET` removed (`removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)`), since the ephemeral hotspot intentionally has no internet.
- **Prefer `network.bindSocket(socket)` over `connectivityManager.bindProcessToNetwork(network)`:**
  - `bindProcessToNetwork()` forces *all* process traffic (e.g., Synco's GitHub release update check in `build.gradle.kts`) onto the internet-free hotspot where it will fail.
  - Calling `network.bindSocket()` on `TcpControlClient`'s socket and the UDP sync/audio `DatagramSocket`s keeps Synco room traffic on the ephemeral AP while leaving cellular/other traffic untouched.
- **No saved Wi-Fi clutter:** `WifiNetworkSpecifier` connections are transient, tied to the app/foreground service lifecycle, and never saved to system Wi-Fi settings.
- **UX expectation:** On API 29+, Android displays a one-time system sheet asking the user to approve connecting to the temporary network.

---

## 3. QR Payload Design

### Recommendation: Extend `synco://` URI (single QR)
Keep compatibility with `RoomLink.parse()` by adding optional query parameters rather than breaking existing `synco://<host>:<port>?pin=...&name=...` links:

```text
synco://192.168.49.1:49152?pin=4821&name=Room%201&ssid=AndroidShare_1234&pw=tempPass9876&sec=wpa2
```

- **Why single extended `synco://` URI (over JSON or dual QR):**
  - **One scan in-app:** Both `RoomLink` fields (`host`, `port`, `pin`, `name`) and ephemeral hotspot credentials (`ssid`, `pw`, optional `sec` / `bssid`) arrive in a single QR.
  - **Backward compatible:** Existing `RoomLink.parse()` already ignores unknown query keys (`when (key) { "pin" -> ...; "name" -> ... }`).
  - **Compact & reliable scan:** Short ASCII URI produces a lower-density QR matrix than verbose JSON, scanning faster in dim lighting.
  - **Camera fallback:** If a user scans with the native Android/iOS camera app and Synco later registers an intent filter / URL scheme for `synco://`, it opens straight into the join flow.
- **When to offer a dual/Wi-Fi QR fallback:** Only as a secondary toggle (`WIFI:T:WPA;S:<ssid>;P:<pw>;;`) for users without the in-app scanner or iOS listeners who want the OS camera prompt to join Wi-Fi first, then tap a deep link.

---

## 4. Real-World Caveats & Platform Limits

| Area | Constraint | Mitigation / Note |
| :--- | :--- | :--- |
| **Permissions (API 29–32 vs 33–35)** | `startLocalOnlyHotspot()` needs `CHANGE_WIFI_STATE` + `ACCESS_FINE_LOCATION` on API 29–32, and `CHANGE_WIFI_STATE` + `NEARBY_WIFI_DEVICES` (`neverForLocation`) on API 33+. Listener `WifiNetworkSpecifier` needs `CHANGE_NETWORK_STATE`. | Add `CHANGE_WIFI_STATE`, `CHANGE_NETWORK_STATE`, and `ACCESS_FINE_LOCATION` (`maxSdkVersion="32"`). Check runtime permission cleanly before starting. |
| **Host radio exclusivity** | Starting `LocalOnlyHotspot` disables the user's **personal mobile hotspot** (tethering) while active. On some single-band/older SoCs, STA Wi-Fi may also drop briefly. | Show a clear pre-start note ("Personal hotspot pauses while this room is open"). Tear down via `reservation.close()` immediately on room end. |
| **Concurrent client count** | Unlike personal tethering, OEM overlays and Wi-Fi chipsets impose inconsistent caps on `LocalOnlyHotspot` clients (some devices allow 4–8+, others restrict tightly or trigger `onBlockedClientConnecting` / drop extra clients). | **Must test N >= 2 listeners on real devices.** Keep existing LAN/router + mDNS mode as the primary path for large rooms (5–20+ listeners). |
| **Process lifecycle** | `WifiNetworkSpecifier` tears down the link if the requesting app process dies or is aggressively killed by OEM battery managers (MIUI/OnePlus/Samsung). | Keep the `NetworkCallback` and sockets bound inside `ListenerAudioService` (foreground service with `WAKE_LOCK`). |
| **Internet-free routing** | Without socket/network binding, Android routes traffic to cellular instead of the offline hotspot. | Bind TCP/UDP sockets directly via `network.bindSocket(...)` and remove `NET_CAPABILITY_INTERNET` from the `NetworkRequest`. |
| **iOS interoperability** | iOS cannot host a `LocalOnlyHotspot`-equivalent API for third-party apps. | **Android host -> iOS listener is feasible:** iOS can join via `NEHotspotConfigurationManager.shared.apply(configuration)` (requires Hotspot Configuration entitlement and shows an OS join prompt). For iOS host, use shared Wi-Fi/router LAN. |

---

## 5. Alternative APIs Considered

| Option | Pros | Cons for Synco 1-to-N UDP Audio | Verdict |
| :--- | :--- | :--- | :--- |
| **`LocalOnlyHotspot` + `WifiNetworkSpecifier`** | Random ephemeral creds, clean `close()` teardown, standard IPv4 unicast/UDP sockets, minimal code change from current `TcpControl*`/`Udp*` stack. | OEM client caps vary; disables personal hotspot while active; Android-host only. | **Recommended v2 path** |
| **`WifiP2pManager` (Wi-Fi Direct)** | Works without internet; Group Owner creates a SoftAP-like group. | Slower/flakier peer discovery and group formation across OEMs; `createGroup()` still hits OS prompts/legacy quirks; harder UX for QR-driven 1-to-N join. | Fallback only if target phones cap `LocalOnlyHotspot` to 1 client |
| **Wi-Fi Aware (`NAN`)** | Low-power direct P2P data paths without turning off STA Wi-Fi. | Hardware support missing on many budget phones (`FEATURE_WIFI_AWARE`); poor fit for simple 1-to-N UDP broadcast/fan-out and no iOS interop. | Not recommended |

---

## 6. Recommended v2 Prototype Experiment (2+ Real Android Phones)

Before committing to full UI/scanner integration, run a minimal 1-day validation spike on **2 real Android phones (ideally add a 3rd phone for client-count testing)**:

1. **Test matrix:** Mix at least two OEMs (e.g., Pixel/AOSP + Samsung/Xiaomi/OnePlus) and test both API 33+ (`NEARBY_WIFI_DEVICES`) and API 29–32 (`ACCESS_FINE_LOCATION`) if available.
2. **Spike steps:**
   - Host calls `startLocalOnlyHotspot()`, logs generated SSID/passphrase/AP IPv4, starts existing `TcpControlServer` (`49152`), `UdpSyncResponder` (`49153`), and `UdpAudioTransport` (`49154`).
   - Encode the extended `synco://` URI into a QR (or paste/scan via a quick debug trigger).
   - Listener connects with `WifiNetworkSpecifier` (with `removeCapability(NET_CAPABILITY_INTERNET)`), uses `network.bindSocket(...)` for TCP/UDP, runs the 8-probe clock sync burst, and streams 20 ms Opus audio for 5 minutes with screen off.
   - Attach a **2nd listener** simultaneously to verify real OEM client limit.
   - Call `reservation.close()` on host and verify the ephemeral SSID disappears immediately and listeners revert cleanly to normal Wi-Fi/cellular.
3. **Pass criteria:**
   - Join-to-audio time **< 6 seconds** after approving the OS dialog.
   - Zero drops over 5 minutes with screen off (`ListenerAudioService` + `WAKE_LOCK`).
   - Simultaneous 2-listener playback works without AP rejection on primary test devices.
   - Non-Synco internet check (cellular) continues working on listener while bound with `network.bindSocket()`.
