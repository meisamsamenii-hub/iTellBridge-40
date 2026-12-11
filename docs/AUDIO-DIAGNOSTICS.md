# Samen Pro — Audio Diagnostics

## 1. Architecture

Uplink: S26 internal mic -> audio processing -> encoding -> transport -> J2 audio input -> cellular uplink.
Downlink: J2 cellular audio output -> capture -> encoding -> transport -> S26 decode -> S26 internal speaker.

Transport: UDP 50005, 12-byte header (magic 0x534D4E39, seq, timestamp), PCM 16-bit mono 16kHz, 640 bytes/20ms.

## 2. J2 downlink capture methods (in order of preference)

1. Root app_process (RootAudioHelper) using AudioRecord with source VOICE_DOWNLINK/VOICE_CALL/VOICE_UPLINK.
2. ALSA tinycap on hw:0,2.
3. MIC fallback (not real downlink) — labeled honestly.

## 3. Uplink injection (J2)

- AudioTrack with USAGE_MEDIA plays S26 audio; mixer controls (Incall_Music, Voice Tx Mixer) set to 1 via tinymix; reapplied every 2500ms.
- If injection inactive, USAGE_VOICE_COMMUNICATION is used.

## 4. Processing

- AEC: software NLMS (EchoCanceller) + platform AcousticEchoCanceler.
- NS: VoiceNoiseGate + platform NoiseSuppressor.
- AGC: platform AutomaticGainControl.
- Jitter buffer: ArrayBlockingQueue(8), target 2-5 frames.
- PLC: none dedicated; lost packets counted.
- Clipping detection: not implemented (recommended).

## 5. Known limitations

- Root capture on J2 unverified.
- ALSA path hw:0,2 unverified.
- Mixer control names unverified.
- AEC effectiveness unmeasured.
- No WebRTC APM (native) due to NDK dependency cost.

## 6. Verification procedure

Run on J2 during a real cellular call: Audio Diagnostics tool -> test each AudioRecord source -> report peak/RMS. Real downlink confirmed only if peak > 0 on VOICE_DOWNLINK/VOICE_CALL/ALSA. Otherwise label fallback.