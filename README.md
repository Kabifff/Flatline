# Flatline

An Android stress test that runs until the battery dies, then scores the phone after it is charged and restarted.
The first target is the **Galaxy S26 Ultra 512 GB** (SM-S948x). The S22 to S26 phones are recognised by name, and other
arm64 phones on Android 11 or later can run it too.

## Running a drain test

1. Charge to 100%, unplug, turn on airplane mode, and turn off Power saving.
2. Allow notifications, and set the app's battery use to **Unrestricted** so One UI doesn't put it to sleep.
3. Start **Drain to zero**, choose what to drain by, and leave the app on screen, on a hard, open surface. Stay nearby.
4. When the phone has switched itself off, charge it, turn it on and **unlock it**. The score arrives as a notification.

Android only tells apps about a restart after the first unlock. If you force-stopped the app, open it once instead.

## Drain profiles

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

## How it survives the battery dying

Every 5 seconds, and after every test, a line is appended to a log and forced to storage (`fsync`) with a checksum.
A line torn by the power loss is detected and dropped. After the restart, the app sees that the phone's boot counter has
changed, and checks how the run ended: last level 5% or lower counts as drained; a restart at 60% does not.

## Score

Torture: `1000 x performance^0.45 x endurance^0.35 x (stability / reference)^0.20`

Other profiles: `1000 x performance^0.25 x endurance^0.65 x (stability / reference)^0.10`

- **Performance**: weighted geometric mean of the measurements, averaged over every loop. Ray tracing and NPU results are shown
  but not scored, because not every phone or build has them.
- **Endurance**: time under load. Charging, cooling pauses and gaps in the log don't count.
- **Stability**: slow loops as a share of fast loops (5th against 95th percentile).

A run is **unranked**, with the reason shown, if it used custom settings, did not start full, was charged, used Power
saving, left the screen, skipped a scored test, got a calculation wrong, or did not reach empty.

Version 0.2 scores (scoring version 2) are not comparable with version 0.1 scores.

## Other findings

- **Slowdown**: in plain words, when the phone slowed, by how much, how hot it was, and which part slowed most.
- **Error check**: each loop repeats calculations with known answers on every CPU core, in memory and on the GPU. Any wrong
  answer is flagged. A healthy phone gets none.
- **Battery capacity**: charge delivered during the drain, scaled to 100% and compared with the rated capacity. It relies on
  the phone's own gauge, so expect it to be off by several percent.
- **History**: charts every full drain on this phone, marks software updates, and can remind you to test again.
- **Result card**: a picture of a result, for sharing.

### Calibration: do this first

The reference values in `Model.kt` and `Scoring.kt` are **estimates**, not measurements from an S26 Ultra. Until one is
measured, compare runs with each other, not with 1,000. After a clean drain on the 512 GB S26 Ultra, open the result and
choose **Make this run the 1,000-point reference**. Every saved run is re-scored. To ship that reference to
other phones, copy the averages from the exported JSON into the source.

## Coverage against ten well-known benchmark apps

There is no official top ten; this is a selection. These are original implementations of the same *kinds* of test. No
code, scenes or scores come from those apps, and results are not interchangeable with theirs.

| App | What it offers, including paid tiers | Here |
|---|---|---|
| AnTuTu | CPU, GPU, memory, UX, storage, stress, battery | Yes, without Unreal Engine scenes |
| Geekbench 6 | Single and multi-core, GPU compute; Pro: standalone use, configuration, automation | Yes; compute uses OpenGL ES, not OpenCL |
| 3DMark | 3D scenes, 20-loop stress test with charts | Yes, on OpenGL ES and Vulkan, with ray tracing |
| PCMark | Everyday work, battery life, storage and SQLite; Pro: adb automation | Yes, with web pages and video encoding; no video editing app |
| GFXBench | Off-screen 3D, battery and stability | Yes |
| CPU Throttling Test | Long multi-thread runs with a chart | Yes, any length up to the whole battery |
| PassMark PerformanceTest | CPU, disk, memory, 3D, result comparison | Yes; the leaderboard needs a server, see below |
| AndroBench | Sequential and random storage, SQLite | Yes |
| Geekbench AI | AI inference | CPU; NPU in the optional build. **No GPU inference** |
| Burnout Benchmark | Everything at once, power draw, heat | CPU and GPU together; the NPU is tested on its own |

No feature is behind a payment.

## Safety

The test pauses if the battery reaches 50 °C or Android reports a critical heat state, and continues below 46 °C.
The app uses the internet only for the leaderboard, and the camera only for the camera profile.
Storage tests write about 80 MB per loop plus a small database, so a whole drain writes a few GB.
Full drains wear a battery slightly; don't run them daily.

## Automation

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

## Building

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

### NPU test

```bash
./gradlew assembleRelease -Pnpu=true
```

This adds an int8 image network on the Hexagon NPU in Galaxy phones with Snapdragon chips. It downloads Qualcomm's
runtime, which is **proprietary** and not covered by this project's GPL license. That is why it is off by default and
not in this repository. Read the `LICENSE.pdf` inside the downloaded library and settle the license question before
giving that APK to other people. Phones with Exynos chips skip the test.

## Leaderboard server

`server/` is a Cloudflare Worker with a D1 database. The app has no leaderboard until you run one and build with its address.

Each submission is signed by a key that the phone's security chip creates and certifies. The server accepts it only if the
certificate leads to Google's root, isn't revoked, names this app and its signing key, and says the phone is locked and
running official software. The server then works out the score itself and refuses logs that no real phone could produce.
This stops edited results and modified apps. It can't stop someone cooling a phone in a fridge.

It stores the model, storage size, Android build, date and measurements. It stores no names, accounts or IP addresses.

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
