# ATV Remote

A fast, friendly Android app that turns your phone into a full remote control
for your **Android TV box / Android TV dongle** — D-pad navigation, a
precision trackpad (with mouse-pointer mode), a full typing keyboard with
voice input, media transport controls, and one-tap app launching.

![Modes](docs/modes.svg)

> **Try the interactive preview:** open `web-preview/index.html` through any
> static web server (for example `python3 -m http.server 8000` inside that
> folder, then visit http://localhost:8000). It's a working mock of the exact
> same UI — the phone on the page drives a mock TV.

---

## Features

- **D-Pad mode** — big directional pad with a glowing OK button, hold-to-repeat
  on all directions, plus Back / Home / Recents / Menu, channel up/down,
  Info and Search.
- **Trackpad mode** — relative pointing surface with speed-sensitive
  acceleration. Drag to move/scroll, tap to click, hold to long-press, then
  drag to move things; explicit Tap / Right-click / Long-press buttons and a
  speed slider included. The on-pad dot shows exactly where a tap will land
  on the TV (the app asks the TV for its real resolution).
- **Mouse-pointer mode** (optional, experimental) — sends emulated mouse
  motion events for boxes that display a real pointer.
- **Keyboard mode** — full QWERTY + symbols layer, batched text typing,
  hold-to-repeat backspace that edits the pending buffer first, arrow keys,
  and **voice typing** through your phone's speech recognition. A setting
  switches typing to per-key keyevents for apps that ignore injected text.
- **Quick-launch apps** — YouTube TV, Netflix, Disney+, Prime Video, Spotify,
  Kodi, Plex, Twitch, Settings… each verified against the TV before launch,
  plus custom apps by package name, and a **TV screen capture** preview
  (`screencap`) that shows what the box is currently displaying.
- **Always-reachable transport bar** — play/pause, previous/next, volume
  up/down (hold to repeat) and mute, visible in every mode.
- **Reliable connection** — a pure-Kotlin ADB-over-network client with RSA
  pairing, ordered command delivery over a persistent shell, coalesced mouse
  moves (no lag buildup), automatic reconnection with exponential backoff,
  saved TVs, Wi-Fi discovery (mDNS `_adb._tcp`), and optional Wake-on-LAN.
- **Smooth & tactile** — spring press animations, haptic ticks (configurable),
  keep-screen-on while controlling, edge-to-edge layout, full dark UI in
  portrait.

---

## How it talks to the TV

Android TV boxes with **network debugging (ADB over Wi-Fi/TCP)** enabled
accept remote commands on port 5555. This app implements the ADB wire
protocol directly — no PC, no extra server, nothing to install on the TV:

1. TCP connect → `CNXN` handshake
2. RSA auth (`SHA1withRSA` signature + public-key pairing; the box shows the
   familiar "Allow debugging?" prompt **once**)
3. Commands are sent as `input keyevent …`, `input tap …`,
   `input text …` etc. through a long-lived ADB shell stream, falling back
   to one-shot exec streams if needed.

Android 11+ boxes usually don't expose plain port 5555 — instead they offer
**Wireless debugging**: a TLS 1.3 connection on a random-looking port,
authorized by a certificate you pair with a 6-digit code. The app implements
that protocol too (SPAKE2 pairing + mutual TLS, the same one AOSP's `adb`
uses), so either flavor of box works. On a wireless-debugging port the
handshake goes: `CNXN` → `STLS` → TLS → `CNXN` inside the encrypted tunnel.

### Enable network debugging on the box (one time)

1. **Settings → Device Preferences** (or *About*) → tap **Build** 7 times to
   unlock **Developer options**.
2. Enable **Network debugging** (NVIDIA Shield) or **ADB debugging**
   (Fire TV and most generic Amlogic/Rockchip boxes, Mi Box).
3. In the app, add the TV manually by IP (Settings → Network on the TV shows
   it, e.g. `192.168.1.50`, port `5555`), or use **Scan** to find it on Wi-Fi.
4. Press **Allow** on the pairing prompt shown on the TV. Done forever after
   (the key stays on the box unless you revoke it in Developer options).

Both phone and TV must be on the same LAN/Wi-Fi. If the box sleeps with its
network off, add its **MAC address** in the app and it will send a
Wake-on-LAN packet before connecting.

### Or: Wireless debugging with a pairing code (Android 11+)

1. On the TV: **Settings → Network → Wireless debugging** → turn it on, then
   tap **Pair with code**. The TV shows an **IP address**, a **pairing port**
   and a **6-digit code** (the code expires after a while — reopen this
   screen if it times out).
2. In the app's **Pair with code** card, enter that IP, pairing port and code
   and tap **Pair**. (Or **Scan**, then tap *Use for pairing* on the
   "Pairing" result to prefill IP/port.)
3. The app pairs, learns the TV's current connect port automatically, saves
   the TV as a *Wireless debugging* device and connects. No on-TV "Allow"
   prompt is involved — the code *is* the authorization.

The connect port changes whenever the TV's adbd restarts (reboot, toggling
wireless debugging), so the app re-discovers it over mDNS
(`_adb-tls-connect._tcp`) on every connect and falls back to the saved port.
If discovery is blocked on your router, add the TV manually with
*Wireless debugging* mode and the IP/port from the TV's Wireless debugging
screen.

---

## Build & run

Requirements: **Android Studio** (Hedgehog or newer) with JDK 17, or just the
command line with a JDK 17 + Android SDK.

```bash
git clone <this-repo> Atvremote
cd Atvremote

# Option A: open the folder in Android Studio and press Run.

# Option B: command line
./gradlew assembleDebug          # APK at app/build/outputs/apk/debug/
# optional: run the unit tests
./gradlew testDebugUnitTest
```

