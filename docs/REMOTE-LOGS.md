# Remote logs

DoorBellus can send its debug logs to a log server on your home network, so a
failed call can be looked at afterwards without plugging the phone in by USB.
Asterisk's log can go to the same server, so the phone's and the PBX's view of a
call sit side by side.

Off by default. Turn it on in **Settings → Debug logs**.

## What is sent

Every log line of the app's own process (what `adb logcat --pid` shows):

- App events (tag `DoorBellus`): registration, call alerts, foreground service,
  Telecom, SIP video, key frames, first picture.
- PJSIP: SIP messages, SDP, RTP/RTCP statistics at hang-up, video frame drops,
  decoder changes.
- RTSP preview: ExoPlayer events and errors (tag `EventLogger`).
- Network, as it changes and every 5 minutes: default network (Wi-Fi, mobile data,
  VPN), local addresses, whether Android validated it, Wi-Fi signal (RSSI),
  frequency and link speed.
- Device, as it changes: battery, charging, screen on/off, Doze, power save,
  battery optimization exemption, app standby bucket.

Each line carries fields to search by: `level`, `tag`, `app` (the package name, so
debug and release builds are apart), `device`, `version`, `call` (one tag per
doorbell call, from the first ring to the hang-up), `sip_call_id`, `net`, `vpn`,
`validated`, `wifi_rssi`, `wifi_mhz`, `wifi_mbps`.

**Never sent:** passwords, the door code (DTMF digits, DTMF bodies of SIP INFO,
`SendDTMF` arguments), SIP `Authorization` headers, credentials in URLs (also
`sip:user:pass@`), SDP ICE passwords and SRTP keys. They are removed on the phone before a line is even
stored. No Wi-Fi name (SSID) or BSSID: Android only gives them with the location
permission.

## How it behaves

- Lines wait in the app's files (up to 5 MB; the oldest go first when full) and are
  uploaded in gzip-compressed batches when the server is reachable.
- Away from home without VPN, logs stay on the phone until the server is reachable
  again.
- Battery: no wake locks and no alarms of its own. Uploads every 30 s while the
  screen is on or a call is going on, every 15 minutes otherwise, soon after a call
  ends and after a network change. In Doze nothing is uploaded until Android wakes
  the phone anyway.
- Turning the switch off deletes the logs not sent yet.
- Only lines of the app's own process are read (`logcat --pid`, no `READ_LOGS`
  permission needed). Under heavy load Android may drop or shorten some lines.

### Security

- The server address is usually a private one (`192.168.x.x`). On someone else's
  Wi-Fi with the VPN down, that address may belong to another machine, which
  would receive the (redacted) logs. Keep the VPN on outside home, or use a
  name/address only your network has.
- Uploads are plain HTTP unless you put the server behind HTTPS; the app allows
  plain HTTP for this reason. VictoriaLogs has no login by default: anyone who
  can reach port 9428 can read and write logs. Keep it on the home network/VPN.

## Server: VictoriaLogs in a Proxmox LXC

