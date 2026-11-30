# FFmpeg

Settee plays sound that no decoder on the device can (AC-3, E-AC-3, DTS, TrueHD) with FFmpeg's audio
decoders, through Media3's FFmpeg extension. It ships unmodified, as Jellyfin publishes it, alongside the
app. FFmpeg is licensed under the GNU Lesser General Public License, version 2.1 or later, not the GPL:
`ffmpeg-LGPL-2.1.txt` sits beside this file.

| Artifact | Contains | SHA-256 |
|---|---|---|
| `org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1` | `libffmpegJNI.so` for `armeabi-v7a` and `arm64-v8a`, and Media3's `FfmpegAudioRenderer` | `6b58e4576492be77fc8f9540db0a38793df45319d0659039904f161f7780a328` |

The library is FFmpeg 6.0 (the `release/6.0` branch, whose `RELEASE` file reads 6.0.2) at commit
`b98349b2055a93b2a22381bc1a4c09c229f2b3cb`, built with Media3's `build_ffmpeg.sh` without `--enable-gpl` or
`--enable-nonfree`, so it is LGPL-2.1-or-later. Its decoders: `flac`, `alac`, `pcm_mulaw`, `pcm_alaw`, `mp3`,
`aac`, `ac3`, `eac3`, `dca` (DTS), `mlp` and `truehd`.

## Source

The corresponding source is [jellyfin/jellyfin-androidx-media](https://github.com/jellyfin/jellyfin-androidx-media)
at tag `v1.5.0+1`, whose `build.sh` builds it. That tag pins two submodules:

- `ffmpeg`: [FFmpeg](https://git.ffmpeg.org/ffmpeg.git) at `b98349b2055a93b2a22381bc1a4c09c229f2b3cb`
- `media`: [androidx/media](https://github.com/androidx/media) at `df887a942222914836081f868067960eb0149547`

`FfmpegNoticeTest` fails if the AAR the app is built with stops matching this file. A Media3 update brings
a new Jellyfin build with it: replace the row and the commits above with the new tag's.
