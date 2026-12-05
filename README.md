# DoorBellus

A modern, minimal SIP client for video doorbells.

DoorBellus does one thing well: when someone rings your door, your phone shows
the doorbell's live video **before you answer**, lets you talk to them and opens
the door with one tap. No group chats, no conferences, no hundred-option settings
screens, just a doorbell.

> **Status:** early development (Phase 1, engine spike). See [docs/ROADMAP.md](docs/ROADMAP.md).

## Goals

- **Video before answering**: the incoming call screen shows the doorbell
  camera from the first ring (SIP early media).
- **One-tap door opening**, configurable per doorbell: DTMF during the call,
  HTTP request to the doorbell, or an action on the PBX (e.g. Asterisk).
- **Call history with snapshots** of who rang.
- **Live view** of the doorbell camera without a call.
- **Works on a private network**: designed for a local SIP server that is not
  exposed to the internet.
- Android first; iPhone planned.

## Tested hardware

| Doorbell | Status |
|---|---|
| Dahua VTO series | primary target, in development |

DoorBellus is an independent project and is not affiliated with or endorsed by
any doorbell manufacturer.

## Documentation

- [Architecture and technical decisions](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)

## License

GNU General Public License v3.0, see [LICENSE](LICENSE).
