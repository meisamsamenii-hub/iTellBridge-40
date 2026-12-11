# Samen Pro — Feature Audit

Legend: A=Working, B=Partially working, C=Ineffective, D=Redundant, E=Unnecessary, F=Technically unsupported, G=Requires replacement.

Each feature includes implementation, actual behavior, limitation, verification method, decision.

## 1. Connection & networking

| Feature | Class | Implementation | Limitation | Decision |
|---|---|---|---|---|
| Wi-Fi connection | B | DiscoveryManager + manual IP + TCP socket | Unverified on real devices | Keep + test |
| Hotspot connection | B | Host detects gateway, client connects | Wi-Fi drops during calls reported | Fix (10.5.12) |
| Bluetooth connection | B | BluetoothBridge | Audio over BT not equivalent to Wi-Fi | Keep, document limits |
| Auto-discovery (multicast) | B | DiscoveryManager | May fail on some routers | Keep + fallback manual |
| Manual IP connect | A | UI dialog | None | Keep |
| Heartbeat | B | ConnectionManager | No half-open detection previously | Improve |
| Auto-reconnect | B | ConnectionManager + services | No backoff/exponential previously | Improve (10.5.12) |
| VPN-aware socket binding | B | LocalNetworkGuard | API 22 limitations | Keep |
| Network state machine | C | Only boolean isConnected | No states | Replace (implement states) |

## 2. Call management

| Feature | Class | Implementation | Limitation | Decision |
|---|---|---|---|---|
| Incoming call detection | B | CallReceiver PHONE_STATE | Unverified timing | Keep + test |
| Outgoing call sync | B | HostBridgeService CMD_DIAL | Unverified | Keep + test |
| Answer/decline on S26 | B | Telecom/CallRedirection | API 22 host cannot answer programmatically without root | Document |
| End call | B | CallReceiver IDLE | Unverified | Keep |
| Call duration display | A | UI | None | Keep |
| Call waiting detection | B | CallWaitingManager | Hold/swap not possible on API 22 | Document limits |
| Call redirection service | B | SamenCallRedirectionService | Requires permission | Keep |

## 3. Audio

| Feature | Class | Implementation | Limitation | Decision |
|---|---|---|---|---|
| Downlink capture (root) | F/B | RootDownlinkCapture + RootAudioHelper | Unverified on J2 hardware; may fail | Keep experimental, label honestly |
| Downlink capture (ALSA) | F/B | AlsaSource tinycap hw:0,2 | Unverified path | Keep experimental |
| Downlink capture (MIC fallback) | B | LocalSource | Not real downlink | Keep as fallback, label |
| Uplink injection | B | CallAudioRouter + tinymix | Mixer control names unverified | Keep + test |
| AEC (software NLMS) | B | EchoCanceller | CPU load on J2; effectiveness unmeasured | Keep, measure |
| AEC (platform) | B | AudioEffectsHelper | Availability device-dependent | Keep |
| Noise suppression (platform) | B | AudioEffectsHelper | Availability device-dependent | Keep |
| Noise gate | B | VoiceNoiseGate | Effectiveness unmeasured | Keep, measure or remove switch |
| AGC (platform) | B | AudioEffectsHelper | Availability device-dependent | Keep |
| Audio quality profiles | B | VoiceAudioProfile | Only changes internal params | Keep |
| Echo mode switch | B | CallAudioRouter.setEchoMode | Real effect unverified | Keep |
| Audio diagnostics (read-only) | A | AudioDiagnosticsUi | Read-only | Keep |
| Voice recognition routing | ? | Not implemented | - | Not claimed |

## 4. SMS

| Feature | Class | Implementation | Limitation | Decision |
|---|---|---|---|---|
| Receive SMS | A/B | SmsReceiver | Permission required | Keep |
| Send SMS | A/B | SmsUiManager | None | Keep |
| Bulk SMS | B | BulkSmsManager | Unverified | Keep |
| MMS receive | B | MmsReceiver | Unverified | Keep |
| USSD | B | UssdAccessibilityService | Accessibility permission | Keep, document |
| OTP copy | A/B | OtpCopyReceiver | Unverified | Keep |

## 5. Contacts & call log

| Feature | Class | Implementation | Limitation | Decision |
|---|---|---|---|---|
| Contacts read | A/B | ContactsManager | Permission | Keep |
| Contact search | A/B | UI | None | Keep |
| Call log read/write | B | CallLogProManager | Permission | Keep |
| Contact photos | A/B | UI | None | Keep |

## 6. UI & theme

| Feature | Class | Implementation | Limitation | Decision |
|---|---|---|---|---|
| Light/dark theme | A/B | ThemeManager | Contrast issues reported | Fix contrast |
| iOS 27 glass UI | B | SamenGlassUi, SamenIOS27 | Heavy on J2 | Simplify for Bridge Lite |
| Dialer tab | A/B | IOS27Dialer | None | Keep |
| Full-screen call screen | A/B | MainActivity | None | Keep |
| Dashboard | B | DashboardProManager | Too many items | Simplify |
| Settings panel | B | SettingsProManager | Mixed real/fake switches | Audit switches |

## 7. Licensing & admin

| Feature | Class | Implementation | Limitation | Decision |
|---|---|---|---|---|
| Offline activation | A/B | LicenseManager + offline panel | Secret public | Fix security |
| Online revocation check | B | LicenseManager | Requires backend | Keep |
| Admin web panel | C | admin-site (token in client) | Insecure design | Replace/restrict |
| Offline activation panel | A | admin-panel/offline-activation.html | Local only | Keep (gitignored) |

## 8. Diagnostics & logging

| Feature | Class | Implementation | Limitation | Decision |
|---|---|---|---|---|
| Crash logging | A/B | CrashLogger | None | Keep |
| Audio diagnostics | A | AudioDiagnosticsUi | Read-only | Keep |
| System health dialog | B | MainActivity | None | Keep |
| Log export/copy | A/B | UI | None | Keep |

## 9. Removed/changed recently

- License system re-enabled (offline activation).
- Signing key removed from repo.
- Old admin_panel.html removed (contained token).
- Workflow file changed locally (uncommitted).

## 10. Fake/decorative features to remove or verify

- Noise reduction switch must be verified to actually reduce measurable noise; if not, remove switch or label unsupported.
- Echo cancellation switch must be verified; if AEC not effective in current path, label unsupported.
- Connection indicator must reflect real state machine.
- Auto recovery switch must control real reconnection logic.

## 11. Feature acceptance rule

Every feature must have: real implementation, defined purpose, working control/automatic behavior, verification method, diagnostic event on failure. Otherwise remove or label unsupported/experimental. No feature may be shown as operational when it is not.