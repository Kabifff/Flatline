# Catalyst research mode

On Home choose **Catalyst / Research Mode**. The two tabs serve different purposes.

## Benchmark

Flatline uses synthetic data offline. No medical images, user files or project credentials are required. The phone can run one JVM worker per available logical processor. Android controls scheduling and clock speeds. Choose half or one worker for lighter testing. Pause other computing apps before comparing phones.

Each worker independently repeats complete units of work using private output buffers. A common start gate and a monotonic deadline give workers the same time window. The displayed illustration is driven by the completed count. It is not a diagnostic image.

- **CT reconstruction** uses a generated four-disc phantom, 144 parallel-beam views and 160 detector bins. Each slice applies a discrete ramp filter and linear-interpolation backprojection to a 96 × 96 grid. Known interior and background points check the result. The input projections are prepared before timing. Throughput is complete slices per second.
- **Stellar gravity** evaluates a softened inverse-square force field on 512 fixed synthetic bodies. A unit includes 261,632 directed interactions excluding self-interactions. The check tests for nonzero forces and net balance. This is a force evaluation, not a time-integrated orbit.

The timed loops include output checks. A failed check fails the workload. Partial units at the deadline do not count. The foreground service checks power, battery temperature and Android thermal status approximately once per second. Catalyst stops at the selected battery temperature, severe system thermal status, missing temperature, low unplugged battery or loss of required external power. Temperature can overshoot between samples. Stop is available during a run.

History and JSON exports retain the settings and results. A science event records the phase, completed count, timed seconds and workers separated by vertical bars. Battery energy estimates cover the entire session. Benchmarks are unranked and cannot earn community research credits. Use the same duration, worker count, workload order and starting conditions for comparisons.

## Contribute

Choose **Contribute** to visit the [BOINC project directory](https://boinc.berkeley.edu/projects.php) or open the [Android client](https://boinc.berkeley.edu/download_all.php?platform=android). Review project policies, compatible work and software licenses before joining. Flatline never registers an account or starts project work automatically.

The separate BOINC client handles project selection, downloads, computation and submission. Configure its computing preferences separately. Flatline's stop button and temperature limits only control local benchmarks. Project availability varies. Flatline does not read BOINC's private storage, validate credits or pool community statistics. The optional hours log and milestone badges use your manually entered cumulative CPU hours. They stay in local app preferences.

Catalyst is covered by Flatline's GPL-3.0-only license. No third-party scientific data, medical model or BOINC binary is bundled.
