# Dahua VTO2311R-WP: what the real device does

Measured on 2026-12-05 from a packet capture of two real button presses
(one answered with DTMF door opening, one not answered), with the doorbell
registered on Asterisk 22 (chan_pjsip) and calling a ring group.

## Device
- Model DHI-VTO2311R-WP, firmware V4.810 (2025-09-19), web V5.011.
- SIP: "Third-party Server" mode, registers as a normal extension and calls a
  fixed number (the ring group) when the button is pressed.
- User-Agent: `Dahua UAC/3.0 VTO2311R-WP V4.810.0.1 SN:...`

## Setting up the door station for DoorBellus

The settings below are the ones of the tested door station, in the menus of its
web page (`http://<door station address>`, user `admin`). The addresses and
extensions are the examples of [ASTERISK-SETUP.md](ASTERISK-SETUP.md): Asterisk
at `192.168.1.20`, the door station as `7010`, the ring group `900`. Change them
to yours.

### First: update the firmware

Update the firmware as soon as the door station is unboxed, before setting it
up: older firmware can have bugs, and only a recent one has been tested.

Tested and working with DoorBellus:

| Item | Version |
|---|---|
| Model | DHI-VTO2311R-WP |
| Software | V4.810.0000000.1.R, built 2025-09-19 |
| Web | V5.011.0.250707 |
| Security baseline | V2.4 |

The version is on the door station's web page, in the system information. Other
firmware versions may work, but only this one has been tested.

### Network Settings → TCP/IP

- **DHCP**: on, with an address reserved for the door station in your router,
  so it does not change: DoorBellus and Asterisk point at it. Or a fixed address.
- **Transmission Mode**: Unicast.

The door station works over cable or Wi-Fi (**Wi-Fi** menu). A cable is more
reliable for video.

### Network Settings → Port

The defaults: TCP `37777`, UDP `37778`, HTTP `80`, HTTPS `443`. DoorBellus uses
HTTP for the still image and RTSP (port `554`) for the live picture.

### Network Settings → SIP Server

| Setting | Value |
|---|---|
| Local SIP Server | off (Asterisk is the server) |
| Server Type | Third-party Server |
| Server Address | `192.168.1.20` |
| Port | `5060` |
| Custom Name | off |
| SIP No. | `7010` (set by *VTO ID*, below) |
| Registration Password | the password of extension `7010` in Asterisk |
| SIP Domain | `VDP` (the default) |

### Network Settings → Basic Services

- **CGI**: on. DoorBellus takes the still image from `snapshot.cgi`.
- **SSH**: off.
- **Authentication Mode**: Security Mode (Recommended).
- The rest as they came (ONVIF on, Private Protocol on, TLSv1.1 off, LLDP off).

### Network Settings → Auto Registration

Left as it came. It is for Dahua's own management platforms, not used here.

### Local Device Config → Basic Settings

| Setting | Value |
|---|---|
| Device Type | Villa Station |
| Villa Room No. | `900`: the number called when the button is pressed (the ring group) |
| VTO ID | `7010`: its own extension, which becomes its *SIP No.* |
| Management Center | an extension of the house, for example `7002` |

**Functions**: with a microSD card in the door station, it keeps its own
snapshots and recordings (Auto Capture while Unlocking, during Call, Auto Record
while Calling). That is independent of DoorBellus, which records on the phone.

### Local Device Config → Access Control → Config

- **Door Unlocked Duration**: how long the lock stays open, for example `2` s.
- **Unlock Code**: the DTMF digits that open the door during a call. Choose
  your own code, not a short or default one, and put the same digits in
  DoorBellus's **Door opening code**.

### System → Video

| Stream | Resolution | FPS | Bit rate | Compression |
|---|---|---|---|---|
| Main | 720P | 25 | 1024 Kbps | H.264 |
| Sub | CIF | 25 | 256 Kbps | H.264 |

H.264 is required: it is what the SIP call and the live picture use. The main
stream is the SIP video of a call (1280x720); the sub stream is the RTSP
picture before answering (`subtype=1`, 352x288).

### System → Audio

All of **Audio Control** on, volumes at `90`. *Audio Collection* must be on: it
is the door station's microphone, heard in calls and in the live picture.

### System → Time

NTP (for example `time.windows.com`) with your time zone and summer time, so the
door station's clock, printed on its picture, matches the phones.

### On Wi-Fi: share its camera through one restream (recommended)

The VTO2311R-**WP** is usually on Wi-Fi (2.4 GHz). Each phone with DoorBellus
opens its own RTSP sessions to the door station while it rings: the preview, and
the missed-call recording if that is on. An NVR or Frigate may already be reading
its streams all day. All of it goes out over the door station's Wi-Fi, on top of
the call's SIP video, and that link has the least headroom on the whole path.

If Frigate (or another NVR with a restream) already reads the door station, let
the phones take the picture from it. The door station then sends each stream once,
whatever the number of phones:

1. In Frigate, read the door station through its built-in go2rtc, one source per
   stream, and point the camera's inputs at `rtsp://127.0.0.1:8554/<name>`:
   ```yaml
   go2rtc:
     streams:
       doorbell:       # main stream, for recording
         - rtsp://USER:PASSWORD@DOORBELL_IP:554/cam/realmonitor?channel=1&subtype=0
       doorbell_sub:   # sub stream, for detection and the phones
         - rtsp://USER:PASSWORD@DOORBELL_IP:554/cam/realmonitor?channel=1&subtype=1
   ```
