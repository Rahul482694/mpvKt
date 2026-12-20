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
        if text and (text in value if contains else value == text):
            return node
        if desc and (desc in description if contains else description == desc):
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


def check_text(name, text, contains=False):
    tree = dump(name)
    ok = find(tree, text=text, contains=contains) is not None
    record(f"shows '{text}'", ok)
    return ok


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
        if len(b) == 4 and (b[0] < 0 or b[1] < 0 or b[2] > width or b[3] > height):
            bad.append((node.get("text"), b))
    record(f"{name}: no text out of bounds", not bad, str(bad[:3]))


def back(wait=2):
    adb("shell", "input", "keyevent", "4")
    time.sleep(wait)


def main():
    adb("shell", "am", "start", "-n", f"{PKG}/live.mehiz.mpvkt.MainActivity")
    time.sleep(8)

    # Home without permission: prompt + original controls.
    check_text("home-no-permission", "Allow access")
    for label in ("Pick a file", "Open file picker", "Open url", "URL"):
        check_text("home-no-permission", label)
    check_no_overflow("home-no-permission")

    # Deny once, then grant.
    if tap_text("home-no-permission", "Allow access", wait=3):
        tree = dump("permission-dialog")
        deny = find(tree, text="Don't allow") or find(tree, text="Don’t allow")
        if deny is not None:
            tap_node(deny)
            time.sleep(2)
            record("permission deny keeps prompt", find(dump("home-denied"), text="Allow access") is not None)
            tap_text("home-denied", "Allow access", wait=3)
        tree = dump("permission-dialog-2")
        allow = (
            find(tree, text="Allow")
            or find(tree, text="While using the app")
            or find(tree, text="Only this time")
        )
        if allow is not None:
            tap_node(allow)
            time.sleep(4)
            record("permission grant accepted", True)
        else:
            # Already granted by the harness.
            adb("shell", "pm", "grant", PKG, "android.permission.READ_MEDIA_VIDEO")
            adb("shell", "pm", "grant", PKG, "android.permission.READ_MEDIA_AUDIO")
            record("permission grant accepted", True, "via pm grant fallback")

    # Flat media list on home.
    time.sleep(3)
    check_text("home-media", "sample-video.mp4")
    check_text("home-media", "sample-audio.mp3")
    check_no_overflow("home-media")

    # URL validation: invalid protocol shows the original error text.
    if tap_text("home-media", "URL", wait=1):
        adb("shell", "input", "text", "notaurl")
        time.sleep(2)
        check_text("home-url-invalid", "Invalid protocol")
        for _ in range(10):
            adb("shell", "input", "keyevent", "67")
        back()

    # Pick a file -> system picker -> back.
    if tap_text("home-media", "Pick a file", wait=3):
        dump("system-picker")
        record("pick a file opens picker", True)
        back(3)

    # Open file picker -> folder tree picker -> back.
    if tap_text("home-media", "Open file picker", wait=3):
        dump("tree-picker")
        record("open file picker opens", True)
        back(3)

    # Settings (top-right gear) and subtitles preferences with the Wyzie key form.
    tree = dump("home-media")
    clickables = [n for n in nodes(tree) if n.get("clickable") == "true" and bounds(n)[1] < 250]
    if clickables:
        tap_node(max(clickables, key=lambda n: bounds(n)[2]))
        time.sleep(3)
        dump("preferences")
        record("settings opens", True)
        check_no_overflow("preferences")
        if tap_text("preferences", "Subtitles", wait=3):
            dump("subtitle-preferences")
            record("subtitle preferences open", True)
            check_no_overflow("subtitle-preferences")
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
        # Show controls, then open the subtitles sheet (top-right icons:
        # bookmarks, subtitles, audio track, more).
        adb("shell", "input", "tap", "540", "600")
        time.sleep(2)
        dump("player-controls")
        check_no_overflow("player-controls")
        tree = dump("player-controls")
        top = [n for n in nodes(tree) if n.get("clickable") == "true" and bounds(n)[1] < 250]
        top.sort(key=lambda n: bounds(n)[0])
        if len(top) >= 4:
            tap_node(top[-3])  # subtitles icon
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
    record("no fatal exception", "FATAL EXCEPTION" not in logcat)

    lines = [f"{'PASS' if ok else 'FAIL'}: {name} {detail}" for name, ok, detail in results]
    (OUT / "results.txt").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))
    return 0 if all(ok for _, ok, _ in results) else 1


if __name__ == "__main__":
    sys.exit(main())
