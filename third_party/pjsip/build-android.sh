#!/usr/bin/env bash
# Builds PJSIP (pjsua2 + Java bindings) for Android and copies the result into
# the :pjsip Gradle module (pjsip/src/main/{java,jniLibs}).
#
# Needs: Android NDK, SWIG, make, a C toolchain host (Linux). Run from anywhere:
#   third_party/pjsip/build-android.sh
# Or from GitHub Actions: the "PJSIP build" workflow runs it and attaches the
# outputs to the run. The outputs are committed, so building the app does NOT
# need this script (e.g. on Windows). Re-run only when bumping PJSIP or changing
# config_site.h.
set -euo pipefail

# PJSIP master at a fixed commit (2.18-dev, 2026-12-31), not a release: it has
# the fixes we used to patch in ourselves, now upstream, plus the security fixes
# made after 2.18:
# - pjsip/pjproject#5544: the array that collects an incoming video frame's
#   packets is sized from the jitter buffer, so the door station's 720p key
#   frames (85-120 packets) are no longer cut at 100 (issue #10).
# - pjsip/pjproject#5568 (ours): MediaCodec uses the decoder Android prefers,
#   usually hardware, and copies its real output layout (NV12, padded planes).
# Move to the next release (2.19) when it is out.
PJ_COMMIT="efd296d01f466715df9fb490a7bcab1731e269ee"
PJ_SHA256="07faac239a950dea23f49e434af0cca07c6b13df82e502a4881d53aa45439171"
PJ_VERSION="2.18-dev@${PJ_COMMIT:0:8}"
NDK_VERSION="30.0.16248370"
APP_PLATFORM="android-28"            # = minSdk
ABIS=(${ABIS:-arm64-v8a})            # add armeabi-v7a / x86_64 when needed

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
WORK="$HERE/build"
SRC="$WORK/pjproject-$PJ_COMMIT"
OUT="$ROOT/pjsip/src/main"
export ANDROID_NDK_ROOT="${ANDROID_NDK_ROOT:-$HOME/Android/Sdk/ndk/$NDK_VERSION}"

command -v swig >/dev/null || { echo "swig not found (Arch/Manjaro: sudo pacman -S swig)"; exit 1; }
[ -d "$ANDROID_NDK_ROOT" ] || { echo "NDK not found at $ANDROID_NDK_ROOT"; exit 1; }

mkdir -p "$WORK"
TARBALL="$WORK/pjproject-$PJ_COMMIT.tar.gz"
if [ ! -f "$TARBALL" ]; then
  curl -sSfL -o "$TARBALL" "https://github.com/pjsip/pjproject/archive/$PJ_COMMIT.tar.gz"
fi
echo "$PJ_SHA256  $TARBALL" | sha256sum -c -

rm -rf "$OUT/java/org/pjsip" "$OUT/jniLibs"
mkdir -p "$OUT/java" "$OUT/jniLibs"

for ABI in "${ABIS[@]}"; do
  echo "==== Building PJSIP $PJ_VERSION for $ABI"
  rm -rf "$SRC"
  tar xzf "$TARBALL" -C "$WORK"
  cp "$HERE/config_site.h" "$SRC/pjlib/include/pj/config_site.h"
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
