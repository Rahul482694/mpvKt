# <img alt="app icon" src=".github/assets/app_icon.svg" width="48" /> mpvKt
A media player for Android based on [mpv-android](https://github.com/mpv-android/mpv-android) aiming to provide a *nicer* user interface over the original.

This is a fork of [abdallahmehiz/mpvKt](https://github.com/abdallahmehiz/mpvKt) (Apache-2.0), made by Abdallah Mehiz. Everything upstream ships is here unchanged apart from the additions below.

[![Build](https://github.com/Rahul482694/mpvKt/actions/workflows/build.yml/badge.svg)](https://github.com/Rahul482694/mpvKt/actions/workflows/build.yml)

## What this fork adds

- **Online subtitles from Wyzie Subs.** In the player's subtitle sheet, *Download subtitles* searches [sub.wyzie.io](https://sub.wyzie.io) for the file that is playing: the file name is cleaned into a title, Cinemeta turns it into an IMDb id (with season and episode for series), and the results show language, format, release name, hearing-impaired flag and download count. The one you pick is saved in the app's subtitle folder and loaded into mpv straight away. A free key from [sub.wyzie.io/redeem](https://sub.wyzie.io/redeem) (1,000 requests a day) goes in Preferences -> Subtitles, or in the sheet the first time it is opened.
- **Media library home screen.** The home screen lists the videos on the device in a two-column grid with thumbnails, duration, resolution and size, with a search field and a watched tick. Pick a file and Open file picker moved to icons in the top bar.
- **Direct links.** A floating button opens the Open URL dialog. A link can be pasted from the clipboard, network streams are resolved with yt-dlp, and recent links are saved with a *Resume at hh:mm:ss* entry that continues where playback stopped.
- **Its own package id**, `io.github.rahul482694.mpvkt`, so it installs next to an F-Droid or Play copy of mpvKt instead of replacing it.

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

The original app is available from the [upstream releases page](https://github.com/abdallahmehiz/mpvKt/releases) or one of the official sources listed below:

[<img src="https://fdroid.gitlab.io/artwork/badge/get-it-on-en.svg" height="80">](https://f-droid.org/en/packages/live.mehiz.mpvkt/)
[<img src="https://gitlab.com/IzzyOnDroid/repo/-/raw/master/assets/IzzyOnDroid.png" height="80">](https://apt.izzysoft.de/fdroid/index/apk/live.mehiz.mpvkt)
[<img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" height="80">](https://play.google.com/store/apps/details?id=live.mehiz.mpvkt)

## Acknowledgments
- [mpv-android](https://github.com/mpv-android) for the base mpv library to use for this project.
