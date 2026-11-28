package com.mortylovelly.optimizationfix.mixin;

import com.mortylovelly.optimizationfix.config.OptimizationFixConfig;
import com.mortylovelly.optimizationfix.memory.NbtMemoryOptimizer;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(NbtCompound.class)
public abstract class NbtCompoundMixin {
    @ModifyVariable(
        method = "put(Ljava/lang/String;Lnet/minecraft/nbt/NbtElement;)Lnet/minecraft/nbt/NbtElement;",
        at = @At("HEAD"),
        argsOnly = true,
        ordinal = 0
    )
    private String optimizationfix$deduplicateKey(String key) {
        if (!OptimizationFixConfig.deduplicateNbtKeys || key == null) {
            return key;
        }
        return NbtMemoryOptimizer.deduplicateNbtKey(key);
    }
}
