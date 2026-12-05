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
