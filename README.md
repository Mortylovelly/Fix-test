# Optimization Fix

**Optimization Fix** — memory optimization and measurement mod for **Minecraft 1.20.1 / Fabric / Java 17**.

- Mod ID: `optimizationfix`
- Current version: `0.4.0`
- Repository: https://github.com/Mortylovelly/Fix-test

## 0.4.0 — On-demand JFR allocation profiler

### 1. Short, manual profiling sessions

Start with:

```
/optimizationfix profile start
```

This records for 60 seconds by default. Choose a bounded duration from 15 to 180 seconds:

```
/optimizationfix profile start 90
/optimizationfix profile status
/optimizationfix profile stop
```

The profiler is **off by default** and runs only after an operator explicitly starts it. It records:
- `jdk.ObjectAllocationSample` with stack traces and a 150 samples/second throttle;
- `jdk.GarbageCollection`;
- `jdk.GCHeapSummary`;
- `jdk.ThreadAllocationStatistics` once per second.

The recording is written to disk and bounded to 128 MiB plus a duration/age cap. Only the five newest completed `.jfr` profiles are retained in `logs/optimizationfix/profiles`. A text summary is saved next to each JFR file, and appended to the same Minecraft AI Agent custom RAM WARN log.

At stop, writing and analysis run on a small daemon worker so parsing the JFR file does not run on the server tick thread. The profile is also stopped when the server is stopping or when its requested duration expires.

### 2. What the profile summary means

The summary reports:
- count of allocation samples;
- total `ObjectAllocationSample.weight` grouped by object class;
- top allocation sites, using the first non-JDK stack frame;
- GC event count and total / longest reported pauses;
- last recorded heap usage before and after GC, when those events exist.

**Important:** JFR allocation sampling is statistical. The `weight` field represents the allocation pressure attributed to a sample; it is not an exact log of every Java `new`, and it is not current retained heap. Use it to compare hot classes and stack proportions, then use Mission Control to inspect details. A profile interval can add overhead and should not be used as an FPS/TPS benchmark.

No heap dump or old-object/GC-root tracing is requested. This avoids collecting a much more invasive and potentially expensive leak investigation by default.

### 3. Commands

Permission level 2:
- `/optimizationfix stats` — current NBT + Memory Budget Governor report, including JFR profiler status.
- `/optimizationfix trim` — clears only Optimization Fix's own weak lookup indexes.
- `/optimizationfix profile` — shows current JFR profiler state.
- `/optimizationfix profile start` — starts a 60-second recording.
- `/optimizationfix profile start <15-180>` — starts a recording for that many seconds.
- `/optimizationfix profile stop` — stops early, saves and analyzes the recording.
- `/optimizationfix profile status` — reports remaining time or finalization state.
- `/optimizationfix reload` — reloads Optimization Fix config.

Output paths:
- `logs/optimizationfix/profiles/optimizationfix-*.jfr`
- `logs/optimizationfix/profiles/optimizationfix-*.txt`
- `logs/minecraft-ai-agent/custom/latest.log`

## 0.3.0 — Memory Budget Governor

### Continuous, low-frequency memory telemetry

The governor samples every 200 server ticks by default (about 10 seconds at 20 TPS). It records:
- JVM heap used / committed / maximum and pressure percentage;
- individual JVM memory pools, including old generation, metaspace and code cache where available;
- direct and mapped NIO buffer pools;
- total/free physical system RAM;
- JVM process committed virtual memory and process CPU load, where the OS JVM bean exposes them;
- live Java thread count and GC count/time;
- approximate Java allocation rate from HotSpot per-thread allocation counters;
- dimensions, loaded chunk count, vanilla ServerChunkManager pending tasks, minimum/maximum Y and vertical section span;
- installed versions of ModernFix, FerriteCore, C2ME, Distant Horizons and Big Globe.

Allocation-rate sampling enables HotSpot's per-thread allocation counters if supported. The counter sum covers currently visible Java threads; threads that terminate between samples can make the rate a lower bound. It is not an allocation profiler and does not identify classes or call sites.

### Bounded automatic pressure response

Default thresholds:
- warning at 85% of maximum JVM heap;
- critical at 92%;
- re-arm after heap usage falls to 80%.

