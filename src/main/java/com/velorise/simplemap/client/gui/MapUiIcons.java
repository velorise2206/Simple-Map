package com.velorise.simplemap.client.gui;
//? if >=1.21.11 {
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import com.velorise.simplemap.client.color.SurfaceColorizer.MapVisualClassifier;
import com.velorise.simplemap.client.MapConfig;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.resources.Identifier;
import java.util.Set;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint;
import com.velorise.simplemap.client.cave.*;
import com.velorise.simplemap.client.renderer.*;
import com.velorise.simplemap.client.color.*;
import com.velorise.simplemap.client.color.SurfaceColorizer.MapColorProfile;
import com.velorise.simplemap.client.*;
import com.velorise.simplemap.client.MinimapRenderer.MinimapPosition;
import com.velorise.simplemap.client.session.MapSessionManager;
import com.velorise.simplemap.ServerConfig;
import com.velorise.simplemap.network.NetworkHandler;
import com.velorise.simplemap.network.payload.SyncConfigPayload;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import java.util.Comparator;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.LinkedHashSet;
import com.velorise.simplemap.client.MapWorkScheduler.MapProcessor;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint;
import com.velorise.simplemap.client.MapDebugRecorder.ExactPageState;
import com.velorise.simplemap.client.MapViewportCoordinator.MapSurfaceDemandPolicy;
import com.velorise.simplemap.client.cave.*;
import com.velorise.simplemap.client.renderer.*;
import com.velorise.simplemap.client.color.*;
import com.velorise.simplemap.SimpleMap;
import com.velorise.simplemap.client.*;
import com.velorise.simplemap.client.MapManager.DimensionMapProfile;

import com.velorise.simplemap.client.MapManager.MapTeleportController;
import com.velorise.simplemap.client.waypoint.*;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager.CaveStateClassifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class MapUiIcons {
    private static final net.minecraft.resources.Identifier ATLAS =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("simplemap", "gui/gui.png");
    private static final int ATLAS_SIZE = 256;

    public enum Icon {
        SETTINGS(0, 0, 16, 15),
        WAYPOINT_OUTLINE(0, 16, 12, 17),
        WAYPOINT_FILLED(16, 16, 12, 17),
        WAYPOINT_LIST(32, 16, 13, 17),
        REFRESH(0, 80, 14, 15),
        SUN(0, 48, 20, 20),
        MOON(32, 48, 16, 16),
        NIGHT_AUTO(48, 48, 19, 19),
        DIMENSION_PORTAL(0, 96, 12, 13),
        CAVE_ON(0, 112, 17, 14),
        CAVE_OFF(32, 112, 17, 14),
        EXPORT_PNG(0, 128, 14, 14),
        CHUNK_GRID(16, 128, 15, 15),
        CHUNK_GRID_SLIME(32, 128, 15, 15);

        final int u, v, width, height;

        Icon(int u, int v, int width, int height) {
            this.u = u;
            this.v = v;
            this.width = width;
            this.height = height;
        }
    }

    private MapUiIcons() { }

    public static void draw(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Icon icon,
            int centerX, int centerY, boolean enabled) {
        drawScaled(graphics, icon, centerX, centerY, enabled, 1.0f);
    }

    public static void drawScaled(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Icon icon,
            int centerX, int centerY, boolean enabled, float scale) {
        float safeScale = Math.max(0.25f, Math.min(2.0f, scale));
        int drawWidth = Math.max(1, Math.round(icon.width * safeScale));
        int drawHeight = Math.max(1, Math.round(icon.height * safeScale));
        float alpha = enabled ? 1.0f : 0.42f;
        int argb = ((Math.round(alpha * 255.0f) & 0xFF) << 24) | 0x00FFFFFF;
        graphics.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, ATLAS,
                centerX - drawWidth / 2, centerY - drawHeight / 2,
                (float) icon.u, (float) icon.v,
                drawWidth, drawHeight,
                icon.width, icon.height, ATLAS_SIZE, ATLAS_SIZE, argb);
    }

    //*
