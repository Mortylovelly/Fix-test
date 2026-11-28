# Optimization Fix

**Optimization Fix** — memory optimization and measurement mod for **Minecraft 1.20.1 / Fabric / Java 17**.

- Mod ID: `optimizationfix`
- Current version: `0.7.1`
- Repository: https://github.com/Mortylovelly/Fix-test

## 0.7.1 — JFR export reliability

The first full user-modpack runtime test on 2026-11-28 exposed that both allocation and retained JFR recordings were saved as zero-byte files. Version 0.7.1 addresses the persistence path:

- JFR recording remains disk-backed so stopped recordings retain their chunks for export. The repository is bounded by the existing 128 MiB maximum size and duration/age limits.
- Finalization records the JFR state and repository size before/after stop.
- Export first uses Recording.dump; if the output is missing/empty, it retries through Recording.getStream.
- Export refuses to pass an empty file to RecordingFile and reports dump/stream failure details.
- A Java 17 JFR integration test starts a bounded recording, exports it, checks non-zero size, and reads all events back.
- The memory stats now report the actual installed mod version instead of the stale v0.3.0 label.

Profiling remains manual only. In-memory JFR recordings are not suitable here because JFR discards their data when stopped and they cannot be exported afterward; the implementation explicitly keeps disk persistence enabled. CI success is not a substitute for repeating the recording in the full user modpack; runtime verification of 0.7.1 remains pending until that test succeeds.

## 0.7.0 — Bounded retained-census history

Retained profiling now keeps the newest four distinct `jdk.ObjectCountAfterGC` GC-id snapshots instead of discarding all but the newest one.

The report includes:
- number of retained census snapshots and their first/latest GC IDs;
- total instances and bytes in the newest snapshot;
- signed change in total instances and bytes from the oldest retained snapshot to the newest;
- top classes by retained bytes and instance count in the newest snapshot.

Each GC ID is an independent whole-heap census. The implementation never adds counts or bytes across GC IDs. The history is bounded to four snapshots and 4096 class groups per snapshot. Older events outside the retained GC-id window are ignored.

**Interpretation limit:** a positive delta in one short profile does not prove a leak. Different GC types and heap conditions can change the post-GC census. Compare multiple retained profiles under the same world, activity, duration and GC pattern. The profiler still never requests GC, takes a heap dump, or changes the world.

## 0.6.0 — GC heap usage trend

The profiler pairs `jdk.GCHeapSummary` events by their `gcId` and keeps a bounded window of the newest 128 GC IDs. The report includes first/latest post-GC heap usage, signed change, minimum and maximum. This is total heap after GC, not old-generation-only live set.

## 0.5.0 — Retained heap class census

### 1. New retained mode

Run:

```
/optimizationfix profile retained
```

By default, this records for 60 seconds. A shorter/longer bounded interval can be selected:

```
/optimizationfix profile retained 45
/optimizationfix profile status
/optimizationfix profile stop
```

Retained mode keeps the allocation and GC events from 0.4.0 and additionally enables `jdk.ObjectCountAfterGC`. The latter is a detailed JFR event and is disabled in standard JFR defaults. It reports per-class object instance counts and total bytes after an actual garbage collection.

The retained profile is capped at 90 seconds and 128 MiB. It is intentionally separate from the ordinary allocation profile because a class census can add GC CPU/pause overhead. It is never active automatically.

**No garbage collection is requested by the mod.** If the JVM does not run a suitable GC during the recording window, the report states that no post-GC census was captured. Do not trigger `System.gc()` merely to make this report appear.

### 2. What the retained report contains

- number of `ObjectCountAfterGC` rows read;
- newest GC id captured;
- distinct class groups;
- total instances and bytes in that newest snapshot;
- top classes by retained bytes;
- top classes by instance count.

The aggregation deliberately keeps only the **newest GC id**. It does not sum the same live heap across multiple garbage collections. Aggregation is bounded to 4096 class groups.

The event covers all JVM classes: vanilla Minecraft, Fabric, mods and libraries. It does **not** attribute retained bytes to a mod automatically. A class name may reveal its package/origin, but a shared Java/JVM class can be used by many mods.

This is a class census, not a path-to-GC-roots report. A large class count does not prove a memory leak. To identify a leak, compare repeated stable-load snapshots over time and investigate objects that continue to accumulate. The retained census does not replace a heap dump or a specialized leak analysis.

### 3. Allocation mode remains available

```
/optimizationfix profile start
/optimizationfix profile start 90
/optimizationfix profile status
/optimizationfix profile stop
```

This mode is capped at 180 seconds and continues to measure allocation samples and GC without enabling the detailed post-GC class census.

### 4. Output

Both modes save:
- `logs/optimizationfix/profiles/optimizationfix-*.jfr`
- `logs/optimizationfix/profiles/optimizationfix-*.txt`

The text summary is also appended to `logs/minecraft-ai-agent/custom/latest.log` as WARN entries. Only the five newest completed `.jfr` profiles are retained.

### 5. JFR interpretation and overhead

`jdk.ObjectAllocationSample.weight` is a statistical sample weight, not an exact log of every Java `new`, and not current retained heap. Use it to compare allocation pressure by class and stack.

`jdk.ObjectCountAfterGC` gives class counts and sizes after a real GC. It is a point-in-time census; it does not identify which field/mod retains the instances or prove a leak. The event is intentionally opt-in because it is a detailed GC event. Retained mode can have more GC overhead, so it must not be used as an FPS/TPS benchmark.

No heap dump, OldObjectSample GC-root path, forced GC, chunk unload or world modification is performed.

## 0.4.0 — On-demand JFR allocation profiler

### Short, manual profiling sessions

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

### What the allocation profile reports

- count of allocation samples;
- total `ObjectAllocationSample.weight` grouped by object class;
- top allocation sites, using the first non-JDK stack frame;
- GC event count and total / longest reported pauses;
- post-GC heap usage snapshots paired by GC ID, including first/latest values, signed change, and min/max across a bounded window.

**Important:** JFR allocation sampling is statistical. The `weight` field represents the allocation pressure attributed to a sample; it is not an exact log of every Java `new`, and it is not current retained heap. Use it to compare hot classes and stack proportions, then use Mission Control to inspect details.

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
- sampled allocation classes/stacks from JFR;
- latest post-GC class counts/sizes from retained mode;
- post-GC heap usage trend paired by GC ID across the profile window.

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

## Commands

Permission level 2:
- `/optimizationfix stats` — current NBT + Memory Budget Governor report, including JFR profiler status.
- `/optimizationfix trim` — clears only Optimization Fix's own weak lookup indexes.
- `/optimizationfix profile` — shows current JFR profiler state.
- `/optimizationfix profile start [15-180]` — starts allocation mode.
- `/optimizationfix profile retained [15-90]` — starts detailed post-GC class census mode.
- `/optimizationfix profile stop` — stops early, saves and analyzes the recording.
- `/optimizationfix profile status` — reports remaining time or finalization state.
- `/optimizationfix reload` — reloads Optimization Fix config.

## Build and verification

Target: Minecraft 1.20.1, Fabric Loader 0.19.5, Fabric API 0.92.12+1.20.1, Yarn 1.20.1+build.10, Java 17. GitHub Actions runs `./gradlew build --no-daemon`, including unit tests.

A successful CI build verifies compilation and unit tests; it does not replace a runtime test in the full modpack. Compare repeated `/optimizationfix stats` reports in the same world and under the same load before/after installation.
