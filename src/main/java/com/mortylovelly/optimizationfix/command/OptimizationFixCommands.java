package com.mortylovelly.optimizationfix.command;

import com.mortylovelly.optimizationfix.OptimizationFix;
import com.mortylovelly.optimizationfix.config.OptimizationFixConfig;
import com.mortylovelly.optimizationfix.log.CustomMemoryLogWriter;
import com.mortylovelly.optimizationfix.memory.JfrMemoryProfiler;
import com.mortylovelly.optimizationfix.memory.MemoryBudgetGovernor;
import com.mortylovelly.optimizationfix.memory.NbtMemoryOptimizer;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;

import java.io.IOException;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public final class OptimizationFixCommands {
    private OptimizationFixCommands() {
    }

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(
                literal("optimizationfix")
                        .requires(source -> source.hasPermissionLevel(2))
                        .then(literal("stats").executes(context -> {
                            String nbtReport = NbtMemoryOptimizer.getStatistics();
                            String telemetryReport = MemoryBudgetGovernor.captureNow(context.getSource().getServer());
                            String report = nbtReport + "\n" + telemetryReport + "\n" + JfrMemoryProfiler.status();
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
                        .then(literal("trim").executes(context -> {
                            long dropped = MemoryBudgetGovernor.trimOwnCachesManually();
                            String message = "Optimization Fix cleared " + dropped
                                    + " entries from its own bounded weak-value lookup indexes. "
                                    + "No NBT/world data was deleted and no GC was forced.";
                            OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-GOVERNOR] {}", message);
                            try {
                                CustomMemoryLogWriter.appendWarningReport(message);
                            } catch (IOException | SecurityException exception) {
                                OptimizationFix.LOGGER.warn("[OPTIMIZATIONFIX-GOVERNOR] Could not append trim report to custom RAM log: {}",
                                        exception.toString());
                            }
                            context.getSource().sendFeedback(() -> Text.literal(message), false);
                            return 1;
                        }))
                        .then(literal("profile")
                                .executes(context -> {
                                    String status = JfrMemoryProfiler.status();
                                    context.getSource().sendFeedback(() -> Text.literal(status), false);
                                    return 1;
                                })
                                .then(literal("start")
                                        .executes(context -> {
                                            String message = JfrMemoryProfiler.start(
                                                    JfrMemoryProfiler.DEFAULT_DURATION_SECONDS
                                            );
                                            context.getSource().sendFeedback(() -> Text.literal(message), false);
                                            return 1;
                                        })
                                        .then(argument("seconds", IntegerArgumentType.integer(
                                                JfrMemoryProfiler.MIN_DURATION_SECONDS,
                                                JfrMemoryProfiler.MAX_DURATION_SECONDS
                                        )).executes(context -> {
                                            int seconds = IntegerArgumentType.getInteger(context, "seconds");
                                            String message = JfrMemoryProfiler.start(seconds);
                                            context.getSource().sendFeedback(() -> Text.literal(message), false);
                                            return 1;
                                        })))
                                .then(literal("retained")
                                        .executes(context -> {
                                            String message = JfrMemoryProfiler.startRetained(
                                                    JfrMemoryProfiler.DEFAULT_DURATION_SECONDS
                                            );
                                            context.getSource().sendFeedback(() -> Text.literal(message), false);
                                            return 1;
                                        })
                                        .then(argument("seconds", IntegerArgumentType.integer(
                                                JfrMemoryProfiler.MIN_DURATION_SECONDS,
                                                JfrMemoryProfiler.MAX_RETAINED_DURATION_SECONDS
                                        )).executes(context -> {
                                            int seconds = IntegerArgumentType.getInteger(context, "seconds");
                                            String message = JfrMemoryProfiler.startRetained(seconds);
                                            context.getSource().sendFeedback(() -> Text.literal(message), false);
                                            return 1;
                                        })))
                                .then(literal("stop").executes(context -> {
                                    String message = JfrMemoryProfiler.stop("manual command");
                                    context.getSource().sendFeedback(() -> Text.literal(message), false);
                                    return 1;
                                }))
                                .then(literal("status").executes(context -> {
                                    String status = JfrMemoryProfiler.status();
                                    context.getSource().sendFeedback(() -> Text.literal(status), false);
                                    return 1;
                                })))
                        .then(literal("reload").executes(context -> {
                            OptimizationFixConfig.load();
                            context.getSource().sendFeedback(
                                    () -> Text.literal("Optimization Fix config reloaded from "
                                            + OptimizationFixConfig.getConfigPath()
                                            + "\nInterner counters were reset. Governor settings apply immediately. "
                                            + "ModernFix Mixin compatibility is fixed at startup; restart to change it."),
                                    false
                            );
                            return 1;
                        }))
        );
    }
}
