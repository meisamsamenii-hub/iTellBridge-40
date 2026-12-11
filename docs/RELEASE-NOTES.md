# Samen Pro — Release Notes

## 10.5.12 (current)

- Network guard to keep Wi-Fi/hotspot alive during calls.
- BridgeNetwork for host IP discovery.
- LocalOfflineServer self-healing accept loop + listener rebuild on IP change.
- CallAudioRouter rebind shared socket on silence.
- Faster reconnect during calls; no alerts during calls.
- CallNetworkGuard hooks in CallReceiver, MainActivity, HostBridgeService, ClientBridgeService.
- Ringtone on second phone + volume-key silence.
- Signed APK: `SamenPro-10.5.12-release-*.apk`, SHA-256 `207d6a6d...`.

## Planned (master directive)

- Two independent apps: Bridge Lite (J2) + Main (S26).
- Connection state machine with defined states.
- Real cellular two-way audio verification.
- Feature audit and removal of ineffective features.
- Premium iOS-inspired UI redesign.
- Diagnostics center + AI diagnostic reports.
- Persian connection guide.
- Complete engineering documentation set.