//     * Draws the dynamic layered-cave icon (Option A: fills CAVE_OFF from the bottom up
//     * inside the hollow CAVE_ON frame according to the current Y slice ratio).
    public static void drawCaveLayeredScaled(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
            int centerX, int centerY, boolean enabled, float scale, float fillRatio) {
        float safeScale = Math.max(0.25f, Math.min(2.0f, scale));
        int drawWidth = Math.max(1, Math.round(Icon.CAVE_ON.width * safeScale));
        int drawHeight = Math.max(1, Math.round(Icon.CAVE_ON.height * safeScale));
        int drawX = centerX - drawWidth / 2;
        int drawY = centerY - drawHeight / 2;
        float clamped = Math.max(0.0f, Math.min(1.0f, fillRatio));
        int minFillH = 2;
        int maxFillH = Icon.CAVE_OFF.height - 2;
        int srcFillH = minFillH + Math.round(clamped * (maxFillH - minFillH));
        int srcOffsetY = Icon.CAVE_OFF.height - srcFillH;
        int dstFillH = Math.max(1, Math.round(srcFillH * safeScale));
        int dstOffsetY = drawHeight - dstFillH;
        float alpha = enabled ? 1.0f : 0.42f;
        int argb = ((Math.round(alpha * 255.0f) & 0xFF) << 24) | 0x00FFFFFF;
        graphics.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, ATLAS,
                drawX, drawY, (float) Icon.CAVE_ON.u, (float) Icon.CAVE_ON.v,
                drawWidth, drawHeight, Icon.CAVE_ON.width, Icon.CAVE_ON.height,
                ATLAS_SIZE, ATLAS_SIZE, argb);
        graphics.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, ATLAS,
                drawX, drawY + dstOffsetY,
                (float) Icon.CAVE_OFF.u, (float) (Icon.CAVE_OFF.v + srcOffsetY),
                drawWidth, dstFillH, Icon.CAVE_OFF.width, srcFillH,
                ATLAS_SIZE, ATLAS_SIZE, argb);
    }
}

