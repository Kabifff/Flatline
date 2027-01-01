<div align="center">

<img src="docs/banner.svg" alt="Flatline: drain it to zero, then see how it scored" width="100%">

**An Android stress test that runs until the battery dies, then scores the phone after it is charged and restarted.**

[![Latest release](https://img.shields.io/github/v/release/Kabifff/Flatline?style=for-the-badge&label=release&color=FBB315&labelColor=191919)](https://github.com/Kabifff/Flatline/releases/latest)
[![Android 11+](https://img.shields.io/badge/Android-11%2B-FBB315?style=for-the-badge&logo=android&logoColor=white&labelColor=191919)](#-download)
[![License: GPL v3](https://img.shields.io/badge/license-GPLv3-FBB315?style=for-the-badge&labelColor=191919)](LICENSE)

### [⬇️ Download the latest APK](https://github.com/Kabifff/Flatline/releases/latest/download/Flatline.apk)

[Drain test](#-running-a-drain-test) · [Profiles](#-drain-profiles) · [Score](#-score) · [Coverage](#-coverage) · [Safety](#-safety) · [Automation](#-automation) · [Building](#-building) · [License](#-license)

</div>

---

| 🪫 Drain to zero | 🧾 Survives power loss | 🏁 One score | 🔓 No paywall |
|:---:|:---:|:---:|:---:|
| Loops CPU, GPU, memory, storage, video, web and AI tests until the phone switches off | Logs to storage every 5 seconds with checksums, then picks up after the restart | Combines performance, endurance and stability | GPLv3, with no feature behind a payment |

## 🌇 Neon edition · 0.4.0 preview

The preview includes the 0.3 updater. The public download below tracks the latest published release.

| Open | What to try |
|---|---|
| **Lab** | Live clocks and RAM, delayed Quick, standby loss, battery outlook, matched runs and local backups |
| **Settings** | Neon, AMOLED or system colors, Spanish navigation, custom presets and repeat counts |
| **Drain** | Choose a percentage to stop early. Zero still runs to shutdown. Partial runs are unranked. |
| **Settings → Presets** | Try Night Drive, Gaming, Vulkan or ray tracing. Choose Quick or Stability on the home screen. |
| **Result** | Frame pacing, diagnostics, performance per watt, test log and PDF/HTML reports |
| **Leaderboard** | Find a phone by model. On an updated server, opt into public summaries and compare four results. |

Explore [Precision Mode, graphics studio and the desktop console](docs/precision.md) in the 0.5.0 development build. The download below follows the latest published release.

Try [Catalyst Research Mode](docs/catalyst.md) in the 0.6.0 development build for offline CT reconstruction and stellar gravity CPU benchmarks, or open BOINC to volunteer for research.

Read the [measurement guide](docs/methodology.md) before comparing devices.

## 📲 Download

| | |
|---|---|
| **Newest APK** | [**Download Flatline.apk**](https://github.com/Kabifff/Flatline/releases/latest/download/Flatline.apk) |
| **What changed** | [Latest release notes](https://github.com/Kabifff/Flatline/releases/latest) |
| **Older versions** | [All releases](https://github.com/Kabifff/Flatline/releases) |
| **Needs** | Android 11 or later on an arm64 phone |

> [!TIP]
> The download link always gives you the newest version. Open the file on your phone, and allow your browser to install
> apps if Android asks.

The first target is the **Galaxy S26 Ultra 512 GB** (SM-S948x). The S22 to S26 phones are recognised by name, and other
arm64 phones on Android 11 or later can run it too.

### App updates

Open **Settings → App updates → Check for updates** to look for a newer stable GitHub release.
Choose **Download and install** to update in place. If Android asks for permission to install apps
from Flatline, grant it, return to Flatline and tap **Install update**.

**Automatic updates** are off by default. Turn them on for roughly daily checks and automatic downloads
on unmetered networks when the battery isn't low. Android controls timing. Allow notifications to get an
alert when a download is ready. You still confirm installation. Turn the switch off to cancel future checks.
Checks contact GitHub without sending scores. Flatline verifies the APK checksum, package, version and
signing certificate before handing it to Android. Builds signed with a different key cannot use these APKs.

## 🔋 Running a drain test

1. Charge to 100%, unplug, turn on airplane mode, and turn off Power saving.
2. Allow notifications, and set the app's battery use to **Unrestricted** so One UI doesn't put it to sleep.
3. Start **Drain to zero**, choose what to drain by, and leave the app on screen, on a hard, open surface. Stay nearby.
4. When the phone has switched itself off, charge it, turn it on and **unlock it**. The score arrives as a notification.

> [!IMPORTANT]
> Android only tells apps about a restart after the first unlock. If you force-stopped the app, open it once instead.

## 🎮 Drain profiles

| Profile | What runs | Measured |
|---|---|---|
| Torture | Every test, flat out | Everything below |
| Gaming | 3D capped at 60 fps, with game-like CPU load | Frame rate |
| Video | Full HD video, nonstop | Frames shown on time |
| Camera | Full HD recording. Nothing is saved, and there is no sound | Frame rate |
| Mixed use | A game, video, web reading, light app use, idle screen, a minute each | All of the above but the camera |

Each profile has its own score. Scores from different profiles can't be compared.

After a drain is scored, the app logs the **recharge** up to 100% (turn this off in Settings). It starts at whatever
level the phone could boot from, not at 0%. **Recharge log** can also be started by hand.

## 🧾 How it survives the battery dying

Every 5 seconds, and after every test, a line is appended to a log and forced to storage (`fsync`) with a checksum.
A line torn by the power loss is detected and dropped. After the restart, the app sees that the phone's boot counter has
changed, and checks how the run ended: last level 5% or lower counts as drained; a restart at 60% does not.

## 🏁 Score

Torture: `1000 × performance^0.45 × endurance^0.35 × (stability / reference)^0.20`

Other profiles: `1000 × performance^0.25 × endurance^0.65 × (stability / reference)^0.10`

- **Performance**: weighted geometric mean of the measurements, averaged over every loop. Ray tracing results are shown but
  not scored, because not every phone has it.
- **Endurance**: time under load. Charging, cooling pauses and gaps in the log don't count.
- **Stability**: slow loops as a share of fast loops (5th against 95th percentile).

A run is **unranked**, with the reason shown, if it used custom settings, did not start full, was charged, used Power
saving, left the screen, skipped a scored test, got a calculation wrong, or did not reach empty.

Version 0.2 scores (scoring version 2) are not comparable with version 0.1 scores.

### Other findings

- **Slowdown**: in plain words, when the phone slowed, by how much, how hot it was, and which part slowed most.
- **Error check**: each loop repeats calculations with known answers on every CPU core, in memory and on the GPU. Any wrong
  answer is flagged. A healthy phone gets none.
- **Battery capacity**: charge delivered during the drain, scaled to 100% and compared with the rated capacity. It relies on
  the phone's own gauge, so expect it to be off by several percent.
- **History**: charts every full drain on this phone, marks software updates, and can remind you to test again.
- **Result card**: a picture of a result, for sharing.

### Calibration: do this first

> [!WARNING]
> The reference values in `Model.kt` and `Scoring.kt` are **estimates**, not measurements from an S26 Ultra. Until one is
> measured, compare runs with each other, not with 1,000. After a clean drain on the 512 GB S26 Ultra, open the result and
> choose **Make this run the 1,000-point reference**. Every saved run is re-scored. To ship that reference to
> other phones, copy the averages from the exported JSON into the source.

## 📊 Coverage

There is no official top ten; this is a selection. These are original implementations of the same *kinds* of test. No
code, scenes or scores come from those apps, and results are not interchangeable with theirs.

<details>
<summary><b>Compare with ten well-known benchmark apps</b></summary>

| App | What it offers, including paid tiers | Here |
|---|---|---|
| AnTuTu | CPU, GPU, memory, UX, storage, stress, battery | Yes, without Unreal Engine scenes |
| Geekbench 6 | Single and multi-core, GPU compute; Pro: standalone use, configuration, automation | Yes; compute uses OpenGL ES, not OpenCL |
| 3DMark | 3D scenes, 20-loop stress test with charts | Yes, on OpenGL ES and Vulkan, with ray tracing |
| PCMark | Everyday work, battery life, storage and SQLite; Pro: adb automation | Yes, with web pages and video encoding; no video editing app |
| GFXBench | Off-screen 3D, battery and stability | Yes |
| CPU Throttling Test | Long multi-thread runs with a chart | Yes, any length up to the whole battery |
| PassMark PerformanceTest | CPU, disk, memory, 3D, result comparison | Yes, with an online leaderboard |
| AndroBench | Sequential and random storage, SQLite | Yes |
| Geekbench AI | AI inference | CPU only. **No NPU or GPU inference** |
| Burnout Benchmark | Everything at once, power draw, heat | CPU and GPU together. **No NPU load** |

</details>

**Not included:** NPU tests. They need chip makers' proprietary libraries, which can't be part of a GPL app.
No feature is behind a payment.

## 🔥 Safety

> [!CAUTION]
> The test pauses if the battery reaches 50 °C or Android reports a critical heat state, and continues below 46 °C.
> The app contacts GitHub for updates and the leaderboard for comparisons or optional Wi-Fi timing.
> The optional GPS timer requests precise location. Coordinates stay on the phone and are discarded.
> The camera is used only for the camera profile.
> Storage tests write about 80 MB per loop plus a small database, so a whole drain writes a few GB.
> Full drains wear a battery slightly; don't run them daily.

## 🤖 Automation

Turn on **Settings > Allow adb automation**, then:

```bash
adb shell am start -a app.flatline.RUN -n app.flatline/.MainActivity --es mode DRAIN
```

`mode` is `DRAIN`, `STRESS`, `QUICK` or `RECHARGE`. Optional: `--es profile GAMING`, `--ei phaseSec`, `--ei renderHeight`, `--ei brightnessPct`,
`--ei threads`, `--es phases CPU_MULTI,GPU_SCENE`. A finished run is copied to a file you can pull:

```bash
adb pull /sdcard/Android/data/app.flatline/files/results
```

Use wireless debugging for drains: a USB cable charges the phone.

Additional options include integer extras `pauseAt` (38–50 °C), `stopAt` (0–99%),
`repeats` (2–100), `width` (native landscape width), and boolean `neon` for Night Drive.

For **Tasker**, enable automation in Flatline and use **Send Intent** with action
`app.flatline.RUN`, package `app.flatline`, class `app.flatline.MainActivity`, target Activity,
and extra `mode:QUICK`. Keep the phone unlocked. Other apps can trigger runs while automation
is enabled, so turn it off when finished. The in-app timer cancels when the activity pauses.
Hour-based schedules are one-time reminders requiring confirmation and are cleared by reboot.

**Privacy:** public summaries require a separate switch before submission. They include a linkable
score, model, storage, chipset, memory, software build, day and runtime. They never expose the raw
payload or certificate chain. Upgrade the Worker before using this option. Existing results are
excluded from the public detail API. Regular submissions still contribute to aggregate rankings.
Backups contain plaintext journals. Keep them private. Restore skips duplicates and excludes
imported scores from public submission and pooled calibration. The archive limit is 500 logs,
16 MiB per log and 128 MiB uncompressed total. Settings and credentials are excluded.

## 🔨 Building

Needs JDK 17 or later, Android SDK 36, NDK 28.2.13676358 and CMake 3.31.6. Android Studio offers to install them.

```bash
./gradlew testDebugUnitTest assembleRelease
```

Measure with the **release** build: Android runs debug builds' Kotlin code more slowly. The APK is in
`app/build/outputs/apk/release/`.

Native tests run on any Linux or macOS computer:

```bash
g++ -O3 -std=c++17 -pthread -I app/src/main/cpp native-test/test.cpp app/src/main/cpp/kernels.cpp -o native-test/run && native-test/run
```

The Vulkan and ray tracing test needs a Vulkan driver, for example Mesa's software driver, and Vulkan headers:

```bash
g++ -O2 -std=c++17 -pthread -I app/src/main/cpp native-test/vktest.cpp app/src/main/cpp/vkbench.cpp app/src/main/cpp/kernels.cpp -lvulkan -o native-test/run && native-test/run
```

After changing a shader, run `app/src/main/cpp/shaders/build.sh`. After changing scoring, run the unit tests once with
`WRITE_FIXTURES=1` so the server gets the same formula.

### Releasing

GitHub builds, tests and publishes the app. To release, raise `versionCode` and `versionName` in `app/build.gradle.kts` and
push to `main`. The APK keeps the name `Flatline.apk`, so the download link above always gives the newest version.

It needs four repository secrets: `FLATLINE_KEYSTORE_BASE64`, `FLATLINE_KEYSTORE_PASSWORD`, `FLATLINE_KEY_ALIAS` and
`FLATLINE_KEY_PASSWORD`. Keep a backup of the key: without it, phones can't update the app they have.

## 🏆 Leaderboard server

`server/` is a Cloudflare Worker with a D1 database. The published APK uses the project's own server.
A build you make yourself has no leaderboard unless you run a server and build with its address.

Each submission is signed by a key that the phone's security chip creates and certifies. The server accepts it only if the
certificate leads to Google's root, isn't revoked, names this app and its signing key, and says the phone is locked and
running official software. The server then works out the score itself and refuses logs that no real phone could produce.
This stops edited results and modified apps. It can't stop someone cooling a phone in a fridge.

It stores the model, storage size, Android build, date and measurements. It stores no names, accounts or IP addresses.

<details>
<summary><b>Run your own server</b></summary>

```bash
cd server && npm install && npm test
```

```bash
npx wrangler d1 create flatline
```

In `wrangler.jsonc`, replace the database ID with the one it prints, and `SIGNERS` with your signing certificate's SHA-256:

```bash
apksigner verify --print-certs app-release.apk
```

```bash
npx wrangler d1 migrations apply DB --remote && npx wrangler deploy
```

```bash
./gradlew assembleRelease -PleaderboardUrl=https://YOUR-WORKER.workers.dev
```

Never set `TEST_ROOT` or `REVOKED` on a deployed server; the tests use them to stand in for Google.

</details>

## 📄 License

Flatline is free and open source software under the [GNU General Public License, version 3](LICENSE). You may use, study,
share and change it. If you share a changed version, share its source under the same license. It comes with no warranty.

It contains no proprietary libraries. The open source libraries it uses are listed in [THIRD_PARTY.md](THIRD_PARTY.md).
