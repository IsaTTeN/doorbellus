#!/usr/bin/env bash
# Builds PJSIP (pjsua2 + Java bindings) for Android and copies the result into
# the :pjsip Gradle module (pjsip/src/main/{java,jniLibs}).
#
# Needs: Android NDK, SWIG, make, a C toolchain host (Linux). Run from anywhere:
#   third_party/pjsip/build-android.sh
# The outputs are committed, so building the app does NOT need this script
# (e.g. on Windows). Re-run only when bumping PJSIP or changing config_site.h.
set -euo pipefail

PJ_VERSION="2.18"
PJ_SHA256="3b5e875d6023e608b3230901cc50b08582d8483a647d0c11578ac29f39101634"
NDK_VERSION="30.0.16248370"
APP_PLATFORM="android-28"            # = minSdk
ABIS=(${ABIS:-arm64-v8a})            # add armeabi-v7a / x86_64 when needed

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
WORK="$HERE/build"
SRC="$WORK/pjproject-$PJ_VERSION"
OUT="$ROOT/pjsip/src/main"
export ANDROID_NDK_ROOT="${ANDROID_NDK_ROOT:-$HOME/Android/Sdk/ndk/$NDK_VERSION}"

command -v swig >/dev/null || { echo "swig not found (Arch/Manjaro: sudo pacman -S swig)"; exit 1; }
[ -d "$ANDROID_NDK_ROOT" ] || { echo "NDK not found at $ANDROID_NDK_ROOT"; exit 1; }

# PJSIP collects the RTP packets of each incoming video frame in an array sized
# from the *outgoing* video format, min 100 packets. Our door station's offer has
# no H.264 fmtp, so level 1.0 is negotiated, we send 176x144 and the limit stays
# at 100, while its 720p key frames are 85-120 packets: the rest are dropped
# ("Discarding N frames because array is full!") and the picture freezes until
# the next key frame (issue #10). Raise only that array to 512 packets; the
# jitter buffer, sized from the same number, stays as it is. MIN_CHUNKS_PER_FRM
# has no #ifndef, so config_site.h can't do it. sed doesn't fail when the line
# isn't there (e.g. a newer PJSIP), so check the result and stop if it's missing.
RX_FRAME_PATCHED='    stream->rx_frame_cnt = PJ_MAX(chunks_per_frm * 2, 512);'
patch_rx_frame_limit() {
  local file="$1"
  sed -i 's/^    stream->rx_frame_cnt = chunks_per_frm \* 2;$/'"$RX_FRAME_PATCHED"'/' "$file"
  if [ "$(grep -cxF "$RX_FRAME_PATCHED" "$file")" != 1 ]; then
    echo "Could not patch the video receive limit in $file (issue #10): check the code"
    exit 1
  fi
}

# Our changes to PJSIP's sources, as patches in patches/ (see each one's notes):
# - android-hw-video-decoder.patch: decode the SIP video with the decoder
#   Android prefers (usually hardware) instead of PJSIP's software one, which
#   can't keep up with 720p on some phones (issue #10); falls back to software,
#   and copies the decoder's real output layout (NV12, padded planes).
# patch fails on anything that doesn't apply exactly, e.g. a newer PJSIP.
apply_patches() {
  local p
  for p in "$HERE"/patches/*.patch; do
    patch -d "$SRC" -p1 --forward --fuzz=0 --no-backup-if-mismatch -s <"$p" \
      || { echo "Could not apply $(basename "$p") to PJSIP $PJ_VERSION: check the code"; exit 1; }
  done
}

mkdir -p "$WORK"
TARBALL="$WORK/pjproject-$PJ_VERSION.tar.gz"
if [ ! -f "$TARBALL" ]; then
  curl -sSfL -o "$TARBALL" "https://github.com/pjsip/pjproject/archive/refs/tags/$PJ_VERSION.tar.gz"
fi
echo "$PJ_SHA256  $TARBALL" | sha256sum -c -

rm -rf "$OUT/java/org/pjsip" "$OUT/jniLibs"
mkdir -p "$OUT/java" "$OUT/jniLibs"

for ABI in "${ABIS[@]}"; do
  echo "==== Building PJSIP $PJ_VERSION for $ABI"
  rm -rf "$SRC"
  tar xzf "$TARBALL" -C "$WORK"
  cp "$HERE/config_site.h" "$SRC/pjlib/include/pj/config_site.h"
  patch_rx_frame_limit "$SRC/pjmedia/src/pjmedia/vid_stream.c"
  apply_patches
  (
    cd "$SRC"
    TARGET_ABI="$ABI" APP_PLATFORM="$APP_PLATFORM" ./configure-android --use-ndk-cflags \
      >"$WORK/configure-$ABI.log" 2>&1 \
      || { tail -40 "$WORK/configure-$ABI.log"; exit 1; }
    grep -iE "video|mediacodec|opengl|android" "$WORK/configure-$ABI.log" | grep -iE "yes|enabl|check" | head -20 || true
    make dep >"$WORK/make-$ABI.log" 2>&1 && make >>"$WORK/make-$ABI.log" 2>&1 \
      || { tail -40 "$WORK/make-$ABI.log"; exit 1; }
    cd pjsip-apps/src/swig
    make >"$WORK/swig-$ABI.log" 2>&1 || { tail -40 "$WORK/swig-$ABI.log"; exit 1; }
  )
  cp -r "$SRC/pjsip-apps/src/swig/java/android/pjsua2/src/main/jniLibs/$ABI" "$OUT/jniLibs/"
done

cp -r "$SRC/pjsip-apps/src/swig/java/android/pjsua2/src/main/java/org" "$OUT/java/"

# Strip debug info: much smaller files in git; the APK gets stripped anyway.
STRIP="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
find "$OUT/jniLibs" -name '*.so' -exec "$STRIP" --strip-unneeded {} \;
echo "$PJ_VERSION" > "$ROOT/pjsip/PJSIP_VERSION"
echo "==== Done:"
find "$OUT/jniLibs" -name '*.so' -exec ls -la {} \;
