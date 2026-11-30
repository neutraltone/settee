# FFmpeg

Settee plays sound that no decoder on the device can (AC-3, E-AC-3, DTS, TrueHD) with FFmpeg's audio
decoders, through Media3's FFmpeg extension. It ships unmodified, as Jellyfin publishes it, alongside the
app. FFmpeg is licensed under the GNU Lesser General Public License, version 2.1 or later, not the GPL:
`ffmpeg-LGPL-2.1.txt` sits beside this file.

| Artifact | Contains | SHA-256 |
|---|---|---|
| `org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1` | `libffmpegJNI.so` for `armeabi-v7a`, `arm64-v8a`, `x86` and `x86_64`, and Media3's `FfmpegAudioRenderer` | `dfc726c8bc9d9db02e15b160f886a03bdd6dd51e88ba2de89aa74caf5e8cd181` |

The library is FFmpeg 6.0 (the `release/6.0` branch, whose `RELEASE` file reads 6.0.2) at commit
`37c90f55d8b6c3948c79449b04755527b4ae1351`, built with Media3's `build_ffmpeg.sh` without `--enable-gpl` or
`--enable-nonfree`, so it is LGPL-2.1-or-later. Its decoders: `flac`, `alac`, `pcm_mulaw`, `pcm_alaw`, `mp3`,
`aac`, `ac3`, `eac3`, `dca` (DTS), `mlp` and `truehd`.

## Source

The corresponding source is [jellyfin/jellyfin-androidx-media](https://github.com/jellyfin/jellyfin-androidx-media)
at tag `v1.9.0+1`, whose `build.sh` builds it. That tag pins two submodules:

- `ffmpeg`: [FFmpeg](https://git.ffmpeg.org/ffmpeg.git) at `37c90f55d8b6c3948c79449b04755527b4ae1351`
- `media`: [androidx/media](https://github.com/androidx/media) at `7cc1056f840ce226598d3b990d4a6f7cd17e2831`

`FfmpegNoticeTest` fails if the AAR the app is built with stops matching this file. A Media3 update brings
a new Jellyfin build with it: replace the row and the commits above with the new tag's.
