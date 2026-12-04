#!/usr/bin/env bash
# Prints the torrent library's version: the git hash of the committed torrentlib/ folder. The same
# code always has the same version, whatever branch it's on.
set -euo pipefail
cd "$(dirname "$0")/../.."
git rev-parse HEAD:torrentlib | cut -c1-12
