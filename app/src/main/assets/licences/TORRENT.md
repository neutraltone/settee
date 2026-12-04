# anacrolix/torrent

Settee fetches torrents with [anacrolix/torrent](https://github.com/anacrolix/torrent) v1.64.0 (ADR 0014), under
the Mozilla Public License 2.0. It ships unmodified, built into `libgojni.so` for `armeabi-v7a` and `arm64-v8a`
with Settee's own wrapper, `torrentlib/` in Settee's repository, and the Go libraries it uses.

`torrent-licences.txt` beside this file has every licence in that build, each under the modules and versions it
covers. The source of each is at its module's address, at that version.

`TorrentNoticeTest` fails if a version there stops matching `torrentlib/go.mod`. After a change to go.mod, list
what's built in with `GOOS=android GOARCH=arm64 CGO_ENABLED=1 go list -deps` and `build.sh`'s tags, and
replace the licences of whatever changed.