//?} else {
/*
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import com.velorise.simplemap.client.color.SurfaceColorizer.MapVisualClassifier;
import com.velorise.simplemap.client.MapConfig;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.resources.ResourceLocation;
import java.util.Set;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint;
import com.velorise.simplemap.client.cave.*;
import com.velorise.simplemap.client.renderer.*;
import com.velorise.simplemap.client.color.*;
import com.velorise.simplemap.client.color.SurfaceColorizer.MapColorProfile;
import com.velorise.simplemap.client.*;
import com.velorise.simplemap.client.MinimapRenderer.MinimapPosition;
import com.velorise.simplemap.client.session.MapSessionManager;
import com.velorise.simplemap.ServerConfig;
import com.velorise.simplemap.network.NetworkHandler;
import com.velorise.simplemap.network.payload.SyncConfigPayload;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import java.util.Comparator;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.LinkedHashSet;
import com.velorise.simplemap.client.MapWorkScheduler.MapProcessor;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint;
import com.velorise.simplemap.client.MapDebugRecorder.ExactPageState;
import com.velorise.simplemap.client.MapViewportCoordinator.MapSurfaceDemandPolicy;
import com.velorise.simplemap.client.cave.*;
import com.velorise.simplemap.client.renderer.*;
import com.velorise.simplemap.client.color.*;
import com.velorise.simplemap.SimpleMap;
import com.velorise.simplemap.client.*;
import com.velorise.simplemap.client.MapManager.DimensionMapProfile;

import com.velorise.simplemap.client.MapManager.MapTeleportController;
import com.velorise.simplemap.client.waypoint.*;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager.CaveStateClassifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class MapUiIcons {
    private static final net.minecraft.resources.ResourceLocation ATLAS =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("simplemap", "gui/gui.png");
    private static final int ATLAS_SIZE = 256;

    public enum Icon {
        SETTINGS(0, 0, 16, 15),
        WAYPOINT_OUTLINE(0, 16, 12, 17),
        WAYPOINT_FILLED(16, 16, 12, 17),
        WAYPOINT_LIST(32, 16, 13, 17),
        REFRESH(0, 80, 14, 15),
        SUN(0, 48, 20, 20),
        MOON(32, 48, 16, 16),
        NIGHT_AUTO(48, 48, 19, 19),
        DIMENSION_PORTAL(0, 96, 12, 13),
        CAVE_ON(0, 112, 17, 14),
        CAVE_OFF(32, 112, 17, 14),
        EXPORT_PNG(0, 128, 14, 14),
        CHUNK_GRID(16, 128, 15, 15),
        CHUNK_GRID_SLIME(32, 128, 15, 15);

        final int u, v, width, height;

        Icon(int u, int v, int width, int height) {
            this.u = u;
            this.v = v;
            this.width = width;
            this.height = height;
        }
    }

    private MapUiIcons() { }

    public static void draw(net.minecraft.client.gui.GuiGraphics graphics, Icon icon,
            int centerX, int centerY, boolean enabled) {
        drawScaled(graphics, icon, centerX, centerY, enabled, 1.0f);
    }

    public static void drawScaled(net.minecraft.client.gui.GuiGraphics graphics, Icon icon,
            int centerX, int centerY, boolean enabled, float scale) {
        float safeScale = Math.max(0.25f, Math.min(2.0f, scale));
        int drawWidth = Math.max(1, Math.round(icon.width * safeScale));
        int drawHeight = Math.max(1, Math.round(icon.height * safeScale));
        float alpha = enabled ? 1.0f : 0.42f;
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha);
        graphics.blit(ATLAS,
                centerX - drawWidth / 2, centerY - drawHeight / 2,
                drawWidth, drawHeight,
                (float) icon.u, (float) icon.v,
                icon.width, icon.height, ATLAS_SIZE, ATLAS_SIZE);
        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
    }

    ///
//     * Draws the dynamic layered-cave icon (Option A: fills CAVE_OFF from the bottom up
//     * inside the hollow CAVE_ON frame according to the current Y slice ratio).
    public static void drawCaveLayeredScaled(net.minecraft.client.gui.GuiGraphics graphics,
            int centerX, int centerY, boolean enabled, float scale, float fillRatio) {
        float safeScale = Math.max(0.25f, Math.min(2.0f, scale));
        int drawWidth = Math.max(1, Math.round(Icon.CAVE_ON.width * safeScale));
        int drawHeight = Math.max(1, Math.round(Icon.CAVE_ON.height * safeScale));
        int drawX = centerX - drawWidth / 2;
        int drawY = centerY - drawHeight / 2;
        float clamped = Math.max(0.0f, Math.min(1.0f, fillRatio));
        int minFillH = 2;
        int maxFillH = Icon.CAVE_OFF.height - 2;
        int srcFillH = minFillH + Math.round(clamped * (maxFillH - minFillH));
        int srcOffsetY = Icon.CAVE_OFF.height - srcFillH;
        int dstFillH = Math.max(1, Math.round(srcFillH * safeScale));
        int dstOffsetY = drawHeight - dstFillH;
        float alpha = enabled ? 1.0f : 0.42f;
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha);
        graphics.blit(ATLAS, drawX, drawY, drawWidth, drawHeight,
                (float) Icon.CAVE_ON.u, (float) Icon.CAVE_ON.v,
                Icon.CAVE_ON.width, Icon.CAVE_ON.height, ATLAS_SIZE, ATLAS_SIZE);
        graphics.blit(ATLAS, drawX, drawY + dstOffsetY, drawWidth, dstFillH,
                (float) Icon.CAVE_OFF.u, (float) (Icon.CAVE_OFF.v + srcOffsetY),
                Icon.CAVE_OFF.width, srcFillH, ATLAS_SIZE, ATLAS_SIZE);
        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
    }
}

*/
//?}
