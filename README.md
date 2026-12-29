# <img alt="app icon" src=".github/assets/app_icon.svg" width="48" /> mpvKt
A media player for Android based on [mpv-android](https://github.com/mpv-android/mpv-android) aiming to provide a *nicer* user interface over the original.

Maintained by Rahul482694. This is a fork of the upstream mpvKt (Apache-2.0); licence text is unchanged. Everything upstream ships is here unchanged apart from the additions below.

[![Build](https://github.com/Rahul482694/mpvKt/actions/workflows/build.yml/badge.svg)](https://github.com/Rahul482694/mpvKt/actions/workflows/build.yml)

## What this fork adds

- **Online subtitles from Wyzie Subs.** In the player's subtitle sheet, *Download subtitles* searches [sub.wyzie.io](https://sub.wyzie.io) for the file that is playing: the file name is cleaned into a title, Cinemeta turns it into an IMDb id (with season and episode for series), and the results show language, format, release name, hearing-impaired flag and download count. The one you pick is saved in the app-private `files/subtitles/` folder as `Movie_Name-en-<id>.srt` (language code varies), loaded into mpv straight away, not visible in a file manager, and deleted when the app is uninstalled. A free key from [sub.wyzie.io/redeem](https://sub.wyzie.io/redeem) (1,000 requests a day) goes in Preferences -> Subtitles, or in the sheet the first time it is opened.
- **Media library home screen.** The home screen lists only the video files on the device (all video types, no audio) in a two-column grid (or a vertical list, switchable with the icon next to search and remembered) with thumbnails, duration badges, resolution and size, and a search field. Partly watched videos show a small plain progress bar under the title; finished or near-finished videos show a watched tick. Both are remembered across app restarts, and tapping a video resumes where it left off. Pick a file and Open file picker moved to icons in the top bar. Press and hold any video for its menu: play, play from start, mark watched/unwatched, file info, share, rename and delete (with confirmation). There are no three-dot buttons.
- **Direct links.** A floating button opens the Open URL dialog. If a link is already copied, it is pasted in automatically. Page links (YouTube and similar) are resolved with the bundled yt-dlp, which is warmed up and auto-updated from the nightly channel in the background when the home screen opens (never blocking playback), resolves with yt-dlp's current default YouTube clients, caches resolved links for a few hours so re-opening is instant, and keeps a working Cancel button with at most one format retry; if resolving fails with a stale extractor it updates yt-dlp and retries once. (update-on-launch approach inspired by Seal/YTDLnis, resolved-link caching by NewPipe, format selection by mpv's ytdl_hook). Settings → yt-dlp shows the current version, lets you choose the Nightly or Stable (normal) channel, update fully right away with Update yt-dlp now, and toggle weekly auto-update; separate video+audio formats play with the audio as an external track, and errors are shown as one short line; direct media links play as-is. Previously added links are saved under *Recent links* with a *Resume at hh:mm:ss* entry that continues where playback stopped, and finished links are marked watched.
- **In-app updates.** On start (once a day) and from Settings → About → Check for updates, the app checks Rahul482694/mpvKt GitHub releases and offers to download and install the correct APK; Later dismisses that version.
- **Its own package id**, `io.github.rahul482694.mpvkt`, so it installs next to an F-Droid or Play copy of mpvKt instead of replacing it.

## What's new in 1.1.8
- YouTube links now resolve with the NewPipe Extractor (the extractor the NewPipe app uses) instead of yt-dlp, so playback starts much sooner; yt-dlp still handles other page links.
- Updated player controls, sheets, subtitle tracks and playback service.
- Version 1.1.8 (versionCode 10).

## What's new in 1.1.7
- Updated player and playback service (MediaPlaybackService, PlayerActivity, gestures, seekbar and player view model).
- Updated network-stream handling and home screen (direct links, Recent links and resume).
- Updated yt-dlp settings screen and audio/advanced preferences.
- Subtitle file-name parsing and in-app update handling refreshed.
- Version 1.1.7 (versionCode 9). The media library, Wyzie subtitles and yt-dlp features above are unchanged in purpose.

## Additional features
- Nicer player UI
- Better playback history implementation
- Easier customization
- Sleep timer, Speed presets
- Smoother PiP

## Showcase

<img src="/fastlane/metadata/android/en-US/images/phoneScreenshots/1_en-US.png" width="24%" /> <img src="/fastlane/metadata/android/en-US/images/phoneScreenshots/2_en-US.png" width="24%" /> <img src="/fastlane/metadata/android/en-US/images/phoneScreenshots/3_en-US.png" width="24%"> <img src="/fastlane/metadata/android/en-US/images/phoneScreenshots/4_en-US.png" width="24%" />
<img src="/fastlane/metadata/android/en-US/images/phoneScreenshots/5_en-US.png" width="49%" /> <img src="/fastlane/metadata/android/en-US/images/phoneScreenshots/6_en-US.png" width="49%" />
<img src="/fastlane/metadata/android/en-US/images/phoneScreenshots/7_en-US.png" width="49%" /> <img src="/fastlane/metadata/android/en-US/images/phoneScreenshots/8_en-US.png" width="49%" />

## Installation
Download the APK from this fork's [Releases](https://github.com/Rahul482694/mpvKt/releases): `mpvKt-v<version>-arm64-v8a.apk` for most phones, `armeabi-v7a` for older 32-bit devices. Android 7.0 or newer. A debug build is attached to each release as well.

Upstream builds are available from the official sources listed below:

[<img src="https://fdroid.gitlab.io/artwork/badge/get-it-on-en.svg" height="80">](https://f-droid.org/en/packages/live.mehiz.mpvkt/)
[<img src="https://gitlab.com/IzzyOnDroid/repo/-/raw/master/assets/IzzyOnDroid.png" height="80">](https://apt.izzysoft.de/fdroid/index/apk/live.mehiz.mpvkt)
[<img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" height="80">](https://play.google.com/store/apps/details?id=live.mehiz.mpvkt)

## Building and releases
This fork's work lives on the `media-library` branch; `main` is left untouched. Pushing to `media-library` runs the Build and emulator-test workflows. Tagging a version (for example `v1.1.8`) on `media-library` triggers the workflow that builds the signed arm64-v8a and armeabi-v7a APKs and publishes them on the Releases page. Current version: 1.1.8.

## Acknowledgments
- [mpv-android](https://github.com/mpv-android) for the base mpv library to use for this project.

<!-- CI: Build and Media library emulator test run on pushes to media-library. -->

## Licence note

From 1.1.8 the app includes NewPipe Extractor (GPL-3.0), so builds that are shared must be distributed under GPL-3.0.
