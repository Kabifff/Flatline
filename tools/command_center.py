"""GPL-3.0-only. Local console for explicitly selected, authorized ADB devices."""
import argparse
import csv
import json
import pathlib
import re
import sqlite3
from contextlib import closing
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor

ROOT = "/sdcard/Android/data/app.flatline/files/"


def remote(serial, action):
    def adb(*args):
        return subprocess.run(["adb", "-s", serial, "shell", *args], timeout=20,
                              capture_output=True, check=True, encoding="utf-8").stdout
    if action == "throughput":
        # Fixed-length, device-to-host transfer over the existing authorized ADB transport.
        started = time.monotonic()
        data = subprocess.run(["adb", "-s", serial, "exec-out", "head", "-c", "4194304", "/dev/zero"],
                              capture_output=True, check=True, timeout=30).stdout
        seconds = time.monotonic() - started
        if len(data) != 4194304:
            return "Short transfer"
        return f"ADB downstream {len(data)*8/seconds/1e6:.1f} Mbit/s including startup"
    if action == "watch":
        data = json.loads(adb("cat", ROOT + "live.json"))
        if abs(time.time() - data["wall"]/1000) > 30:
            return "Stale reading or clock mismatch"
        return data
    if action == "collect":
        with closing(sqlite3.connect(HOME / "history.db", timeout=30)) as db:
            for name in adb("ls", ROOT + "results").splitlines():
                if not re.fullmatch(r"run-[0-9]{1,16}\.json", name):
                    continue
                if db.execute("select 1 from runs where device=? and name=?", (serial, name)).fetchone():
                    continue
                payload = adb("cat", ROOT + "results/" + name)
                json.loads(payload)
                db.execute("insert or ignore into runs values(?,?,?)", (serial, name, payload))
                db.commit()
        return "Collection complete"
    intent = "app.flatline." + ("STOP" if action == "stop" else "RUN")
    args = ["am", "start", "-n", "app.flatline/.MainActivity", "-a", intent]
    if action == "precision":
        args += ["--es", "mode", "STRESS", "--ei", "repeats", "3", "--ei", "startC", "33"]
    return adb(*args).strip()


HOME = pathlib.Path.home() / ".flatline"


def report(db):
    keys = ["score", "performance", "stability", "peakBatteryC", "energyWh", "runtimeMin",
            "mean", "cvPct", "interval95HalfWidth"]
    with (HOME / "comparison.csv").open("w", encoding="utf-8", newline="") as f:
        writer = csv.writer(f)
        writer.writerow(["device", "file", *keys])
        for device, name, payload in db.execute("select * from runs order by name"):
            data = json.loads(payload)
            data.update(data.get("precision", {}))
            writer.writerow(["device-" + device, name, *[
                data[k] if isinstance(data.get(k), (int, float)) else "" for k in keys]])
    print(HOME / "comparison.csv")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["quick", "precision", "stop", "watch", "collect", "throughput"])
    parser.add_argument("devices", nargs="+", help="authorized serials from adb devices")
    args = parser.parse_args()
    HOME.mkdir(mode=0o700, exist_ok=True)
    db = sqlite3.connect(HOME / "history.db")
    db.execute("create table if not exists runs(device text,name text,payload text,primary key(device,name))")
    traces = dict.fromkeys(args.devices, "")
    with ThreadPoolExecutor(max_workers=min(len(traces), 16)) as pool:
        while True:
            tasks = {s: pool.submit(remote, s, args.action) for s in traces}
            for serial, task in tasks.items():
                try:
                    value = task.result()
                    if isinstance(value, dict):
                        temp = value["temp"]
                        traces[serial] = traces[serial][-39:] + "._-~=+*#%@"[min(9, max(0, int((temp-25)/2.5)))]
                        print(serial, traces[serial], temp, "C", value["level"], "%", value["phase"],
                              "loop", value["loop"], "index", value.get("index", "-"))
                    else:
                        print(serial, value)
                except (subprocess.SubprocessError, ValueError, KeyError, OSError) as error:
                    print(serial, "Unavailable or idle", error)
            if args.action != "watch":
                break
            time.sleep(5)
    if args.action == "collect":
        report(db)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
