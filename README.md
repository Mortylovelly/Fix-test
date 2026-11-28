# Optimization Fix

Memory-focused optimization mod for **Minecraft 1.20.1 / Fabric / Java 17**.

**Mod id:** `optimizationfix`  
**Display name:** Optimization Fix  
**Repository:** https://github.com/Mortylovelly/Fix-test

## Goals

- Reduce duplicate immutable NBT strings and NBT compound key strings using bounded weak-reference caches.
- Keep caches bounded and avoid retaining world/player data after the game releases it.
- Add an optional compact NBT compound map experiment, disabled by default until runtime compatibility is verified.
- Avoid duplicating optimizations already provided by FerriteCore, ModernFix, MemoryLeakFix, Lithium, C2ME, Noisium, ServerCore, VMP and other installed mods.
- Preserve game behavior and provide simple counters to verify that the optimizations are actually being used.

## Target environment

- Minecraft 1.20.1
- Fabric
- Java 17
- Fabric Loader / Fabric API versions are pinned in `gradle.properties`

## Status

Project bootstrap only. Runtime effectiveness and compatibility have not yet been verified.
