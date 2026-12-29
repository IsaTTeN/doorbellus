# Publishing on Google Play

How DoorBellus goes to Google Play: what is ready, what is left, and the steps in
Play Console. On Google Play since 2026-12-29 (version 1.0.2):
https://play.google.com/store/apps/details?id=io.github.isatten.doorbellus

## Ready

| Item | State |
|---|---|
| Application id | `io.github.isatten.doorbellus`, permanent |
| Target SDK | 37 (Play asks for the latest year's level) |
| Native code | arm64 only; `libpjsua2.so` and `libc++_shared.so` aligned to 16 KB pages, as Play requires |
| Video codec | The phone's own decoder (MediaCodec); no OpenH264 or FFmpeg in the app |
| Release build | `./gradlew bundleRelease` makes a signed `.aab` (upload key, see below); R8 and resource shrinking on |
| Release lint | `./gradlew :app:lintRelease`: 0 errors |
| Languages | English (base) and Spanish; every language goes into every install (`bundle.language.enableSplit = false`), since the language can be chosen in Settings |
| Privacy policy | [PRIVACY.md](../PRIVACY.md), linked in Settings → About |
| Name, icon | No third-party brands. Store icon: `design/DoorBellus/icono/play-store-512.png` |
| Ads, accounts, tracking | None |

## Checklist for the first release

- [x] **Version 1.0.1** (`versionCode` 11) and the CHANGELOG entry, in the release PR.
      1.0.0 (`versionCode` 10) could not register the reviewers' public SIP accounts.
- [ ] **Try the release build on a phone:** install the `.apk` from
      `./gradlew assembleRelease` (it installs next to the debug build), restore a
      backup and take a doorbell call. R8 only runs in release builds.
      Uninstall it afterwards: with the same SIP account, two installs register
      twice and the PBX may keep only one of them.
- [x] **Store icon and feature graphic** in `design/DoorBellus/play/` (step 4).
- [x] **Phone screenshots** in English, `design/DoorBellus/play/screenshots/en/` (step 4).
- [ ] **Demo video** of the background service (step 6), on an unlisted YouTube link.
- [x] **A test SIP account for reviewers** (step 5): two accounts on a public SIP
      provider, kept by the owner (never in the repository).
- [x] **Closed test, 12 testers for 14 days:** our account is a personal one created
      in 2026, so the rule applied (step 1). Done; production access applied for on
      2026-12-28.
- [x] **Version 1.0.2** (`versionCode` 12), the first in production: everything since
      1.0.1 (call transfer, calling the doorbell, Call again, the service notification
      fixes). Production access was granted, and 1.0.2 went from the closed test to
      production on 2026-12-29, to all countries, full rollout.
- [x] Stored passwords, door codes and token encrypted with an Android Keystore key [#105].

## Signing

- **Upload key:** `~/keystores/doorbellus/doorbellus-upload.jks` (alias
  `doorbellus-upload`; on Windows `C:\Users\<user>\keystores\doorbellus\`), read
  through `keystore.properties` at the repository root, whose `storeFile` takes the
  full path (on Windows with forward slashes: `C:/Users/...`). Neither is ever
  committed (`.gitignore` covers `keystore.properties*` and `*.jks`). Keep a copy of
  both somewhere safe outside this PC.
- **App signing key:** Play App Signing keeps it; Google signs what users install.
  If the upload key is ever lost, Play Console can reset it; the app signing key
  never changes.
- The shared `app/debug.keystore` only signs test builds; Play rejects it.

## Step by step in Play Console

### 1. Developer account

- Use the existing Play developer account.
- **Personal accounts created after 13 November 2023** must run a **closed test
  with at least 12 testers for 14 days in a row** before they may publish to
  production. Organization accounts are exempt. The account's type and creation date
  are in Play Console's account details. If it applies, start the closed test (step 8)
  as early as possible.

### 2. Create the app

*Home → Create app*: name **DoorBellus**, default language **English (United
States)**, **App**, **Free**. Accept the declarations.

### 3. App content (*Policy → App content*)

- **Privacy policy:** `https://github.com/IsaTTeN/doorbellus/blob/main/PRIVACY.md`
- **Ads:** no ads.
- **App access:** see step 5.
- **Content rating:** questionnaire, category *Utility, productivity,
  communication or other*. No violence, sexual content, gambling or drugs. Users can
  talk to each other: **yes** (voice and video with the doorbell). Expected rating:
  everyone / PEGI 3.
- **Target audience:** **18 and over** only. The app is for homeowners; choosing
  younger ages brings the Families policy.
- **News app:** no. **Government app:** no. **Financial features:** none.
  **Health:** none.
- **Data safety:** see step 7.
- **Foreground service, full-screen intent, battery optimization:** see step 6.

### 4. Store listing (*Grow → Store presence → Main store listing*)

In English, with a Spanish (es-ES) translation:

- **App name:** DoorBellus (30 characters at most).
- **Short description** (80 at most), for example: *See who is at your door before
  you answer: a SIP client for video doorbells.*
- **Full description** (4000 at most): from the README's *What works today*. No
  third-party brands in the listing; say "SIP video doorbells" and "your own PBX,
  such as Asterisk". (Asterisk is a free software project, not a doorbell brand;
  leave it out if in doubt.)
- **App icon:** `design/DoorBellus/play/icon-512.png` (512×512, 32-bit PNG as Play
  asks; same picture as `icono/play-store-512.png`).
- **Feature graphic:** `design/DoorBellus/play/feature-graphic-1024x500.png`
  (1024×500, 24-bit PNG without transparency).
- **Phone screenshots:** 2 to 8, each side between 320 and 3840 px and the long side
  at most twice the short one. A raw screenshot of a tall phone (1080×2354) is
  longer than that: fit it on a 1080×1920 (9:16) canvas, also the size that gets
  the best placement. Ready in `design/DoorBellus/play/screenshots/en/`, in order:
  home, incoming call, answered call, call history, Watch live, Settings. Taken on a
  real phone with example names; the camera pictures were replaced with free (CC0)
  garden photos, credited in `design/DoorBellus/LEEME.txt`, and the status and
  navigation bars cropped out.
- **Category:** *Communication*. **Contact email:** info@wadomo.com.

### 5. App access

The app has no login, but nothing works without a SIP server. Give reviewers what
they need, as was done for Wadophone:

- Choose *All or some functionality is restricted* and add instructions:
  1. A test SIP account on a public SIP provider (server, user, password), for
     *Settings → SIP account*.
  2. How to make it ring: call that account from a second test account with any SIP
     app.
  3. A note that the camera video before answering needs an RTSP camera on the
     user's network, and a link to the demo video (step 6).
- Check the credentials just before sending: a typo got Wadophone rejected once.
- Never put the team's own Asterisk, doorbell addresses or passwords here.

### 6. Declarations for permissions

**Foreground service** (*App content → Foreground service permissions*). The
manifest asks for `specialUse`, `phoneCall` and `microphone`. For each, the task and
a demo video (an unlisted YouTube link showing the app waiting in the background,
the doorbell ringing on the locked phone, answering and talking):

- **Special use:** the text already in the manifest
  (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`): it keeps a SIP registration with the user's
  own PBX on the home network, so the doorbell can ring the phone while the app is
  closed; the PBX has no push gateway to wake the app; it only runs while a SIP
  account is configured; Android 15+ does not let `phoneCall` services start at boot.
- **Phone call:** while a doorbell call rings or goes on, registered with Android's
  call system (Telecom).
- **Microphone:** after the user answers, so the visitor still hears them if the
  call screen goes to the background.

**Full-screen intent** (`USE_FULL_SCREEN_INTENT`): the app's core function is
incoming calls (a doorbell ringing), one of the uses Play allows.

**Ignore battery optimizations** (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`): lint
warns that Play restricts it. The allowed case that fits is real-time calls that
cannot use Firebase Cloud Messaging: the PBX is on the home network, has no push
gateway, and the app must keep its SIP registration to ring. If Play refuses it,
the fallback is to drop the permission and send the user to the system's battery
settings instead (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` needs no
permission).

### 7. Data safety

Decided: **no data collected or shared.**

- **Does the app collect or share user data?** No. The app sends nothing to its
  developers or to any third party: only to servers the user sets up (their SIP
  server, doorbells and cameras, and optionally their Home Assistant and log server).
  Google's form counts data "transmitted off the device" and does not name
  self-hosted servers; if a reviewer disagrees, declare *Audio* (voice), *Photos and
  videos* and *App info and performance → Diagnostics* (remote logs) as collected,
  not shared, optional where they are (recordings, remote logs), and not encrypted
  in transit (SIP and RTSP on the home network).
- **Data deletion:** no account; everything is deleted by uninstalling the app.

### 8. Testing tracks and release

1. *Test and release → Testing → Internal testing*: create a release, upload
   `app/build/outputs/bundle/release/app-release.aab` (from `./gradlew bundleRelease`),
   add the team's emails as testers, roll out. It reaches testers within minutes
   and needs no review. Install from the opt-in link and take a real doorbell call.
2. If the 12-tester rule applies (step 1): *Closed testing*, at least 12 testers
   opted in for 14 days in a row, then *Apply for production* from the dashboard.
3. *Production*: promote the tested release, countries (all, or the EU first). The
   first one went out to everyone at once (there were no users yet); later ones go
   out in a **staged rollout**, 20 % first. Review takes from a few hours to days.
4. Tag the published commit (`v1.0.2`) and make a GitHub Release.

## Every later release

1. A release PR: `versionCode` + 1 (it must always grow) and `versionName`, the
   CHANGELOG section dated, and the "What's new" texts in the PR description
   (500 characters at most each).
2. After merging: `./gradlew clean testDebugUnitTest :app:lintRelease bundleRelease`,
   on a machine with the upload key. `apksigner verify --print-certs` (or
   `keytool -printcert -jarfile` on the `.aab`) must show the upload key's SHA-256
   that Play Console lists under *App integrity → Upload key*.
3. Play Console, closed test: *Create release*, upload the `.aab`, paste the notes as
   `<en-US>…</en-US>` and `<es-ES>…</es-ES>`, send for review. Install it from Play
   and take a doorbell call. (Play warns that native debug symbols are missing: the
   PJSIP libraries are built without them; it does not block anything.)
4. Production: *Create release → Add from library*, the same version, same notes,
   **staged rollout** at 20 %; raise it to 100 % after a few days without crashes in
   *Android vitals*.
5. GitHub: tag `vX.Y.Z` on the merged release commit and make a Release with the
   CHANGELOG section and the APK from `./gradlew assembleRelease`, renamed
   `doorbellus-X.Y.Z.apk`, with the note that it cannot update the Play install (or
   the other way round) because Google signs the Play one.
