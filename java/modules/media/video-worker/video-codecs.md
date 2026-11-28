# Video and audio codecs

This document describes the codecs the video worker can produce, what each one does to the file,
and which clients can play the result. The vocabulary lives in
`media-contract`: `VideoEncoding.VideoCodec` and `VideoEncoding.AudioCodec`. The mapping to an
ffmpeg encoder lives in the adapter, `FfmpegCommandBuilder`. Neither the enum nor this document
knows how to build a command line; both describe the domain decision.

The numbers in the measurement tables were produced with the ffmpeg of the development image
(`eclipse-temurin:25-jdk-noble` installs Ubuntu's ffmpeg 6.1.1) and its encoders `libx264`,
`libx265`, `libvpx-vp9`, `libsvtav1`, `aac`, `libopus`, `libmp3lame` and `flac`. Encoder output
drifts between ffmpeg versions, so treat the numbers as orders of magnitude, not as constants.

## The catalogue

| Enum            | ffmpeg encoder | MP4 | HLS | One-line effect                                                        |
|-----------------|----------------|-----|-----|------------------------------------------------------------------------|
| `H264`          | `libx264`      | yes | yes | The compatibility baseline; every client plays it                      |
| `HEVC`          | `libx265`      | yes | yes | About a quarter to a half smaller than H.264, Apple-friendly           |
| `VP9`           | `libvpx-vp9`   | yes | no  | Royalty-free, plays in Chromium/Firefox, not in Safari                 |
| `AV1`           | `libsvtav1`    | yes | yes | Best compression of the catalogue, the slowest and newest decode       |
| `AAC`           | `aac`          | yes | yes | The compatibility baseline for audio                                   |
| `OPUS`          | `libopus`      | yes | no  | The best quality per bit at 64-96 kbit/s, Chromium/Firefox only        |
| `MP3`           | `libmp3lame`   | yes | no  | Legacy playback; larger than AAC at the same quality                   |
| `FLAC`          | `flac`         | yes | yes | Lossless; the configured bitrate has no effect                         |

MP4 is the single-file output (`result.mp4`); HLS is the fMP4/CMAF playlist. The worker writes no
other container, so a codec that a browser only accepts in WebM (VP9 in Safari, Opus in Safari) is
effectively unsupported there, even though ffmpeg could mux it.

## How a codec choice travels

1. The registry stores a `VideoTransformationSpec` whose `VideoEncoding` carries the `VideoCodec`
   and `AudioCodec` as enum names (`"H264"`, `"AAC"`, ...). The JSON shape is locked by
   `VideoEncodingMixin` in `media-json`.
2. `VideoEncoding` validates the combination before it is stored: the CRF range of the codec, and
   the HLS codec allowlist (see [Validation rules](#validation-rules)).
3. `FfmpegCommandBuilder` maps the enum to an encoder name, a speed option and the rate-control
   flags, and hands the argument list to `VideoProcessor`, which runs ffmpeg.
4. The ffmpeg muxer writes the streams into `result.mp4` (with `+faststart`) or into the fMP4 HLS
   variants.

The adapter is deliberately the only place that names an encoder. A future ffmpeg build (or a
hardware encoder such as `h264_nvenc`) can be swapped in without touching the contract, the
registry, or the stored JSON.

## Rate control: CRF first, bitrate second

Every video setting has two rate-control fields:

- `constantRateFactor` (CRF) targets *quality*. A higher number means lower quality and a smaller
  file. The encoder spends bits where the picture needs them, so the resulting bitrate varies with
  the content.
- `videoBitrate` targets *bandwidth*. It is a cap/ceiling in CRF mode for every encoder here, and
  it is what the HLS master playlist's `BANDWIDTH` is derived from.

When both are set, the encoder works in constrained-quality mode: it aims for the CRF but never
exceeds the bitrate cap. For HLS this is the normal case, because every variant needs a bitrate.

When neither is set, the encoder default applies. The defaults differ per codec, which is one more
reason not to copy a CRF number from one codec to another:

| Codec | CRF range | Typical value   | Effect of +6 CRF                                  |
|-------|-----------|-----------------|---------------------------------------------------|
| H.264 | 0-51      | 23              | Roughly halves the bitrate (x264 rule of thumb)    |
| HEVC  | 0-51      | 28              | Roughly halves the bitrate, slightly differently   |
| VP9   | 0-63      | 32 (256k fallback bitrate) | About 30-40% fewer bits                |
| AV1   | 0-63      | 35 (SVT-AV1 default)       | About 30-40% fewer bits                |

The scales are **not comparable**. Measured on the integration fixture upscaled to 1280x720
(10 s, preset "medium" equivalents, CRF 30 for all four codecs):

| Codec | Size   | SSIM vs source | Encode time |
|-------|--------|----------------|-------------|
| H.264 | 799 KB | 0.9784         | 1.9 s       |
| HEVC  | 679 KB | 0.9805         | 4.2 s       |
| VP9   | 1668 KB| 0.9884         | 12.4 s      |
| AV1   | 1691 KB| 0.9916         | 5.5 s       |

The same CRF number gives VP9 and AV1 visibly more detail (and therefore bigger files) than H.264.
Choosing "AV1 at CRF 30" to shrink a file that H.264 produced at CRF 30 does the opposite. To
compare codecs, compare the quality you accept, not the CRF number.

The H.264 curve alone, same source and preset, shows what CRF does within one codec:

| CRF | Size    | SSIM   |
|-----|---------|--------|
| 18  | 2860 KB | 0.9944 |
| 23  | 1792 KB | 0.9918 |
| 28  | 1021 KB | 0.9832 |
| 38  | 278 KB  | 0.9432 |
| 45  | 121 KB  | 0.8870 |

The worker's `VideoProcessorTest` locks the qualitative part of this: a lower CRF must produce a
larger MP4 (`mp4CrfChangesTheFileSize`).

## Video codecs

### H.264 / AVC (`H264` → `libx264`)

The default. H.264 is the only video codec that every browser, phone, TV and set-top box of the
last fifteen years decodes, usually in hardware. It is the safe choice for a social feed, for
"download and share", and for the HLS fallback variant that every device must be able to play.

- **Effect:** good quality at moderate bitrates; the reference point the other codecs are measured
  against. With `-preset medium -crf 23` it stays close to the source on typical content.
- **Cost:** the fastest of the four real-world encoders, and hardware decoders make playback
  nearly free.
- **Licensing:** H.264 is not royalty-free; the patent pools (MPEG LA/VIA LA) license it. A
  commercial deployment has to check the terms.
- **Settings:** CRF 0-51; the preset names map directly to `-preset`.
- **Container:** MP4 and HLS. Apple's HLS authoring specification allows H.264 in fMP4 or MPEG-TS
  and recommends High profile over Main/Baseline.

### HEVC / H.265 (`HEVC` → `libx265`)

The Apple-first upgrade path. HEVC gives roughly the same quality as H.264 with a quarter to a half
fewer bits. It is the codec of choice when storage or bandwidth matters and the audience is
dominated by iPhones, iPads and Macs.

- **Effect:** smaller files at the same quality, or better quality at the same size, than H.264.
  The encoder is two to three times slower at the same preset.
- **Playback:** Safari plays it natively (macOS High Sierra+, iOS 11+). Chrome and Edge 107+ play
  it only when the device has a hardware decoder (macOS 11+, most Android 5+, Windows with the HEVC
  extension). Firefox does not ship it by default. A Chromium browser on a Linux desktop without
  hardware decoding cannot play it.
- **Licensing:** HEVC has several patent pools and the licensing is more fragmented than H.264;
  check it before shipping.
- **Settings:** CRF 0-51, with 28 a common default; presets map directly to `-preset`.
- **Container:** MP4 and HLS. Apple requires fMP4 for HEVC in HLS, which is exactly what the worker
  writes. The sample entry must be tagged `hvc1` in both containers; ffmpeg's default for `libx265`
  is `hev1`, and hev1 carries the parameter sets in-band, which Apple clients reject. The adapter
  therefore passes `-tag:v hvc1` for every HEVC output, and the integration test asserts the tag in
  both the MP4 and the fMP4 init segment.

### VP9 (`VP9` → `libvpx-vp9`)

The royalty-free codec of the previous generation. VP9 is what YouTube and WebRTC standardized, and
it is still the best-supported royalty-free decoder on older Android and Chromium builds.

- **Effect:** at a matched quality it is comparable to HEVC and clearly better than H.264; the
  encoder is the slowest of the four at comparable settings, especially without `-row-mt`.
- **Playback:** Chrome, Edge and Firefox play VP9 in MP4. Safari does not play VP9-in-MP4 at all; it
  only accepts VP9 in WebM, which the worker does not write. On iOS nothing plays these files.
- **Licensing:** royalty-free (Google/WebM project).
- **Settings:** CRF 0-63. CRF only means constant quality when the bitrate is zero, so the adapter
  adds `-b:v 0` when a CRF is set and no bitrate is given; with a bitrate it becomes constrained
  quality. VP9 has no `-preset`; the adapter maps the preset names to `-deadline` and `-cpu-used`
  and enables `-row-mt 1` for threading.
- **Container:** MP4 only in this worker. `VideoEncoding.Hls` rejects VP9 because Apple's HLS
  clients cannot play it; ffmpeg would mux it, but the result would be an HLS stream that breaks on
  every iPhone and Safari.

### AV1 (`AV1` → `libsvtav1`)

The current royalty-free codec and the best compressor of the catalogue. AV1 is the direction of
the industry (YouTube, Netflix, browsers), but it is also the newest decode path, and its encoders
are still much slower than H.264 (SVT-AV1 is faster than libvpx-vp9 at comparable settings).

- **Effect:** at matched quality it beats HEVC and VP9, typically by 20-30% in bitrate, and it is
  royalty-free. The SVT-AV1 encoder is much faster than libaom, which is why the adapter uses it.
- **Playback:** Chrome 70+, Firefox 67+, Edge 121+ (older Edge builds needed the AV1 extension).
  Safari 17+ plays it only on devices with an AV1 hardware decoder (A17 Pro, M3 and later). On
  older iPhones and Macs it does not play. Hardware decoding on Android and desktop GPUs is
  spreading, but software AV1 decode of 1080p is still expensive.
- **Licensing:** royalty-free (Alliance for Open Media).
- **Settings:** CRF 0-63. SVT-AV1 takes a numeric `-preset` from 0 (slowest, best) to 13 (fastest);
  the adapter maps the preset names to that scale. Only `yuv420p` and `yuv420p10le` are supported,
  and the worker always writes `yuv420p`.
- **Container:** MP4 and HLS. Apple's authoring specification lists AV1 for HLS (it added the
  container rule in 2025), so AV1 is allowed in `VideoEncoding.Hls`.

### Choosing a video codec

| Situation                                                    | Codec |
|--------------------------------------------------------------|-------|
| Default feed video, maximum reach                            | H264  |
| Apple-heavy audience, storage or bandwidth matters           | HEVC  |
| Royalty-free file that must also play on older Android/Chromium | VP9 |
| Long-term royalty-free storage and modern clients only       | AV1   |

Do not ship AV1 or HEVC as the only variant of a video that must play everywhere. Ship an H.264
fallback as a second transformation (an MP4, or an HLS transformation of its own, because one HLS
encoding has a single video codec) and add the modern codec for the clients that support it.

## Audio codecs

Audio is a small share of a social video, so the safe default (`AAC` at 96-128 kbit/s stereo) is
almost always the right answer. The other codecs exist for specific edges: low bitrate speech,
legacy playback, and lossless archival.

### AAC (`AAC` → `aac`)

AAC-LC is the default and the interoperability baseline: every browser, phone and HLS client plays
it. At 128 kbit/s stereo it is transparent for most content; 96 kbit/s is fine for speech and
casual video.

- The worker emits the native ffmpeg `aac` encoder. It accepts 7.35-96 kHz; the worker passes
  `-ar`/`-ac` through when set.
- The bitrate is a target, not a hard ceiling; VBR-ish behaviour around it is expected.
- Container: MP4 and HLS.

### Opus (`OPUS` → `libopus`)

The best quality per bit at low bitrates (48-96 kbit/s). Opus is mandatory in WebRTC and is the
right choice for speech-heavy or very small files.

- `libopus` accepts 8, 12, 16, 24 and 48 kHz; ffmpeg resamples the source, so `sampleRateHz` values
  like 44.1 kHz are converted rather than rejected.
- Playback: Chrome, Edge and Firefox play Opus in MP4. Safari only supports Opus in CAF (constant
  bitrate) and, since 18.4, in WebM; Opus in MP4 is not a safe Safari path.
- Apple's HLS authoring specification does not list Opus, so `VideoEncoding.Hls` rejects it.
- Effect: at 64 kbit/s it is clearly better than AAC at 64 kbit/s, which is why voice-first
  products use it; at 128 kbit/s the difference is small and AAC wins on reach.

### MP3 (`MP3` → `libmp3lame`)

MPEG-1 Layer III. Only useful for legacy playback or when a downstream consumer insists on MP3.

- Lame accepts 44.1/48/32/22.05/24/16/11.025/12/8 kHz and mono/stereo only; the worker's channel
  range is wider, so more than two channels is not a supported combination for MP3.
- Effect: to reach the same perceived quality it needs a noticeably higher bitrate than AAC, and the
  format adds encoder delay.
- Container: MP4 only. It is not part of Apple's HLS list, so `VideoEncoding.Hls` rejects it.

### FLAC (`FLAC` → `flac`)

Lossless. The decoded audio is bit-identical to the source, so the configured bitrate is ignored
and the output size follows the source: expect roughly half to three quarters of the PCM size for
CD-quality material, and about 1.8x an AAC 128 kbit/s file for the fixture below.

- Container: MP4 and HLS. Apple's authoring specification lists FLAC for stereo and multichannel
  lossless HLS, which is why `VideoEncoding.Hls` allows it.
- Use it for archival or for lossless audio deliverables, not for feed video.
- ffmpeg's MP4 muxer writes FLAC without `-strict experimental` on the ffmpeg 6.1 of the
  development image; `VideoSettings.allowExperimental` remains available for older muxers and for
  encoders that still need `-strict experimental`.
- The `.m4a` container of ffmpeg is the `ipod` muxer and does **not** accept FLAC or Opus. The
  worker always writes `result.mp4`, so this is only a hazard when changing the entry point.

### Measured audio sizes

10 s of stereo audio from the integration fixture (source: 1.41 Mbit/s PCM):

| Setting              | Size   |
|----------------------|--------|
| AAC 128 kbit/s       | 159 KB |
| AAC 96 kbit/s        | 120 KB |
| MP3 128 kbit/s       | 157 KB |
| Opus 96 kbit/s       | 91 KB  |
| Opus 64 kbit/s       | 65 KB  |
| FLAC (lossless)      | 280 KB |

The lossy rows are roughly `bitrate × duration`; the interesting entry is FLAC, which is about
1.8x the AAC 128 kbit/s file for this (already compressed) source and grows with the complexity of
the audio.

## Presets and encode time

`VideoEncodingPreset` keeps the x264/x265 names (`ultrafast` ... `placebo`). The adapter translates
them for the encoders that use a different scale, so a preset keeps its meaning whatever the codec:

| Preset      | H.264 / HEVC `-preset` | VP9 `-deadline` / `-cpu-used` | SVT-AV1 `-preset` |
|-------------|------------------------|-------------------------------|-------------------|
| `ultrafast` | ultrafast              | realtime / 8                  | 13                |
| `superfast` | superfast              | realtime / 7                  | 12                |
| `veryfast`  | veryfast               | realtime / 6                  | 11                |
| `faster`    | faster                 | realtime / 5                  | 10                |
| `fast`      | fast                   | good / 5                      | 9                 |
| `medium`    | medium                 | good / 4                      | 8                 |
| `slow`      | slow                   | good / 2                      | 6                 |
| `slower`    | slower                 | good / 1                      | 5                 |
| `veryslow`  | veryslow               | best / 0                      | 2                 |
| `placebo`   | placebo                | best / 0                      | 0                 |

VP9 also gets `-row-mt 1`; without it libvpx encodes a single tile row and leaves most cores idle.
The encode-time ratio between neighbouring presets is roughly 2x, and `placebo` can be an order of
magnitude slower than `veryslow` for a sub-percent quality gain. A worker should normally use
`veryfast` to `fast` for user uploads and reserve `slow`/`slower` for offline batch jobs.

The 720p comparison above (same CRF, medium-equivalent presets) shows the cost ordering:
H.264 1.9 s, HEVC 4.2 s, AV1 5.5 s, VP9 12.4 s for 10 s of 720p on the development machine.

## Keyframes, frame rate and HLS segments

`groupOfFrames` and `frameRate` do more than change the file size; they decide whether HLS segments
start on a keyframe:

- MP4 keeps `groupOfFrames` as the encoder's GOP length. A longer GOP means fewer keyframes, a
  smaller file and slower seeking.
- HLS sets `-g` to `groupOfFrames`, or to `segmentSeconds × frameRate` when it is not set, and (for
  libx264 only) `-sc_threshold 0`. Segment boundaries must be keyframes for a player to switch
  variants and to start decoding a segment independently; `independent_segments` is set on the HLS
  output. The other three encoders log `-sc_threshold` as an unused option, so the adapter emits it
  only for libx264 and relies on `-g` elsewhere.
- Extra scene-cut keyframes are harmless (they shorten segments); a GOP longer than the segment is
  not: the muxer then emits a longer segment, which breaks the target duration and the bandwidth
  estimate.

`frameRate` is a real re-encode to the given rate, not a metadata change. For HLS the encoder falls
back to the source frame rate when it is not set, because the GOP calculation needs a value.

## Container and client support

### MP4 (`result.mp4`)

| Codec | Chrome / Edge | Firefox | Safari |
|-------|---------------|---------|--------|
| H.264 | yes           | yes     | yes    |
| HEVC  | hardware decoder only | no (Nightly, Windows hardware only) | yes (macOS 11+, iOS 11+) |
| VP9   | yes           | yes     | no (Safari plays VP9 only in WebM) |
| AV1   | yes (70+/121+) | yes (67+) | hardware decoder only (iOS 17+/macOS 14+, A17/M3) |

| Audio | Chrome / Edge | Firefox | Safari |
|-------|---------------|---------|--------|
| AAC   | yes           | yes     | yes |
| Opus  | yes           | yes     | no (CAF/WebM only) |
| MP3   | yes           | yes     | yes |
| FLAC  | yes (56+)     | yes (51+) | yes (11+) |

HEVC in MP4 additionally needs the `hvc1` sample entry (the adapter writes it). AV1 in MP4 uses the
`av01` entry and VP9 uses `vp09`; ffmpeg writes both tags automatically and the integration test
probes them.

### HLS (`master.m3u8`)

The HLS path is constrained by Apple's authoring specification, because "HLS" in practice means
"playable on Apple clients". ffmpeg would happily mux codecs that Apple clients cannot decode, so
`VideoEncoding.Hls` enforces the allowlist:

| Allowed | Rejected |
|---------|----------|
| Video: H264, HEVC, AV1 | VP9 |
| Audio: AAC, FLAC | OPUS, MP3 |

- H.264 may be carried in fMP4 or MPEG-TS; HEVC and AV1 must be fMP4. The worker always writes
  fMP4/CMAF (`.m4s` segments plus an init segment) and marks the segments `independent_segments`.
- The spec allows AAC-LC, HE-AAC v1/v2, xHE-AAC, Apple Lossless and FLAC for stereo audio, and adds
  AC-3/E-AC-3 for multichannel. The catalogue exposes AAC and FLAC; AC-3 is not exposed because the
  port has no way to describe the channel layout and because browsers cannot decode it anyway.
- The worker does not write the `CODECS` attribute of the master playlist; players read the codec
  from the init segment. If a future player requires `CODECS`, add it per variant in
  `FfmpegCommandBuilder`.
- Every track must resolve to a video bitrate because the master playlist's `BANDWIDTH` comes from
  it; a CRF-only HLS variant is rejected by the domain.

### Rule of thumb

Use H.264/AAC for anything that has to play everywhere. Use HEVC when the audience is Apple-heavy
and the file size matters. Use AV1 only with an H.264 fallback (a second MP4 or a second HLS
transformation). Use VP9, Opus and MP3 only for deliberate legacy or royalty-free requirements, and
never in HLS.

## Validation rules

`VideoEncoding` is the first line of defence: it rejects a specification before it is stored in the
registry or sent to the worker.

| Rule | Where |
|------|-------|
| CRF 0-51 for H264/HEVC, 0-63 for VP9/AV1 | `VideoSettings` |
| CRF 0-63 on a track, narrowed to the playlist codec in `Hls` | `HlsTrack` + `Hls` |
| HLS video codec ∈ {H264, HEVC, AV1} | `Hls` |
| HLS audio codec ∈ {AAC, FLAC} unless audio is disabled | `Hls` |
| Every HLS track resolves to a video bitrate | `Hls` |
| At most 10 tracks, unique filesystem-safe names | `Hls` |
| `audioBitrate` on a track requires enabled audio | `Hls` |
| `segmentSeconds` 1-60 | `Hls` |
| Bitrates positive, frame rate 1-240, GOP positive, 1-8 audio channels | `VideoSettings` / `AudioSettings` |

A codec that is not in the catalogue is rejected by Jackson when the stored JSON is read, because
the enum is the discriminator value.

## What the adapter emits

| Option | H264 | HEVC | VP9 | AV1 |
|--------|------|------|-----|-----|
| `-vcodec` | `libx264` | `libx265` | `libvpx-vp9` | `libsvtav1` |
| speed | `-preset <name>` | `-preset <name>` | `-deadline`, `-cpu-used`, `-row-mt 1` | `-preset <0-13>` |
| quality | `-crf <0-51>` | `-crf <0-51>` | `-crf <0-63>`, `-b:v 0` when no bitrate | `-crf <0-63>` |
| bandwidth | `-b:v` | `-b:v` | `-b:v` | `-b:v` |
| HEVC tag | - | `-tag:v hvc1` (MP4 and HLS) | - | - |
| pixels | `-pix_fmt yuv420p` | `-pix_fmt yuv420p` | `-pix_fmt yuv420p` | `-pix_fmt yuv420p` |

Audio: `-acodec` is `aac`, `libopus`, `libmp3lame` or `flac`, with `-b:a`, `-ac` and `-ar` applied
when the settings carry them. HLS replaces the output-level rate control with per-variant
`-b:v:N`, `-crf:v:N` and `-b:a:N`.

The examples below show the codec-relevant part of the commands the adapter builds; the maps, the
file layout and the playlist options are the same for every codec and are omitted here.

```bash
# MP4, H.264 + AAC
ffmpeg -y -i source.mp4 -vcodec libx264 -pix_fmt yuv420p -preset veryfast -crf 23 \
  -acodec aac -b:a 128000 -map 0:v:0 -map 0:a:0? -movflags +faststart result.mp4

# MP4, HEVC + Opus, tagged for Apple
ffmpeg -y -i source.mp4 -vcodec libx265 -pix_fmt yuv420p -preset fast -crf 28 \
  -acodec libopus -b:a 96000 -map 0:v:0 -map 0:a:0? -tag:v hvc1 -movflags +faststart result.mp4

# HLS, AV1 + FLAC, one variant
ffmpeg -y -i source.mp4 -vcodec libsvtav1 -pix_fmt yuv420p -preset 9 \
  -hls_time 6 -hls_segment_type fmp4 -hls_playlist_type vod -hls_flags independent_segments \
  -g 180 -acodec flac -b:v:0 800000 -crf:v:0 35 -map 0:v:0 -map 0:a:0 \
  out/var-%v/index.m3u8
```

`allowExperimental` maps to `-strict experimental` on the output. None of the codecs above needs it
on ffmpeg 6.1, but it stays available for older muxers and for encoders that are still marked
experimental.

## Reproducing the measurements

The tables were produced from the integration fixture
(`src/integrationTest/resources/video.mp4`, 320x240, 10 s) once as-is and once upscaled to 1280x720
with `scale=1280:720:flags=lanczos`. Sizes come from `stat`, quality from ffmpeg's `ssim` filter
against the source, and time from `/usr/bin/time` on an idle machine:

```bash
ffmpeg -i fixture.mp4 -vf scale=1280:720:flags=lanczos -an src720.mp4
ffmpeg -i src720.mp4 -an -c:v libx264 -preset medium -crf 30 out.mp4
ffmpeg -i out.mp4 -i src720.mp4 -lavfi '[0:v][1:v]ssim' -f null -
```

The SSIM comparison favours H.264 slightly because the fixture is itself an H.264 encode and SSIM
rewards reproducing the same artefacts. Use it to compare settings of one codec, not as an absolute
quality ranking between codecs.

The behavior lock for all of this is `VideoProcessorTest` in the `integrationTest` suite, which
encodes the fixture with each video and audio codec, probes the streams, and copies every output to
`build/reports/transformations/` for inspection. Run it through
`modules/media/deployment/test-video-transformations.bash`.

## Sources

- FFmpeg encoder help of the development image: `ffmpeg -h encoder=libx264`, `libx265`,
  `libvpx-vp9`, `libsvtav1`, `aac`, `libopus`, `libmp3lame`, `flac` (option names and ranges).
- MDN, [Web video codec guide](https://developer.mozilla.org/en-US/docs/Web/Media/Guides/Formats/Video_codecs)
  and [Web audio codec guide](https://developer.mozilla.org/en-US/docs/Web/Media/Guides/Formats/Audio_codecs).
- [caniuse](https://caniuse.com/) entries for HEVC, AV1, Opus and FLAC (browser versions and the
  hardware-decoder caveats).
- Apple, [HTTP Live Streaming authoring specification for Apple devices](https://developer.apple.com/streaming/hls-authoring-specification-for-apple-devices.html)
  (video codecs H.264/HEVC/AV1, fMP4 requirements, audio codec list; revision 2025-06-24).
- FFmpeg wiki, Encode/H.264, Encode/H.265, Encode/VP9 and Encode/AV1 (CRF and preset guidance).
