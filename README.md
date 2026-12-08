# DoorBellus

A modern, minimal SIP client for video doorbells.

DoorBellus does one thing well: when someone rings your door, your phone shows
the doorbell's live video **before you answer**, lets you talk to them and opens
the door with one tap. No group chats, no conferences, no hundred-option settings
screens, just a doorbell.

> **Status:** Phase 1 (technical prototype) works on a real doorbell: ring with
> live preview, answer with two-way audio and 720p video, open the door. It rings
> with the app closed and the phone locked (foreground service). See
> [docs/ROADMAP.md](docs/ROADMAP.md).

## What works today

- **Video before answering.** Many doorbells send no SIP video until the call
  is answered, so while it rings DoorBellus shows the doorbell camera over
  **RTSP** (about 1.3 s to the first picture on the sub stream).
- **Video after answering over SIP**, in sync with the audio: on answer the
  picture switches from RTSP to the call's own H.264 video (about 2 s, no black
  gap).
- **Two-way audio** on the loudspeaker, using the phone's echo cancellation.
  Nothing from the phone's microphone is sent before you answer.
- **One-tap door opening by DTMF**, with optional pauses (`1,2,3`: a comma
  waits 500 ms).
- **"Answered on another phone"**: when someone else in the house answers, the
  call screen and its video close on the other phones.
- **Live view** of the doorbell camera without a call.
- **Works through NAT and VPN** (tested from abroad over WireGuard).

## Planned

- Receive calls with the app closed and the phone locked (foreground service,
  full-screen call screen).
- Call history with a snapshot of who rang.
- Recording of each call to a folder of your choice: the doorbell while it
  rings, and both voices with the video once answered.
- Door opening by HTTP request to the doorbell or by an action on the PBX.
- Several doorbells, H.265 video, push notifications through a small home
  gateway, iPhone.

## Requirements

- A SIP server on your network (developed with **Asterisk**, PJSIP channel) with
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
- For the preview while ringing, the doorbell's RTSP address and a user that
  can view it.
- Android 9 or newer, 64-bit ARM (`arm64-v8a`).
- Outside home, a VPN to your network: DoorBellus is designed for a SIP server
  that is **not** exposed to the internet.

## Tested hardware

| Doorbell | Firmware | Status |
|---|---|---|
| Dahua VTO2311R-WP | V4.810 | primary target, Phase 1 working |

Measured behaviour of this doorbell (SIP, RTSP, snapshots, timings) is in
[docs/DOORBELL-DAHUA.md](docs/DOORBELL-DAHUA.md).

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

The SIP engine is [PJSIP](https://www.pjsip.org/) 2.18 (pjsua2), shipped
prebuilt in the `pjsip` module (`libpjsua2.so` and its Java bindings), so no NDK
is needed to build the app. To rebuild it from source (NDK r30 and SWIG):

```bash
third_party/pjsip/build-android.sh
```

Release builds are signed only if a `keystore.properties` file exists in the
project root; it is never committed.

## Documentation

- [Architecture and technical decisions](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Doorbell notes: Dahua VTO](docs/DOORBELL-DAHUA.md)
- [How we work (contributing)](CONTRIBUTING.md)

## License

GNU General Public License v3.0, see [LICENSE](LICENSE).
