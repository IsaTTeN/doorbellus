<h1 align="center">
  <img src="design/DoorBellus/logotipo/png/logotipo-horizontal-azul-noche-2x.png" alt="DoorBellus" width="320">
</h1>

<p align="center">A modern, minimal SIP client for video doorbells.</p>

DoorBellus does one thing well: when someone rings your door, your phone shows
the doorbell's live video **before you answer**, lets you talk to them and opens
the door with one button. No group chats, no conferences, no hundred-option settings
screens, just a doorbell.

And it keeps to itself: no account, no ads, no analytics, no tracking. It only talks
to the servers you set up yourself (your SIP server, your doorbells and cameras, and,
if you want, your Home Assistant and your log server), everything it keeps stays on
your phone, and its developers receive nothing from it.

<p align="center">
  <img src="design/DoorBellus/play/screenshots/en/02-ringing.png" alt="A call ringing, with the doorbell's video before answering" width="190">
  <img src="design/DoorBellus/play/screenshots/en/03-answered.png" alt="An answered call, with the button to open the door" width="190">
  <img src="design/DoorBellus/play/screenshots/en/01-home.png" alt="The home screen with two doorbells" width="190">
  <img src="design/DoorBellus/play/screenshots/en/04-history.png" alt="The call history, with the caller's photo" width="190">
</p>

