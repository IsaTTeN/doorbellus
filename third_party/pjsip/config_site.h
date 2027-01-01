/* PJSIP compile-time configuration for DoorBellus (Android). */
#define PJ_CONFIG_ANDROID 1
#include <pj/config_site_sample.h>

/* Video: receive the doorbell's H.264 after answering (hybrid mode, see
 * docs/ARCHITECTURE.md). Decoding uses Android MediaCodec, rendering OpenGL ES. */
#define PJMEDIA_HAS_VIDEO 1

/* Receive buffer of each media (RTP) socket. PJSIP's default with video is 64 KB,
 * below Android's own default (224 KB on an OPPO CPH2791; its limit is 8 MB). A door
 * station key frame is 85-120 packets (120 KB or more) and Asterisk relays it in one
 * burst: if the app reads a moment late, Android drops what does not fit
 * (RcvbufErrors in /proc/net/snmp), the key frame is lost and the picture freezes
 * until the next one (up to 2 s). 1 MB holds several key frames. */
#define PJMEDIA_TRANSPORT_SO_RCVBUF_SIZE (1024 * 1024)
