# Flatline measurement guide · score version 2

## Repeating a run

Match profile, build, brightness, resolution, phase duration, test selection, thermal limit,
power mode, starting temperature and charging state. Allow cooling between runs.
Record settings with the JSON export. For a short GPU check on an unlocked test phone:

```sh
adb shell am start -a app.flatline.RUN -n app.flatline/.MainActivity --es mode STRESS --es phases GPU_SCENE,VULKAN --ei repeats 5 --ei phaseSec 20 --ei renderHeight 1440
```

The automation switch must be enabled. A test may warm the phone. Stay nearby.
For comparisons run at least three repeats. Use the median and inspect scatter and
missing phases. Lab compares recent runs that match model, storage, mode, configuration
and scoring version. It cannot control background activity or ambient temperature.

## Scores and telemetry

* The performance index is 1,000 times the weighted geometric mean of measured/reference ratios.
  Latency uses the inverse. Model.kt holds the weights and the README lists profile formulas.
  Built-in GPU references are estimates. Drivers, clock limits and scene complexity can all
  affect FPS. A score below 1,000 by itself does not indicate a fault.
* OpenGL and Vulkan measure offscreen frame completion including CPU submission and fence waits.
  Gaming uses paced intervals including presentation waits. The standard offscreen scene is
  2560 × 1440. Native selects the current display mode in landscape within supported bounds.
  Ray queries use 75% of the scene dimensions. Night Drive replaces the OpenGL backdrop only.
  Neither its measurements nor other custom configurations qualify for ranking.
* Frame diagnostics drop the first tenth. Divide frame count by elapsed frame time for average FPS.
  For lows invert the arithmetic mean duration of the slowest 1% or 0.1% of frames, rounded
  down to whole frames with at least one frame. The latter requires 1,000 post-warmup frames.
  The chart shows the largest duration in each bucket. Hitches must exceed both 50 ms and
  twice the median. The warm-up peak and CPU time spent waiting for GL program compilation
  and linking are separate diagnostics. These cannot prove the cause of a particular hitch.
* Repeated tests report sample standard deviation, peak and second-half median of complete
  loops. Recovery is measured from the first loop below 90% of the better of the first
  two to the first subsequent loop at or above 95%. The separate slowdown report smooths
  adjacent loops. Correlation with temperature does not prove thermal throttling.
* A custom battery temperature threshold may only lower the default. Android critical
  thermal status still pauses tests. Partial discharge stops on a sampled level, so
  small overshoots are possible. A thermal pause is not a diagnosis of battery damage.
* Performance per watt divides performance by estimated whole-device mean watts from
  integrated battery voltage/current and active minutes. Only unplugged runs with positive
  readings, at least one minute and no cooling are eligible. Readings are device dependent.
  Battery health needs a drop of at least 50 percentage points. Charge-counter estimates
  with at least 90 points of discharge are flagged as higher confidence. A service suggestion
  requires three consecutive estimates below 80% of rated capacity. Confirm independently.
* Standby is a manual before/after measurement using elapsed time without keeping the CPU awake.
  Use airplane mode, leave the device idle and avoid charging. Intervening activity is not detected.
  Endurance projection extrapolates time per percentage point. It is workload-specific.
* Optional root monitoring reads one fixed Qualcomm clock file, only in Lab. Unsupported clocks
  are unavailable. The benchmark itself never requests root.

## References and sharing

A local reference can be calculated from at least three different clean, boot-scored full drains
for the same model, storage and profile. Each metric, runtime and stability uses its own median.
Saved results are re-scored locally. The server retains its versioned references. Changing
published reference values or tests requires a new score version and cross-platform fixtures.

The public comparison list shows up to 500 top opted-in results per profile. Search, group
medians (minimum three) and comparisons use that sample. Percentile is the fraction of **all**
opted-in results for that profile and score version at or below the score, including ties.
Hardware attestation covers the device model where supported. Other hardware properties are
self-reported. An unverified model is labeled separately. No community data changes local
scores automatically. Small groups and repeated submissions may bias estimates.
