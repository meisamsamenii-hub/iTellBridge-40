# Samen Pro — Master Engineering Audit

Date: 2026-12-11
Branch: `feature/samen-10.0-ios27-ui`
Commit: `b6dfbe8` (10.5.12)
Backup: `backup/pre-master-directive-20261211`

## 1. Repository state

- Single APK application, namespace `com.bridge.itell`, 48 Kotlin files in repo root.
- One manifest (`AndroidManifest.xml`), no Gradle project in repo; build via `scripts/build-apk.sh` which recreates a temp Gradle project.
- minSdk 21, targetSdk/compileSdk 34, Kotlin 1.9.24, AGP 8.5.2.
- Dependencies: androidx.core-ktx, appcompat, material, socket.io-client 2.1.0.
- Last built: 10.5.12, release, signed, SHA-256 `207d6a6d...`, versionCode 44.
- Repository is public. Offline activation secret is public (known risk).
- Git remote: `https://github.com/meisamsamenii-hub/iTellBridge-40`.

## 2. Architecture summary

- Single Activity (`MainActivity.kt`) builds all screens manually (no Fragments/ViewModel).
- Two foreground services: `HostBridgeService` (J2 host) and `ClientBridgeService` (S26 client), selected by role onboarding.
- TCP 8888 for control (JSON line protocol), UDP 50005 for audio (12-byte header + PCM 16-bit 16kHz mono, 640 bytes/20ms).
- Discovery via multicast/broadcast; manual IP; Bluetooth bridge.
- Audio: `CallAudioRouter` + `EchoCanceller` (NLMS) + `RootDownlinkCapture` (root-assisted) + `AudioEffectsHelper` (platform AEC/NS/AGC).
- Calls: `CallReceiver` (PHONE_STATE), `CallWaitingManager`, `SamenCallRedirectionService`.
- SMS: `SmsReceiver`, `SmsUiManager`, `BulkSmsManager`, `MmsReceiver`, `HeadlessSmsSendService`.
- Contacts: `ContactsManager`. Call log: `CallLogProManager`.
- Licensing: `LicenseManager` (offline code + remote revocation).
- Diagnostics: `CrashLogger`, `AudioDiagnosticsUi`, `SettingsProManager`.
- UI themes: `ThemeManager`, `SamenGlassUi`, `SamenIOS27`, `SamenPro93Ui`, `DashboardProManager`.

## 3. Known issues and risks

1. Repository public + offline activation secret public => license system ineffective.
2. Two-way cellular audio unverified on real devices.
3. Root audio capture feasibility unverified on J2 (Exynos 3475).
4. `getAppVersion()` returns constant "10.3.0" (stale).
5. Single APK for both roles increases complexity and resource usage on J2.
6. No connection state machine beyond boolean isConnected (ConnectionManager exists but limited).
7. Large MainActivity (~3500 lines) mixes UI and logic.
8. No automated tests; only manual.
9. Build workflow change uncommitted (token lacks workflow scope).

## 4. Device targets

- J2 SM-J200F: Android 5.1.1 (API 22), root (SuperSU), Exynos 3475, SIM card.
- S26 Ultra: modern Android (API 34+), no SIM role, control center.

## 5. Audio feasibility (current)

- Uplink: S26 mic -> UDP -> J2 AudioTrack with USAGE_MEDIA -> injected into cellular uplink via mixer controls (tinymix) on J2.
- Downlink: J2 cellular downlink captured via root app_process (RootAudioHelper) or ALSA tinycap, or fallback MIC; sent UDP -> S26 playback.
- AEC: software NLMS on S26 side + platform AcousticEchoCanceler where available.
- NS: VoiceNoiseGate + platform NoiseSuppressor.
- AGC: platform AutomaticGainControl.
- Limitation: root capture on J2 not confirmed; ALSA device path (`hw:0,2`) not confirmed; mixer control names not confirmed. All require on-device testing.

## 6. Connection stability (recent work, 10.5.12)

- `CallNetworkGuard`, `BridgeNetwork`, `LocalOfflineServer` self-healing accept loop.
- `CallAudioRouter.rebindSharedSocketIfNeeded()` on silence.
- Faster reconnect during calls; no alerts during calls.
- Hooks in `CallReceiver`, `MainActivity`, `HostBridgeService`, `ClientBridgeService`.
- Still unverified on real devices during calls.

## 7. Recommended next steps (phases)

See NEW-ARCHITECTURE.md and FEATURE-AUDIT.md. Priority 1: connection stability. Priority 2: two-way cellular audio. Then split into two apps, remove ineffective features, redesign UI, diagnostics, docs, release.