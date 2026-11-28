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
    private static final Path CONFIG_PATH =
        FabricLoader.getInstance().getConfigDir().resolve("optimizationfix.properties");

    public static volatile boolean deduplicateNbtStrings = true;
    public static volatile boolean deduplicateNbtKeys = true;
    public static volatile boolean compactNbtCompoundMaps = false;

    private static volatile int maxHashBuckets = 8192;
    private static volatile int maxCollisionBucketSize = 4;
    private static volatile int maxStringLength = 128;

    private OptimizationFixConfig() {
    }

    public static synchronized void load() {
        Properties properties = new Properties();

        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            if (!Files.exists(CONFIG_PATH)) {
                writeDefaults();
            }
            try (Reader reader = Files.newBufferedReader(CONFIG_PATH)) {
                properties.load(reader);
            }
        } catch (IOException exception) {
            OptimizationFix.LOGGER.error("Could not read Optimization Fix config at {}", CONFIG_PATH, exception);
            properties.clear();
        }

        deduplicateNbtStrings = readBoolean(properties, "nbt.deduplicate_strings", true);
        deduplicateNbtKeys = readBoolean(properties, "nbt.deduplicate_compound_keys", true);
        compactNbtCompoundMaps = readBoolean(properties, "experimental.compact_compound_maps", false);

        maxHashBuckets = clamp(readInt(properties, "interner.max_hash_buckets", 8192), 256, 65536);
        maxCollisionBucketSize = clamp(readInt(properties, "interner.max_collision_bucket_size", 4), 1, 16);
        maxStringLength = clamp(readInt(properties, "interner.max_string_length", 128), 8, 1024);

        NbtMemoryOptimizer.configure(maxHashBuckets, maxCollisionBucketSize, maxStringLength);
        OptimizationFix.LOGGER.info("Loaded config from {}", CONFIG_PATH);
    }

    private static void writeDefaults() throws IOException {
        Properties defaults = new Properties();
        defaults.setProperty("nbt.deduplicate_strings", "true");
        defaults.setProperty("nbt.deduplicate_compound_keys", "true");
        defaults.setProperty("experimental.compact_compound_maps", "false");
        defaults.setProperty("interner.max_hash_buckets", "8192");
        defaults.setProperty("interner.max_collision_bucket_size", "4");
        defaults.setProperty("interner.max_string_length", "128");

        try (Writer writer = Files.newBufferedWriter(CONFIG_PATH)) {
            defaults.store(writer, "Optimization Fix - Minecraft 1.20.1 Fabric");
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

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public static Path getConfigPath() {
        return CONFIG_PATH;
    }
}
