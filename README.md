<div align="center">

<img src="docs/banner.svg" alt="Flatline: drain it to zero, then see how it scored" width="100%">

**An Android stress test that runs until the battery dies, then scores the phone after it is charged and restarted.**

[![Latest release](https://img.shields.io/github/v/release/Kabifff/Flatline?style=for-the-badge&label=release&color=FBB315&labelColor=191919)](https://github.com/Kabifff/Flatline/releases/latest)
[![Android 11+](https://img.shields.io/badge/Android-11%2B-FBB315?style=for-the-badge&logo=android&logoColor=white&labelColor=191919)](#-download)
[![License: GPL v3](https://img.shields.io/badge/license-GPLv3-FBB315?style=for-the-badge&labelColor=191919)](LICENSE)

### [⬇️ Get the latest APK](https://github.com/Kabifff/Flatline/releases/latest)

[Drain test](#-running-a-drain-test) · [Score](#-score) · [Coverage](#-coverage) · [Safety](#-safety) · [Automation](#-automation) · [Building](#-building)

</div>

---

| 🪫 Drain to zero | 🧾 Survives power loss | 🏁 One score | 🔓 No paywall |
|:---:|:---:|:---:|:---:|
| Loops CPU, GPU, memory, storage and AI tests until the phone switches off | Logs to storage every 5 seconds with checksums, then picks up after the restart | Combines performance, endurance and stability | GPLv3, with no feature behind a payment |

## 📲 Download

| | |
|---|---|
| **Newest APK** | [**Latest release**](https://github.com/Kabifff/Flatline/releases/latest) |
| **Older versions** | [All releases](https://github.com/Kabifff/Flatline/releases) |
| **Needs** | Android 11 or later on an arm64 phone |

> [!NOTE]
> If the releases page is empty, no APK has been published yet. You can [build it from source](#-building).

The first target is the **Galaxy S26 Ultra 512 GB** (SM-S948x). The S22 to S26 phones are recognised by name, and other
arm64 phones on Android 11 or later can run it too.

## 🔋 Running a drain test

1. Charge to 100%, unplug, turn on airplane mode, and turn off Power saving.
2. Allow notifications, and set the app's battery use to **Unrestricted** so One UI doesn't put it to sleep.
3. Start **Drain to zero** and leave the app on screen, on a hard, open surface. Stay nearby.
4. When the phone has switched itself off, charge it, turn it on and **unlock it**. The score arrives as a notification.

> [!IMPORTANT]
> Android only tells apps about a restart after the first unlock. If you force-stopped the app, open it once instead.

## 🧾 How it survives the battery dying

Every 5 seconds, and after every test, a line is appended to a log and forced to storage (`fsync`) with a checksum.
A line torn by the power loss is detected and dropped. After the restart, the app sees that the phone's boot counter has
changed, and checks how the run ended: last level 5% or lower counts as drained; a restart at 60% does not.

## 🏁 Score

```text
1000 × performance^0.45 × endurance^0.35 × (stability / reference)^0.20
```

- **Performance**: weighted geometric mean of 16 measurements, averaged over every loop.
- **Endurance**: time under load. Charging, cooling pauses and gaps in the log don't count.
- **Stability**: slow loops as a share of fast loops (5th against 95th percentile).

A run is **unranked**, with the reason shown, if it used custom settings, did not start full, was charged, used Power
saving, left the screen, or did not reach empty.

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
| AnTuTu | CPU, GPU, memory, UX, storage, stress, battery | Yes, without Unreal Engine scenes or ray tracing |
| Geekbench 6 | Single and multi-core, GPU compute; Pro: standalone use, configuration, automation | Yes; compute uses OpenGL ES, not Vulkan or OpenCL |
| 3DMark | 3D scenes, 20-loop stress test with charts | Yes, on OpenGL ES; no Vulkan or ray tracing |
| PCMark | Everyday work, battery life, storage and SQLite; Pro: adb automation | Yes; no web browsing or video editing |
| GFXBench | Off-screen 3D, battery and stability | Yes |
| CPU Throttling Test | Long multi-thread runs with a chart | Yes, any length up to the whole battery |
| PassMark PerformanceTest | CPU, disk, memory, 3D, result comparison | Yes; no online database |
| AndroBench | Sequential and random storage, SQLite | Yes |
| Geekbench AI | AI inference | CPU only. **No NPU or GPU inference** |
| Burnout Benchmark | Everything at once, power draw, heat | CPU and GPU together. **No NPU load** |

</details>

**Not included yet:** Vulkan, ray tracing, NPU, video encoding, web browsing, and online leaderboards.
No feature is behind a payment.

## 🔥 Safety

> [!CAUTION]
> The test pauses if the battery reaches 50 °C or Android reports a critical heat state, and continues below 46 °C.
> Storage tests write about 80 MB per loop plus a small database, so a whole drain writes a few GB.
> Full drains wear a battery slightly; don't run them daily.

## 🤖 Automation

Turn on **Settings > Allow adb automation**, then:

```bash
adb shell am start -a app.flatline.RUN -n app.flatline/.MainActivity --es mode DRAIN
```

`mode` is `DRAIN`, `STRESS` or `QUICK`. Optional: `--ei phaseSec`, `--ei renderHeight`, `--ei brightnessPct`,
`--ei threads`, `--es phases CPU_MULTI,GPU_SCENE`. A finished run is copied to a file you can pull:

```bash
adb pull /sdcard/Android/data/app.flatline/files/results
```

Use wireless debugging for drains: a USB cable charges the phone.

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

## 📄 License

[GNU General Public License v3](LICENSE)
