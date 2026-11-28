package com.mortylovelly.optimizationfix.config;

import com.mortylovelly.optimizationfix.OptimizationFix;
import com.mortylovelly.optimizationfix.memory.NbtMemoryOptimizer;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public final class OptimizationFixConfig {
    private static final int CONFIG_VERSION = 3;
    private static final Path CONFIG_PATH =
            FabricLoader.getInstance().getConfigDir().resolve("optimizationfix.properties");

    // Compound mixins are fail-closed until onInitialize has read the complete config
    // and cached ModernFix's compatibility state.
    public static volatile boolean deduplicateNbtStrings = true;
    public static volatile boolean deduplicateNbtKeys = false;
    public static volatile boolean deduplicateNbtKeysConfigured = true;
    public static volatile boolean compactNbtCompoundMaps = false;
    public static volatile boolean compactNbtCompoundMapsConfigured = true;
    public static volatile boolean modernFixDetected;
    public static volatile boolean modernFixNbtMemoryUsage;
    public static volatile String modernFixCompatibilitySource = "not checked";

    public static volatile boolean memoryGovernorEnabled = true;
    public static volatile int telemetryIntervalTicks = 200;
    public static volatile double heapWarningThreshold = 0.85D;
    public static volatile double heapCriticalThreshold = 0.92D;
    public static volatile double heapRearmThreshold = 0.80D;
    public static volatile boolean trimOwnCachesOnCritical = true;
    public static volatile boolean trackThreadAllocations = true;

    private static volatile int maxHashEntries = 4096;
    private static volatile int maxStringLength = 128;

    private OptimizationFixConfig() {
    }

    public static synchronized void load() {
        Properties properties = new Properties();
        boolean needsWrite = false;

        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            if (!Files.exists(CONFIG_PATH)) {
                writeDefaults(properties);
                needsWrite = true;
            } else {
                try (Reader reader = Files.newBufferedReader(CONFIG_PATH)) {
                    properties.load(reader);
                }
            }
        } catch (IOException exception) {
            OptimizationFix.LOGGER.error("Could not read Optimization Fix config at {}; using safe defaults",
                    CONFIG_PATH, exception);
            properties.clear();
        }

        int oldVersion = readInt(properties, "config.version", 0);
        if (oldVersion < 2) {
            properties.setProperty("experimental.compact_compound_maps", "true");
            needsWrite = true;
        }
        if (oldVersion < CONFIG_VERSION) {
            properties.setProperty("config.version", Integer.toString(CONFIG_VERSION));
            needsWrite = true;
        }

        setDefault(properties, "nbt.deduplicate_strings", "true");
        setDefault(properties, "nbt.deduplicate_compound_keys", "true");
        setDefault(properties, "experimental.compact_compound_maps", "true");
        setDefault(properties, "interner.max_entries_per_type", "4096");
        setDefault(properties, "interner.max_string_length", "128");
        setDefault(properties, "governor.enabled", "true");
        setDefault(properties, "governor.interval_ticks", "200");
        setDefault(properties, "governor.heap_warn_percent", "0.85");
        setDefault(properties, "governor.heap_critical_percent", "0.92");
        setDefault(properties, "governor.heap_rearm_percent", "0.80");
        setDefault(properties, "governor.trim_own_caches_on_critical", "true");
        setDefault(properties, "telemetry.track_thread_allocations", "true");

        if (needsWrite) {
            try (Writer writer = Files.newBufferedWriter(CONFIG_PATH)) {
                properties.store(writer, "Optimization Fix - Minecraft 1.20.1 Fabric");
            } catch (IOException exception) {
                OptimizationFix.LOGGER.warn("Could not persist migrated config at {}", CONFIG_PATH, exception);
            }
        }

        boolean configuredStringDedup = readBoolean(properties, "nbt.deduplicate_strings", true);
        deduplicateNbtKeysConfigured = readBoolean(properties, "nbt.deduplicate_compound_keys", true);
        compactNbtCompoundMapsConfigured =
                readBoolean(properties, "experimental.compact_compound_maps", true);

        maxHashEntries = clamp(readInt(properties, "interner.max_entries_per_type", 4096), 256, 32768);
        maxStringLength = clamp(readInt(properties, "interner.max_string_length", 128), 8, 1024);

        memoryGovernorEnabled = readBoolean(properties, "governor.enabled", true);
        telemetryIntervalTicks = clamp(readInt(properties, "governor.interval_ticks", 200), 40, 1200);
        heapWarningThreshold = clamp(readDouble(properties, "governor.heap_warn_percent", 0.85D), 0.50D, 0.98D);
        heapCriticalThreshold = clamp(readDouble(properties, "governor.heap_critical_percent", 0.92D), 0.55D, 0.99D);
        if (heapCriticalThreshold <= heapWarningThreshold) {
            heapCriticalThreshold = Math.min(0.99D, heapWarningThreshold + 0.05D);
        }
        heapRearmThreshold = clamp(readDouble(properties, "governor.heap_rearm_percent", 0.80D), 0.40D, 0.94D);
        if (heapRearmThreshold >= heapWarningThreshold) {
            heapRearmThreshold = Math.max(0.40D, heapWarningThreshold - 0.05D);
        }
        trimOwnCachesOnCritical = readBoolean(properties, "governor.trim_own_caches_on_critical", true);
        trackThreadAllocations = readBoolean(properties, "telemetry.track_thread_allocations", true);

        ModernFixCompatibility.Status compatibility = ModernFixCompatibility.inspect();
        modernFixDetected = compatibility.detected();
        modernFixNbtMemoryUsage = compatibility.nbtMemoryUsageActive();
        modernFixCompatibilitySource = compatibility.source();

        deduplicateNbtStrings = configuredStringDedup;
        deduplicateNbtKeys = deduplicateNbtKeysConfigured && !modernFixNbtMemoryUsage;
        compactNbtCompoundMaps = compactNbtCompoundMapsConfigured && !modernFixNbtMemoryUsage;

        NbtMemoryOptimizer.configure(maxHashEntries, maxStringLength);
        OptimizationFix.LOGGER.info(
                "Loaded config: strings={}, keys={} (configured={}), compactMaps={} (configured={}), governor={}, sampleTicks={}, heapWarn={}, heapCritical={}, autoTrim={}, ModernFix={}, ModernFix NBT patch={} ({})",
                deduplicateNbtStrings,
                deduplicateNbtKeys,
                deduplicateNbtKeysConfigured,
                compactNbtCompoundMaps,
                compactNbtCompoundMapsConfigured,
                memoryGovernorEnabled,
                telemetryIntervalTicks,
                heapWarningThreshold,
                heapCriticalThreshold,
                trimOwnCachesOnCritical,
                modernFixDetected,
                modernFixNbtMemoryUsage,
                modernFixCompatibilitySource
        );
    }

    private static void writeDefaults(Properties properties) {
        properties.setProperty("config.version", Integer.toString(CONFIG_VERSION));
        properties.setProperty("nbt.deduplicate_strings", "true");
        properties.setProperty("nbt.deduplicate_compound_keys", "true");
        properties.setProperty("experimental.compact_compound_maps", "true");
        properties.setProperty("interner.max_entries_per_type", "4096");
        properties.setProperty("interner.max_string_length", "128");
        properties.setProperty("governor.enabled", "true");
        properties.setProperty("governor.interval_ticks", "200");
        properties.setProperty("governor.heap_warn_percent", "0.85");
        properties.setProperty("governor.heap_critical_percent", "0.92");
        properties.setProperty("governor.heap_rearm_percent", "0.80");
        properties.setProperty("governor.trim_own_caches_on_critical", "true");
        properties.setProperty("telemetry.track_thread_allocations", "true");
    }

    private static void setDefault(Properties properties, String key, String value) {
        if (!properties.containsKey(key)) {
            properties.setProperty(key, value);
        }
    }

    private static boolean readBoolean(Properties properties, String key, boolean fallback) {
        String value = properties.getProperty(key);
        return value == null ? fallback : Boolean.parseBoolean(value.trim());
    }

    private static int readInt(Properties properties, String key, int fallback) {
        String value = properties.getProperty(key);
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            OptimizationFix.LOGGER.warn("Invalid integer for config key '{}'; using {}", key, fallback);
            return fallback;
        }
    }

    private static double readDouble(Properties properties, String key, double fallback) {
        String value = properties.getProperty(key);
        if (value == null) return fallback;
        try {
            double parsed = Double.parseDouble(value.trim());
            return Double.isFinite(parsed) ? parsed : fallback;
        } catch (NumberFormatException ignored) {
            OptimizationFix.LOGGER.warn("Invalid decimal for config key '{}'; using {}", key, fallback);
            return fallback;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public static Path getConfigPath() {
        return CONFIG_PATH;
    }
}
