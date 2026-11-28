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
    @Inject(
        method = "of(Ljava/lang/String;)Lnet/minecraft/nbt/NbtString;",
        at = @At("RETURN"),
        cancellable = true
    )
    private static void optimizationfix$deduplicateValue(
        String value,
        CallbackInfoReturnable<NbtString> cir
    ) {
        if (OptimizationFixConfig.deduplicateNbtStrings) {
            cir.setReturnValue(NbtMemoryOptimizer.deduplicateNbtString(cir.getReturnValue()));
        }
    }
}
