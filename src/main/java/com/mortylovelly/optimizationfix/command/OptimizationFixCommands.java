package com.mortylovelly.optimizationfix.command;

import com.mortylovelly.optimizationfix.OptimizationFix;
import com.mortylovelly.optimizationfix.config.OptimizationFixConfig;
import com.mortylovelly.optimizationfix.log.CustomMemoryLogWriter;
import com.mortylovelly.optimizationfix.memory.NbtMemoryOptimizer;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;

import java.io.IOException;

import static net.minecraft.server.command.CommandManager.literal;

public final class OptimizationFixCommands {
    private OptimizationFixCommands() {
    }

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(
                literal("optimizationfix")
                        .requires(source -> source.hasPermissionLevel(2))
                        .then(literal("stats").executes(context -> {
                            String report = NbtMemoryOptimizer.getStatistics();
                            String customLogPath;
                            try {
                                customLogPath = CustomMemoryLogWriter.appendWarningReport(report);
                            } catch (IOException | SecurityException exception) {
                                customLogPath = "WRITE FAILED: " + exception.getClass().getSimpleName()
                                        + ": " + exception.getMessage();
                                OptimizationFix.LOGGER.warn(
                                        "[OPTIMIZATIONFIX-STATS] Could not write custom RAM report: {}",
                                        customLogPath
                                );
                            }

                            StringBuilder visibleReport = new StringBuilder(report)
                                    .append("\nCustom RAM log: ").append(customLogPath);
                            OptimizationFix.LOGGER.warn("========== OPTIMIZATIONFIX-STATS BEGIN ==========");
                            for (String line : report.split("\\R")) {
                                OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-STATS] {}", line);
                            }
                            OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-STATS] Custom RAM log: {}", customLogPath);
                            OptimizationFix.LOGGER.warn("========== OPTIMIZATIONFIX-STATS END ==========");

                            context.getSource().sendFeedback(
                                    () -> Text.literal(visibleReport.toString()),
                                    false
                            );
                            return 1;
                        }))
                        .then(literal("reload").executes(context -> {
                            OptimizationFixConfig.load();
                            context.getSource().sendFeedback(
                                    () -> Text.literal("Optimization Fix config reloaded from "
                                            + OptimizationFixConfig.getConfigPath()
                                            + "\nInterner counters were reset. Compact-map counter remains cumulative; "
                                            + "ModernFix Mixin compatibility is fixed at startup."),
                                    false
                            );
                            return 1;
                        }))
        );
    }
}
