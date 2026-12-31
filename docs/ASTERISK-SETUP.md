# A basic Asterisk for DoorBellus

A small Asterisk setup for one door station, an indoor monitor and two phones with
DoorBellus. It runs in an LXC container on Proxmox, it lives only on your home
network, and it has nothing else: no external lines, no voicemail, no menus.

Tested with Asterisk 22 (PJSIP channel) on Debian 13. All addresses, names and
passwords below are examples: use your own.

## What you get

| Extension | Device |
|---|---|
| 7010 | Door station |
| 7000 | Indoor monitor |
| 7001 | Phone 1 (DoorBellus) |
| 7002 | Phone 2 (DoorBellus) |

- When someone presses the door button, the door station calls **900** and the
  monitor and both phones ring at once. The first to answer takes the call.
- Every device can call any other by its extension. This includes calling the door
  station (DoorBellus's "Call the doorbell") and transferring a doorbell call from one
  phone to another.
- The door code (DTMF) goes from the phone to the door station through Asterisk.

To add a device, copy one of the blocks in `pjsip.conf` with a new number and, if it
should ring when someone calls at the door, add it to the ring group in
`extensions.conf`.

## 1. Create the container

On the Proxmox host, open **Shell** and run the
[Proxmox VE Community Scripts](https://community-scripts.github.io/ProxmoxVE/)
Asterisk script. It is a script from the internet that runs as root on your host:
read it first if you like.

```bash
bash -c "$(curl -fsSL https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/asterisk.sh)"
```

The default settings are enough. If it asks which Asterisk version to install, choose
the latest LTS (22 when this was written).

Give the container a **fixed address** (a DHCP reservation in your router, or a static
IP in the container's network settings): the door station and the phones point to it.
In this guide it is `192.168.1.20`.

Then open the container's console and check:

```bash
asterisk -V
```

## 2. Replace the configuration

Stop Asterisk and keep a copy of the files it came with:

```bash
systemctl stop asterisk
cp -a /etc/asterisk /etc/asterisk.orig
```

Replace these four files in `/etc/asterisk/` with the ones below, and leave the rest
as they are.

### `pjsip.conf`: the extensions

Change every `CHANGE_ME_...` to a long password of its own. The same password goes in
the device that uses that extension.

```ini
[global]
type=global
user_agent=Asterisk

; SIP over UDP on the home network, no NAT.
[transport-udp]
type=transport
protocol=udp
bind=0.0.0.0:5060

; ---------- Templates shared by every extension ----------

; Audio in G.711 u-law and video in H.264. direct_media=no: Asterisk relays the
; media, which DoorBellus needs for video after answering.
[device](!)
type=endpoint
transport=transport-udp
context=house
disallow=all
allow=ulaw
allow=h264
direct_media=no
rtp_symmetric=yes
force_rport=yes
rewrite_contact=yes
dtmf_mode=rfc4733

; One registration per device: a new one replaces the old one, so a phone that
; moves between Wi-Fi and mobile data (with the VPN) is not called at an old address.
[single-contact](!)
type=aor
max_contacts=1
remove_existing=yes
qualify_frequency=30
qualify_timeout=3.0

[password](!)
type=auth
auth_type=userpass

; ---------- 7010: door station ----------
[7010](device)
callerid="Doorbell" <7010>
auth=auth7010
aors=7010

[7010](single-contact)

[auth7010](password)
username=7010
password=CHANGE_ME_7010

; ---------- 7000: indoor monitor ----------
[7000](device)
callerid="Monitor" <7000>
auth=auth7000
aors=7000

[7000](single-contact)

[auth7000](password)
username=7000
password=CHANGE_ME_7000

; ---------- 7001: phone 1 (DoorBellus) ----------
; trust_id_inbound=yes lets this phone transfer a doorbell call so the other phone
; rings as the doorbell. Only for the house's own phones.
[7001](device)
callerid="Phone 1" <7001>
auth=auth7001
aors=7001
trust_id_inbound=yes

[7001](single-contact)

[auth7001](password)
username=7001
password=CHANGE_ME_7001

; ---------- 7002: phone 2 (DoorBellus) ----------
[7002](device)
callerid="Phone 2" <7002>
auth=auth7002
aors=7002
trust_id_inbound=yes

[7002](single-contact)

[auth7002](password)
username=7002
password=CHANGE_ME_7002
```

### `extensions.conf`: what happens when someone calls

```ini
[general]
static=yes
writeprotect=no
clearglobalvars=no

[globals]
; Who rings when someone calls at the door.
RINGGROUP=PJSIP/7000&PJSIP/7001&PJSIP/7002

[house]
; The door station calls 900 when its button is pressed: ring the whole group
; for 30 seconds.
exten => 900,1,NoOp(Doorbell call to the ring group)
 same => n,Dial(${RINGGROUP},30)
 same => n,Hangup()

; Direct calls between devices: 7000 to 7099.
exten => _70XX,1,NoOp(Direct call to ${EXTEN})
 same => n,Dial(PJSIP/${EXTEN},30)
 same => n,Hangup()
```

### `rtp.conf`: media ports

```ini
[general]
rtpstart=10000
rtpend=20000
icesupport=no
```

### `logger.conf`: logs

`full.log` is the detailed log you need when something does not work. DoorBellus's
[log uploader for Asterisk](REMOTE-LOGS.md) also reads it.

```ini
[general]

[logfiles]
console => notice,warning,error
messages.log => notice,warning,error
full.log => notice,warning,error,verbose,dtmf
```

Give the files back to the `asterisk` user, then start Asterisk and make it start with
the container:

```bash
chown -R asterisk:asterisk /etc/asterisk
systemctl enable --now asterisk
```

## 3. Check it

```bash
asterisk -rx "pjsip show endpoints"
```

The four extensions are listed. Each one shows as `Unavailable` until its device
registers, and then as `Not in use`. To see which devices are registered and from
which address:

```bash
asterisk -rx "pjsip show contacts"
```

## 4. Configure the devices

### Door station

In its SIP settings (on Dahua door stations: "Third-party server" mode; every menu is in
[DOORBELL-DAHUA.md](DOORBELL-DAHUA.md#setting-up-the-door-station-for-doorbellus)):

- SIP server: `192.168.1.20`, port `5060`
- User and authentication ID: `7010`, with its password
- Number to call when the button is pressed: `900`
- Audio: G.711 u-law (PCMU). Video: H.264.
- DTMF: RFC 2833 / RFC 4733

The door code itself (which digits open the door) is set on the door station, or in
whatever it triggers, such as a Home Assistant automation.

### Indoor monitor

Register it as `7000` on `192.168.1.20:5060`, with its password.

### Phones (DoorBellus)

In DoorBellus's settings:

- **SIP server (IP or domain)**: `192.168.1.20:5060`
- **Extension**: `7001` (or `7002`), and its **Password**
- In the doorbell: **Doorbell extension** `7010`, the door station's address, user
  and password for its camera, and the **Door opening code**

Transfers between the phones use SIP REFER, so the `Dial()` lines above need no
transfer options. They are better without the `t` option: with it, a `#` in the
door code would start a transfer in Asterisk instead of reaching the door station.

## Good to know

- **Do not open port 5060 or the RTP ports to the internet.** Outside home, reach your
  network with a VPN (WireGuard, for example). An Asterisk exposed to the internet gets
  password-guessing attempts within hours.
- After changing `pjsip.conf`, `asterisk -rx "pjsip reload"` applies it. After changing
  `extensions.conf`, `asterisk -rx "dialplan reload"`.
- **No video after answering:** check `allow=h264` and `direct_media=no` on both the
  door station's and the phone's extension.
- To watch the SIP messages of a call live: `asterisk -rvvv`, then
  `pjsip set logger on` (and `pjsip set logger off` when done). They include the
  devices' addresses, so be careful where you paste them.
- The rest of what DoorBellus expects from the SIP server is in the README's
  [Requirements](../README.md#requirements).
