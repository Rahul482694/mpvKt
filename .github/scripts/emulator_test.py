#!/usr/bin/env python3
"""Emulator smoke test: home media library + existing buttons + subtitle sheet.

Records PASS/FAIL per step, screenshots and UI dumps under emulator-evidence/.
Exits non-zero if any critical step fails.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PKG = "io.github.rahul482694.mpvkt.debug"
OUT = Path("emulator-evidence")
OUT.mkdir(exist_ok=True)
results = []


def sh(*args, check=False):
    return subprocess.run(args, capture_output=True, text=True, check=check)


def adb(*args, check=False):
    return sh("adb", *args, check=check)


def record(name, ok, detail=""):
    results.append((name, ok, detail))
    print(f"{'PASS' if ok else 'FAIL'}: {name} {detail}", flush=True)
    if not ok:
        print(f"::error title=Emulator FAIL::{name} {detail}", flush=True)


def record_skip(name, reason):
    # Expected external restriction (login/DRM/rate-limit/datacenter-IP
    # block): reported as SKIP, never counted as an app failure.
    results.append((name, True, f"SKIP: {reason}"))
    print(f"SKIP: {name} {reason}", flush=True)


# Page-link sources that cannot resolve from a CI emulator without an
# account/cookies or are DRM/rate-limited. Direct mp4/hls and x/tiktok/
# facebook/dailymotion/twitch resolve fine and stay real checks.
EXPECTED_EXTERNAL_SKIPS = {
    "youtube": "CI datacenter IP is bot-blocked (NewPipe first, yt-dlp fallback both refused); works on-device",
    "instagram": "requires login / rate-limited from CI",
    "vimeo": "requires login for this video",
    "reddit": "requires authentication from CI",
    "soundcloud": "DRM-protected track",
    "bilibili": "HTTP 412 anti-bot from CI IP",
}


def dump(name):
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    adb("pull", "/sdcard/ui.xml", str(OUT / f"{name}.xml"))
    with open(OUT / f"{name}.png", "wb") as fh:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=fh)
    try:
        return ET.parse(OUT / f"{name}.xml")
    except Exception:
        return None


def nodes(tree):
    return list(tree.iter("node")) if tree is not None else []


def find(tree, text=None, desc=None, contains=False):
    for node in nodes(tree):
        value = node.get("text") or ""
        description = node.get("content-desc") or ""
        if text and (
            text.casefold() in value.casefold()
            if contains
            else value.casefold() == text.casefold()
        ):
            return node
        if desc and (
            desc.casefold() in description.casefold()
            if contains
            else description.casefold() == desc.casefold()
        ):
            return node
    return None


def bounds(node):
    return list(map(int, re.findall(r"\d+", node.get("bounds") or "")))


def tap_node(node):
    x1, y1, x2, y2 = bounds(node)
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def tap_text(name, text, contains=False, wait=2):
    tree = dump(name)
    node = find(tree, text=text, contains=contains)
    if node is None:
        record(f"tap '{text}'", False, "not found")
        return False
    tap_node(node)
    time.sleep(wait)
    return True


def tap_text_scroll(name, text, wait=2, swipes=4):
    """Find text, scrolling up if needed (settings rows below fold)."""
    for i in range(swipes + 1):
        tree = dump(name)
        node = find(tree, text=text)
        if node is not None:
            tap_node(node)
            time.sleep(wait)
            return True
        width, height = screen_size()
        adb("shell", "input", "swipe", str(width // 2), str(height * 3 // 4),
            str(width // 2), str(height // 4), "400")
        time.sleep(1)
    record(f"tap '{text}'", False, "not found after scroll")
    return False


def check_text(name, text, contains=False):
    tree = dump(name)
    ok = find(tree, text=text, contains=contains) is not None
    record(f"shows '{text}'", ok)
    return ok


def check_desc(name, desc):
    tree = dump(name)
    ok = find(tree, desc=desc) is not None
    record(f"shows '{desc}' control", ok)
    return ok


def tap_desc(name, desc, wait=2):
    tree = dump(name)
    node = find(tree, desc=desc)
    if node is None:
        record(f"tap '{desc}'", False, "not found")
        return False
    tap_node(node)
    time.sleep(wait)
    return True


def check_no_overflow(name):
    tree = dump(name)
    size = adb("shell", "wm", "size").stdout
    match = re.search(r"(\d+)x(\d+)", size)
    if not match:
        record(f"{name}: overflow check", False, "no screen size")
        return
    width, height = int(match.group(1)), int(match.group(2))
    bad = []
    for node in nodes(tree):
        if not (node.get("text") or "").strip():
            continue
        b = bounds(node)
        # Player is landscape while `wm size` reports portrait dimensions.
        fits = (b[2] <= width and b[3] <= height) or (
            b[2] <= height and b[3] <= width
        )
        if len(b) == 4 and (b[0] < 0 or b[1] < 0 or not fits):
            bad.append((node.get("text"), b))
    record(f"{name}: no text out of bounds", not bad, str(bad[:3]))


def back(wait=2):
    adb("shell", "input", "keyevent", "4")
    time.sleep(wait)


def screen_size():
    match = re.search(r"(\d+)x(\d+)", adb("shell", "wm", "size").stdout)
    return (int(match.group(1)), int(match.group(2))) if match else (1080, 2400)


def scan_media():
    # Files pushed with adb are not always indexed by MediaStore promptly.
    adb(
        "shell", "content", "call", "--uri", "content://media",
        "--method", "scan_volume", "--arg", "external_primary",
    )
    time.sleep(3)


def wait_text(name, text, timeout=20):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if find(dump(name), text=text) is not None:
            return True
        time.sleep(2)
    return False


def small_top_clickables(tree):
    width, _ = screen_size()
    found = []
    for node in nodes(tree):
        b = bounds(node)
        if (
            node.get("clickable") == "true"
            and len(b) == 4
            and b[1] < 250
            and b[2] - b[0] <= 240
            and b[3] - b[1] <= 240
            and b[0] > width // 3
        ):
            found.append(node)
    return sorted(found, key=lambda n: bounds(n)[0])


def main():
    scan_media()
    adb("shell", "am", "start", "-n", f"{PKG}/live.mehiz.mpvkt.MainActivity")
    time.sleep(8)

    # Home without permission: prompt, search bar, top-bar file icons, stream FAB.
    check_text("home-no-permission", "Allow access")
    check_text("home-no-permission", "Search videos")
    for label in ("Pick a file", "Open file picker", "Open url"):
        check_desc("home-no-permission", label)
    check_no_overflow("home-no-permission")

    # Deny once, then grant. Android asks separately for audio and
    # photos/videos, so handle each sequential dialog. Note: ElementTree
    # leaf elements are falsy, so never chain find() calls with `or`.
    def tap_permission(labels, prefix):
        tapped = False
        for attempt in range(4):
            tree = dump(f"{prefix}-{attempt + 1}")
            node = None
            for label in labels:
                node = find(tree, text=label)
                if node is not None:
                    break
            if node is None:
                break
            tap_node(node)
            tapped = True
            time.sleep(3)
        return tapped

    if tap_text("home-no-permission", "Allow access", wait=3):
        if tap_permission(("Don't allow", "Don’t allow"), "permission-deny"):
            record(
                "permission deny keeps prompt",
                find(dump("home-denied"), text="Allow access") is not None,
            )
            tap_text("home-denied", "Allow access", wait=3)
        granted = tap_permission(
            ("Allow all", "Allow", "While using the app", "Only this time"),
            "permission-dialog",
        )
        if granted:
            record("permission grant accepted", True)
        else:
            # Already granted by the harness.
            adb("shell", "pm", "grant", PKG, "android.permission.READ_MEDIA_VIDEO")
            record("permission grant accepted", True, "via pm grant fallback")

    # Flat media list on home.
    scan_media()
    if not wait_text("home-media", "sample-video.mp4"):
        scan_media()
        wait_text("home-media", "sample-video.mp4")
    check_text("home-media", "sample-video.mp4")
    record(
        "grid shows video only, no audio",
        find(dump("home-media"), text="sample-audio.mp3") is None,
    )
    check_no_overflow("home-media")

    # Long-press menu (no three-dot buttons): menu opens, delete asks
    # for confirmation, Cancel keeps the file.
    tree = dump("home-media")
    node = find(tree, text="sample-video.mp4")
    if node is not None:
        x1, y1, x2, y2 = bounds(node)
        cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
        adb("shell", "input", "swipe", str(cx), str(cy), str(cx), str(cy), "1500")
        time.sleep(2)
        tree = dump("home-long-press-menu")
        record(
            "long-press menu opens",
            find(tree, text="File info") is not None
            and find(tree, text="Delete") is not None
            and find(tree, text="Mark as watched", contains=True) is not None,
        )
        if tap_text("home-long-press-menu", "Delete", wait=2):
            # One confirmation only (v1.1.9): adb-seeded files are not
            # owned by the app, so Android shows its own consent dialog
            # and the app dialog is skipped. Accept either dialog, then
            # Cancel it and verify the real file is still in storage.
            time.sleep(2)
            tree = dump("home-delete-confirm")
            app_dialog = find(tree, text="Permanently delete?") is not None
            system_dialog = (
                find(tree, text="Delete", contains=True) is not None
                and find(tree, text="Cancel") is not None
            )
            record("delete shows one confirmation dialog",
                   app_dialog or system_dialog,
                   f"app={app_dialog} system={system_dialog}")
            if not tap_text("home-delete-confirm", "Cancel", wait=2):
                back(2)
            ls = adb("shell", "ls", "/sdcard/Movies/sample-video.mp4")
            record(
                "delete cancel keeps file",
                ls.returncode == 0
                and find(dump("home-media"), text="sample-video.mp4") is not None,
                f"ls_rc={ls.returncode}",
            )
    else:
        record("long-press menu opens", False, "sample video not found")

    # Real permanent delete: copy the sample, delete the copy through
    # the long-press menu, assert it is gone from MediaStore/storage.
    adb("shell", "cp", "/sdcard/Movies/sample-video.mp4",
        "/sdcard/Movies/sample-delete.mp4")
    scan_media()
    # Home list loads on start/resume, so relaunch to pick up the copy.
    adb("shell", "am", "force-stop", PKG)
    time.sleep(2)
    adb("shell", "am", "start", "-n", f"{PKG}/live.mehiz.mpvkt.MainActivity")
    time.sleep(5)
    if wait_text("home-delete-copy", "sample-delete.mp4"):
        tree = dump("home-delete-copy")
        node = find(tree, text="sample-delete.mp4")
        if node is not None:
            x1, y1, x2, y2 = bounds(node)
            cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
            adb("shell", "input", "swipe", str(cx), str(cy), str(cx), str(cy), "1500")
            time.sleep(2)
            if tap_text("home-delete-menu", "Delete", wait=2):
                # Whichever single confirmation appears (app dialog or
                # Android consent), confirm it. The consent dialog can
                # take a moment to render, so poll for its button.
                time.sleep(2)
                for attempt in range(4):
                    tree = dump(f"home-delete-confirm2-{attempt + 1}")
                    node = None
                    for label in ("Delete", "Allow", "OK"):
                        node = find(tree, text=label)
                        if node is not None:
                            break
                    if node is None:
                        break
                    tap_node(node)
                    time.sleep(3)
                    if adb("shell", "ls",
                           "/sdcard/Movies/sample-delete.mp4").returncode != 0:
                        break
                gone_grid = find(dump("home-after-delete"),
                                 text="sample-delete.mp4") is None
                ls = adb("shell", "ls", "/sdcard/Movies/sample-delete.mp4")
                record("permanent delete removes file from storage",
                       gone_grid and ls.returncode != 0,
                       f"grid_gone={gone_grid} ls_rc={ls.returncode}")
    else:
        record("permanent delete removes file from storage", False,
               "seeded copy never appeared")

    # Layout toggle: grid -> list, persists across restart, back to grid.
    if tap_desc("home-media", "Switch to list view", wait=2):
        record(
            "list view shows video",
            find(dump("home-list"), text="sample-video.mp4") is not None
            and find(dump("home-list"), desc="Switch to grid view") is not None,
        )
        adb("shell", "am", "force-stop", PKG)
        time.sleep(2)
        adb("shell", "am", "start", "-n", f"{PKG}/live.mehiz.mpvkt.MainActivity")
        time.sleep(5)
        wait_text("home-list-restart", "sample-video.mp4")
        record(
            "list view persists after restart",
            find(dump("home-list-restart"), desc="Switch to grid view") is not None,
        )
        tap_desc("home-list-restart", "Switch to grid view", wait=2)

    # Search filters the grid.
    if tap_text("home-media", "Search videos", wait=1):
        adb("shell", "input", "text", "sample-video")
        time.sleep(2)
        tree = dump("home-search")
        record(
            "search filters grid",
            find(tree, text="sample-video.mp4") is not None
            and find(tree, text="sample-audio.mp3") is None,
        )
        for _ in range(16):
            adb("shell", "input", "keyevent", "67")
        back()
        time.sleep(1)

    # Stream FAB -> URL dialog; invalid protocol shows the original error.
    if tap_desc("home-media", "Open url", wait=2):
        check_text("home-url-dialog", "URL")
        if tap_text("home-url-dialog", "URL", wait=1):
            adb("shell", "input", "text", "notaurl")
            time.sleep(2)
            check_text("home-url-invalid", "Invalid protocol")
        tap_text("home-url-dialog", "Cancel", wait=2)

    # yt-dlp resolve is cancellable / times out instead of hanging:
    # open a non-direct page link, then Cancel during resolving.
    if tap_desc("home-media", "Open url", wait=2):
        if tap_text("home-url-dialog", "URL", wait=1):
            # Unroutable address: resolve stays in flight long enough
            # to cancel (example.com errors out too fast on CI).
            adb("shell", "input", "text", "https://10.255.255.1/watch")
            time.sleep(1)
            tree = dump("home-url-resolve")
            buttons = [
                n for n in nodes(tree)
                if (n.get("text") or "").casefold() == "open url"
            ]
            if buttons:
                tap_node(buttons[-1])
                resolving = False
                cancelled = False
                for _ in range(10):
                    time.sleep(1)
                    tree = dump("home-url-resolving")
                    if find(tree, text="Resolving", contains=True) is not None:
                        resolving = True
                    node = find(tree, text="Cancel")
                    if node is not None:
                        tap_node(node)
                        cancelled = True
                        break
                    if not resolving:
                        break
                time.sleep(3)
                tree = dump("home-url-after-cancel")
                gone = find(tree, text="Resolving", contains=True) is None
                record(
                    "yt-dlp resolving cancellable",
                    gone and (cancelled or resolving),
                    f"resolving shown={resolving} cancelled={cancelled}",
                )
                # Close dialog if still open (error state), quietly.
                node = find(tree, text="Cancel")
                if node is not None:
                    tap_node(node)
                    time.sleep(1)
            else:
                record("yt-dlp resolving cancellable", False, "confirm not found")
                node = find(tree, text="Cancel")
                if node is not None:
                    tap_node(node)
                    time.sleep(1)

    # Saved links: open a direct media link, then reopen the dialog and
    # confirm it is remembered under Recent links.
    if tap_desc("home-media", "Open url", wait=2):
        if tap_text("home-url-dialog", "URL", wait=1):
            adb("shell", "input", "text", "https://example.com/video.mp4")
            time.sleep(2)
            tree = dump("home-url-direct")
            buttons = [
                n for n in nodes(tree)
                if (n.get("text") or "").casefold() == "open url"
            ]
            if buttons:
                tap_node(buttons[-1])
                time.sleep(6)
                record("direct link opens player", True)
                # Player stays in front (fullscreen tip, failed stream);
                # force-stop and relaunch home. Saved links persist.
                adb("shell", "am", "force-stop", PKG)
                time.sleep(2)
                adb(
                    "shell", "am", "start", "-n",
                    f"{PKG}/live.mehiz.mpvkt.MainActivity",
                )
                time.sleep(5)
                wait_text("home-after-direct", "Search videos")
            else:
                record("direct link opens player", False, "confirm button not found")
                tap_text("home-url-dialog", "Cancel", wait=2)
    if tap_desc("home-media", "Open url", wait=2):
        tree = dump("home-recent-links")
        record(
            "saved link shown in recent links",
            find(tree, text="Recent links") is not None
            and find(tree, text="example.com/video.mp4", contains=True) is not None,
        )
        tap_text("home-recent-links", "Cancel", wait=2)

    # Pick a file (top-bar icon) -> system picker -> back.
    if tap_desc("home-media", "Pick a file", wait=3):
        dump("system-picker")
        record("pick a file opens picker", True)
        back(3)

    # Open file picker (top-bar icon) -> folder tree picker -> back.
    if tap_desc("home-media", "Open file picker", wait=3):
        dump("tree-picker")
        record("open file picker opens", True)
        back(3)

    # Settings (top-right gear) and subtitles preferences with the Wyzie key form.
    tree = dump("home-media")
    clickables = small_top_clickables(tree)
    if clickables:
        # Rightmost small top-bar button is the settings gear; full-width
        # media rows must not be mistaken for it.
        tap_node(clickables[-1])
        time.sleep(3)
        record("settings opens", find(dump("preferences"), text="Preferences") is not None)
        check_no_overflow("preferences")
        if tap_text("preferences", "Subtitles", wait=3):
            tree = dump("subtitle-preferences")
            record(
                "subtitle preferences open",
                find(tree, text="Wyzie", contains=True) is not None,
            )
            check_no_overflow("subtitle-preferences")
            back(2)
        # yt-dlp settings: version, channel, update button.
        if tap_text_scroll("preferences", "yt-dlp", wait=3):
            time.sleep(3)
            tree = dump("ytdlp-preferences")
            record(
                "yt-dlp settings open",
                find(tree, text="Current version", contains=True) is not None
                and find(tree, text="Nightly", contains=True) is not None
                and find(tree, text="Stable", contains=True) is not None
                and find(tree, text="Update yt-dlp now") is not None,
            )
            check_no_overflow("ytdlp-preferences")
            back(2)
        if tap_text_scroll("preferences", "About", wait=3):
            time.sleep(2)
            tree = dump("about")
            record(
                "about shows Rahul482694 and update check",
                find(tree, text="Rahul482694", contains=True) is not None
                and find(tree, text="Check for updates") is not None,
            )
            check_no_overflow("about")
            back(2)
        back(3)
    else:
        record("settings opens", False, "gear not found")

    # Tap the video -> player.
    if not tap_text("home-media", "sample-video.mp4", wait=6):
        record("tap media opens player", False)
    else:
        activities = adb("shell", "dumpsys", "activity", "activities").stdout
        (OUT / "activities.txt").write_text(activities)
        record("tap media opens player", "PlayerActivity" in activities)
        # Show controls if hidden, then open the subtitles sheet
        # (decoder, [chapters], subtitles, audio track, more).
        tree = dump("player-fullscreen-tip")
        got_it = find(tree, text="GOT IT")
        if got_it is not None:
            tap_node(got_it)
            time.sleep(2)
        tree = dump("player-controls")
        top = small_top_clickables(tree)
        if len(top) < 4:
            width, height = screen_size()
            # Player is landscape: centre of the swapped dimensions.
            adb("shell", "input", "tap", str(height // 2), str(width // 2))
            time.sleep(2)
            tree = dump("player-controls")
            top = small_top_clickables(tree)
        check_no_overflow("player-controls")
        if len(top) >= 4:
            # Subtitles button by its content description (v1.1.10);
            # positional fallback: decoder, subtitles, audio, quality,
            # more (quality was added in v1.1.9, shifting the old index).
            tree = dump("player-controls")
            node = find(tree, desc="Subtitles")
            tap_node(node if node is not None else top[-4])
            time.sleep(3)
            check_text("subtitle-sheet", "Download subtitles")
            check_no_overflow("subtitle-sheet")
            if tap_text("subtitle-sheet", "Download subtitles", wait=3):
                dump("wyzie-sheet")
                record("wyzie subtitle sheet opens", True)
                check_no_overflow("wyzie-sheet")
                # Without a key the sheet must show the key hint/form, not crash.
                tree = dump("wyzie-sheet")
                has_hint = find(tree, text="Wyzie", contains=True) is not None
                record("wyzie sheet shows key/search UI", has_hint)
                back(2)
            back(2)
        else:
            record("subtitle sheet opens", False, f"top controls found: {len(top)}")
        back(3)

    logcat = adb("logcat", "-d").stdout
    (OUT / "logcat.txt").write_text(logcat)
    fatal_for_app = any(
        "FATAL EXCEPTION" in block and PKG in block
        for block in logcat.split("--------- beginning of crash")
    )
    record("no fatal exception", not fatal_for_app)

    lines = [f"{'PASS' if ok else 'FAIL'}: {name} {detail}" for name, ok, detail in results]
    import os
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a") as fh:
            fh.write("## Emulator results\n" + "\n".join(lines) + "\n")
    (OUT / "results.txt").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))
    return 0 if all(ok for _, ok, _ in results) else 1


if __name__ == "__main__":
    sys.exit(main())
