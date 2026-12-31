package com.velorise.simplemap;

import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.gui.MapScreen;
import com.velorise.simplemap.client.gui.WorldProfileScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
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

    public static ClickEvent runCommandClickEvent(String command) {
        //? if >=1.21.11 {
        return new ClickEvent.RunCommand(command);
        //?} else {
        /*return new ClickEvent(ClickEvent.Action.RUN_COMMAND, command);*/
        //?}
    }

    public static void openWorldProfilesScreen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        mc.execute(() -> mc.gui.setScreen(new WorldProfileScreen(mc.gui.screen())));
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

    public static final java.util.regex.Pattern CHAT_COORDINATE_PATTERN =
            java.util.regex.Pattern.compile(
                    "(\\[\\s*(?:[xX]\\s*[:=]\\s*)?(-?\\d{1,8}(?:\\.\\d+)?)\\s*(?:,\\s*|\\s+)(?:(?:[yY]\\s*[:=]\\s*)?(-?\\d{1,4}(?:\\.\\d+)?|\\?|~)\\s*(?:,\\s*|\\s+))?(?:[zZ]\\s*[:=]\\s*)?(-?\\d{1,8}(?:\\.\\d+)?)\\s*\\])"
                    + "|(?i:\\b[xX]\\s*[:=]\\s*(-?\\d{1,8}(?:\\.\\d+)?)\\s*(?:,\\s*|\\s+)(?:[yY]\\s*[:=]\\s*(-?\\d{1,4}(?:\\.\\d+)?|\\?|~)\\s*(?:,\\s*|\\s+))?[zZ]\\s*[:=]\\s*(-?\\d{1,8}(?:\\.\\d+)?)\\b)"
                    + "|(?<![\\d.,-])((-?\\d{1,8}(?:\\.\\d+)?)\\s*,\\s*(-?\\d{1,4}(?:\\.\\d+)?|\\?)\\s*,\\s*(-?\\d{1,8}(?:\\.\\d+)?))(?![\\d.,-])");

    private record ChatRun(net.minecraft.network.chat.Style style, String text, int start, int end) {}
    private record CoordMatch(int start, int end, int x, int y, int z) {}

    public static Component enhanceChatCoordinates(Component message) {
        if (message == null) return null;
        java.util.List<ChatRun> runs = new java.util.ArrayList<>();
        StringBuilder fullBuilder = new StringBuilder();
        //? if >=26.4 {
        /*message.visitUnbounded((style, segment) -> {
        *///?} else {
        message.visit((style, segment) -> {
        //?}
            if (segment != null && !segment.isEmpty()) {
                int start = fullBuilder.length();
                fullBuilder.append(segment);
                runs.add(new ChatRun(style, segment, start, fullBuilder.length()));
            }
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);

        if (runs.isEmpty()) return null;
        String fullPlain = fullBuilder.toString();
        java.util.regex.Matcher matcher = CHAT_COORDINATE_PATTERN.matcher(fullPlain);
        java.util.List<CoordMatch> matches = new java.util.ArrayList<>();
        while (matcher.find()) {
            int mStart = matcher.start();
            int mEnd = matcher.end();
            boolean overlapsClickEvent = false;
            for (ChatRun run : runs) {
                if (run.end <= mStart) continue;
                if (run.start >= mEnd) break;
                if (run.style.getClickEvent() != null) {
                    overlapsClickEvent = true;
                    break;
                }
            }
            if (overlapsClickEvent) continue;

            String xStr;
            String yStr;
            String zStr;
            if (matcher.group(1) != null) {
                xStr = matcher.group(2);
                yStr = matcher.group(3);
                zStr = matcher.group(4);
            } else if (matcher.group(5) != null) {
                xStr = matcher.group(5);
                yStr = matcher.group(6);
                zStr = matcher.group(7);
            } else {
                xStr = matcher.group(9);
                yStr = matcher.group(10);
                zStr = matcher.group(11);
            }
            int xVal;
            int zVal;
            int yVal = 64;
            try {
                double xDouble = Double.parseDouble(xStr);
                double zDouble = Double.parseDouble(zStr);
                if (!Double.isFinite(xDouble) || !Double.isFinite(zDouble)) continue;
                if (Math.abs(xDouble) > 30_000_000.0 || Math.abs(zDouble) > 30_000_000.0) continue;
                xVal = (int) Math.floor(xDouble);
                zVal = (int) Math.floor(zDouble);
                if (yStr != null && !yStr.equals("?") && !yStr.equals("~")) {
                    double yDouble = Double.parseDouble(yStr);
                    if (!Double.isFinite(yDouble) || yDouble < -2048.0 || yDouble > 2048.0) continue;
                    yVal = (int) Math.floor(yDouble);
                }
            } catch (NumberFormatException ex) {
                continue;
            }
            matches.add(new CoordMatch(mStart, mEnd, xVal, yVal, zVal));
        }

        if (matches.isEmpty()) return null;

        String inferredDim = inferDimensionFromChatMessage(fullPlain);
        net.minecraft.network.chat.MutableComponent root = Component.empty();
        int matchIdx = 0;

        for (ChatRun run : runs) {
            int pos = run.start;
            while (matchIdx < matches.size() && matches.get(matchIdx).end <= pos) {
                matchIdx++;
            }
            int scanIdx = matchIdx;
            while (pos < run.end) {
                if (scanIdx >= matches.size() || matches.get(scanIdx).start >= run.end) {
                    String slice = run.text.substring(pos - run.start);
                    root.append(Component.literal(slice).withStyle(run.style));
                    break;
                }
                CoordMatch match = matches.get(scanIdx);
                if (match.start > pos) {
                    String slice = run.text.substring(pos - run.start, match.start - run.start);
                    root.append(Component.literal(slice).withStyle(run.style));
                    pos = match.start;
                }
                int segEnd = Math.min(run.end, match.end);
                String slice = run.text.substring(pos - run.start, segEnd - run.start);
                String cmd = "/simplemap_view " + match.x + " " + match.y + " " + match.z
                        + (inferredDim.isEmpty() ? "" : (" " + inferredDim));
                Component hoverTooltip = Component.translatable(
                        "gui.simplemap.chat.click_to_open_map", match.x, match.z)
                        .withStyle(net.minecraft.ChatFormatting.AQUA);
                //? if >=1.21.11 {
                net.minecraft.network.chat.Style linkStyle = run.style
                        .withColor(net.minecraft.ChatFormatting.AQUA)
                        .withUnderlined(true)
                        .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand(cmd))
                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(hoverTooltip));
                //?} else {
                /*net.minecraft.network.chat.Style linkStyle = run.style
                        .withColor(net.minecraft.ChatFormatting.AQUA)
                        .withUnderlined(true)
                        .withClickEvent(new net.minecraft.network.chat.ClickEvent(
                                net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, cmd))
                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent(
                                net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT, hoverTooltip));
                *///?}
                root.append(Component.literal(slice).withStyle(linkStyle));
                pos = segEnd;
                if (pos >= match.end) {
                    scanIdx++;
                }
            }
            matchIdx = scanIdx;
        }
        return root;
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
