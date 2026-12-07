/* PJSIP compile-time configuration for DoorBellus (Android). */
#define PJ_CONFIG_ANDROID 1
#include <pj/config_site_sample.h>

/* Video: receive the doorbell's H.264 after answering (hybrid mode, see
 * docs/ARCHITECTURE.md). Decoding uses Android MediaCodec, rendering OpenGL ES. */
#define PJMEDIA_HAS_VIDEO 1
