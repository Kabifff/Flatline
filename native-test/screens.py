"""Smoke test on an empty Android emulator. No benchmarking, accounts or network."""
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
