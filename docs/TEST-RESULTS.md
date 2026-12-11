# Samen Pro — Test Results

Status legend: Implemented / Build verified / Unit tested / Emulator tested / Real-device tested / Not verified / Unsupported.

No real-device tests performed in this environment (no J2/S26 access, no emulator).

## Mandatory tests

| ID | Test | Device | Status |
|---|---|---|---|
| T1 | Both APKs install correctly | J2 + S26 | Not verified |
| T2 | J2 connects to S26 over Wi-Fi | J2 + S26 | Not verified |
| T3 | J2 connects via hotspot | J2 + S26 | Not verified |
| T4 | J2 connects via Bluetooth | J2 + S26 | Not verified |
| T5 | Incoming cellular call does not terminate connection | J2 + S26 | Not verified |
| T6 | Outgoing cellular call does not terminate connection | J2 + S26 | Not verified |
| T7 | S26 answers call without freezing | S26 | Not verified |
| T8 | J2 answers call without freezing | J2 | Not verified |
| T9 | Ending call does not disconnect bridge | J2 + S26 | Not verified |
| T10 | Auto-reconnect works | J2 + S26 | Not verified |
| T11 | Screen lock does not interrupt connection | J2 + S26 | Not verified |
| T12 | App minimization does not interrupt connection | J2 + S26 | Not verified |
| T13 | Transport recovery works | J2 + S26 | Not verified |
| T14 | S26 mic -> cellular uplink works | J2 + S26 | Not verified |
| T15 | Cellular downlink -> S26 speaker works | J2 + S26 | Not verified |
| T16 | Full-duplex audio works | J2 + S26 | Not verified |
| T17 | Echo behavior measured | J2 + S26 | Not verified |
| T18 | Noise suppression measured if implemented | J2 + S26 | Not verified |
| T19 | Audio diagnostics detect failures | J2 + S26 | Not verified |
| T20 | Logs record failures | J2 + S26 | Not verified |
| T21 | AI diagnostic reports generated | S26 | Not verified |
| T22 | Every ON/OFF switch controls real function | S26 | Not verified |
| T23 | Light mode contrast | S26 | Not verified |
| T24 | Dark mode contrast | S26 | Not verified |
| T25 | J2 resource consumption measured | J2 | Not verified |

## Build verification

- 10.5.12 release build: SIGNED=yes, SHA-256 `207d6a6db892bb052048c0f6f105c9356f130925ab988184686ade610d6044ca`, versionCode 44.