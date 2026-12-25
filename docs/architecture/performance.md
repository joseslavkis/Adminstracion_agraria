# Performance goals

Goals are measurable budgets to validate later on two reference devices:

- **Modest Android 14 device** — low/mid-range physical device (minimum acceptable experience).
- **Real Android 17 device** — physical Android 17 hardware (primary target).

No performance measurements exist yet. Phase 0 adds no application code; Macrobenchmark and baseline profiles arrive in a later phase before any performance claim. Targets below are goals, not results.

Use release-like builds, default power settings, stable thermal state and airplane
mode. Record model, RAM, OS patch, refresh rate and free space. Compare empty
storage with a synthetic workload (10,000 movements, 100 photos). Report median
and p95 over 30 repetitions, plus an eight-hour idle battery trace with and
without scheduled backup. Revisit budgets after the first baseline. For context,
[Android vitals](https://developer.android.com/topic/performance/vitals/launch-time)
flags cold startup at five seconds; that is not an acceptable product target.

## Metric goals

| Metric | Goal | How it will be measured |
|---|---|---|
| Startup | Cold ≤ 2.5 s modest Android 14, ≤ 2.0 s Android 17; warm ≤ 1.0 s both | Macrobenchmark startup to first frame |
| Memory | Steady-state RSS ≤ 150 MB modest device; flat across repeated navigation | Memory profiler, Macrobenchmark allocations and leak checks |
| APK size | ≤ 20 MB release APK for the full feature set; no unused runtime dependencies | APK Analyzer on a release build |
| Battery | No polling or unrequested idle work; measure opted-in backups separately | Device power traces over idle plus a typical session |
| Response | Tap-to-content ≤ 300 ms for local data; immediate input feedback | Macrobenchmark and frame timing on both devices |
| Jank | < 1% slow frames, < 5% janky frames on scroll and navigation | Macrobenchmark frame metrics |
| Queries | Zero database queries on the main thread; typical screen query ≤ 16 ms; no N+1 | StrictMode plus query tracing and tests |
| Database growth | Doubling records from 10k to 20k should not more than double incremental storage after warm-up | Record DB, WAL and indexes separately at 0, 10k and 20k rows with the same checkpoint policy |
| Photos and storage | One decode at a time; thumbnail cache capped at 50 MiB; preserve legibility | Import 100 synthetic 12 MP photos; record p95 processing time, peak RSS, bytes per image and free space before/after eviction |

## Engineering constraints

- Database and file I/O stay off the main thread. Cancel obsolete screen reads,
  not committed writes or recovery work, when navigating away.
- Paging and bounded queries limit list and photo memory; no unbounded in-memory lists or bitmaps.
- Remote-derived data uses timeout, bounded retry and cache (see `offline-first.md`); never delay startup for network.
- Any future dependency must justify its size, startup and memory cost (ADR 0010).
- Re-measure the same metrics on both devices every milestone; report devices, build type and method alongside numbers.
