# Changelog

## 0.5.0 - 2026-12-17

- Android: the core's `<MediaPlayer>` with `preloadSeconds()` or
  `startBufferMs()` plays through this package's ExoPlayer. PAM Native 1.58.0
  ships no Media3 and asks plugins for that player
  (`dev.pam.nativeapp.media.PamBufferedPlaybacks`); `VideoPlayerFactory`
  installs it. The player follows the host's media network policy (retries,
  `Retry-After` and the per-host pause shared with images). Requires
  `pushinbr/pam-native` 1.58.0 or newer. **Migration:** an app that sets
  `preloadSeconds()` or `startBufferMs()` on Android installs this package to
  keep its forward buffer.
- Android: Media3 1.10.1 for ExoPlayer, DASH, HLS and UI (was 1.9.3), the
  version the other Media3 plugins use. A package test keeps the test harness
  on the version of `pam-native.plugin.json`.
- Android: a standalone Gradle harness (`android/`) compiles, lints and runs
  the instrumented tests: MP4 and HLS through the buffered player, Retry-After,
  host pause and permanent versus transient failures.
- Android: the minimum is API 24 (was 26), so an app with `android.minSdk: 24`
  can install the package. Media3 1.10.1 supports API 23 and the code uses no
  API above 24; CI runs the instrumented tests on API 24 and API 36.
- Android: HLS with fragmented MP4 segments addressed by byte range
  (`EXT-X-MAP` and `EXT-X-BYTERANGE` over one file) has an instrumented test.
  The platform `MediaPlayer` the core falls back to rejects that source.
- Android: a remote playlist can open only `http`, `https` and `data:` sources,
  not files, content providers or sockets of the device. Clear-text HTTP that
  the app forbids fails at once instead of being retried as a network error.
- Package: the Composer archive leaves out the CI workflows, the tests and the
  Android test harness.

## 0.4.1 - 2026-11-11

- Android: `VideoPlayerFactory` opts in to Media3's unstable APIs itself
  (`@OptIn(UnstableApi::class)`) instead of being annotated `@UnstableApi`,
  so apps that register the player no longer fail Android lint with
  `UnsafeOptInUsageError` in the generated view registry.

## 0.4.0 - 2026-10-04

- Render external WebVTT, SRT and TTML subtitles on iOS through the AVKit content overlay. Subtitle loading is asynchronous, cancellable, and limited to 2 MiB, 10,000 cues and 2,048 UTF-8 bytes per TTML cue.
- Resolve each local video and subtitle path component before accepting it inside the iOS application sandbox. Reject XML entity declarations in TTML and require a successful HTTPS response for remote subtitles.
- Reuse the iOS progress observer when the interval does not change and handle indefinite or invalid playback times without integer conversion crashes.
- Reject unsupported DRM schemes on iOS with a native playback error; changing the scheme reloads the player, while an initial empty source stays idle.
- Recreate the iOS FairPlay player item when its certificate URL, license URL, content ID or authorization changes.
- Reload Android media when DRM settings change, clear playback when the source becomes empty, and suppress repeated errors for the same invalid media request.
- Support PAM Native 1.x while retaining the existing 0.8–0.10 compatibility ranges. Document HLS support on both platforms and DASH support on Android.
- Add focused macOS Swift checks for subtitle parsing, size limits, invalid player times and sandbox paths, plus Android Kotlin load-policy checks.

## 0.3.1 - 2026-08-24

- Document the canonical Composer installation and removal workflow.

## 0.3.0 - 2026-08-23

- Add Widevine and ClearKey playback on Android and FairPlay playback on iOS.
- Add external subtitle configuration, playback rate, bitrate and buffer controls. Android rendered external subtitle files in this release; iOS rendering arrives in 0.4.0.
- Add PHPStan level 9 and plugin conformance checks.

## 0.2.0 - 2026-08-23

- Support PAM Native 0.8 on PHP 8.5 and adopt Apache 2.0 licensing.
- Add the ecosystem publication gate and installed dependency checks.

## 0.1.0 - 2026-08-01

- Initial public release of the documented PAM Native package contract.
- Add bounded input validation, sequential integer protocol enums, automated
  package tests, and PHP 8.4/8.5 continuous integration.
