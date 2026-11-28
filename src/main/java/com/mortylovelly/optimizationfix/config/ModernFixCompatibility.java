package com.mortylovelly.optimizationfix.config;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Detects ModernFix's NBT memory patch so Optimization Fix does not install
 * a second NbtCompound map/key optimization over the same classes.
 * The result is cached on first use because Mixin decisions cannot be changed
 * after the game has started.
 */
public final class ModernFixCompatibility {
    private static final String PROPERTY = "mixin.perf.nbt_memory_usage";
    private static volatile Status cachedStatus;

    private ModernFixCompatibility() {
    }

    public record Status(boolean detected, boolean nbtMemoryUsageActive, String source) {
    }

    public static Status inspect() {
        Status current = cachedStatus;
        if (current != null) return current;

        synchronized (ModernFixCompatibility.class) {
            if (cachedStatus == null) {
                cachedStatus = detectAtStartup();
            }
            return cachedStatus;
        }
    }

    private static Status detectAtStartup() {
        try {
            if (!FabricLoader.getInstance().isModLoaded("modernfix")) {
                return new Status(false, false, "ModernFix not installed");
            }

            Path config = FabricLoader.getInstance().getConfigDir().resolve("modernfix-mixins.properties");
            if (!Files.exists(config)) {
                // ModernFix enables this patch by default; fail safe against duplicate mixins.
                return new Status(true, true, "ModernFix default (config file absent)");
            }

            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(config)) {
                properties.load(reader);
            }

            String value = properties.getProperty(PROPERTY);
            if (value == null || value.isBlank()) {
                return new Status(true, true, "ModernFix default (property not overridden)");
            }
            if ("true".equalsIgnoreCase(value.trim())) {
                return new Status(true, true, "explicitly enabled in modernfix-mixins.properties");
            }
            if ("false".equalsIgnoreCase(value.trim())) {
                return new Status(true, false, "explicitly disabled in modernfix-mixins.properties");
            }

            return new Status(true, true, "invalid ModernFix property; using safe default");
        } catch (IOException | RuntimeException exception) {
            // Unknown status must not risk applying a second NBT backing-map patch.
            return new Status(true, true, "could not read ModernFix config; fail-safe suppression");
        }
    }
}
