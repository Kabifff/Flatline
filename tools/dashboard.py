"""GPL-3.0-only. Run with one or more authorized device serials as arguments."""
import argparse
from collections import deque
from concurrent.futures import ThreadPoolExecutor
import json
import sqlite3
import tkinter as tk

import command_center as cc

BG, PANEL, TEXT, DIM = "#080c1d", "#141a33", "#f4f4ff", "#a5b3d0"
ICE, PINK, GOLD = "#56f4e8", "#ff69ae", "#ffd57b"


class Device:
    def __init__(self, parent, serial):
        self.serial = serial
        self.enabled = tk.BooleanVar(value=True)
        self.series = deque(maxlen=120)
        self.run_id = None
        self.pending = {}
        f = tk.Frame(parent, bg=PANEL, padx=16, pady=12)
        f.pack(fill="x", padx=20, pady=6)
        tk.Checkbutton(f, text=serial, variable=self.enabled, bg=PANEL, fg=ICE,
                       activebackground=PANEL, activeforeground=TEXT, selectcolor=BG,
                       font=("Courier", 13, "bold")).pack(anchor="w")
        self.live = tk.Label(f, text="Connecting", bg=PANEL, fg=TEXT, font=("Courier", 11))
        self.live.pack(anchor="w", pady=4)
        self.scope = tk.Canvas(f, bg=BG, height=110, highlightthickness=0)
        self.scope.pack(fill="x")
        self.scope.bind("<Configure>", lambda e: self.draw())
        self.message = tk.Label(f, bg=PANEL, fg=DIM, anchor="w")
        self.message.pack(fill="x", pady=(6, 0))

    def draw(self):
        cv = self.scope
        cv.delete("all")
        w = max(1, cv.winfo_width())
        for y in range(10, 111, 20):
            cv.create_line(0, y, w, y, fill=PANEL)
        for x in range(0, w, 50):
            cv.create_line(x, 0, x, 110, fill=PANEL)
        for key, color, low, high in [("temp", PINK, 10, 60), ("index", ICE, 0, 2500)]:
            points = []
            for i, sample in enumerate(self.series):
                value = sample.get(key)
                if not isinstance(value, (float, int)):
                    continue
                x = (120-len(self.series)+i)*(w-8)/119+4
                y = 105-100*max(0, min(1, (value-low)/(high-low)))
                points.extend((x, y))
            if len(points) >= 4:
                cv.create_line(*points, fill=color, width=2)
            if points:
                x, y = points[-2:]
                cv.create_oval(x-3, y-3, x+3, y+3, fill=color, outline="")

    def read(self, data):
        if self.run_id != data["id"]:
            self.series.clear()
        self.run_id = data["id"]
        self.series.append(data)
        score = data.get("index")
        score = f"{score:.1f}" if isinstance(score, (float, int)) else "..."
        self.live.configure(text=f"{data['phase']}    LOOP {data['loop']}    "
                            f"{data['level']}%    {data['temp']} °C    INDEX {score}")
        self.draw()


