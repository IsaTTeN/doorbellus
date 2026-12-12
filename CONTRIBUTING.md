# How we work on DoorBellus

We are two people with the same doorbell. These rules keep us from stepping on
each other and keep `main` working.

**Language:** everything in the repository is written in **English**: issues,
pull requests, commit messages, branch names, code comments and docs.

## First time

1. Accept the GitHub invitation to the repository (it arrives by email).
2. Clone it: in GitHub Desktop, *File → Clone repository* and pick
   `IsaTTeN/doorbellus`.
3. To build you need JDK 17 and the Android SDK (easiest: install Android
   Studio). Then:
   ```bash
   ./gradlew assembleDebug
   ```
   The APK ends up in `app/build/outputs/apk/debug/app-debug.apk`. No NDK is
   needed: PJSIP is already built and committed.
4. On your Asterisk, create an extension for DoorBellus with `allow=ulaw`,
   `allow=h264` and `direct_media=no` (see the README).

## Every task

1. **Issue first.** Find or open an issue for the task (*Issues → New issue*,
   pick a template) and assign it to yourself, so we never do the same thing
   twice.
2. **Start from the latest code:** switch to `main` and get the changes
   (*Fetch origin* → *Pull origin* in GitHub Desktop).
3. **Create a branch** for the task (*Current branch → New branch*), named
   `<type>/<short-description>`, for example `feat/foreground-service` or
   `fix/bluetooth-audio` (types below).
4. Work and commit on that branch, with
   [Conventional Commits](#commit-messages-conventional-commits) messages.
   Before pushing, check the format and run the unit tests:
   `./gradlew ktlintCheck testDebugUnitTest` (see [Code style](#code-style)).
   If you change logic that can be tested without a phone, add or update a test in
   `app/src/test`.
5. **Push it** (*Publish branch*) and open a **pull request** to `main`
   (*Create Pull Request*). Give it a Conventional Commits title, and in the
   description write `Closes #<issue number>` plus how you tested it.
6. GitHub checks the format, runs the tests and builds it automatically. A
   red ✗ means the format is off, a test fails or it does not build: fix it
   first.
7. The other person reviews and tests it. The APK is in the pull request:
   *Checks → Build → Artifacts*.
8. Merge it on GitHub (*Squash and merge*) and delete the branch. The issue
   closes by itself.
9. Back in GitHub Desktop: switch to `main` and *Pull origin*.

Tips:
- Keep branches **short** (a few days). The longer a branch lives, the more
  conflicts.
- If GitHub says your branch is out of date, update it from `main`
  (*Branch → Update from main* in GitHub Desktop).
- To fix the issue number or text of a pull request after creating it: on the
  web, *··· → Edit* on the description.

## Code style

The code follows the Kotlin coding conventions, as Android Studio formats them.
The rules are in [`.editorconfig`](.editorconfig), which both Android Studio and
[ktlint](https://pinterest.github.io/ktlint/) read, so they format the same way.
Lines are at most 100 characters.

Set up Android Studio once, so it formats a file when you save it
(<kbd>Ctrl</kbd>+<kbd>S</kbd>):

1. *Settings → Editor → Code Style*: leave *Enable EditorConfig support* on
   (it is on by default).
2. *Settings → Tools → Actions on Save*: tick **Reformat code** (choose
   *Whole file*) and **Optimize imports**.

To format by hand: *Code → Reformat Code* (<kbd>Ctrl</kbd>+<kbd>Alt</kbd>+<kbd>L</kbd>)
and *Code → Optimize Imports* (<kbd>Ctrl</kbd>+<kbd>Alt</kbd>+<kbd>O</kbd>).

Android Studio does not do everything ktlint checks: it leaves lines longer than
100 characters as they are, and does not add the comma after the last entry of
an enum. So before pushing, run ktlint from the command line:
```bash
./gradlew ktlintFormat   # fixes what it can in the app's Kotlin code
./gradlew ktlintCheck    # only checks it, as GitHub does on every pull request
```
What `ktlintFormat` cannot fix by itself, such as a line that is still too
long, it reports with the file and line, to change by hand.

## Commit messages (Conventional Commits)

We follow [Conventional Commits 1.0](https://www.conventionalcommits.org/):

```
<type>(<optional scope>): <short summary in the imperative, lower case, no period>

<optional body: what and why, wrapped at ~72 characters>

<optional footer: Closes #12, BREAKING CHANGE: ...>
```

Types:

| Type | Use it for |
|---|---|
| `feat` | a new feature for the user |
| `fix` | a bug fix |
| `docs` | documentation only |
| `refactor` | code change that neither fixes a bug nor adds a feature |
| `perf` | faster or lighter, same behaviour |
| `test` | tests only |
| `build` | Gradle, dependencies, PJSIP build |
| `ci` | GitHub Actions |
| `chore` | anything else (cleanup, tooling) |

Scopes (optional, pick the part of the app): `sip`, `video`, `call`, `ui`,
`settings`, `door`, `pjsip`, `release`.

Examples:
```
feat(call): record calls to a user-chosen folder
fix(sip): re-register when returning to the app
docs(settings): explain RTSP user and the listen switch
build: update AGP to 9.2.2
```

**Pull request titles use the same format.** With *Squash and merge*, the
whole pull request becomes one commit on `main` whose message is the pull
request title, so the title is what stays in the history. Commits inside a
branch can be less tidy.

## Never commit

- Passwords, IPs, extensions or serial numbers from your home: they go in the
  app's Settings on your phone, not in the code, nor in issues or logs you
  paste (edit them out first).
- The Google Play signing key (`keystore.properties`, `*.jks`): only the
  project owner has it.
- `app/debug.keystore` **is** in the repository on purpose: it is the shared
  test key, so a test APK from either of us installs over the other's without
  uninstalling. It is useless for Google Play.

## Testing and logs

To see what happens on the phone during a call (USB debugging enabled):
```bash
adb logcat -s DoorBellus PJSIP
```
What we learn about the doorbell (timings, failures and their causes) goes in
[docs/DOORBELL-DAHUA.md](docs/DOORBELL-DAHUA.md), so we both have it.
