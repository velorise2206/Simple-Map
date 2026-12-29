package com.velorise.simplemap;

import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.gui.MapScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;

/**
 * Shared loader-independent gameplay and client-command helpers extracted from SimpleMap.java.
 */
public final class SimpleMapCommon {
    private SimpleMapCommon() {}

    public static boolean isMapUnlocked(Player player) {
        if (player == null) return false;
        if (!MapConfig.serverRequireMapBook) {
            return true;
        }
        return MapManager.getInstance().hasLearnedMap() && hasMapBookInInventory(player);
    }

    public static boolean hasMapBookInInventory(Player player) {
        if (player == null) return false;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(ModItems.MAP_BOOK.get())) {
                //? if >=1.21.1 {
                net.minecraft.world.item.component.CustomData customData =
                        stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
                if (customData != null && customData.copyTag().contains("MapBookID")) {
                    return true;
                }
                //?} else {
                /*net.minecraft.nbt.CompoundTag tag = stack.getTag();
                if (tag != null && tag.contains("MapBookID")) {
                    return true;
                }*/
                //?}
            }
        }
        return false;
    }

    public static boolean handleSimpleMapViewCommand(String command) {
        if (command == null) return false;
        String trimmed = command.trim();
        if (trimmed.startsWith("/")) trimmed = trimmed.substring(1);
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 4 || !"simplemap_view".equals(parts[0])) return false;
        try {
            int x = Integer.parseInt(parts[1]);
            int z = Integer.parseInt(parts[3]);
            String dim = parts.length >= 5 ? parts[4] : "";
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || !SimpleMap.isMapUnlocked(mc.player)) return false;
            mc.execute(() -> {
                MapScreen mapScreen = mc.gui.screen() instanceof MapScreen existing
                        ? existing : new MapScreen();
                mc.gui.setScreen(mapScreen);
                mapScreen.focusOnCoordinates(x + 0.5, z + 0.5, dim);
            });
            return true;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static final String[] DIMENSION_SHARE_PREPOSITIONS = {
            " in ", " ở ", " dans ", " en ", " bei ", " на "
    };

    private static boolean matchesDimensionLabel(String lower, String label) {
        if (label == null || label.isEmpty()) return false;
        if (lower.contains("(" + label + ")")) return true;
        for (String prep : DIMENSION_SHARE_PREPOSITIONS) {
            String needle = prep + label;
            int from = 0;
            while (true) {
                int idx = lower.indexOf(needle, from);
                if (idx < 0) break;
                int end = idx + needle.length();
                if (end >= lower.length() || !Character.isLetterOrDigit(lower.charAt(end))) {
                    return true;
                }
                from = idx + 1;
            }
        }
        return false;
    }

    public static String inferDimensionFromChatMessage(String fullText) {
        if (fullText == null || fullText.isEmpty()) return "";
        String lower = fullText.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("minecraft:the_nether")
                || matchesDimensionLabel(lower, "the nether")
                || matchesDimensionLabel(lower, "nether")
                || matchesDimensionLabel(lower, "địa ngục")
                || matchesDimensionLabel(lower, "下界")
                || matchesDimensionLabel(lower, "地獄")
                || matchesDimensionLabel(lower, "ネザー")
                || matchesDimensionLabel(lower, "네더")) {
            return "minecraft:the_nether";
        }
        if (lower.contains("minecraft:the_end")
                || matchesDimensionLabel(lower, "the end")
                || matchesDimensionLabel(lower, "end")
                || matchesDimensionLabel(lower, "kết thúc")
                || matchesDimensionLabel(lower, "末地")
                || matchesDimensionLabel(lower, "終界")
                || matchesDimensionLabel(lower, "ジ・エンド")
                || matchesDimensionLabel(lower, "엔드")) {
            return "minecraft:the_end";
        }
        if (lower.contains("minecraft:overworld")
                || matchesDimensionLabel(lower, "overworld")
                || matchesDimensionLabel(lower, "thế giới thực")
                || matchesDimensionLabel(lower, "主世界")
                || matchesDimensionLabel(lower, "オーバーワールド")
                || matchesDimensionLabel(lower, "오버월드")) {
            return "minecraft:overworld";
        }
        String overworldLocal = MapManager.displayDimensionName("minecraft:overworld")
                .toLowerCase(java.util.Locale.ROOT);
        String netherLocal = MapManager.displayDimensionName("minecraft:the_nether")
                .toLowerCase(java.util.Locale.ROOT);
        String endLocal = MapManager.displayDimensionName("minecraft:the_end")
                .toLowerCase(java.util.Locale.ROOT);
        if (matchesDimensionLabel(lower, netherLocal)) {
            return "minecraft:the_nether";
        }
        if (matchesDimensionLabel(lower, endLocal)) {
            return "minecraft:the_end";
        }
        if (matchesDimensionLabel(lower, overworldLocal)) {
            return "minecraft:overworld";
        }
        return "";
    }
}
