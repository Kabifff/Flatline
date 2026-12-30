# Flatline 0.5.0 development guide

This branch is an experimental build. Use the latest public release for ordinary comparisons.

## A reproducible run

1. Select tests and brightness in **Settings**. Keep the phone unplugged, visible and on the same power profile. Disable battery saver and let background work finish.
2. On Home select **Stability loop → Precision Mode**. The reference preset collects five trials at or below 33 °C with five minutes between loops. The long preset collects ten with 30-minute rests. The screen stays awake. Only run extended loads while you can supervise the phone.
3. Choose 3, 5 or 10 repetitions. With shuffle enabled the loop number seeds the phase order, so another run using the same build gets the same sequence. Leave it off to measure a fixed sequence.
4. Start. Each trial waits for a fresh visible sample, low Android thermal pressure, a positive battery temperature at or below the ceiling and the minimum rest time. The session stops at 15% charge, on charger connection or after 30 extra minutes waiting per trial. Existing thermal cutoffs still apply. Battery temperature is a proxy for device temperature.
5. Inspect the result before saving it as reference A. Change one external condition, such as cooling or firmware, then repeat for B. The local reference uses identical settings, model, score version and baseline values. It does not recalibrate official rankings.

Only completed trials with exactly the expected scored metrics enter the precision mean. Each index is a weighted geometric mean relative to the current profile baseline. The normal stress score is suppressed. The approximate 95% interval is the mean ± the two-sided Student t critical value times the sample standard error. Consecutive measurements may be correlated. Small samples have limited power.

Flatline flags deviations above 3.5 × 1.4826 × median absolute deviation from the median. When the median absolute deviation is zero every departure is flagged. All matched measurements remain in the mean. Repeatability uses sample coefficient of variation (high up to 2%, moderate up to 5%). Missing trials, flagged outliers and interference require review. The process CPU time reported during rest includes the whole app. It is not subtracted from benchmark results. Visibility, battery saver, heat and interruption events cannot reveal every competing process.

## Instruments and experimental workloads

- **Settings → Appearance** selects Neon, AMOLED, system Dynamic where supported, Terminal 1984, Amber Vector, Cyber Ice, Reactor Core, Vaporwave or Deep Space. Startup, feedback and notification mirroring are optional. Notification forwarding depends on the paired watch. Add Flatline from the Android widget picker.
- **Lab** has a channel selector and rolling history. Heat coloring starts at 40 °C. Picture-in-picture monitors the idle device where supported. Precision skips the animated progress instruments and periodic widget refresh.
- **Lab → Graphics studio** uses the selected OpenGL background with the existing mesh, synchronization and presentation. Preview, endurance, game pacing and a 540p to 2160p sweep are separate actions. Game pacing is limited by the display. The sweep has no combined performance or stability score. The eight backgrounds are analytic shader scenes, including Solar Storm. They do not constitute independent Vulkan or compute tests.
- **Offline inference lab** fits a tiny recurrent character predictor to generated text and measures CPU decoding. A second task detects four synthetic shapes at known positions in noisy tiles. These workloads do not estimate LLM or NPU throughput.
- **Hardware diagnostics** runs bounded random-block checks on the app heap or a temporary cache file. Generation and verification contribute to the times. It also shows sensor data, active display mode, HDR types, reported battery cycles where available and recharge intervals. Charger labels stay local.
- **Signal diagnostics** requests foreground precise location only for the GPS timing test. No coordinates are stored or transmitted. The optional Wi-Fi check sends six HTTPS requests to the leaderboard. It measures response delays and request failures. Bluetooth diagnostics count audio route changes without scanning devices.
- **Personal records and energy** compares observed whole-device power and performance by requested brightness. Price and tariff calculations use your own inputs. Community sorting is limited to the existing opted-in sample. Presets can be shared as text, inspected and applied without starting a test.
- **Local backup** offers encrypted manual transfer using the Android document picker. Use a unique passphrase and keep it separately. The FLATZIP1 envelope uses platform PBKDF2-HMAC-SHA256 (600,000 iterations), a random 16-byte salt and AES-256-GCM with a 12-byte random IV. Encrypted archives must fit within 8 MiB including the authentication tag. Existing ZIP backups remain readable. Restored results remain unranked.

## Sharing

Public sharing is off by default. When submitting an eligible result, you may separately attach a persistent random pilot code, manually select a broad region and share the manufacturer and estimated average watts. The public code links submissions and does not authenticate a person. Flatline never derives a region from location services. These new filters require the updated server. Grouped JSON exports contain only the chosen grouping, counts and medians for groups of at least three submissions. Pilot groups cannot be exported.

## Desktop console

Use Python 3.10+ and Android platform tools on Windows, Linux or macOS. Pair the phone through Android debugging first. Enable **Settings → Allow adb automation** only while needed. Other apps on the phone may also issue start/stop intents while enabled. Use wireless debugging for unplugged precision runs. The console never discovers or pairs devices.

```sh
adb devices
python tools/dashboard.py SERIAL_A SERIAL_B
python tools/command_center.py quick SERIAL
python tools/command_center.py precision SERIAL_A SERIAL_B
python tools/command_center.py watch SERIAL_A SERIAL_B
python tools/command_center.py stop SERIAL_A SERIAL_B
python tools/command_center.py collect SERIAL_A SERIAL_B
python tools/command_center.py throughput SERIAL
```

The optional graphical dashboard requires Python with Tk. Check the devices you want to control. Pink shows temperature, cyan shows the most recent loop index. Enable **Collect on idle** to attempt collection after a live stream stops. A disconnected device needs manual collection after reconnecting. Export writes all locally collected results.

Replace each SERIAL with an authorized device ID. Starts are concurrent and can differ in time. Watch polls every five seconds. Press Ctrl+C to stop watching. Collection reads completed JSON exports into ~/.flatline/history.db and writes comparison.csv. Both contain private device information and are unencrypted. Throughput transfers 4 MiB through the existing ADB transport, including startup overhead.

## Wear OS display

Install Flatline-Watch.apk on an Android 11 or newer watch. The optional lab setup uses two already authorized ADB devices and a desktop relay. Enable automation on the phone. Run `python tools/watch_relay.py PHONE_SERIAL WATCH_SERIAL` on the desktop. The watch displays battery level, battery temperature, loop and last index while the monitor is visible. The dial clears stale readings after 16 seconds. Ctrl+C stops forwarding. The watch app has no network permission and stores no readings. For ordinary paired use without ADB, use the phone notification option instead.

## Development checks

Run `./gradlew testDebugUnitTest` and `python -B tools/test_command_center.py`. The Android preview workflow uses a disposable Android 14 emulator. A simulated unplugged battery permits a short, unranked three-loop CPU smoke test. Never use emulator numbers as device scores.

All new implementation code follows the repository GPL-3.0-only license. No third-party model, font, sound, shader asset or runtime dependency was added.
