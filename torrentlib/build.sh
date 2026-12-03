#!/usr/bin/env bash
# Builds the torrent library for Android: build.sh <output.aar>. GitHub runs this
# (.github/workflows/torrent-library.yml); nobody needs to run it to build Settee.
# It needs Go, JDK 17 and the Android NDK named below.
#
# This folder's git hash is the library's version, so keep everything that decides what gets built in here.
set -euo pipefail
from="$PWD"
cd "$(dirname "$0")"

ndk_version=27.3.13750724
# The app's minSdk. The engine itself still refuses anything below 26.
android_api=24
# nosqlite, noboltdb: Settee has its own piece store. nowebtorrent: saves 3 MiB. purego_utp: without
# it the library needs a C++ library the APK doesn't carry, and fails to load.
tags=nosqlite,nowebtorrent,noboltdb,purego_utp
# -checklinkname=0: a dependency (wlynxg/anet) uses a private Go function, which Go refuses otherwise.
ldflags="-w -s -checklinkname=0"

if [ "${1:-}" = --test ]; then
  exec go test -tags "$tags" -ldflags="$ldflags" ./...
fi
if [ "${1:-}" = --ndk ]; then
  echo "$ndk_version"
  exit 0
fi

case "${1:?usage: build.sh <output.aar>}" in
  /*) out="$1" ;;
  *) out="$from/$1" ;;
esac
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$ndk_version"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
# gomobile runs gobind from the PATH. go.mod pins both.
GOBIN="$work/bin" go install tool
export PATH="$work/bin:$PATH"
gomobile bind -target=android/arm,android/arm64 -androidapi "$android_api" -tags "$tags" \
  -ldflags="$ldflags" -javapkg app.opentv -o "$out" .

# gomobile's R8 rules keep everything under -javapkg, which is all of Settee: nothing of the app would be
# shrunk. The app has rules for this library alone (app/proguard-rules.pro).
zip -qd "$out" proguard.txt

# Every library it needs must be one Android has, or it won't load on a device.
unzip -q "$out" -d "$work/aar"
readelf="$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-readelf)"
for abi in armeabi-v7a arm64-v8a; do
  needed="$("$readelf" --needed-libs "$work/aar/jni/$abi/libgojni.so" | grep -o 'lib[A-Za-z0-9_+-]*\.so')"
  echo "$abi needs:" $needed
  if echo "$needed" | grep -vxE 'lib(c|m|dl|log|android)\.so'; then
    echo "error: libgojni.so for $abi needs the library above, which the APK doesn't carry" >&2
    exit 1
  fi
done
test "$(ls "$work/aar/jni" | sort | xargs)" = "arm64-v8a armeabi-v7a"
