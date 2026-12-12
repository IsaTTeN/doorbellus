# Privacy policy

DoorBellus is a SIP client for video doorbells. This policy says what the app
keeps, what it sends and to whom.

Last updated: 2026-12-12.

## In short

- **We collect nothing.** The app has no account, no ads, no analytics, no
  tracking and no crash reporting service. Its developers receive no data from it.
- **The app only talks to servers you set up yourself**: your SIP server, your
  doorbells and cameras, and, if you turn them on, your Home Assistant and your
  log server.
- **Everything the app keeps stays on your phone.** Uninstalling the app deletes
  it, except files you chose to save outside the app (see below).

## What the app keeps on your phone

- **Settings:** your SIP account (server, user, password), your doorbells
  (addresses, users, passwords, door codes), camera addresses and passwords, and,
  if set, the Home Assistant address and token and the log server address.
  They stay in the app's private storage. Android's cloud backup is turned off
  for this app, so they are not copied to Google.
- **Call history:** for each doorbell call, the doorbell's name, when it rang,
  whether it was answered and for how long, and a picture of the caller when the
  doorbell sends one. Calls older than the time chosen in Settings (90 days by
  default) are deleted, unless you marked them **Keep**.
- **Call recordings,** only if you turn recording on (off by default): the
  caller's voice and yours, and the picture if video recording is on. By default
  they stay inside the app. You can choose to save them to Downloads or another
  folder instead; there, other apps allowed to read your files can see them, and
  they are not deleted when the app is uninstalled. Recordings are deleted after
  the time and space limits you choose in Settings, unless the call is kept.
- **Home screen pictures:** the latest picture from each doorbell's or camera's
  snapshot address, refreshed every minute while the home screen is shown.
- **Backups,** only when you make one: a file in Downloads/DoorBellus with all
  the settings, passwords included, encrypted with a password you choose. Without
  that password it cannot be opened. It holds no call history and no recordings.

## What the app sends, and to whom

All of these go only to addresses you enter in Settings, usually on your home
network or through your VPN:

- **Your SIP server** (for example Asterisk): registration and the doorbell calls,
  with their audio and video, your voice when you answer, and the door code when
  you open the door.
- **Your doorbells and cameras:** requests for their video (RTSP) and pictures.
- **Your Home Assistant,** if set: requests to read the door sensor, with your
  token. Over a plain `http://` address the token travels
  unencrypted; Settings warns about it.
- **Your log server,** only if you turn on **Settings → Debug logs** (off by
  default): the app's debug logs. Passwords, door codes, tokens and credentials
  are removed on the phone before anything is sent. See
  [docs/REMOTE-LOGS.md](docs/REMOTE-LOGS.md) for exactly what is sent.

The links in **Settings → About** open in your browser; the app sends nothing
when you tap them.

## Permissions

- **Microphone:** so the person at the door can hear you, and to record calls if
  you turn recording on. Without it you can still see and hear the door.
- **Notifications and full-screen alerts:** to ring when someone calls, also with
  the phone locked.
- **Phone calls (own calls):** so Android treats a doorbell call like a phone call
  (headsets, cars, watches).
- **Network, foreground service, start at boot and battery optimization:** to
  stay registered and receive calls in the background.

The app does not ask for your location, contacts, camera or files.

## Recording other people

Recording a call records the visitor too. In some countries this needs the other
person's consent or a visible notice, and a camera that films a public place may
have its own rules. Recording is off by default; if you turn it on, you are
responsible for using it lawfully.

## Children

The app is not aimed at children and collects no data from anyone.

## Changes

Changes to this policy are published in this file, with a new date above.

## Contact

info@wadomo.com