[VictoriaLogs](https://github.com/VictoriaMetrics/VictoriaLogs) is one binary, uses
little memory and has a web UI to search by time and field. Any server that takes
JSON lines on `/insert/jsonline` works too.

1. On the Proxmox host, create an unprivileged Debian 12 container (1 vCPU, 512 MB
   RAM, 10 GB disk). Replace `200` with a free ID and `local-zfs` with your storage
   (`pvesm status` lists them):

   ```sh
   pveam update
   pveam download local debian-12-standard_12.12-1_amd64.tar.zst
   pct create 200 local:vztmpl/debian-12-standard_12.12-1_amd64.tar.zst \
     --hostname logs --unprivileged 1 --cores 1 --memory 512 --swap 256 \
     --rootfs local-zfs:10 --net0 name=eth0,bridge=vmbr0,ip=dhcp \
     --features nesting=1 --onboot 1 --start 1
   pct exec 200 -- ip -4 addr show eth0   # its address; reserve it in your DHCP server
   pct enter 200
   ```

2. Inside the container, install VictoriaLogs v1.55.0 (check the checksum):

   ```sh
   apt update && apt install -y curl ca-certificates
   cd /tmp
   curl -LO https://github.com/VictoriaMetrics/VictoriaLogs/releases/download/v1.55.0/victoria-logs-linux-amd64-v1.55.0.tar.gz
   curl -LO https://github.com/VictoriaMetrics/VictoriaLogs/releases/download/v1.55.0/victoria-logs-linux-amd64-v1.55.0_checksums.txt
   sha256sum --ignore-missing -c victoria-logs-linux-amd64-v1.55.0_checksums.txt
   tar xzf victoria-logs-linux-amd64-v1.55.0.tar.gz
   install -m 755 victoria-logs-prod /usr/local/bin/victoria-logs
   useradd -r -s /usr/sbin/nologin victorialogs
   mkdir -p /var/lib/victoria-logs && chown victorialogs: /var/lib/victoria-logs

   cat > /etc/systemd/system/victoria-logs.service <<'EOF'
   [Unit]
   Description=VictoriaLogs
   After=network-online.target

   [Service]
   User=victorialogs
   ExecStart=/usr/local/bin/victoria-logs -storageDataPath=/var/lib/victoria-logs -retentionPeriod=30d -httpListenAddr=:9428
   Restart=always

   [Install]
   WantedBy=multi-user.target
   EOF
   systemctl daemon-reload && systemctl enable --now victoria-logs
   ```

3. Open `http://LOG-SERVER:9428/select/vmui/` in a browser. Keep port 9428 on the
   home network (or VPN) only: VictoriaLogs has no login by default.

## Phone

**Settings → Debug logs → Send logs to my server**, and type the server's address
(`192.0.2.10`, `192.0.2.10:9428` or the web UI address; port 9428 is the default).
Then tap **Test connection**: it sends one line, `DoorBellus: connection test`, and says
whether it reached the server, nothing answered at that address and port, or the server
answered with an error (its HTTP code). The line shows in the web UI like any other.
On Android 17 the app also needs the "nearby devices" (local network) permission,
the same one it needs to reach the PBX.

## Asterisk (optional)

`tools/asterisk-logs/doorbellus-asterisk-logs.py` follows Asterisk's `full.log` and
`cdr-csv/Master.csv` and sends them to the same server (`app:asterisk`). Python 3
standard library only. It joins multi-line entries (whole SIP messages), removes
the same secrets as the app, adds `ast_call` (Asterisk's `C-…` call id) and
`sip_call_id`, and keeps lines in memory while the server is down. It starts from
the end of the files the first time, then remembers where it was.

On the Asterisk machine, as root:

```sh
install -m 755 doorbellus-asterisk-logs.py /usr/local/bin/
install -m 644 doorbellus-asterisk-logs.service /etc/systemd/system/
echo 'LOG_SERVER=http://LOG-SERVER:9428' > /etc/default/doorbellus-asterisk-logs
systemctl daemon-reload && systemctl enable --now doorbellus-asterisk-logs
journalctl -u doorbellus-asterisk-logs -f   # problems reaching the server show here
```

Recommended in `/etc/asterisk/logger.conf`, `[general]`: millisecond timestamps,
to line them up with the phone's (then `asterisk -rx "logger reload"`):

```ini
dateformat=%F %T.%3q
```

SIP messages only appear in `full.log` with the PJSIP logger on: `pjsip set logger
on` from the Asterisk CLI, or `debug=yes` in the `[global]` section of `pjsip.conf`
to keep it after a restart.

## Searching

In the web UI (LogsQL). A doorbell call is two SIP calls in Asterisk (door station
to PBX, PBX to phone), each with its own Call-ID; `ast_call` (Asterisk's `C-…`
id) is shared by both legs. To follow a call: find the phone's `call` tag, take
a `sip_call_id` from its INVITE, search it to get the `ast_call`, then search
that. Examples:

| What | Query |
|---|---|
| One SIP leg, phone and PBX | `sip_call_id:"fc1abcaa-570d-…"` |
| The PBX channel of that leg | take `ast_call` from the result, then `ast_call:C-0000000c` |
| Everything of one call on the phone | `call:call-20261208T112100123` |
| Calls that rang | `tag:DoorBellus "Call log tag"` |
| Network changes | `tag:DoorBellus "Network:"` |
| Weak Wi-Fi | `wifi_rssi:<-75` |
| Video frames lost | `"Discarding" "frames"` |
| Missed calls in Asterisk | `app:asterisk tag:cdr cdr_disposition:"NO ANSWER"` |
| Errors around a time | `_time:[2026-12-08T11:15:00Z, 2026-12-08T11:30:00Z] level:error` |