> **Status:** Version 1.0.5, in daily use with a real doorbell on several phones. It is
> on [Google Play](https://play.google.com/store/apps/details?id=io.github.isatten.doorbellus)
> and [GitHub Releases](https://github.com/IsaTTeN/doorbellus/releases). See
> [CHANGELOG.md](CHANGELOG.md) and [docs/ROADMAP.md](docs/ROADMAP.md).

## What works today

**Calls**
- **Video before answering.** Many doorbells send no SIP video until the call
  is answered, so while it rings DoorBellus shows the doorbell camera over
  **RTSP** (about 1.3 s to the first picture on the sub stream).
- **Video after answering over SIP**, in sync with the audio: on answer the
  picture switches from RTSP to the call's own H.264 video (about 2 s, no black
  gap), decoded by the phone's hardware decoder.
- **Two-way audio** on the loudspeaker, using the phone's echo cancellation.
  Nothing from the phone's microphone is sent before you answer.
- **Door opening by DTMF**: hold the button to send the door code, with optional
  pauses (`1,2,3`: a comma waits 500 ms).
- **Rings with the app closed and the phone locked**, with a full-screen call
  screen. Works alongside ordinary phone calls, Bluetooth headsets and watches.
- **Always listening, and says so**: a quiet notification shows that the doorbell can
  reach the phone. Android 14 and newer let you swipe it away, but the app keeps
  listening and puts it back. If the app is closed with **Stop** in the shade's *Active
  apps* panel, within 10 minutes it starts listening again by itself, when battery
  optimization is off for it (the home screen asks for that). Otherwise a notification
  says it stopped listening; tap it to start again. After **Force stop** in Android's
  settings nothing can run until you open the app.
  On some brands (ColorOS, MIUI, One UI…) also allow the app to start by itself and to run
  in the background.
- **"Answered on another phone"**: when someone else in the house answers, the
  call screen and its video close on the other phones.
- **Call transfer** (off by default): pass an answered doorbell call to another
  phone in the house. The door waits on hold while you talk to that phone, then
  goes to it with its video and door code. Needs Asterisk to trust the
  transferring phone's identity: see [Requirements](#requirements).

**Doorbells**
- **Several doorbells** on one SIP line, each with its own camera and door code;
  DoorBellus tells which one is calling.
- **Live view** of any doorbell camera without a call, from a card per doorbell
  on the home screen with a recent picture of its camera, or a photo of your
  choice if you'd rather not show the outside. A status LED on each card tells
  whether its camera is online, and another one whether the SIP server is
  connected; both can be hidden in Settings.
- Optional **indoor camera** shown under the doorbell's video, and the **door's
  state** (open / closed) from a Home Assistant sensor.

**History and recordings**
- **Call history** with a photo of who rang, the time and the result (answered,
  answered elsewhere, missed). A **missed call leaves a notification** with the photo;
  tap it to see the call.
- **Recording of answered calls** (off by default): both voices, and optionally
  the video, in one MP4. Saved to `Download/DoorBellus`, inside the app or a
  folder you choose, deleted after a number of days or past a space limit, and
  ready to play or share.
- **Recording of missed calls** (off by default): while the doorbell rings, the
  phone records its camera over RTSP, picture and sound, and keeps it with the call
  only if nobody answers. It records with the phone locked or in a pocket.

**Settings**
- **Encrypted backup** of every setting to `Download/DoorBellus`, protected by a
  password you choose, to move to another phone or restore after reinstalling.

**Network**
- **Works through NAT and VPN** (tested from abroad over WireGuard).
- **Warns when the doorbell cannot ring here**: a notification after 15 minutes
  without the SIP server (adjustable, or off), gone once it connects again.

## Planned

- Door opening by HTTP request to the doorbell or by an action on the PBX.
- Recording the ringing part of answered calls (RTSP), before the call itself.
- Later: H.265 video, push notifications through a small home gateway, iPhone.

## Requirements

- A SIP server on your network (developed with **Asterisk**, PJSIP channel; see
  [a basic Asterisk setup](docs/ASTERISK-SETUP.md)) with
  one extension for DoorBellus. To get video after answering, the extension
  needs `allow=ulaw` and `allow=h264`, and `direct_media=no` so Asterisk relays
  the media.
- One contact per phone in the extension's AOR, so a new registration replaces
  the previous one:

  ```ini
  [7001] ; the phone's AOR in pjsip.conf
  type=aor
  max_contacts=1
  remove_existing=yes
  ```

  When the phone moves between Wi-Fi and mobile data (with the VPN), it
  registers again from a new address. If Asterisk also keeps the old address,
  `Dial(PJSIP/7001)` may ring that one, which no longer reaches the phone, and
  the doorbell call is lost (#30).
- **For call transfer**, Asterisk must trust the identity the transferring phone sends
  (the door station's), so the phone the call goes to rings as the doorbell: its live
  view while ringing, its photo in the history, its door code, and its video once the
  transfer completes. Without it, that phone rings as a call from the phone
  transferring, with no live view, photo or door code. Only the phones that transfer
  need it, not the ones that only receive transfers. On each such phone's endpoint:

  ```ini
  [7001] ; the phone's endpoint in pjsip.conf
  type=endpoint
  trust_id_inbound=yes
  ```

  This lets that phone show any number to the other extensions; keep it to the
  house's own phones.
- For the preview while ringing, the doorbell's RTSP address and a user that
  can view it. A doorbell on Wi-Fi is better read through one restream, such as
  Frigate's go2rtc, so that it doesn't send a stream to each phone
  ([how](docs/DOORBELL-DAHUA.md#on-wi-fi-share-its-camera-through-one-restream-recommended)).
- Android 9 or newer, 64-bit ARM (`arm64-v8a`).
- Outside home, a VPN to your network: DoorBellus is designed for a SIP server
  that is **not** exposed to the internet.

## Tested hardware

| Doorbell | Firmware | Status |
|---|---|---|
| Dahua VTO2311R-WP | V4.810 (2025-09-19) | primary target, working; [setup](docs/DOORBELL-DAHUA.md#setting-up-the-door-station-for-doorbellus) |

| Indoor camera | Status |
|---|---|
| Reolink, RTSP sub stream | working; its sound (AAC-LATM) doesn't play, the picture goes on without it |

| Phone | Processor | Android | Status |
|---|---|---|---|
| Google Pixel 10 Pro XL | Google Tensor G5 | 17 | working |
| Google Pixel 9 Pro XL | Google Tensor G4 | 17 | working |
| Google Pixel 9 Pro | Google Tensor G4 | 17 | working |
| Google Pixel 9 | Google Tensor G4 | 17 | working |
| OPPO CPH2791 | MediaTek Dimensity 9500 | 17 | working |
| Samsung Galaxy S21 5G (SM-G991B) | Samsung Exynos 2100 | 15 | working |

Measured behaviour of this doorbell (SIP, RTSP, snapshots, timings) is in
[docs/DOORBELL-DAHUA.md](docs/DOORBELL-DAHUA.md).

A Reolink as indoor camera: set its sub stream's I-frame interval to 1x, or its
picture can take several seconds to show.

DoorBellus is an independent project and is not affiliated with or endorsed by
any doorbell manufacturer.

## Building

Kotlin + Jetpack Compose, Gradle wrapper included. With JDK 17 and the Android
SDK installed:

```bash
./gradlew assembleDebug
```

Unit tests (JVM, no phone needed) run on every pull request:

```bash
./gradlew testDebugUnitTest
```

The SIP engine is [PJSIP](https://www.pjsip.org/) (pjsua2), from its master branch at
a fixed commit (2.18-dev, see `third_party/pjsip/build-android.sh`), shipped
prebuilt in the `pjsip` module (`libpjsua2.so` and its Java bindings), so no NDK
is needed to build the app. Our fixes for the door station's video (larger incoming
key frames, hardware video decoding) are now part of PJSIP itself. To rebuild it
from source on Linux (NDK r30 and SWIG), or with the "PJSIP build" workflow on
GitHub Actions:

```bash
third_party/pjsip/build-android.sh
```

Release builds are signed only if a `keystore.properties` file exists in the
project root; it is never committed.

## Documentation

- [Architecture and technical decisions](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Changelog](CHANGELOG.md)
- [Debug logs to a home server](docs/REMOTE-LOGS.md)
- [A basic Asterisk for DoorBellus](docs/ASTERISK-SETUP.md)
- [Doorbell notes: Dahua VTO](docs/DOORBELL-DAHUA.md)
- [How we work (contributing)](CONTRIBUTING.md)
- [Privacy policy](PRIVACY.md)
- [Publishing on Google Play](docs/PLAY-RELEASE.md)

## License

GNU General Public License v3.0, see [LICENSE](LICENSE).
