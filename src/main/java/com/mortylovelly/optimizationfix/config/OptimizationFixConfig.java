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
    private static final int CONFIG_VERSION = 2;
    private static final Path CONFIG_PATH =
            FabricLoader.getInstance().getConfigDir().resolve("optimizationfix.properties");

    public static volatile boolean deduplicateNbtStrings = true;
    public static volatile boolean deduplicateNbtKeys = true;
    public static volatile boolean deduplicateNbtKeysConfigured = true;
    public static volatile boolean compactNbtCompoundMaps = true;
    public static volatile boolean compactNbtCompoundMapsConfigured = true;
    public static volatile boolean modernFixDetected;
    public static volatile boolean modernFixNbtMemoryUsage;
    public static volatile String modernFixCompatibilitySource = "not checked";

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
        if (oldVersion < CONFIG_VERSION) {
            // 0.1.0 shipped this switch disabled by default. The user explicitly requested
            // that the experiment be enabled; ModernFix is checked below before it can apply.
            properties.setProperty("experimental.compact_compound_maps", "true");
            properties.setProperty("config.version", Integer.toString(CONFIG_VERSION));
            needsWrite = true;
        }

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

        ModernFixCompatibility.Status compatibility = ModernFixCompatibility.inspect();
        modernFixDetected = compatibility.detected();
        modernFixNbtMemoryUsage = compatibility.nbtMemoryUsageActive();
        modernFixCompatibilitySource = compatibility.source();

        deduplicateNbtStrings = configuredStringDedup;
        // ModernFix performs both operations when its NBT memory patch is active.
        // Suppress duplicate key canonicalization and map replacement in that case.
        deduplicateNbtKeys = deduplicateNbtKeysConfigured && !modernFixNbtMemoryUsage;
        compactNbtCompoundMaps = compactNbtCompoundMapsConfigured && !modernFixNbtMemoryUsage;

        NbtMemoryOptimizer.configure(maxHashEntries, maxStringLength);
        OptimizationFix.LOGGER.info(
                "Loaded config: strings={}, keys={} (configured={}), compactMaps={} (configured={}), ModernFix={}, ModernFix NBT patch={} ({})",
                deduplicateNbtStrings,
                deduplicateNbtKeys,
                deduplicateNbtKeysConfigured,
                compactNbtCompoundMaps,
                compactNbtCompoundMapsConfigured,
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

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public static Path getConfigPath() {
        return CONFIG_PATH;
    }
}
