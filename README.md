# <img alt="app icon" src=".github/assets/app_icon.svg" width="48" /> mpvKt
A media player for Android based on [mpv-android](https://github.com/mpv-android/mpv-android) aiming to provide a *nicer* user interface over the original.

Maintained by Rahul482694. This is a fork of the upstream mpvKt (Apache-2.0); licence text is unchanged. Everything upstream ships is here unchanged apart from the additions below.

[![Build](https://github.com/Rahul482694/mpvKt/actions/workflows/build.yml/badge.svg)](https://github.com/Rahul482694/mpvKt/actions/workflows/build.yml)

## What this fork adds

- **Online subtitles from Wyzie Subs.** In the player's subtitle sheet, *Download subtitles* searches [sub.wyzie.io](https://sub.wyzie.io) for the file that is playing: the file name is cleaned into a title, Cinemeta turns it into an IMDb id (with season and episode for series), and the results show language, format, release name, hearing-impaired flag and download count. The one you pick is saved in the app-private `files/subtitles/` folder as `Movie_Name-en-<id>.srt` (language code varies), loaded into mpv straight away, not visible in a file manager, and deleted when the app is uninstalled. A free key from [sub.wyzie.io/redeem](https://sub.wyzie.io/redeem) (1,000 requests a day) goes in Preferences -> Subtitles, or in the sheet the first time it is opened.
- **Media library home screen.** The home screen lists only the video files on the device (all video types, no audio) in a two-column grid (or a vertical list, switchable with the icon next to search and remembered) with thumbnails, duration badges, resolution and size, and a search field. Partly watched videos show a small plain progress bar under the title; finished or near-finished videos show a watched tick. Both are remembered across app restarts, and tapping a video resumes where it left off. Pick a file and Open file picker moved to icons in the top bar. Press and hold any video for its menu: play, play from start, mark watched/unwatched, file info, share, rename and delete (with confirmation). There are no three-dot buttons.
- **Direct links.** A floating button opens the Open URL dialog. If a link is already copied, it is pasted in automatically. Page links (YouTube and similar) are resolved with the bundled yt-dlp, which is warmed up and auto-updated from the nightly channel in the background when the home screen opens (never blocking playback), resolves with yt-dlp's current default YouTube clients, caches resolved links for a few hours so re-opening is instant, and keeps a working Cancel button with at most one format retry; if resolving fails with a stale extractor it updates yt-dlp and retries once. (update-on-launch approach inspired by Seal/YTDLnis, resolved-link caching by NewPipe, format selection by mpv's ytdl_hook). Settings → yt-dlp shows the current version, lets you choose the Nightly or Stable (normal) channel, update fully right away with Update yt-dlp now, and toggle weekly auto-update; separate video+audio formats play with the audio as an external track, and errors are shown as one short line; direct media links play as-is. Previously added links are saved under *Recent links* with a *Resume at hh:mm:ss* entry that continues where playback stopped, and finished links are marked watched.
- **In-app updates.** Every time the app opens (and from Settings → About → Check for updates), the app checks Rahul482694/mpvKt GitHub releases and, when a newer version exists, prompts to download and install the correct APK for the phone's ABI. Later hides the prompt for that session only; the next app open asks again until the update is installed. Offline checks fail silently.
- **In-player quality, audio and subtitles.** The top-right player controls open subtitle, audio and quality sheets directly during playback. For page links (YouTube and similar) the quality sheet lists the heights the source offers; tapping one re-resolves the same link at that height and resumes at the same position (paused stays paused), and the choice becomes the saved quality. HLS/DASH streams with several video variants switch variant in place. Local files show their fixed resolution instead of fake options. Audio/subtitle rows show language, codec and channels, the current track is marked, subtitles have an explicit Off row, and long-press still sets a secondary subtitle.
- **Background caching.** Network videos keep fetching ahead on disk while paused or while the app is in the background (foreground service with notification), so jumping forward inside the cached range is instant. The seekbar shows three levels: played in full solid colour with the thumb on it, cached-ahead in the same colour at about 50% opacity, and uncached as a faint track. Settings → yt-dlp has the Background caching toggle (on by default) and a 256/512/1024 MB cache size limit. Local files are not cached, and closing/stopping playback stops fetching.
- **Delete and rename act on the real file.** Delete removes the actual file from storage (not only its MediaStore row, which on Android 10 could leave the file behind) and only reports the freed size after verifying both the file and the row are gone. There is one confirmation: Android's consent dialog when Android requires it, otherwise the app's own dialog. A one-time broad-access grant (manage-media on Android 12+, all-files on Android 11, from the long-press menu) removes the per-file Android dialog, like VLC; on Android 10 Android's per-file Allow dialog is the single confirmation. Rename renames the real file and keeps the watched/progress state under the new name.
- **Its own package id**, `io.github.rahul482694.mpvkt`, so it installs next to an F-Droid or Play copy of mpvKt instead of replacing it.

## What's new in 1.1.13
- Optional all-files access, like VLC (Android 11+): a new opt-in in Settings > Advanced and in a file's menu ("Allow all-files access (optional, like VLC)") opens Android's all-files-access switch. If you turn it on, Delete and Rename work directly (MediaStore entry first, then the real file, verified gone) with only the app's own confirmation — no per-file Android dialog. It is never requested on launch and stays off unless you allow it. Android 10 has no such permission, so the A7 keeps the per-file Allow consent flow from 1.1.12.
- The HQ quality button now shows only for yt-dlp content (YouTube and other resolved page links with selectable heights). Local files and direct links no longer show it, same as normal local playback.
- Version 1.1.13 (versionCode 15).

## What's new in 1.1.12
- Delete on Android 10: the Allow dialog now actually appears. The v1.1.11 log from a Galaxy A7 showed MediaStore throwing RecoverableSecurityException, but the app's typed check for that exception did not match it, so the consent intent was never extracted, no dialog launched, and verification timed out with the file untouched. The consent sender is now also extracted by class-name match plus reflection as a fallback, the launch is logged (stage=consent-launch) and guarded, verification runs only from the consent result (Allow deletes file + row then verifies; cancel keeps the file with a cancelled message, no failure toast), and the WRITE_EXTERNAL_STORAGE stage is logged whether it was already granted or had to be requested. The same extraction fallback covers rename consent on Android 10.
- Version 1.1.12 (versionCode 14).

## What's new in 1.1.11
- Two subtitles at once: tap a subtitle for primary (#1), tap a second for secondary (#2), tap a selected one to remove it (the other is promoted), tap a third to replace the secondary, and Off clears both. Previously the checkboxes implied multiple selection but tapping always replaced the single subtitle; the second subtitle was only reachable by long-press. Long-press still sets the secondary directly. mpv shows at most two subtitles, so two is the limit.
- Track rows cleaned up on both sheets: names are now just the clean language/title ("English", "Hindi (auto-dubbed)") instead of "Subtitle #1 (en)", and the number (#1/#2 selection for subtitles, track number for audio) sits at the far end of the row instead of floating mid-row.
- Download subtitles 404 fixed: the app sent the playing file's name as Wyzie's `fileName` filter, which Wyzie answers with 404 "No matching release found" whenever no release name matches the file name — almost always. It now sends it as the `video` scoring parameter instead, normalizes preferred languages from mpv's three-letter codes (eng, hin) to the two-letter codes Wyzie wants (en, hi), and shows Wyzie's own error message instead of a bare "error 404".
- Delete repaired again from the Android 10 audit: failures are no longer swallowed — each stage (consent attempt, post-consent delete, verify) is logged with row count, file-exists before/after and exception, and the toast names the failing stage; the pending delete survives rotation/process death; Files-collection entries are normalized to the Video collection; Android 10 requests WRITE_EXTERNAL_STORAGE so the real file can actually be removed after Allow (previously the row could go while the file stayed orphaned); a row-gone-but-file-remains orphan is reported distinctly; only real DATA paths decide whether a file is gone; Android 11+ verifies only after the system delete instead of re-deleting.
- Subtitle/audio slot detection fixed: mpv's sid/secondary-sid/aid are string properties ("no"/"auto"/number), and reading them as integers failed in the log and broke primary/secondary detection; they are now parsed from string. (YouTube timedtext HTTP 429 in the same log is YouTube rate-limiting caption fetches, not an app bug.)
- Version 1.1.11 (versionCode 13).

## What's new in 1.1.10
- Delete flow order fixed (found testing 1.1.9 on Android 10): Android's Allow dialog is now the first and only confirmation, with no error toast before it and no extra write-permission dialog; tapping Allow completes the deletion in the same flow, and only then is success reported. Previously the app tried deleting first, could remove the MediaStore row while the file stayed in storage, reported "Not deleted", and only then showed the Allow dialog.
- Player top-right buttons (chapters, subtitles, audio track, video quality, more) now have proper labels for accessibility and automation; previously they were unlabelled icons.
- Quality sheet is scrollable and height-capped, so in landscape every quality (2160p down to 144p) is reachable by scrolling instead of rows overlapping past the bottom of the screen.
- Audio/subtitle track names are cleaned: when mpv reports a raw stream URL as the track title (the googlevideo query-string pile of text), the row now shows a clean label like "Audio #1 (eng) · opus · stereo · 48 kHz"; real human-readable titles are kept, and long titles ellipsize at two lines.
- YouTube auto-generated subtitles now appear: videos whose only captions are YouTube's speech-recognition track (plus its auto-translations into the phone's language, English and Hindi) previously showed no subtitles at all, because auto-generated tracks were filtered out. Subtitle rows show a clean name only, like "English (auto-generated)" — no URLs or codec text. Works on both the NewPipe and yt-dlp resolve paths, and quality switches keep the tracks.
- Every YouTube audio track now appears in the audio sheet exactly like YouTube's own menu — original, officially dubbed, auto-dubbed (AI), descriptive and secondary — with clean language names ("English (original)", "Hindi", "Hindi (auto-dubbed)"), instead of only the original audio. Tapping a language switches in place, keeping position, quality and subtitles; a quality switch keeps the chosen language. Works on both the NewPipe and yt-dlp resolve paths.
- Emulator test updated for the one-confirmation delete flow and the quality button; login/DRM/rate-limited sources are reported as expected skips instead of failures.
- Version 1.1.10 (versionCode 12).

## What's new in 1.1.9
- Delete fixed: the real file is removed from storage and verified gone (previously it could disappear from the list but stay in storage), with one confirmation instead of app + Android dialogs. Rename renames the real file and keeps progress; duplicate copies with the same name and size both show.
- Update prompt on every app open when a newer GitHub release exists; Later only hides it for that session.
- In-player quality control (re-resolve page links at the chosen height, switch HLS/DASH variants, fixed notice for local files), plus direct audio/subtitle sheets with codec/channel details and a subtitle Off row.
- Background caching for network videos (disk cache, fetching continues while paused/backgrounded), cached range on the seekbar at about 50% opacity, toggle and size limit in Settings → yt-dlp.
- Version 1.1.9 (versionCode 11).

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
This fork's work lives on the `media-library` branch; `main` is left untouched. Pushing to `media-library` runs the Build and emulator-test workflows. Tagging a version (for example `v1.1.9`) on `media-library` triggers the workflow that builds the signed arm64-v8a and armeabi-v7a APKs and publishes them on the Releases page. Current version: 1.1.11.

## Acknowledgments
- [mpv-android](https://github.com/mpv-android) for the base mpv library to use for this project.

<!-- CI: Build and Media library emulator test run on pushes to media-library. -->

## Licence note

From 1.1.8 the app includes NewPipe Extractor (GPL-3.0), so builds that are shared must be distributed under GPL-3.0.
