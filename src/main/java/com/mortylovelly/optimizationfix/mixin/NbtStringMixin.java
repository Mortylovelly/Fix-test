package com.mortylovelly.optimizationfix.mixin;

import com.mortylovelly.optimizationfix.config.OptimizationFixConfig;
import com.mortylovelly.optimizationfix.memory.NbtMemoryOptimizer;
import net.minecraft.nbt.NbtString;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NbtString.class)
public abstract class NbtStringMixin {
    /**
     * Look up the canonical NbtString before vanilla calls its private constructor.
     * This is the measurable allocation-saving fast path.
     */
    @Inject(
            method = "of(Ljava/lang/String;)Lnet/minecraft/nbt/NbtString;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void optimizationfix$reuseBeforeAllocation(
            String value,
            CallbackInfoReturnable<NbtString> cir
    ) {
        if (!OptimizationFixConfig.deduplicateNbtStrings) return;
        NbtString existing = NbtMemoryOptimizer.findNbtString(value);
        if (existing != null) {
            cir.setReturnValue(existing);
        }
    }

    /**
     * Register the value created by vanilla after a cache miss. If another thread
     * inserted an equal value between HEAD and RETURN, return the canonical object.
     */
    @Inject(
            method = "of(Ljava/lang/String;)Lnet/minecraft/nbt/NbtString;",
            at = @At("RETURN"),
            cancellable = true
    )
    private static void optimizationfix$indexAfterCreation(
            String value,
            CallbackInfoReturnable<NbtString> cir
    ) {
        if (!OptimizationFixConfig.deduplicateNbtStrings) return;
        NbtString canonical = NbtMemoryOptimizer.indexNbtString(cir.getReturnValue());
        if (canonical != cir.getReturnValue()) {
            cir.setReturnValue(canonical);
        }
    }
}
