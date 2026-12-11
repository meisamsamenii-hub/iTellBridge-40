# Samen Pro — New Architecture (Two Independent Applications)

## 1. Overview

Samen Pro becomes two independent Android applications:

- SamenPro-Bridge-Lite.apk: runs on Samsung Galaxy J2 SM-J200F (Android 5.1.1, API 22, root). Lightweight, background-focused, host/bridge role.
- SamenPro-Main.apk: runs on Samsung Galaxy S26 Ultra. Full UI, control center, diagnostics.

Both share a common, versioned communication protocol.

## 2. Repository layout (target)

```
/apps
  /bridge-lite   (J2 app module)
  /main          (S26 app module)
/shared
  /protocol      (message definitions, versioning)
  /models        (data classes)
  /error-codes   (error code constants)
/docs
  /architecture
  /connection
  /audio
  /diagnostics
```

Current repo is single-module. Migration is incremental: keep existing single APK buildable while introducing `/apps` split.

## 3. Bridge Lite (J2) responsibilities

- Maintain communication with S26.
- Wi-Fi / hotspot / Bluetooth connectivity.
- Auto-reconnect after interruptions.
- Detect incoming cellular calls; sync outgoing calls; sync call lifecycle.
- SMS transmission/reception.
- Audio capture and playback (root-assisted where possible).
- Root-assisted audio routing where technically possible.
- Connection health and audio health monitoring.
- Technical logs; send diagnostic events to S26.
- Recovery from temporary failures.
- Maintain communication during cellular calls.

UI (minimal): connection status, S26 identity, active transport, connect/disconnect, auto-connect on/off, Wi-Fi/Bluetooth status, root authorization status, cellular call status, audio engine status, basic diagnostics, export logs.

Optimization: low RAM/CPU/battery, minimal storage, fast startup, reliable background, no heavy UI libs.

## 4. Main (S26) responsibilities

- Full dashboard, call management, dialer, call history, SMS, contacts.
- Incoming/outgoing/active call interfaces.
- Audio route selection; S26 internal mic/speaker management.
- Wi-Fi/Bluetooth controls; connection monitoring; remote J2 management.
- Advanced settings; audio and connection diagnostics; logging center; AI diagnostic reports.
- Setup wizard; Persian documentation.

## 5. Shared protocol

Separate channels/queues for control events and audio streaming. Audio packets must not block call notifications or connection management.

Components:
1. Device discovery.
2. Device identification.
3. Authentication (pairing).
4. Session management.
5. Connection monitoring (heartbeat).
6. Call event synchronization.
7. SMS synchronization.
8. Audio transport (UDP).
9. Diagnostic event transport.
10. Error management.

Features: secure pairing, identity verification, session auth, heartbeat, auto-reconnect, recovery, version negotiation, duplicate-session prevention, message ack, event ordering, recovery after network interruption.

Protocol version field in every message. Backward-compatible where possible.

## 6. Connection state machine

States: DISCONNECTED, DISCOVERING, CONNECTING, AUTHENTICATING, CONNECTED, DEGRADED, RECONNECTING, SWITCHING_TRANSPORT, ERROR.

Implement heartbeat, timeout, half-open detection, auto recovery, session preservation, duplicate prevention, interface monitoring, quality monitoring, backoff, resource cleanup.

Transport priorities: 1 Wi-Fi, 2 Mobile hotspot, 3 Bluetooth. Prefer Wi-Fi/hotspot for audio. Do not interrupt active call on transport switch; if seamless switching impossible, implement safest recovery and document limitation.

## 7. Audio architecture

Uplink: S26 internal mic -> audio processing -> encoding -> transport -> J2 audio input -> cellular uplink.
Downlink: J2 cellular audio output -> capture -> encoding -> transport -> S26 decode -> S26 internal speaker.

Processing: AEC, NS, AGC, jitter buffer, PLC, adaptive bitrate, sync, clipping detection. Lightweight on J2, advanced on S26.

Feasibility on J2 root must be verified; document exact limitations if impossible.

## 8. Migration plan (incremental)

Phase 1: audit (done) + backup (done).
Phase 2: feasibility study (audio + connection) - document.
Phase 3: J2/S26 architecture separation - create two app modules reusing shared protocol.
Phase 4: shared protocol extraction.
Phase 5: connection stability + call lifecycle.
Phase 6: J2 cellular audio feasibility + implementation.
Phase 7: S26 mic/speaker integration.
Phase 8: real audio diagnostics + feature replacement.
Phase 9: remove ineffective/unnecessary features.
Phase 10: UI redesign.
Phase 11: connection guide + Persian docs.
Phase 12: automated tests + real-device verification.
Phase 13: APK generation + GitHub release.

## 9. Constraints

- J2: API 22, root via SuperSU, no modern APIs. Keep minSdk 21.
- Do not claim unverified audio capabilities.
- Keep previous working release for rollback.