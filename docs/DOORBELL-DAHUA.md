# Dahua VTO2311R-WP: what the real device does

Measured on 2026-12-05 from a packet capture of two real button presses
(one answered with DTMF door opening, one not answered), with the doorbell
registered on Asterisk 22 (chan_pjsip) and calling a ring group.

## Device
- Model DHI-VTO2311R-WP, firmware V4.810 (2025-09-19), web V5.011.
- SIP: "Third-party Server" mode, registers as a normal extension and calls a
  fixed number (the ring group) when the button is pressed.
- User-Agent: `Dahua UAC/3.0 VTO2311R-WP V4.810.0.1 SN:...`

## SIP offer when the button is pressed
- Audio offered: PCM/16000, PCMA, PCMU, G729, G722 (also as PT102 at 16000),
  PCM/8000, telephone-event (RFC 4733, events 0-15).
- Video offered: H.264, PT 96, no `profile-level-id`.
- Real stream: **H.264 Baseline (profile_idc 66), level 3.1**,
  720p25 main stream as configured on the device. Any decoder handles it
  (MediaCodec, OpenH264).
- After answer it accepts a re-INVITE that sets video to `recvonly`.

## Early media: the key finding
- Asterisk sends `183 Session Progress` with SDP (audio + video) to the doorbell.
- **The doorbell does not stream video before the call is answered.** During
  ringing it only sends one tiny 8-byte RTP packet every 0.5 s on the video port
  (keep-alive / NAT punch); real H.264 starts right after `200 OK`.
- It sends no audio before answer either.
- So *no SIP client* can show this doorbell's video before answering, whatever
  it does. Wadophone was not the problem.
- Additionally, with a multi-phone ring group Asterisk's `Dial()` does not relay
  the caller's early media to the ringing phones anyway.

Consequence: the preview before answering must come from **outside SIP**:
RTSP live stream (or `snapshot.cgi` as a fallback). See ARCHITECTURE.md.

## Other observations
- DTMF door opening works as RFC 4733 (PT 101) end to end through Asterisk.
- Wadophone (Linphone) sends a SIP INFO `picture_fast_update` after answering to
  get a keyframe quickly. DoorBellus should request a keyframe too (RTCP PLI/FIR
  or the same INFO).
- During early media Wadophone sent pure silence to the doorbell: nobody at the
  door hears the house before answering. DoorBellus must keep it that way
  (never send microphone audio before answer).
- Asterisk only allows `ulaw` today; enabling `g722` on the doorbell and phones
  would give wideband audio (the doorbell offers it).

## Still to verify on the device
- [x] RTSP works (tested with ffplay over TCP, 2026-12-05):
      `rtsp://<user>:<pass>@<ip>:554/cam/realmonitor?channel=1&subtype=1` gives
      H.264 Baseline 352x288 25 fps **plus audio PCM 16 kHz mono** (L16), so the
      app could also let you *listen* before answering. `subtype=0` = 720p.
- [x] RTSP and a SIP video call **at the same time** work (2026-12-05: RTSP open
      in ffplay while the user called the doorbell from Wadophone; neither
      stream dropped). RTSP latency looked the same as the SIP video.
- RTSP startup in the DoorBellus app (Media3, TCP, connect → first frame),
  2026-12-05: sub stream ~1.3 s, main stream 720p ~2.5 s. Most of it is likely
  the wait for the next keyframe (GOP), not the RTSP handshake.
- [ ] Repeat with a real button press (doorbell calling out) to be sure.
- [x] `http://<ip>/cgi-bin/snapshot.cgi` with digest auth: 1280x720 JPEG (~40 KB),
      infrared black and white at night.
- [ ] HTTP door opening (`accessControl.cgi?action=openDoor&channel=1`).
- [ ] A view-only user on the doorbell for the app, instead of admin.
