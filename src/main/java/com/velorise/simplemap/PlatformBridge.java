//? if fabric {
package com.velorise.simplemap;

import net.fabricmc.loader.api.FabricLoader;
import java.nio.file.Path;

public final class PlatformBridge {
    private PlatformBridge() {}

    public static Path configDirectory() {
        return FabricLoader.getInstance().getConfigDir();
    }

    public static boolean areMapBooksReady() {
        return true;
    }

    public static boolean isModLoaded(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    public static float biomeDownfall(net.minecraft.world.level.biome.Biome biome) {
        return biome.hasPrecipitation() ? 0.5f : 0.0f;
    }

    public static void onMapBookCrafted(net.minecraft.world.item.ItemStack stack,
                                        net.minecraft.world.level.Level level,
                                        net.minecraft.world.entity.player.Player player) {
        if (!level.isClientSide() && player != null && player.containerMenu != null) {
            for (net.minecraft.world.inventory.Slot slot : player.containerMenu.slots) {
                if (slot instanceof com.velorise.simplemap.mixin.SimpleMapResultSlotAccessor accessor) {
                    SimpleMap.CommonGameEvents.onItemCrafted(player, stack, accessor.simplemap$getCraftSlots());
                    break;
                }
            }
        }
    }
}
//?} elif neoforge {
/*
package com.velorise.simplemap;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import java.nio.file.Path;

public final class PlatformBridge {
    private PlatformBridge() {}

    public static Path configDirectory() {
        return FMLPaths.CONFIGDIR.get();
    }

    public static boolean areMapBooksReady() {
        return ModItems.MAP_BOOK.isBound() && ModItems.EMPTY_MAP_BOOK.isBound();
    }

    public static boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }

    public static float biomeDownfall(Biome biome) {
        return (float) biome.getModifiedClimateSettings().downfall();
    }

    public static void onMapBookCrafted(ItemStack stack, Level level, Player player) {
        // NeoForge dispatches ItemCraftedEvent automatically on the game event bus.
    }
}
*/
//?} else {
/*
package com.velorise.simplemap;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;
import java.nio.file.Path;

public final class PlatformBridge {
    private PlatformBridge() {}

    public static Path configDirectory() {
        return FMLPaths.CONFIGDIR.get();
    }

    public static boolean areMapBooksReady() {
        return ModItems.MAP_BOOK.isPresent() && ModItems.EMPTY_MAP_BOOK.isPresent();
    }

    public static boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }

    public static float biomeDownfall(Biome biome) {
        return (float) biome.getModifiedClimateSettings().downfall();
    }

    public static void onMapBookCrafted(ItemStack stack, Level level, Player player) {
        // Forge dispatches ItemCraftedEvent automatically on the game event bus.
    }
}
*/
//?}
