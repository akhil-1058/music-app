# OpenWave — Android alpha foundation (working title)

This is an original native Android source project, not the Spotify or BitChord UI. No music recordings are bundled. The alpha is intended to play user-selected files from device storage. It has library import/search, favourites, a Media3 player service, playback controls, queue insertion/removal/reordering and local persistence. Radio is deliberately excluded.

## Build status
Source-only handoff. The Android SDK, Gradle and an Android emulator were unavailable in the authoring environment, so the project has not been compiled, linted or tested on a phone. Do not describe it as a working APK until CI succeeds. A GitHub Actions workflow is included.

## Build without Android Studio
1. Create an empty GitHub repository (prefer private during alpha).
2. Extract this archive and upload all files with the repository root containing settings.gradle.kts and .github/workflows/android.yml.
3. In Actions, choose Build Android test APK, run it on the main branch, and download the OpenWave-test-apk artifact if the build succeeds.
4. Extract the APK and install on a test Android device. The debug signing key is for testing only. Use a dedicated protected release key for public distribution.

## First device test
- Import a few audio files you are authorized to use.
- Play, pause, seek, skip, shuffle, repeat; verify sound continues when the screen is locked.
- Add a track next and to the end, reorder and remove tracks, clear queue.
- Relaunch and verify library/queue persistence. Check missing or moved media.
- Check accessibility and display on small screens. Report issues with steps and screenshots.

## Roadmap / gates
- Online catalogue: validate available music providers' actual permissions, geographic coverage, track-level stream/download eligibility and expected costs first. Audius is a candidate for authorized third-party streaming, not a guarantee of full mainstream coverage. No provider is connected in this alpha.
- Add artist/album pages, multilingual discovery, playlists, download manager (eligible content only), recommendations, lyrics (authorized), local listening analytics, themes, equalizer, crossfade, queue undo and drag reorder.
- Public distribution: verify applicable Android developer rules, upstream dependency licenses, privacy notices, release signing, checksums, APK updates and user documentation. No paid backend initially.
- Do not bypass provider restrictions, advertising, access controls or download restrictions.

No app name or package identity is finalized.

## 0.2 alpha — online discovery
- The Home and Search screens optionally connect to the official Audius public API after the listener sees the provider terms and privacy policy.
- Only publicly streamable, non-gated tracks are displayed; playback uses the official stream endpoint and relies on the provider's access decisions. No hosted music, credential bypass, download or automatic fallback.
- Online search, trending, artist names/artwork, queue integration and on-device search are included. The catalog has independent artists and does not promise mainstream coverage or all languages.
- Online streaming requires connectivity. Disconnect Audius to remove online queue items. No paid service or secret is embedded.
- Version 0.2 must be built and tested on the device before being considered stable.