On the first critical sample in a pressure episode, the governor can clear only Optimization Fix's own bounded weak-value interner indexes. It does not delete NBT values or world data. Because interner values are weak references, the reclaimed amount is limited to index metadata; this is a safety valve, not a bulk-heap reclamation technique. It can reduce future deduplication hits until the indexes refill.

The governor does **not** call `System.gc()`, unload chunks/entities, change view or simulation distance, reduce world height, clear other mods' caches, or modify world generation/gameplay.

### Chunk and tall-world visibility

For each server dimension, the report shows loaded chunks, vanilla chunk-manager pending tasks, bottom Y, exclusive top Y, vertical sections per chunk, and:

`loadedChunkSectionSlots = loadedChunks × verticalSectionsPerChunk`

This last value is a *capacity/span indicator*, not a count of non-empty or allocated chunk sections. It helps compare standard and tall dimensions without walking every block or chunk.

C2ME's private executor queue is not exposed by the vanilla ServerChunkManager counter, so the mod does not pretend that this counter represents the entire C2ME backlog. Distant Horizons' private LOD cache is also not cleared or measured through an unsupported internal API. The report detects whether those mods are installed and makes this boundary explicit.

## 0.2.0 — NBT memory optimizations

- Pre-allocation lookup for `NbtString.of(String)`: a cache hit returns the canonical NBT wrapper before vanilla constructs another wrapper.
- Separate bounded weak-value interners for NBT string values and compound keys. Default maximum: 4096 hash entries per type; maximum indexed string length: 128 characters.
- Optional adaptive NBT compound backing map: compact array map through eight distinct keys, then one-time promotion to a hash map.
- ModernFix overlap detection: when ModernFix's `mixin.perf.nbt_memory_usage` is active or defaults to active, Optimization Fix suppresses its duplicate NBT compound key/map mixins. The independent `NbtString` value interner remains enabled.

The adaptive compound-map experiment is still experimental where ModernFix does not already provide the overlapping optimization. Third-party mods that assume the concrete backing-map type may be incompatible. Test it in a copy of the world/modpack.

## Interpreting effectiveness

The report distinguishes:
- exact count of NBT string wrapper allocations avoided by pre-factory hits;
- cumulative estimated duplicate object-graph bytes not retained;
- current JVM heap and GC counters;
- direct/mapped buffers and system physical RAM;
- approximate thread-allocation rate;
- loaded chunks and theoretical vertical section slots;
- sampled allocation classes and stacks from optional JFR profiles.

Estimated duplicate bytes are **not measured freed RAM**, not a reduction in current heap, and not a promise that the garbage collector reclaimed those bytes. The original input Java String exists before `NbtString.of` is called. No single metric should be subtracted from another across heap, process virtual memory, physical RAM, GPU memory or caches.

For Native Memory Tracking, start the game with `-XX:NativeMemoryTracking=summary`. Java 17 requires this at JVM startup; a mod cannot enable it retroactively. When enabled, use the JDK's `jcmd <pid> VM.native_memory summary` for the detailed NMT report. `NativeMemoryTracking=off` is shown explicitly if it is not enabled.

If the NBT report shows G1 and `UseStringDeduplication=false`, optional Java 17 launch flag:

```
-XX:+UseStringDeduplication
```

This is a JVM startup option, not a runtime mod toggle. Benchmark it against the real modpack before keeping it.

## Config

File: `config/optimizationfix.properties`

```properties
config.version=3
nbt.deduplicate_strings=true
nbt.deduplicate_compound_keys=true
experimental.compact_compound_maps=true
interner.max_entries_per_type=4096
interner.max_string_length=128
governor.enabled=true
governor.interval_ticks=200
governor.heap_warn_percent=0.85
governor.heap_critical_percent=0.92
governor.heap_rearm_percent=0.80
governor.trim_own_caches_on_critical=true
telemetry.track_thread_allocations=true
```

## Build and verification

Target: Minecraft 1.20.1, Fabric Loader 0.19.5, Fabric API 0.92.12+1.20.1, Yarn 1.20.1+build.10, Java 17. GitHub Actions runs `./gradlew build --no-daemon`, including unit tests.

A successful CI build verifies compilation and unit tests; it does not replace a runtime test in the full modpack. Compare repeated `/optimizationfix stats` reports in the same world and under the same load before/after installation.
