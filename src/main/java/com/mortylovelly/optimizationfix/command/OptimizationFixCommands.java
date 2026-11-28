package com.mortylovelly.optimizationfix.command;

import com.mortylovelly.optimizationfix.config.OptimizationFixConfig;
import com.mortylovelly.optimizationfix.memory.NbtMemoryOptimizer;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;

import static net.minecraft.server.command.CommandManager.literal;

public final class OptimizationFixCommands {
    private OptimizationFixCommands() {
    }

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(
            literal("optimizationfix")
                .requires(source -> source.hasPermissionLevel(2))
                .then(literal("stats").executes(context -> {
                    context.getSource().sendFeedback(
                        () -> Text.literal("Optimization Fix statistics\n" + NbtMemoryOptimizer.getStatistics()),
                        false
                    );
                    return 1;
                }))
                .then(literal("reload").executes(context -> {
                    OptimizationFixConfig.load();
                    context.getSource().sendFeedback(
                        () -> Text.literal("Optimization Fix config reloaded from "
                            + OptimizationFixConfig.getConfigPath()),
                        false
                    );
                    return 1;
                }))
        );
    }
}
