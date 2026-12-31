package com.velorise.simplemap.mixin;

import net.minecraft.world.level.biome.BiomeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BiomeManager.class)
public interface SimpleMapBiomeManagerAccessor {
    @Accessor("biomeZoomSeed")
    long simplemap$getBiomeZoomSeed();
}
