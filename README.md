# Helianthus

Android companion for the **2025 KTM 250 Duke** Gen 3 5-inch TFT. Talks to the dash
directly over its encrypted Bluetooth LE link: turn-by-turn from Google Maps, message
and call banners, an idle card, and the handlebar buttons. No server; everything runs
on the phone.

The dash protocol code is ported from [KTM-Nav-GEN3](https://github.com/Pavanayi1/KTM-Nav-GEN3)
(MIT, see `app/src/main/assets/licenses/KTM-Nav-GEN3.txt`).

```
Google Maps guidance ─┐
messages, calls ──────┼─► DashNotificationListener ─► DashService ─► DashLink (BLE) ─► TFT
                      │                                   ▲
handlebar buttons ◄───┴───────────────────────────────────┘ media keys, answer / decline
```

## What's here

| Part | File |
| --- | --- |
| Dash crypto and payloads (ported) | `ble/BccuCrypto.kt`, `ble/BccuProtocol.kt` |
| Handshake state machine | `ble/BccuSession.kt` |
| Centre-panel frame, sends only changed slots | `ble/DashFrame.kt` |
| GATT link: scan, connect, handshake, write queue, reconnect | `ble/DashLink.kt` |
| Maps notification to frame (distance, road, arrow, ETA) | `nav/NavParse.kt` |
| Foreground service: guidance, idle card, banners, buttons | `DashService.kt` |
| Notification reader | `DashNotificationListener.kt` |
| Place search, Google first, silent Geoapify fallback | `search/PlaceSearch.kt` |
| Hand-off to Google Maps (two-wheeler) or OsmAnd | `search/Navigate.kt` |
| Idle text logic | `DashText.kt`, `DashRepo.kt` |

## Search keys

Put these in `local.properties` (gitignored). Either can be blank; a missing key just
skips that provider.

```
GOOGLE_PLACES_KEY=...   # Places API (New). Restrict it to package dev.ktmdash + your signing SHA-1.
GEOAPIFY_KEY=...        # Free tier, 3,000 calls a day, no card.
```

## Build and test

```bash
./gradlew testDebugUnitTest assembleDebug lintDebug
```

Unit tests cover the handshake against a simulated dash, frame diffing, Maps
notification parsing and the search fallback. The BLE link itself needs the bike or the emulator below.

## Testing without the bike

`swift tools/dash-emulator.swift` turns a Mac into a Gen 3 dash over real Bluetooth: it advertises
as `KTM-EMU`, runs the dash side of the handshake and prints every slot the app writes. `--no-ack`
reproduces the field fault where the dash never acknowledges writes; `--forget` makes it pair afresh;
`--check` self-tests the crypto. macOS asks once to allow Bluetooth for Terminal.

## Releases

Every push to `main` runs the tests, builds a signed APK and replaces the `android-latest`
release: open `releases/download/android-latest/helianthus.apk` on the phone (signed in to
GitHub, the repo is private) and install over the old one.

Repo secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD` (signing, required),
`GOOGLE_PLACES_KEY`, `GEOAPIFY_KEY` (search, optional). The signing key lives outside the repo
at `~/.android/helianthus-release.p12`; keep a backup, since a lost key means uninstalling to update.

## On the phone

1. Install, open, grant Bluetooth (nearby devices) and notification access.
2. Ignition on, phone near the bike: the app finds the dash (name starts `KTM`),
   pairs once, and reconnects silently after that.
3. Start navigation from the app or straight from Google Maps; guidance appears on the dash.
