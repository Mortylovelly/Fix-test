# Optimization Fix

**Optimization Fix** — memory-focused мод для **Minecraft 1.20.1 / Fabric / Java 17**.

- Mod ID: `optimizationfix`
- Current version: `0.2.0`
- Repository: https://github.com/Mortylovelly/Fix-test

## What 0.2.0 changes

### 1. Pre-allocation NBT string lookup

The mod now checks the bounded weak interner at the HEAD of `NbtString.of(String)`. If an equal live NBT value is already present, the existing `NbtString` is returned before vanilla creates another wrapper object. On a miss, the vanilla-created value is indexed at RETURN. A race between threads is resolved by returning the canonical value.

The report counts pre-factory hits separately. This count is the exact number of `NbtString` wrapper constructions skipped by the fast path. It does not mean the input Java String was never allocated.

### 2. Bounded weak interners

NBT string values and, when not already handled by ModernFix, compound keys use separate bounded Guava caches with weak values. Hash collisions are checked using full string equality. Unequal values are never merged. Weak references allow unused values to be garbage-collected; cache eviction only lowers future hit rate.

Default limits remain 4,096 entries per interner and 128 characters per indexed value.

### 3. Adaptive NBT compound maps

The experiment is enabled in the Optimization Fix config by default. Newly created compounds use a compact array-backed map while they contain up to eight distinct keys. When a ninth distinct key is added, the map promotes once to a fastutil open-addressing hash map. This keeps small compounds compact without forcing linear-time lookup on larger compounds.

**Automatic compatibility:** if ModernFix is installed and `mixin.perf.nbt_memory_usage` is active (the default in the 1.20.1 configuration), Optimization Fix skips both its own compound-key and adaptive-map mixins. ModernFix already provides the overlapping implementation: key-name deduplication and an array map for very small compounds. The independent `NbtString` value interner remains active.

The Mixin plugin caches this decision at startup. Compound mixins are fail-closed until Optimization Fix has loaded and checked the config. The report states whether ModernFix was detected, whether its patch is active, and which Optimization Fix features are active.

### 4. Memory-effect report and custom RAM log

Run:

```
/optimizationfix stats
```

The report is printed in chat and in the regular Minecraft log with the searchable marker `[OPTIMIZATIONFIX-STATS]`. It is also appended as `[WARN]` entries to the Minecraft AI Agent custom memory log:

```
logs/minecraft-ai-agent/custom/latest.log
```

The existing Minecraft AI Agent custom-log overlay can filter the entries by WARN and copy them. The file rotates using the same `latest.log.1` and `latest.log.2` names.

The report includes:
- NBT lookups, early hits, misses, late race reuses, indexes, collisions, skipped values and live cache entries;
- effective and configured states of the NBT value/key/adaptive-map optimizations;
- exact count of NBT string wrapper allocations avoided by the pre-factory cache hit;
- estimated duplicate object-graph bytes not retained, based on the active Java 17 HotSpot layout options;
- count of compact maps created and promoted to hash maps;
- current JVM heap used/committed/max, old generation and GC totals;
- G1 string-deduplication JVM flag state;
- ModernFix overlap/compatibility state.

**Important measurement limits:** the avoided-object-graph byte count is a cumulative estimate, not measured freed RAM, not instantaneous heap reduction, and not a promise that the garbage collector has reclaimed that amount. The original input String already exists before `NbtString.of` is called. The estimate uses a UTF-16-sized string payload as a conservative upper bound; Latin-1 Compact Strings use less. The JVM heap/GC values are a point-in-time snapshot. No forced GC is triggered.

### 5. JVM string deduplication advice

If the report shows G1 and `UseStringDeduplication=false`, an optional Java 17 launch flag is:

```
-XX:+UseStringDeduplication
```

This must be set in the launcher before Minecraft starts; a mod cannot safely toggle it at runtime. Test it against your pack and compare GC/heap telemetry before and after.

## Config

File: `config/optimizationfix.properties`

```properties
config.version=2
nbt.deduplicate_strings=true
nbt.deduplicate_compound_keys=true
experimental.compact_compound_maps=true
interner.max_entries_per_type=4096
interner.max_string_length=128
```

The config migrates old 0.1.0 files to enable the requested adaptive-map experiment. The ModernFix compatibility check suppresses the overlapping mixins when ModernFix already supplies the feature. After editing ModernFix's setting, restart the game; mixin decisions are made at startup.

Commands (permission level 2):
- `/optimizationfix stats` — report, WARN entries and custom RAM log append.
- `/optimizationfix reload` — reloads Optimization Fix config and resets interner counters. Mixin compatibility decisions are fixed at startup.

## Scope and compatibility

The mod only changes NBT string canonicalization and, where not already handled by ModernFix, the storage implementation of new NBT compounds. It does not modify world generation, entity spawning, rendering, ticking, chunk loading, game rules or player data values.

Vanilla Minecraft already caches numeric NBT scalar values; this mod does not add a redundant second cache for those types. FerriteCore and ModernFix also implement optimizations in other memory-heavy areas; duplicating those systems here would add overhead and compatibility risk.

The design uses bounded caches and weak values rather than unbounded global pools. The custom NBT map is still experimental because third-party mods may make assumptions about the concrete backing-map type. With ModernFix's NBT patch enabled, this experiment is not applied by this mod.

## Build and verification

Minecraft 1.20.1, Fabric Loader 0.19.5, Fabric API 0.92.12+1.20.1, Yarn 1.20.1+build.10, Java 17. GitHub Actions runs `./gradlew build --no-daemon`, including unit tests.

A successful CI build verifies compilation and tests; it does not replace a runtime test in the full modpack. Compare the new report before/after a controlled world session to measure the real heap and GC impact.