- The Gradle wrapper is included; the first build downloads Gradle 8.9 and
  the AndroidX/Compose dependencies (internet required once).
- Install the APK on any phone/tablet running **Android 8.0 (API 26)+**.
- No signing config is needed for debug builds.

### Project layout

```
app/src/main/java/com/atvremote/app/
├── MainActivity.kt          # entry point, toast overlay, keep-screen-on
├── adb/
│   ├── AdbPacket.kt         # ADB wire framing (pure JVM, unit-tested)
│   ├── AndroidKey.kt        # RSA pairing key + adbd public-key blob (tested)
│   ├── AdbConnection.kt     # handshake, auth (+STLS/TLS upgrade), streams
│   ├── Spake2.kt            # SPAKE2 PAKE over Edwards25519 (pure JVM, tested)
│   ├── SelfSignedCert.kt    # hand-built DER self-signed cert for TLS (tested)
│   ├── AdbTls.kt            # TLS 1.3 client certs + keying-material export
│   ├── Pairing.kt           # 6-digit code pairing (SPAKE2 + AES-GCM, tested)
│   └── TvClient.kt          # keyevents/text/tap/swipe/launch/capture + reconnect
├── data/
│   ├── KeyCodes.kt          # keycode map, shell quoting (tested)
│   └── DeviceStore.kt       # saved TVs, custom apps, settings (SharedPreferences)
├── net/
│   └── Discovery.kt         # mDNS (_adb / _adb-tls-connect / -pairing) + Wake-on-LAN
└── ui/
    ├── Theme.kt / Components.kt   # palette, pressable/haptic controls
    ├── RemoteHolder.kt            # single state holder wiring UI ↔ client
    ├── DeviceListScreen.kt        # add/scan/connect TVs, setup help
    ├── RemoteScreen.kt            # app bar, mode switch, transport, settings
    ├── DPadScreen.kt / TrackpadScreen.kt / KeyboardScreen.kt / AppsScreen.kt
web-preview/index.html       # interactive browser prototype of the same UI
```

### Tech choices

- **Kotlin + Jetpack Compose (Material 3)**, single activity, manual state
  navigation (no navigation library needed).
- **Zero third-party networking/security libraries** — ADB and RSA auth are
  implemented against the JDK/Android platform APIs only, which keeps the
  APK small and the behaviour auditable. The protocol/quote/key-blob logic
  is covered by plain JVM unit tests (`app/src/test`).
- Commands run on a single ordered executor; pointer moves are coalesced to
  the newest segment so the cursor never lags behind your finger.

---

## Troubleshooting

| Symptom | Fix |
| --- | --- |
| "Could not reach the TV" | Same Wi-Fi for phone and TV; TV awake; IP/port correct; Network debugging actually **on** (some boxes turn it off after reboot — it's in Developer options). |
| Pairing prompt never appears | The box accepted an earlier pairing from another PC/app; revoke saved keys in Developer options (*Revoke USB debugging authorizations*) and retry, pressing **Allow** on the TV. |
| Prompt appears but connection keeps failing | Make sure you press **Allow** (and optionally "always allow") on the TV within ~20 seconds, then reconnect. |
| Trackpad drags but taps miss | Let the app finish reading the TV resolution after connecting (it queries `wm size`); or check the dot position — taps land at the dot. |
| Mouse-pointer mode does nothing | Some boxes only accept touch injection. Switch back to **Trackpad** mode in the chip row or Settings. |
| Typed text doesn't appear in an app | Enable **Keyboard as key events** in remote settings (some apps' fields ignore `input text`). Voice typing is a good alternative. |
| App tile says "isn't installed" | The package name differs on your box. Tap **+** in the Apps tab and add the exact package (find it with `pm list packages` over ADB). Prime Video on some boxes is `com.amazon.amazonvideo` instead of `com.amazon.amazonvideoLetv`. |
| Screen capture is black/failed | Some boxes block `screencap` for secure surfaces; the remote controls still work normally. |
| Discovery finds nothing | mDNS is sometimes blocked by router "AP isolation" — add the TV manually by IP. On Android 13+ allow the Nearby Wi-Fi permission prompt. |
| "doesn't speak plain ADB" / TLS-ish first bytes | You used the **Wireless debugging** port with plain-ADB settings. Either use port **5555** (Network debugging), or pair with the 6-digit code and choose **Wireless debugging**. |
| Wireless pairing says "wrong code" | Codes expire quickly and are single-use. Reopen *Pair with code* on the TV and enter the fresh code (and its current pairing port) right away. |
| Wireless TV keeps failing after a reboot | Its connect port changed. The app re-discovers it automatically; if your router blocks mDNS, update the port from the TV's Wireless debugging screen (Add manually → Wireless debugging). |
| Pairing fails on an older phone | Wireless pairing needs Android 9+ (TLS export) and TLS 1.3 (Android 10+ in practice). Plain Network debugging on port 5555 works on any supported phone. |

---

## Notes & limitations

- This controls **Android TV / Google TV / Fire TV (with ADB debugging)**
  style boxes. Samsung Tizen / LG webOS TVs use different protocols and are
  not supported.
- Power button sends `KEYCODE_POWER`. Many boxes wake on any key; fully
  turning off may require a long-press on the physical remote — the app
  tells you when it sends Power.
- Wireless debugging (TLS) requires the *phone* to support TLS 1.3
  (Android 10+) for the encrypted connection and Android 9+ for pairing;
  plain port-5555 debugging works regardless.
- Release builds currently ship with minification disabled (see
  `app/build.gradle.kts`); `proguard-rules.pro` is ready when you flip it on.

## License

MIT — do what you like, attribution appreciated.
