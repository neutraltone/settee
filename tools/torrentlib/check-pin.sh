#!/usr/bin/env bash
# Fails if torrentlib.properties names a different build than the Go code here (docs/RELEASING.md).
# Without this, a change to the Go code would merge and the app would quietly keep the old library.
set -euo pipefail
cd "$(dirname "$0")/../.."
want="$(tools/torrentlib/version.sh)"
have="$(sed -n 's/^version=//p' torrentlib.properties)"
if [ "$want" != "$have" ]; then
  echo "::error::torrentlib.properties has version '$have', but torrentlib/ is $want. Copy the two lines from release torrentlib-$want's notes into it."
  exit 1
fi
