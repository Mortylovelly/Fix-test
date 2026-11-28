package com.mortylovelly.optimizationfix;

import com.mortylovelly.optimizationfix.command.OptimizationFixCommands;
import com.mortylovelly.optimizationfix.config.OptimizationFixConfig;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class OptimizationFix implements ModInitializer {
    public static final String MOD_ID = "optimizationfix";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        OptimizationFixConfig.load();
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            OptimizationFixCommands.register(dispatcher)
        );
        LOGGER.info(
            "Optimization Fix initialized: nbtStringDedup={}, nbtKeyDedup={}, compactNbtCompoundMaps={}",
            OptimizationFixConfig.deduplicateNbtStrings,
            OptimizationFixConfig.deduplicateNbtKeys,
            OptimizationFixConfig.compactNbtCompoundMaps
        );
    }
}