class Dashboard:
    def __init__(self, root, serials):
        self.root = root
        self.pool = ThreadPoolExecutor(max_workers=min(16, len(serials)*2))
        cc.HOME.mkdir(mode=0o700, exist_ok=True)
        self.db = sqlite3.connect(cc.HOME / "history.db")
        self.db.execute("create table if not exists runs(device text,name text,payload text,primary key(device,name))")
        root.title("Flatline  /  Command Center")
        root.configure(bg=BG)
        root.geometry("880x700")
        root.minsize(680, 400)
        root.protocol("WM_DELETE_WINDOW", self.close)
        tk.Label(root, text="F L   /   COMMAND CENTER", bg=BG, fg=ICE,
                 font=("Courier", 18, "bold")).pack(anchor="w", padx=20, pady=(16, 6))
        top = tk.Frame(root, bg=BG)
        top.pack(fill="x", padx=20)
        for action in ["quick", "precision", "stop", "collect", "export"]:
            tk.Button(top, text=action.upper(), bg=PANEL, fg=PINK if action=="stop" else TEXT,
                      command=lambda a=action: self.send(a), relief="flat",
                      padx=10, pady=6).pack(side="left", padx=(0, 6))
        self.auto = tk.BooleanVar(value=False)
        tk.Checkbutton(top, text="Collect on idle", variable=self.auto, bg=BG, fg=GOLD,
                       selectcolor=PANEL, activebackground=BG, activeforeground=TEXT).pack(side="left")
        self.info = tk.Label(root, text="Selected devices only. Closing the window leaves tests running.",
                             bg=BG, fg=DIM)
        self.info.pack(anchor="w", padx=20, pady=6)
        tk.Label(root, text="PINK  Battery 10–60 °C      CYAN  Loop index 0–2500      Last 120 polls",
                 bg=BG, fg=TEXT, font=("Courier", 10)).pack(anchor="w", padx=20)
        canvas = tk.Canvas(root, bg=BG, highlightthickness=0)
        bar = tk.Scrollbar(root, command=canvas.yview)
        bar.pack(side="right", fill="y")
        canvas.configure(yscrollcommand=bar.set)
        canvas.pack(fill="both", expand=True)
        body = tk.Frame(canvas, bg=BG)
        win = canvas.create_window(0, 0, anchor="nw", window=body)
        body.bind("<Configure>", lambda e: canvas.configure(scrollregion=canvas.bbox("all")))
        canvas.bind("<Configure>", lambda e: canvas.itemconfigure(win, width=e.width))
        self.devices = [Device(body, s) for s in serials]
        for d in self.devices:
            self.last_result(d)
        self.poll()

    def last_result(self, d):
        row = self.db.execute("select payload from runs where device=? order by name desc limit 1",
                              (d.serial,)).fetchone()
        if row:
            item = json.loads(row[0])
            mean = item.get("precision", {}).get("mean")
            label = f"Precision mean {mean:.1f}" if mean is not None else f"Score {item.get('score') or '—'}"
            d.message.configure(text=f"Last collected   {label}    Peak {item.get('peakBatteryC')} °C    "
                                f"Energy {item.get('energyWh')} Wh")
        else:
            d.message.configure(text="No local results")

    def send(self, action):
        if action == "export":
            try:
                cc.report(self.db)
                self.info.configure(text=f"All collected results saved to {cc.HOME / 'comparison.csv'}")
            except OSError as error:
                self.info.configure(text=str(error))
            return
        for device in self.devices:
            if device.enabled.get():
                self.submit(device, action)

    def submit(self, d, action):
        if action not in d.pending:
            d.pending[action] = self.pool.submit(cc.remote, d.serial, action)

    def poll(self):
        for d in self.devices:
            for action, task in list(d.pending.items()):
                if not task.done():
                    continue
                del d.pending[action]
                try:
                    data = task.result()
                    if action == "watch":
                        if isinstance(data, dict):
                            d.read(data)
                        else:
                            d.live.configure(text=data)
                    elif action == "collect":
                        self.last_result(d)
                    else:
                        d.message.configure(text=f"{action} requested. Check live status on the device.")
                except Exception as error:
                    if action == "watch":
                        d.live.configure(text="Idle or disconnected")
                        if d.run_id and self.auto.get() and d.enabled.get():
                            self.submit(d, "collect")
                        d.run_id = None
                    else:
                        d.message.configure(text=str(error)[:110])
            if d.enabled.get():
                self.submit(d, "watch")
        self.root.after(5000, self.poll)

    def close(self):
        self.pool.shutdown(wait=False, cancel_futures=True)
        self.db.close()
        self.root.destroy()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("devices", nargs="+")
    window = tk.Tk()
    Dashboard(window, list(dict.fromkeys(parser.parse_args().devices)))
    window.mainloop()