2. In DoorBellus, doorbell settings → Doorbell video (RTSP):
   - Camera address: **Custom**.
   - Address, user and password: the door station's, as before.
   - Main stream address: `rtsp://FRIGATE_IP:8554/doorbell`.
   - Sub stream address: `rtsp://FRIGATE_IP:8554/doorbell_sub`.
   - Photo address: `http://{host}/cgi-bin/snapshot.cgi?channel=1`. The caller's
     photo still comes from the door station (one picture per call); `{host}`,
     the user and the password are filled in from the fields above.

go2rtc's RTSP (port 8554) needs no user by default; only if its `rtsp:` section
sets `username` and `password` do they go in those addresses. The sound comes
through unchanged.

What to keep in mind:
- If Frigate is down, the phones have no RTSP preview. The SIP call itself
  does not go through Frigate and keeps working.
- go2rtc can add a little delay; compare the clock on the picture.
- It lightens the door station's Wi-Fi, but it did not fix the picture freezes
  found on 2027-01-01. Those were in the phone (see "Key frames dropped inside
  the phone" below).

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

## SIP video in DoorBellus (2026-12-06, phone in Finland over WireGuard)
- **Behind NAT/VPN the phone must send video RTP**, or Asterisk (`rtp_symmetric`)
  never learns where to send the door's video: the SDP address is the phone's
  private LAN address, unreachable from Asterisk. Audio worked only because the
  phone sends microphone audio. DoorBellus sends PJSIP's colour-bar generator
  (never the camera) at 176x144, 10 fps, ~5-7 kbps actual. Linphone does the
  same with its static picture, which is why Wadophone worked. At 2 fps Asterisk's
  strictrtp probation took ~2 s and the key frame asked for on answer was lost.
- SIP video from the door station: H.264 1280x720, 25 fps, ~1 Mbps.
- PJSIP's decoded-picture buffer is sized from the codec's `decFmt` (352x288 by
  default): with 720p ~22 of 25 frames/s failed ("frame too short") until it
  was raised to 1920x1080.
- **Key frames were truncated** (issue #10): PJSIP collects the RTP packets of
  each *incoming* frame in an array sized from the *outgoing* video format
  (w*h*4 bytes / `PJMEDIA_MAX_MRU` = 2000, doubled, minimum 100). Asterisk's
  offer has H.264 with no `a=fmtp`, so PJSIP assumes level 1.0, sends at most
  176x144 whatever `encFmt` says, and the limit stays at 100 packets. The door
  station's 720p key frames are 85-120 packets (bigger in the first seconds of a
  call): "Discarding N frames because array is full!", frozen or laggy picture
  until the next good key frame. PR #15 (352x288 filler, bigger frame size cap)
  did not help in real calls for that reason. `build-android.sh` patched
  `vid_stream.c` so that array held at least 512 packets, whatever is
  negotiated; the jitter buffer is left as it was. Found on a Pixel 9 Pro XL,
  where it looked like a slow software decoder; the OPPO had it too. PJSIP now
  sizes that array from the jitter buffer itself (pjsip/pjproject#5544), so the
  patch is gone.
- **Key frames dropped inside the phone** (2027-01-01): the picture froze for 2-4 s
  now and then (also in the recording) while the sound went on. Tracked down step
  by step:
  - PJSIP's end-of-call stats on the phone: video packet loss 0.1-3.2 % per call,
    audio 0. Calls from 27 to 31 December had none; on 1 January most had some,
    with the new PJSIP and with 2.18 alike, so not the PJSIP version.
  - Not the door station's RTSP sessions: with the phones' RTSP moved to Frigate's
    go2rtc restream (one session per stream to the door station), the loss stayed.
  - Not the door station's Wi-Fi nor Asterisk: a capture on the Asterisk host
    (`tshark -z rtp,streams`) showed 0 lost from the door station (5665 packets) and
    0 gaps in what Asterisk sent to the phone, while the phone counted 26 lost.
  - Inside the phone: `/proc/net/snmp` `Udp: RcvbufErrors` rose by exactly the
    loss PJSIP logged (10 packets in a 47 s call): Android dropped them because the
    socket's receive buffer was full.
  - Why: PJSIP sets each media socket's receive buffer to 64 KB when video is on
    (`PJMEDIA_TRANSPORT_SO_RCVBUF_SIZE`), less than Android's own default (224 KB
    on the OPPO; `net.core.rmem_max` 8 MB). A key frame (85-120 packets, over
    120 KB) arrives from Asterisk in one burst; if the app reads a moment late, the
    rest is dropped, the key frame is lost, and the picture waits for the next one
    (the GOP is 2 s; PJSIP's own key frame requests are at most one per 3 s). The
    2.18 build had the same 64 KB; more work on the phone during a call (the call
    recording with video, the missed-call recorder since 1.0.3) makes the late read
    likelier.
  - Fix: `config_site.h` sets it to 1 MB.
- Answer → first SIP picture: ~2 s (up to ~4 s when the next key frame is far).
  The door station's GOP is 50 at 25 fps (one key frame every 2 s). SIP INFO
  `picture_fast_update` is sent on answer and again at 1 s and 2 s; Asterisk
  answers 200 but the door station seems to ignore it and send the next
  scheduled key frame.
- A call originated from the Asterisk CLI (`channel originate PJSIP/7010 ...`)
  carries **no video** (audio-only offer). To test video without pressing the
  button use a call file with `Codecs: ulaw,h264`.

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
- [x] Repeat with a real button press (doorbell calling out): the call reaches
      the phones with the RTSP picture before answering.
- [x] `http://<ip>/cgi-bin/snapshot.cgi` with digest auth: 1280x720 JPEG (~40 KB),
      infrared black and white at night.
- [ ] HTTP door opening (`accessControl.cgi?action=openDoor&channel=1`).
- [ ] A view-only user on the doorbell for the app, instead of admin.
