package com.mortylovelly.optimizationfix.mixin;

import com.mortylovelly.optimizationfix.config.OptimizationFixConfig;
import com.mortylovelly.optimizationfix.memory.AdaptiveNbtCompoundMap;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Optional experiment: compact array storage for tiny compounds, with hash-map promotion.
 */
@Mixin(NbtCompound.class)
public abstract class NbtCompoundStorageMixin {
    @Shadow
    @Final
    @Mutable
    private Map<String, NbtElement> entries;

    @Inject(method = "<init>()V", at = @At("RETURN"))
    private void optimizationfix$useAdaptiveMap(CallbackInfo ci) {
        if (!OptimizationFixConfig.compactNbtCompoundMaps) {
            return;
        }
        this.entries = new AdaptiveNbtCompoundMap();
    }
}
