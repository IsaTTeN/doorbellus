/* PJSIP compile-time configuration for DoorBellus (Android). */
#define PJ_CONFIG_ANDROID 1
#include <pj/config_site_sample.h>

/* Video: receive the doorbell's H.264 after answering (hybrid mode, see
 * docs/ARCHITECTURE.md). Decoding uses Android MediaCodec, rendering OpenGL ES. */
#define PJMEDIA_HAS_VIDEO 1

/* Receive side of video: PJSIP sizes the array that collects the RTP packets of
 * each incoming frame from the *encoder* format, w*h*4 bytes capped at this
 * value, divided by PJMEDIA_MAX_MRU (2000 here, no DTLS) and doubled. With the
 * default cap (128 KiB) the limit is at most 130 packets, and the door station's
 * 720p key frames (85-120 packets, more with motion) got truncated: "Discarding
 * N frames because array is full", frozen picture until the next key frame.
 * 512 KiB lets the 352x288 filler encoder format give ~405 packets per frame.
 * Costs only memory (a few hundred KB per video stream). */
#define PJMEDIA_MAX_VIDEO_ENC_FRAME_SIZE (1 << 19)
