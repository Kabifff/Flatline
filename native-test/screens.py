"""Smoke test on an empty Android emulator. Includes a short CPU-only precision test."""
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

out = Path("previews")
out.mkdir(exist_ok=True)


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=30)


def capture(label, name, tap=False):
    time.sleep(2)
    (out / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))
    adb("shell", "uiautomator", "dump", "/data/local/tmp/flatline.xml")
    xml = adb("exec-out", "cat", "/data/local/tmp/flatline.xml")
    (out / (name + ".xml")).write_bytes(xml)
    for node in ET.fromstring(xml).iter("node"):
        if node.get("package") == "app.flatline" and node.get("text") == label:
            if tap:
                x, y, w, h = map(int, re.findall(r"\d+", node.get("bounds")))
                adb("shell", "input", "tap", str((x + w) // 2), str((y + h) // 2))
            return
    raise RuntimeError(f"{label} missing from {name}")


assert adb("shell", "getprop", "ro.kernel.qemu").strip() == b"1"
adb("shell", "am", "start", "-W", "-n", "app.flatline/.MainActivity")
capture("Lab", "home", True)
capture("Performance lab", "lab")
assert 'text="0 MHz"' not in (out / "lab.xml").read_text()
adb("shell", "input", "keyevent", "4")
capture("Settings", "returned", True)
capture("AMOLED", "settings", True)
capture("Neon", "amoled")
adb("shell", "input", "keyevent", "4")
capture("Lab", "home-black")


def find_on_page(label, name, tap=False):
    for attempt in range(10):
        try:
            capture(label, name, tap)
            return
        except RuntimeError:
            if attempt == 9:
                raise
            adb("shell", "input", "swipe", "530", "1940", "530", "900", "440")


find_on_page("Precision Mode", "precision", True)
find_on_page("Use reference settings", "setup")
adb("shell", "am", "force-stop", "app.flatline")
adb("shell", "am", "start", "-W", "-n", "app.flatline/.MainActivity")
capture("Settings", "fresh", True)
find_on_page("Allow adb automation", "automation", True)
time.sleep(1)
adb("shell", "am", "force-stop", "app.flatline")
# Only on the disposable emulator guarded above. No simulated readings enter a ranking.
adb("shell", "dumpsys", "battery", "unplug")
try:
    adb("shell", "am", "start", "-W", "-n", "app.flatline/.MainActivity",
        "-a", "app.flatline.RUN", "--es", "mode", "STRESS", "--es", "phases", "CPU_SINGLE",
        "--ei", "phaseSec", "3", "--ei", "repeats", "3", "--ei", "startC", "37", "--ei", "restSec", "0")
    import json
    for _ in range(45):
        time.sleep(2)
        try:
            raw = adb("shell", "cat", "/sdcard/Android/data/app.flatline/files/results/run-*.json")
            result = json.loads(raw)
            assert result["precision"]["matchedLoops"] == [1, 2, 3]
            assert result["score"] is None and not result["ranked"]
            capture("Precision", "precision-result")
            break
        except (subprocess.CalledProcessError, ValueError):
            pass
    else:
        (out / "timeout.png").write_bytes(adb("exec-out", "screencap", "-p"))
        raise RuntimeError("No precision result")
    adb("shell", "input", "keyevent", "4")
    capture("Catalyst  /  Research Mode", "science-home", True)
    capture("Contribute", "science-options", True)
    capture("Open or get BOINC", "contribute")
    adb("shell", "am", "force-stop", "app.flatline")
    adb("shell", "am", "start", "-W", "-n", "app.flatline/.MainActivity",
        "-a", "app.flatline.RUN", "--es", "mode", "QUICK", "--es", "phases", "TOMOGRAPHY,GRAVITY",
        "--ei", "phaseSec", "5", "--ei", "threads", "2")
    time.sleep(17)
    capture("Catalyst", "science-results")
    folder = "/sdcard/Android/data/app.flatline/files/results/"
    latest = sorted(adb("shell", "ls", folder).decode().split())[-1]
    result = json.loads(adb("shell", "cat", folder+latest))
    work = [e["detail"].split("|") for e in result["events"] if e["kind"]=="science"]
    assert [w[0] for w in work] == ["TOMOGRAPHY", "GRAVITY"], result["events"]
    assert all(int(w[1])>0 for w in work)
    assert result["score"] is None and not result["ranked"]
finally:
    adb("shell", "dumpsys", "battery", "reset")
