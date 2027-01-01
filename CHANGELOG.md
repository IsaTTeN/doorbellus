# Changelog

Notable changes to DoorBellus. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/); numbers in brackets are
pull requests or issues on GitHub.

## [Unreleased]

### Added
- **Picture shape**, per doorbell: *Automatic*, *16:9* or *4:3*. Automatic asks the
  camera's main stream (RTSP DESCRIBE): its pixel shape when it sends one, else its size
  when it is clearly 16:9 (1280x720, 1920x1080) or 4:3 (640x480); anything else (D1, CIF,
  WVGA, often a squeezed 16:9 scene) stays 16:9, as before. The picture is never
  stretched: on screen it takes that shape, and recordings (missed-call RTSP and answered
  SIP) keep it inside their 16:9 frame with black bars (#179).

## [1.0.5] - 2027-01-01

### Added
- **A doorbell on Wi-Fi, read through one restream** in
  [docs/DOORBELL-DAHUA.md](docs/DOORBELL-DAHUA.md): how to let the phones take its
  picture from Frigate's go2rtc, so the door station sends each stream once, whatever
  the number of phones (#192).

### Changed
- PJSIP, the SIP engine, now comes from its master branch at a fixed commit (2.18-dev,
  2026-12-31) instead of the 2.18 release with our patches: our two fixes for the door
  station's video (key frames cut at 100 packets, and decoding with the decoder Android
  prefers) are part of PJSIP now (pjsip/pjproject#5544, #5568), and it brings the
  security and stability fixes made since 2.18 (#186).

### Fixed
- The door station's SIP video froze for 2-4 s now and then, also in the recording:
  Android dropped parts of its key frames inside the phone, because PJSIP gave each
  media socket a 64 KB receive buffer, smaller than a key frame. It is 1 MB now (#191).
- The recording of a call lost its sound while the door station was on hold for a
  transfer: after a cancelled transfer, the rest of the voices played that many seconds
  before the picture (#188).

## [1.0.4] - 2027-01-01

### Added
- **Warning when the doorbell cannot ring here**: a notification once the phone has not
  reached the SIP server for 15 minutes (Settings → SIP account → "Warn when
  disconnected": never, 5, 15, 30 or 60 minutes). It says since when, comes once each
  time the connection is lost, and goes by itself when it is back. Before, only the
  silent service notification and the home screen's LED showed it.
- **Dahua door station setup** in [docs/DOORBELL-DAHUA.md](docs/DOORBELL-DAHUA.md): every menu
  of the tested VTO2311R-WP, and the tested firmware (update it as soon as it is unboxed).

### Fixed
- With no network at all (airplane mode, out of coverage) the SIP LED stayed green and
  the service notification said "Waiting for the doorbell": PJSIP keeps its
  registration until it expires, whatever the network. The app now marks it failed
  ("No network") as soon as Android has no network left, and registers again when one
  comes back.

## [1.0.3] - 2026-12-31

### Added
- **Missed-call notification** with a photo of who rang [#175]: a doorbell call nobody
  answered now leaves a notification with the doorbell's name, the time and the caller's
  photo; tapping it opens that call in the history. On the lock screen it shows only the
  name, not the picture. It has a channel of its own ("Missed calls"), to silence apart.
  Calls answered on another phone or declined here leave none, and opening the history
  clears them.
- **Recording of missed calls** [#175]: in Settings → History and recording, "Record
  missed calls" (off by default). While the doorbell rings, the phone records its camera
  over RTSP, picture and sound, with no screen, so also locked or in a pocket, and keeps
  it with the call in the history only if nobody answers; a call answered here or on
  another phone, or declined, keeps nothing. It uses the same folder, days and space as
  the call recordings. The sub stream's squeezed picture comes out in its real 16:9
  shape; a camera whose sound never comes is recorded without it.

### Fixed
- A doorbell call answered on another phone was saved as missed: the app looked for the
  PBX's "Call completed elsewhere" in the wrong place. It now reads the `Reason` header
  of the CANCEL the PBX sends (`SIP;cause=200`, RFC 3326), so the history says
  "answered on another phone" and no missed-call notification appears [#176].

## [1.0.2] - 2026-12-28

### Added
- **Test connection** for the log server in Settings → Debug logs [#167]: it sends one
  test line and says whether it reached the server, nothing answered at that address
  and port, or the server answered with an error. A mistyped port no longer goes
  unnoticed while the logs pile up on the phone.
- Transfer an answered doorbell call to another phone in the house [#119]. Turn it on
  in Settings → Call transfer (off by default) and save the house extensions, a name and
  an extension each; the call screen then shows **Transfer**. The door waits on hold while the phone calls the
  extension. Once it answers, **Complete** passes the door to it; if nobody answers, or
  on **Cancel**, the door comes back. Only saved extensions are ever dialled. The call
  history shows "Transferred to …".
  The other phone rings as the doorbell that called, when Asterisk trusts the
  transferring phone's identity (`trust_id_inbound=yes`, see the README): it shows that
  doorbell's live view while it rings, keeps its photo, and once the transfer completes
  gets the door's video and can open its door (before that, its door code would only
  reach the transferring phone). The transferring phone sends it no video of
  its own.
- Call a doorbell from its live view [#143], to talk to whoever is at the door and open
  it after a call dropped, was hung up by mistake or was missed. **Call** shows for a
  doorbell with its extension set (Settings → the doorbell → Doorbell extension). The door
  station answers by itself, and from then on it is a normal call: video, door code,
  recording and transfer. While it connects the screen says "Calling…" with **Cancel**;
  if the doorbell is busy, does not answer within 30 seconds or cannot be reached, the
  screen says so. The history shows it as "Called" or "Called, not connected". On by
  default: Settings → Call the doorbell turns it off.
- **Call again** [#143]. When a call is missed, drops or is hung up by the door station, or
  our own call to the doorbell does not get through, the call screen stays 15 seconds with
  the live picture, **Call again** and **Close**; it closes as before after a call you ended
  yourself. A call in the history can also be called back. Only for doorbells that can be
  called (Settings → Call the doorbell).

### Changed
- Settings → Call the doorbell has its own icon, the door station with a solid arrow into it,
  so it is no longer mistaken for Call transfer's.
- Settings opens on a short list, as Android's own: the doorbells, and a page for each
  subject with what it is set to. The title and Back stay at the top, a tap anywhere on
  a switch's row turns it, and choices open in a dialog.

### Fixed
- Swiping away the "Waiting for the doorbell" notification (Android 14 and newer allow it)
  only hid it; the app kept listening. It now comes back at once, so the phone always shows
  that the doorbell can ring [#164]. If the app is closed with **Stop** in the shade's
  *Active apps* panel, within 10 minutes it starts listening again by itself when battery
  optimization is off for it; otherwise a notification says it stopped listening, and
  tapping it starts it again. The log now says why the previous run of the app ended.
- The home screen fits in landscape [#160]: the doorbells' cards go beside the rest, as
  large as the height allows, so the buttons, the "ready" text and the LEDs stay in view.
  When the screen is still too short (large text, several warnings) it scrolls.
- With animations turned off in Android (Accessibility → Remove animations, or the
  developer options), a short tap on **Open door** sent the door code. It now has to be held
  1.5 seconds there too.
- Turning the phone while a settings backup was being made or restored closed its
  dialog and stopped it; it now goes on, with the password typed so far [#135].
- Typing fast in a password field could lose letters.
- Turning the phone right after opening the door made the **Open door** button ready again
  sooner than the 4 seconds it rests, and restarted the video details' time [#135].
- Turning the phone or leaving the screen right after picking a doorbell's photo could
  leave the old one showing [#135].
- Restoring a backup while a doorbell's photo was still being saved could leave that photo
  instead of the backup's [#156].
- Android no longer keeps what is typed in the password fields with the saved state
  of the screen.
- With the phone in landscape, the video covered the call screen's title and did not fit
  the screen. The whole picture now shows, with the title and the buttons beside it [#153].

## [1.0.1] - 2026-12-13

The first version on Google Play.

### Fixed
- Accounts on public SIP providers, which name their real server in DNS SRV, never
  registered (408 Request Timeout). With a server name and no port, DoorBellus now
  looks the SRV record up and sends its requests there; an IP address or a port work as
  before [#131].
- Restoring a backup with a wrong password lost the setting changed just before; and
  closing the screen in the middle of a restore could leave the old home photos or the
  backup's language unapplied [#133].

## [1.0.0] - 2026-12-13

Prepared for Google Play and replaced by 1.0.1 before the review, which needed public
SIP accounts to register. Same features as 0.9.0, with the settings' secrets
encrypted, the logo on the home screen, a switch to turn the logs off and call audio
that follows the system.

### Added
- Settings → Debug logs: a **Write logs** switch, on by default. Off, the app writes
  none of its own log lines, PJSIP's or the video player's, and sending logs to a
  server is off too [#121].

### Changed
- Passwords, door codes and the Home Assistant token are stored encrypted with a key
  kept in Android's keystore; values stored in clear by older versions are encrypted
  at start [#105].
- The home screen shows the DoorBellus logo as its title, in the design's colours on
  the dark theme and in blues on the light one [#114].

### Fixed
- Mute and the audio output follow the system: unmuting in the app after a mute from
  a headset, watch or the system's call screen turns the microphone on at once, and
  the output button shows the output really in use, also with several Bluetooth
  devices [#109].
- Turning "Send logs to my server" off was logged as a failure [#125].

## [0.9.0] - 2026-12-12

First numbered version: every feature planned for the first Play release is in, and
tested on the team's phones with real doorbells. 1.0.0 will be the version
published on Google Play.

### Added

**Calls**
- Live video of the doorbell **before answering**, over RTSP: the doorbell sends no
  SIP video until the call is answered. About 1.3 s to the first picture.
- **SIP video after answering**, in sync with the audio. The picture switches from
  RTSP to the call's own H.264 video when its first frame is drawn (about 2 s, no
  black gap).
- Two-way audio on the loudspeaker with the phone's echo cancellation. The
  microphone is never sent before answering.
- Door opening by DTMF, with pauses (a comma waits 500 ms). Hold the button to send
  the door code, so a stray tap doesn't open the door [#36].
- "Answered on another phone": the call screen and its video close when someone else
  answers.
- Rings with the app closed and the phone locked: foreground service, full-screen
  call screen, and a notification with Answer / View / Decline while the phone is in
  use [#28, #29, #38]. Works with Android's call system (Telecom): ordinary calls at
  the same time, Bluetooth headsets and watches.
- The volume buttons silence the ringtone while the app is open [#48].
- Mute and loudspeaker/earpiece buttons once answered; headphones and Bluetooth are
  followed, and so is a mute from a headset, watch or Android's call screen [#91].
- Without the microphone permission the call screen says the visitor won't hear you
  [#86].

**Doorbells and live view**
- Several doorbells on one SIP line, each with its name, the extension it calls from
  (to tell which one is ringing), its camera and its door code. The doorbell set up
  before this was migrated automatically [#41, #45].
- Watch any doorbell live without a call [#46].
- The home screen shows a card per doorbell with a picture from its camera, taken
  when the screen shows and every minute while it stays open (black if the camera
  can't be reached), or a photo of the user's choice for privacy [#62]. The last
  picture shows at once when coming back, until the new one arrives [#68].
- A breathing LED on each card: green when the camera answers (an RTSP DESCRIBE with
  its password, every 10 seconds), red otherwise [#68].
- A breathing status LED on the home screen: green when connected to the SIP server,
  red otherwise [#62].
- An optional indoor camera per doorbell, shown under the doorbell's video once the
  call is answered and in the live view [#57].
- The door's state (open / closed) from a Home Assistant sensor, during the call and
  in the live view [#57].

**Call history and recordings**
- Call history: date, time, result (answered here, answered elsewhere, missed,
  declined) and a photo of the caller taken when it rings. Kept for a chosen number
  of days [#50].
- Recording of answered calls, both voices [#52], and optionally the SIP video in one
  MP4 [#53]. Off by default, with a notice about consent.
- Choose what to record (audio, or audio and video), where (inside the app by
  default [#85], `Download/DoorBellus`, or another folder), how many days to keep recordings and
  how much space they may take [#54].
- Play and share a recording from the call history [#54].
- Keep a call: a pinned call, with its photo and recording, stays through the history's
  and the recordings' cleanups and Delete all; kept recordings don't count towards the
  space limit [#83].

**Settings and app**
- Settings are stored as they are edited, without a Save button [#40].
- A switch to disconnect from the SIP server [#35].
- An eye button to show or hide passwords and the door code [#8].
- An Interface options section in Settings: the Answer icon of the call notification
  (moved there), switches to hide the SIP and camera LEDs [#70], and one to hide
  the View button of the ringing notification [#73].
- Video details under the doorbell's video, during calls and in Watch live: RTSP or
  SIP, format, resolution and time to the first image; can be turned off [#75].
- A choice of language for the app (the phone's, Spanish or English), on Android 13
  and later [#75]. Kept in backups; following the phone, the app is in Spanish if the
  phone's first language is Spanish and in English otherwise [#98].
- Back up every setting, passwords and the home photos included, to a file in
  `Download/DoorBellus` encrypted with a password of the user's choice (AES-256-GCM,
  PBKDF2), and restore it on another phone or after reinstalling [#63, #64].
- Check of the SIP server address, IPv6 included [#20], with help on using a domain
  name and port [#73].
- Debug logs can be sent to a log server on the home network [#33].
- An About section in Settings with the installed version, the licence and a link to
  the source code [#59], and a contact address [#75].
- A privacy policy, [PRIVACY.md](PRIVACY.md): the app collects nothing and talks only
  to the servers the user sets up [#94].
- JVM unit tests, run by CI on every pull request [#11].

### Changed

- Clearer labels: "SIP account" [#59, #79], "Record audio", "Record video" and
  "Call history" on the home screen [#59]. Clearer texts for the doorbell video and listen switches [#3].
- Removed the settings for the call buttons' colours [#44].
- The SIP video is decoded by the phone's **hardware decoder** (`c2.*`) instead of
  PJSIP's software one, which falls back to software if it fails [#56].
- Before the Play release [#85]: recordings stay in the app unless the user chooses
  another place (installs that already used Downloads keep it); a link to the privacy
  policy in About; a warning when the Home Assistant token would travel over plain
  HTTP; remote logs also hide the Home Assistant token and the indoor cameras'
  passwords, and send only what is logged after they are turned on.

### Fixed

- SIP video freezing on the Pixel: the software H.264 decoder couldn't keep up with
  720p at 33 fps. Fixed with the hardware decoder [#10, #56]. The PJSIP patch also
  fixes PJSIP's decoder fallback lookup, which looped over the encoder names, and
  reads the decoder's real output layout (I420 or NV12, padded planes). Reported
  upstream in pjsip/pjproject#5509.
- Large key frames from the doorbell were cut, freezing the video: PJSIP now keeps up
  to 512 packets per frame instead of 100, at any negotiated H.264 level [#15, #23].
- Recordings with video were out of sync (video about 3 s early) once shared through
  apps that re-encode them, such as Signal [#53].
- A recording could be saved with audio only when the video was still being written
  at hang-up [#53].
- Pending door code digits were sent after the call changed [#19].
- The ringtone stopped when the call screen was opened with View [#42].
- Hidden fields (passwords, door code) were readable by accessibility services
  [#9, #22].
- Registering again after returning to the app or changing network (it answered
  503).
- Reolink cameras: the camera LED stayed red (the check answered the password with a
  field the camera refuses); with Listen on, the picture stopped at its first image
  waiting for sound that never came, and now plays without it; the indoor camera
  could stay blank under the doorbell's video [#81].
- A camera with sparse key frames stayed several seconds behind live for the whole
  view: the picture now plays faster until it catches up [#81].
- The door's video froze after a network change during a call (Wi-Fi to mobile
  data): the renewed video is shown again and still recorded [#90].
- PJSIP video events are handled on PJSIP's thread, so a hang-up in the first
  seconds of video can't crash the app; the background service stops cleanly if
  Android refuses it [#86].
- Oversized or tampered backup files are turned down, and a restore writes the
  settings first [#87].

### Known issues

- Calls can be lost while the phone switches between Wi-Fi and mobile data [#30].
- After a lost video packet, the picture stops until the doorbell's next key frame
  (up to 2 s). It shows over mobile data and VPN only.
