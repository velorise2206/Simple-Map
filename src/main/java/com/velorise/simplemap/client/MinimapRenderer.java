package com.velorise.simplemap.client;
import com.velorise.simplemap.client.gui.MapConfigScreen;
import com.velorise.simplemap.client.gui.WaypointListScreen;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint;
import com.velorise.simplemap.client.cave.*;
import com.velorise.simplemap.client.renderer.*;

import com.velorise.simplemap.SimpleMap;
import com.velorise.simplemap.client.waypoint.*;
import com.velorise.simplemap.client.gui.*;
import com.velorise.simplemap.client.MapWorkScheduler.MapWorkGraph.RevisionStamp;
import com.velorise.simplemap.client.session.MapSessionManager;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
//? if >=1.21.11
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.world.entity.player.Player;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;

public class MinimapRenderer {
    private static final MinimapRenderer INSTANCE = new MinimapRenderer();
    private static final Identifier PLAYER_OFF_MAP_TEXTURE =
            Identifier.fromNamespaceAndPath(
                    "simplemap", "textures/gui/player_off_map.png");
    private static final Identifier RED_X_TEXTURE =
            Identifier.fromNamespaceAndPath(
                    "simplemap", "textures/gui/red_x.png");
    private static final Identifier CUSTOM_FRAME_TEXTURE =
            Identifier.fromNamespaceAndPath("simplemap", "textures/gui/minimap_frame.png");
    private static final Identifier VANILLA_MAP_BACKGROUND =
            Identifier.fromNamespaceAndPath("minecraft", "textures/map/map_background.png");
    private static final int VANILLA_PARCHMENT_BED_COLOR = 0xFFD6BE96;
    private static final int VANILLA_FRAME_PAD = 5;
    private static final int VANILLA_CORNER_SIZE = 8;
    private static final int VANILLA_EDGE_SPAN = 48;
    private static final int MIN_COMPASS_MINIMAP_SIZE = 60;
    private Identifier cachedFrameTexture = null;
    private long lastFrameTextureCheckTime = 0L;
    private static final int CIRCLE_SEGMENTS = 64;
    private static final float[] CIRCLE_COS = new float[CIRCLE_SEGMENTS + 1];
    private static final float[] CIRCLE_SIN = new float[CIRCLE_SEGMENTS + 1];
    static {
        for (int index = 0; index <= CIRCLE_SEGMENTS; index++) {
            double angle = index * (Math.PI * 2.0 / CIRCLE_SEGMENTS);
            CIRCLE_COS[index] = (float) Math.cos(angle);
            CIRCLE_SIN[index] = (float) Math.sin(angle);
        }
    }
    private int cachedCoordinateX = Integer.MIN_VALUE;
    private int cachedCoordinateY = Integer.MIN_VALUE;
    private int cachedCoordinateZ = Integer.MIN_VALUE;
    private String cachedCoordinateDim = "";
    private int cachedBiomeQx = Integer.MIN_VALUE;
    private int cachedBiomeQy = Integer.MIN_VALUE;
    private int cachedBiomeQz = Integer.MIN_VALUE;
    private String cachedBiomeLabel = "";
    private String cachedCoordinates = "";
    private static final long CAVE_ZOOM_ANIMATION_NANOS = 1_000_000_000L;
    private static final float CAVE_ZOOM_MULTIPLIER = 1.55f;
    /** Both square and circular minimaps use the retained north-up composition. */
    private static final boolean USE_RETAINED_FRAMEBUFFER = true;

    private boolean caveAnimationInitialized;
    private boolean lastCaveActive;
    private long caveAnimationStartNanos;
    private float caveZoomFrom = 1.0f;
    private float caveZoomTo = 1.0f;
    private float caveZoomMultiplier = 1.0f;

    private long worldJoinTimeNanos;
    private volatile long renderedHudFrames;

    public long getRenderedHudFrames() {
        return renderedHudFrames;
    }

    public static MinimapRenderer getInstance() {
        return INSTANCE;
    }

    private MinimapRenderer() {
    }

    public void onWorldJoin() {
        this.worldJoinTimeNanos = System.nanoTime();
        MinimapFramebufferRenderer.getInstance().resetFailureState();
    }

    public void onWorldLeave() {
        MinimapFramebufferRenderer.getInstance().destroy();
    }

    public static boolean isDebugOverlayActive(Minecraft mc) {
        //? if >=1.21.11 {
        return mc != null && mc.debugEntries != null && mc.debugEntries.isOverlayVisible();
        //?} elif >=1.21.1 {
        /*return mc != null && mc.getDebugOverlay() != null && mc.getDebugOverlay().showDebugScreen();
        *///?} else {
        /*return mc != null && mc.options != null && mc.options.renderDebug;
        *///?}
    }

    public static boolean isAllowedScreenForMinimap(net.minecraft.client.gui.screens.Screen screen) {
        if (screen == null) return false;
        if (screen instanceof MapScreen
                || screen instanceof MapConfigScreen
                || screen instanceof WaypointListScreen
                || screen instanceof WaypointListScreen.AddWaypointScreen) {
            return false;
        }
        // Allow minimap overlay only on player inventory, container screens (chests,
        // crafting, furnace, anvil...) and chat screen; hide on Pause, Options,
        // Loading/Connecting and Death screens.
        return screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>
                || screen instanceof net.minecraft.client.gui.screens.ChatScreen;
    }

    public Identifier resolveFrameTexture(Minecraft mc) {
        long now = System.currentTimeMillis();
        if (now - lastFrameTextureCheckTime < 2000L) {
            return cachedFrameTexture;
        }
        lastFrameTextureCheckTime = now;
        if (mc == null || mc.getResourceManager() == null) {
            return cachedFrameTexture = null;
        }
        try {
            if (mc.getResourceManager().getResource(CUSTOM_FRAME_TEXTURE).isPresent()) {
                return cachedFrameTexture = CUSTOM_FRAME_TEXTURE;
            }
        } catch (Exception ignored) {
        }
        return cachedFrameTexture = null;
    }

    /**
     * Renders the Vanilla handheld map parchment frame at 1:1 pixel ratio using
     * 9-slice tiling:
     * - Fixed 5px outer border thickness (never scaled with minimap size)
     * - 4 fixed 8x8 pixel corners from the 64x64 map_background texture
     * - 4 repeating 1:1 jagged parchment edges (U/V = 8..56, 48px span, 8px thick)
     * - Natural #D6BE96 parchment inner bed with no artificial outline
     */
    public static void renderVanillaMapFrame9Slice(GuiGraphicsExtractor guiGraphics,
            Identifier customFrameTexture, int x, int y, int size) {
        Identifier texture = customFrameTexture != null
                ? customFrameTexture : VANILLA_MAP_BACKGROUND;
        int pad = VANILLA_FRAME_PAD;
        int corner = VANILLA_CORNER_SIZE;
        int outerX = x - pad;
        int outerY = y - pad;
        int outerSize = size + pad * 2;
        int rightCornerX = outerX + outerSize - corner;
        int bottomCornerY = outerY + outerSize - corner;

        // Fill outer 2px parchment rim (#D6BE96) behind the 9-slice edges & corners,
        // then move to a new stratum on >=1.21.11 before filling the opaque dark
        // interior (#080A0C) so the 3px inner frame overlap can never bleed over terrain.
        guiGraphics.fill(x - 2, y - 2, x + size + 2, y + size + 2,
                VANILLA_PARCHMENT_BED_COLOR);

        // 1:1 Tiled Horizontal Edges (Top & Bottom, U = 8..56, V = 0 and V = 56)
        int edgeStartX = outerX + corner;
        int edgeEndX = rightCornerX;
        //? if >=1.21.11 {
        for (int drawX = edgeStartX; drawX < edgeEndX; drawX += VANILLA_EDGE_SPAN) {
            int segW = Math.min(VANILLA_EDGE_SPAN, edgeEndX - drawX);
            guiGraphics.blit(RenderPipelines.GUI_TEXTURED, texture, drawX, outerY, 8.0f, 0.0f, segW, corner, segW, corner, 64, 64);
            guiGraphics.blit(RenderPipelines.GUI_TEXTURED, texture, drawX, bottomCornerY, 8.0f, 56.0f, segW, corner, segW, corner, 64, 64);
        }

        // 1:1 Tiled Vertical Edges (Left & Right, U = 0 and U = 56, V = 8..56)
        int edgeStartY = outerY + corner;
        int edgeEndY = bottomCornerY;
        for (int drawY = edgeStartY; drawY < edgeEndY; drawY += VANILLA_EDGE_SPAN) {
            int segH = Math.min(VANILLA_EDGE_SPAN, edgeEndY - drawY);
            guiGraphics.blit(RenderPipelines.GUI_TEXTURED, texture, outerX, drawY, 0.0f, 8.0f, corner, segH, corner, segH, 64, 64);
            guiGraphics.blit(RenderPipelines.GUI_TEXTURED, texture, rightCornerX, drawY, 56.0f, 8.0f, corner, segH, corner, segH, 64, 64);
        }

        // 4 Fixed 8x8 Corners (1:1 pixel ratio)
        guiGraphics.blit(RenderPipelines.GUI_TEXTURED, texture, outerX, outerY, 0.0f, 0.0f, corner, corner, corner, corner, 64, 64);
        guiGraphics.blit(RenderPipelines.GUI_TEXTURED, texture, rightCornerX, outerY, 56.0f, 0.0f, corner, corner, corner, corner, 64, 64);
        guiGraphics.blit(RenderPipelines.GUI_TEXTURED, texture, outerX, bottomCornerY, 0.0f, 56.0f, corner, corner, corner, corner, 64, 64);
        guiGraphics.blit(RenderPipelines.GUI_TEXTURED, texture, rightCornerX, bottomCornerY, 56.0f, 56.0f, corner, corner, corner, corner, 64, 64);
        guiGraphics.nextStratum();
        guiGraphics.fill(x, y, x + size, y + size, 0xFF080A0C);
        //?} else {
        /*guiGraphics.fill(x, y, x + size, y + size, 0xFF080A0C);
        for (int drawX = edgeStartX; drawX < edgeEndX; drawX += VANILLA_EDGE_SPAN) {
            int segW = Math.min(VANILLA_EDGE_SPAN, edgeEndX - drawX);
            guiGraphics.blit(texture, drawX, outerY, segW, corner,
                    8.0f, 0.0f, segW, corner, 64, 64);
            guiGraphics.blit(texture, drawX, bottomCornerY, segW, corner,
                    8.0f, 56.0f, segW, corner, 64, 64);
        }

        // 1:1 Tiled Vertical Edges (Left & Right, U = 0 and U = 56, V = 8..56)
        int edgeStartY = outerY + corner;
        int edgeEndY = bottomCornerY;
        for (int drawY = edgeStartY; drawY < edgeEndY; drawY += VANILLA_EDGE_SPAN) {
            int segH = Math.min(VANILLA_EDGE_SPAN, edgeEndY - drawY);
            guiGraphics.blit(texture, outerX, drawY, corner, segH,
                    0.0f, 8.0f, corner, segH, 64, 64);
            guiGraphics.blit(texture, rightCornerX, drawY, corner, segH,
                    56.0f, 8.0f, corner, segH, 64, 64);
        }

        // 4 Fixed 8x8 Corners (1:1 pixel ratio)
        guiGraphics.blit(texture, outerX, outerY, corner, corner,
                0.0f, 0.0f, corner, corner, 64, 64);
        guiGraphics.blit(texture, rightCornerX, outerY, corner, corner,
                56.0f, 0.0f, corner, corner, 64, 64);
        guiGraphics.blit(texture, outerX, bottomCornerY, corner, corner,
                0.0f, 56.0f, corner, corner, 64, 64);
        guiGraphics.blit(texture, rightCornerX, bottomCornerY, corner, corner,
                56.0f, 56.0f, corner, corner, 64, 64);*/
        //?}
    }

    private float getAnimatedZoom(Minecraft mc) {
        boolean caveActive = CaveMode.isActive(mc) && MapConfig.caveAutoZoom;
        long now = System.nanoTime();
        if (!caveAnimationInitialized) {
            caveAnimationInitialized = true;
            lastCaveActive = caveActive;
            caveZoomMultiplier = caveActive ? CAVE_ZOOM_MULTIPLIER : 1.0f;
            caveZoomFrom = caveZoomMultiplier;
            caveZoomTo = caveZoomMultiplier;
        } else if (caveActive != lastCaveActive) {
            caveZoomMultiplier = evaluateCaveZoom(now);
            caveZoomFrom = caveZoomMultiplier;
            caveZoomTo = caveActive ? CAVE_ZOOM_MULTIPLIER : 1.0f;
            caveAnimationStartNanos = now;
            lastCaveActive = caveActive;
        }
        caveZoomMultiplier = evaluateCaveZoom(now);
        return MapConfig.minimapZoom * caveZoomMultiplier;
    }

    private float evaluateCaveZoom(long now) {
        if (caveAnimationStartNanos == 0L || caveZoomFrom == caveZoomTo) return caveZoomTo;
        float progress = Math.min(1.0f,
                (now - caveAnimationStartNanos) / (float) CAVE_ZOOM_ANIMATION_NANOS);
        float eased = progress * progress * (3.0f - 2.0f * progress);
        if (progress >= 1.0f) caveAnimationStartNanos = 0L;
        return caveZoomFrom + (caveZoomTo - caveZoomFrom) * eased;
    }

    /**
     * Renders the minimap HUD overlay on the screen during gameplay.
     */
    public void renderHUD(GuiGraphicsExtractor guiGraphics, float partialTick) {
        renderHUD(guiGraphics, partialTick, false);
    }

    public void renderHUD(GuiGraphicsExtractor guiGraphics, float partialTick, boolean screenOverlay) {
        Minecraft mc = Minecraft.getInstance();

        long now = System.nanoTime();
        if (worldJoinTimeNanos != 0L && now - worldJoinTimeNanos < 1_500_000_000L) {
            return;
        }

        //? if >=26.2 {
        if (mc.level == null || mc.player == null || mc.gui == null
                || (mc.gui.hud != null && mc.gui.hud.isHidden())
                || isDebugOverlayActive(mc)
                || mc.gui.overlay() != null || mc.player.tickCount < 20) {
            return;
        }
        //?} else {
        /*if (mc.level == null || mc.player == null || mc.options.hideGui
                || isDebugOverlayActive(mc)
                || mc.getOverlay() != null || mc.player.tickCount < 20) {
            return;
        }
        *///?}
        if (!screenOverlay && mc.gui.screen() == null
                && MapConfig.hudWaypointMode != 0
                && SimpleMap.isMapUnlocked(mc.player)) {
            renderHudWaypoints(guiGraphics, mc, partialTick);
        }

        // Normal HUD rendering and screen-overlay rendering are dispatched separately to
        // avoid drawing the minimap twice while a menu is open.
        if (!MapConfig.minimapEnabled
                || (!screenOverlay && mc.gui.screen() != null)
                || (screenOverlay && (mc.gui.screen() == null || !MapConfig.showMinimapInScreens || !isAllowedScreenForMinimap(mc.gui.screen())))) {
            return;
        }

        // Check if map is unlocked (learned map + holding book if requireMapBook is
        // enabled)
        if (!SimpleMap.isMapUnlocked(mc.player)) {
            return;
        }

        Player player = mc.player;
        float effectiveZoom = getAnimatedZoom(mc);
        int screenWidth = mc.getWindow().getGuiScaledWidth();
        int screenHeight = mc.getWindow().getGuiScaledHeight();

        int size = MapConfig.minimapSize;

        int[] position = MinimapPosition.resolve(screenWidth, screenHeight, size);
        int x = position[0];
        int y = position[1];

        int borderThickness = MapConfig.minimapCircle
                ? (MapConfig.minimapFrameStyle == 2 ? 0 : 1)
                : (MapConfig.minimapFrameStyle == 1 ? VANILLA_FRAME_PAD
                        : (MapConfig.minimapFrameStyle == 2 ? 0 : 1));
        int tHalf = Math.max(1, borderThickness / 2);
        double dimScale = MapManager.getInstance().getCrossDimensionCoordinateScale();
        double interpX = net.minecraft.util.Mth.lerp(partialTick, player.xo, player.getX()) * dimScale;
        double interpZ = net.minecraft.util.Mth.lerp(partialTick, player.zo, player.getZ()) * dimScale;
        MinimapService.getInstance()
                .update(interpX, interpZ, effectiveZoom);
        // Retained rendering can reuse the same texture for many visual frames,
        // but tick-side visible demand expires after 500 ms. Refresh only the
        // lightweight viewport intent here so stable FBO reuse never suspends
        // scanning/IO/publication around a stationary player.
        double demandFactor = MinimapFramebufferRenderer.demandCoverageFactor(
                MapConfig.minimapRotate);
        double demandHalf = (size * 0.5 / Math.max(0.0001f, effectiveZoom))
                * demandFactor;
        MapViewportCoordinator.getInstance().submitMinimap(
                interpX - demandHalf, interpX + demandHalf,
                interpZ - demandHalf, interpZ + demandHalf, effectiveZoom);

        renderedHudFrames++;

        if (MapConfig.minimapCircle) {
            renderCircularMinimap(guiGraphics, mc, player, x, y, size, borderThickness, tHalf,
                    interpX, interpZ, effectiveZoom, partialTick);
        } else {
            // ==========================================
            // SQUARE MINIMAP (Minimal / 1:1 9-Slice Vanilla Parchment / Frameless)
            // ==========================================
            if (MapConfig.minimapFrameStyle == 1) {
                renderVanillaMapFrame9Slice(guiGraphics, resolveFrameTexture(mc), x, y, size);
            } else if (MapConfig.minimapFrameStyle == 0) {
                guiGraphics.outline(x - 1, y - 1, size + 2, size + 2, MapConfig.minimapRingColor);
            }
            //? if >=1.21.11 {
            guiGraphics.nextStratum();
            //?}

            // Draw map through the fixed-resolution minimap target. If the GPU or
            // another renderer rejects the FBO path, direct rendering remains a
            // session-safe fallback.
            renderMapContent(guiGraphics, x, y, size, interpX, interpZ,
                    effectiveZoom, partialTick);
            //? if >=1.21.11 {
            guiGraphics.nextStratum();
            //?}
            // The player marker is a HUD overlay, not map-texture content. Keeping it
            // outside the FBO makes it survive empty/cold pages and framebuffer fallback.
            MapRenderer.getInstance().drawMinimapPlayerOverlay(
                    guiGraphics, x + size / 2.0f, y + size / 2.0f,
                    MapConfig.minimapRotate, partialTick);

            // Draw Compass Directions on the square borders
            float cx = x + size / 2.0f;
            float cy = y + size / 2.0f;
            float radius = size / 2.0f;
            drawCompassDirections(guiGraphics, mc, cx, cy, radius, borderThickness, player, false, partialTick);
        }
        //? if >=1.21.11 {
        guiGraphics.nextStratum();
        //?}

        // 3. Draw coordinate overlay text (+ optional biome & game time) with dynamic scale and position
        if (MapConfig.coordsEnabled || MapConfig.minimapShowBiome || MapConfig.minimapTimeMode > 0) {
            java.util.List<String> hudLines = new java.util.ArrayList<>(3);
            if (MapConfig.coordsEnabled) {
                hudLines.add(coordinateText(player));
            }
            if (MapConfig.minimapShowBiome) {
                String biomeText = currentBiomeText(mc, player);
                if (!biomeText.isEmpty()) hudLines.add(biomeText);
            }
            if (MapConfig.minimapTimeMode > 0 && mc.level != null) {
                hudLines.add(formatInGameTime(mc.level.getOverworldClockTime(), MapConfig.minimapTimeMode));
            }
            if (!hudLines.isEmpty()) {
                int maxRawWidth = 0;
                for (String line : hudLines) {
                    maxRawWidth = Math.max(maxRawWidth, mc.font.width(line));
                }
                String widest = hudLines.get(0);
                for (String line : hudLines) {
                    if (mc.font.width(line) == maxRawWidth) {
                        widest = line;
                        break;
                    }
                }
                float effectiveCoordsScale = resolveEffectiveCoordsScale(mc, widest, size);
                int lineCount = hudLines.size();
                int totalRawHeight = lineCount * 10 - 1;
                int textWidth = (int) (maxRawWidth * effectiveCoordsScale);
                int textHeight = (int) (totalRawHeight * effectiveCoordsScale);

                int cx, cy;
                if (MapConfig.coordsXPercent < 0 || MapConfig.coordsYPercent < 0) {
                    cx = x + (size - textWidth) / 2;
                    cy = y + size + borderThickness + 2;
                } else {
                    cx = (int) (screenWidth * MapConfig.coordsXPercent);
                    cy = (int) (screenHeight * MapConfig.coordsYPercent);
                }
                cx = Math.max(2, Math.min(cx, screenWidth - textWidth - 2));
                cy = Math.max(2, Math.min(cy, screenHeight - textHeight - 2));

                guiGraphics.pose().pushMatrix();
                guiGraphics.pose().translate((float)(cx), (float)(cy));
                guiGraphics.pose().scale((float)(effectiveCoordsScale), (float)(effectiveCoordsScale));

                guiGraphics.fill(-3, -2, maxRawWidth + 3, totalRawHeight + 1, 0x88000000);
                int coordsColor = MapRenderer.getInstance().getActualPointerColor(MapConfig.coordsTextColor);
                int mainColor = (coordsColor & 0xFF000000) == 0 ? (0xFF000000 | coordsColor) : coordsColor;
                for (int li = 0; li < lineCount; li++) {
                    String line = hudLines.get(li);
                    int lw = mc.font.width(line);
                    int lx = (maxRawWidth - lw) / 2;
                    int col = (li == 0 && MapConfig.coordsEnabled) ? mainColor : 0xFFD0D8E0;
                    guiGraphics.text(mc.font, line, lx, li * 10, col, false);
                }
                guiGraphics.pose().popMatrix();
            }
        }

        // 4. Draw waypoint item markers on minimap (projected and border-clamped like Pin)
        if (MapConfig.waypointsVisible && MapConfig.minimapWaypointsVisible) {
            drawWaypointsOnMinimap(guiGraphics, player, x, y, size, borderThickness,
                    effectiveZoom, partialTick);
        }

        // 5. Draw pin navigation marker on minimap
        if (MapConfig.pinActive) {
            drawPinOnMinimap(guiGraphics, player, x, y, size, borderThickness,
                    effectiveZoom, partialTick);
        }
    }


    private static float resolveEffectiveCoordsScale(Minecraft mc, String coords, int minimapSize) {
        float baseScale = MapConfig.coordsScale;
        if (minimapSize >= 64 || MapConfig.coordsXPercent >= 0.0f || MapConfig.coordsYPercent >= 0.0f) {
            return baseScale;
        }
        int rawWidth = mc.font.width(coords);
        if (rawWidth <= 0) {
            return baseScale;
        }
        float fitScale = (float) Math.max(16, minimapSize) / (rawWidth + 6.0f);
        return Math.max(0.35f, Math.min(baseScale, fitScale));
    }

    public String currentBiomeText(Minecraft mc, Player player) {
        if (mc == null || mc.level == null || player == null) return "";
        int bx = (int) Math.floor(player.getX());
        int by = (int) Math.floor(player.getY());
        int bz = (int) Math.floor(player.getZ());
        int qx = bx >> 2;
        int qy = by >> 2;
        int qz = bz >> 2;
        if (qx == cachedBiomeQx && qy == cachedBiomeQy && qz == cachedBiomeQz) {
            return cachedBiomeLabel;
        }
        cachedBiomeQx = qx;
        cachedBiomeQy = qy;
        cachedBiomeQz = qz;
        try {
            var holder = mc.level.getBiome(new net.minecraft.core.BlockPos(bx, by, bz));
            var keyOpt = holder.unwrapKey();
            if (keyOpt.isPresent()) {
                var loc = keyOpt.get().identifier();
                String transKey = "biome." + loc.getNamespace() + "." + loc.getPath();
                String translated = net.minecraft.network.chat.Component.translatable(transKey).getString();
                if (!translated.equals(transKey)) {
                    cachedBiomeLabel = translated;
                } else {
                    cachedBiomeLabel = MapManager.displayDimensionName(loc.toString());
                }
                return cachedBiomeLabel;
            }
        } catch (Throwable ignored) {
        }
        cachedBiomeLabel = "";
        return "";
    }

    public static String formatInGameTime(long dayTime, int mode) {
        long safeTime = Math.max(0L, dayTime);
        long day = (safeTime / 24000L) + 1L;
        long ticks = (safeTime + 6000L) % 24000L;
        int hour = (int) (ticks / 1000L);
        int minute = (int) ((ticks % 1000L) * 60L / 1000L);
        if (mode == 2) {
            int h12 = hour % 12;
            if (h12 == 0) h12 = 12;
            String ampm = hour < 12 ? "AM" : "PM";
            return String.format(java.util.Locale.ROOT, "%d:%02d %s", h12, minute, ampm);
        }
        if (mode == 3) {
            return String.format(java.util.Locale.ROOT, "Day %d • %02d:%02d", day, hour, minute);
        }
        return String.format(java.util.Locale.ROOT, "%02d:%02d", hour, minute);
    }

    private String coordinateText(Player player) {
        int x = (int) Math.floor(player.getX());
        int y = (int) Math.floor(player.getY());
        int z = (int) Math.floor(player.getZ());
        MapManager manager = MapManager.getInstance();
        String viewDim = manager.isViewingLiveDimension() ? "LIVE" : manager.getCurrentDimensionResourceId();
        if (x == cachedCoordinateX && y == cachedCoordinateY
                && z == cachedCoordinateZ && viewDim.equals(cachedCoordinateDim)) {
            return cachedCoordinates;
        }
        cachedCoordinateX = x;
        cachedCoordinateY = y;
        cachedCoordinateZ = z;
        cachedCoordinateDim = viewDim;
        if (manager.isViewingLiveDimension()) {
            cachedCoordinates = x + ", " + y + ", " + z;
        } else {
            double dimScale = manager.getCrossDimensionCoordinateScale();
            int mappedX = (int) Math.floor(player.getX() * dimScale);
            int mappedZ = (int) Math.floor(player.getZ() * dimScale);
            String dimLabel = MapManager.displayDimensionName(viewDim);
            cachedCoordinates = x + ", " + y + ", " + z + " (" + dimLabel + ": " + mappedX + ", " + mappedZ + ")";
        }
        return cachedCoordinates;
    }

    private void renderMapContent(GuiGraphicsExtractor guiGraphics, int x, int y, int size,
            double centerX, double centerZ, float effectiveZoom, float partialTick) {
        if (USE_RETAINED_FRAMEBUFFER) {
            boolean rendered = MinimapFramebufferRenderer.getInstance().render(
                    guiGraphics, x, y, size, centerX, centerZ, effectiveZoom,
                    MapConfig.minimapRotate, partialTick);
            if (rendered) return;
        }

        // This fallback is reached only after a framebuffer/render failure. The
        // circular path keeps its active stencil test, so direct terrain replay is
        // still clipped correctly when retained composition is unavailable.
        // MapRenderer owns the single depth/blend/flush scope for direct atlas
        // replay. Wrapping it again here added another synchronous GL state query and
        // flush to every HUD frame without changing visibility.
        guiGraphics.fill(x, y, x + size, y + size, 0xFF080A0C);
        MapRenderer.getInstance().drawMap(
                guiGraphics, x, y, size, size, centerX, centerZ, effectiveZoom,
                false, MapConfig.minimapRotate, true, 0, 0, partialTick);
    }

    private void renderCircularMinimap(GuiGraphicsExtractor guiGraphics, Minecraft mc, Player player,
            int x, int y, int size, int borderThickness, int tHalf,
            double interpX, double interpZ, float effectiveZoom, float partialTick) {
        float radius = size / 2.0f;
        float cx = x + radius;
        float cy = y + radius;
        float ringWidth = 1.0f;
        float innerRingRadius = radius - 0.5f;
        float outerRingRadius = innerRingRadius + ringWidth;

        //? if >=1.21.11 {
        // Draw dark circular backdrop first so cold/unexplored areas are cleanly masked
        drawSolidCircle(guiGraphics, cx, cy, radius - 0.5f, CIRCLE_SEGMENTS, 0xFF080A0C);
        guiGraphics.nextStratum();
        // Retained FBO draws a 64-segment circular mesh directly from its texture,
        // avoiding fragile GL_STENCIL_TEST state interactions across FBO switches.
        boolean renderedViaFbo = USE_RETAINED_FRAMEBUFFER
                && MinimapFramebufferRenderer.getInstance().render(
                        guiGraphics, x, y, size, interpX, interpZ, effectiveZoom,
                        MapConfig.minimapRotate, partialTick);
        if (!renderedViaFbo) {
            MapRenderer.getInstance().drawMap(
                    guiGraphics, x, y, size, size, interpX, interpZ, effectiveZoom,
                    false, MapConfig.minimapRotate, true, 0, 0, partialTick);
        }
        guiGraphics.nextStratum();

        MapRenderer.getInstance().drawMinimapPlayerOverlay(
                guiGraphics, cx, cy, MapConfig.minimapRotate, partialTick);
        switch (MapConfig.minimapFrameStyle) {
            case 2 -> {
                // Frameless: draw nothing
            }
            case 1 -> {
                // Vanilla parchment ring: 2.0px crisp parchment ring overlapping the FBO rim
                drawCircleRing(guiGraphics, cx, cy, radius - 1.0f, radius + 1.0f, CIRCLE_SEGMENTS, 0xFFD6BE96);
            }
            case 0 -> {
                // Minimal: 1.4px crisp ring centered over the FBO clip boundary
                drawCircleRing(guiGraphics, cx, cy, radius - 0.8f, radius + 0.6f, CIRCLE_SEGMENTS, MapConfig.minimapRingColor);
            }
        }
        //?} else {
        /*drawSolidCircle(guiGraphics, cx, cy, radius, CIRCLE_SEGMENTS, 0xFF080A0C);
        guiGraphics.flush();

        boolean renderedViaFbo = USE_RETAINED_FRAMEBUFFER
                && MinimapFramebufferRenderer.getInstance().render(
                        guiGraphics, x, y, size, interpX, interpZ, effectiveZoom,
                        MapConfig.minimapRotate, partialTick);
        if (!renderedViaFbo) {
            boolean depthWasEnabled = org.lwjgl.opengl.GL11.glIsEnabled(
                    org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
            boolean stencilWasEnabled = org.lwjgl.opengl.GL11.glIsEnabled(
                    org.lwjgl.opengl.GL11.GL_STENCIL_TEST);
            tryEnableStencil(mc.getMainRenderTarget());
            try {
                org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_STENCIL_TEST);
                org.lwjgl.opengl.GL11.glStencilMask(0xFF);
                org.lwjgl.opengl.GL11.glClear(org.lwjgl.opengl.GL11.GL_STENCIL_BUFFER_BIT);
                org.lwjgl.opengl.GL11.glStencilFunc(org.lwjgl.opengl.GL11.GL_ALWAYS, 1, 0xFF);
                org.lwjgl.opengl.GL11.glStencilOp(org.lwjgl.opengl.GL11.GL_REPLACE,
                        org.lwjgl.opengl.GL11.GL_REPLACE, org.lwjgl.opengl.GL11.GL_REPLACE);
                org.lwjgl.opengl.GL11.glColorMask(false, false, false, false);
                org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
                drawSolidCircle(guiGraphics, cx, cy, radius, CIRCLE_SEGMENTS, 0xFFFFFFFF);
                guiGraphics.flush();
                org.lwjgl.opengl.GL11.glColorMask(true, true, true, true);
                org.lwjgl.opengl.GL11.glStencilFunc(org.lwjgl.opengl.GL11.GL_EQUAL, 1, 0xFF);
                org.lwjgl.opengl.GL11.glStencilOp(org.lwjgl.opengl.GL11.GL_KEEP,
                        org.lwjgl.opengl.GL11.GL_KEEP, org.lwjgl.opengl.GL11.GL_KEEP);
                org.lwjgl.opengl.GL11.glStencilMask(0x00);
                MapRenderer.getInstance().drawMap(
                        guiGraphics, x, y, size, size, interpX, interpZ, effectiveZoom,
                        false, MapConfig.minimapRotate, true, 0, 0, partialTick);
                guiGraphics.flush();
            } finally {
                org.lwjgl.opengl.GL11.glColorMask(true, true, true, true);
                org.lwjgl.opengl.GL11.glStencilMask(0xFF);
                if (stencilWasEnabled) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_STENCIL_TEST);
                else org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_STENCIL_TEST);
                if (depthWasEnabled) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
                else org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
            }
        }

        MapRenderer.getInstance().drawMinimapPlayerOverlay(
                guiGraphics, cx, cy, MapConfig.minimapRotate, partialTick);
        switch (MapConfig.minimapFrameStyle) {
            case 2 -> {
            }
            case 1 -> {
                drawCircleRing(guiGraphics, cx, cy, innerRingRadius - 0.5f, innerRingRadius + 1.0f, CIRCLE_SEGMENTS, 0xFFD6BE96);
            }
            case 0 -> {
                drawCircleRing(guiGraphics, cx, cy, innerRingRadius, outerRingRadius, CIRCLE_SEGMENTS, MapConfig.minimapRingColor);
            }
        }
        guiGraphics.flush();*/
        //?}
        drawCompassDirections(guiGraphics, mc, cx, cy, radius, ringWidth, player, true, partialTick);
    }

    private static void tryEnableStencil(com.mojang.blaze3d.pipeline.RenderTarget target) {
        if (target == null) return;
        try {
            java.lang.reflect.Method m = target.getClass().getMethod("enableStencil");
            m.invoke(target);
        } catch (Throwable ignored) {
        }
    }

    private void drawCompassDirections(GuiGraphicsExtractor guiGraphics, Minecraft mc, float cx, float cy, float radius,
            float borderThickness, Player player, boolean isCircle, float partialTick) {
        if (!MapConfig.compassLettersVisible || radius * 2.0f < MIN_COMPASS_MINIMAP_SIZE) {
            return;
        }

        float playerYaw;
        if (MapConfig.minimapRotate) {
            playerYaw = net.minecraft.util.Mth.rotLerp(partialTick, player.yRotO, player.getYRot());
        } else {
            playerYaw = 180.0f; // North is fixed at top
        }

        // Screen angles in degrees (0 is East/Right, 90 is South/Bottom, 180 is
        // West/Left, 270/-90 is North/Top)
        float angleN = -playerYaw + 90.0f;
        float angleE = -playerYaw + 180.0f;
        float angleS = -playerYaw + 270.0f;
        float angleW = -playerYaw;

        // Render direction labels along the middle of the border
        float limit;
        if (isCircle) {
            limit = radius * 0.915f;
        } else {
            limit = radius + (MapConfig.minimapFrameStyle == 1 ? borderThickness / 2.0f : 0.0f);
        }

        int letterColor = MapRenderer.getInstance().getActualPointerColor(MapConfig.compassLetterColor);
        drawDirectionLetter(guiGraphics, mc, cx, cy, limit, angleN, net.minecraft.network.chat.Component.translatable("gui.simplemap.compass.n").getString(), letterColor, isCircle);
        drawDirectionLetter(guiGraphics, mc, cx, cy, limit, angleE, net.minecraft.network.chat.Component.translatable("gui.simplemap.compass.e").getString(), letterColor, isCircle);
        drawDirectionLetter(guiGraphics, mc, cx, cy, limit, angleS, net.minecraft.network.chat.Component.translatable("gui.simplemap.compass.s").getString(), letterColor, isCircle);
        drawDirectionLetter(guiGraphics, mc, cx, cy, limit, angleW, net.minecraft.network.chat.Component.translatable("gui.simplemap.compass.w").getString(), letterColor, isCircle);
    }

    private void drawDirectionLetter(GuiGraphicsExtractor guiGraphics, Minecraft mc, float cx, float cy, float limit,
            float angleDegrees, String letter, int color, boolean isCircle) {
        float rad = (float) Math.toRadians(angleDegrees);
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);

        float x, y;
        if (isCircle) {
            x = cx + limit * cos;
            y = cy + limit * sin;
        } else {
            // Project onto the square border line
            float scale = 1.0f / Math.max(Math.abs(cos), Math.abs(sin));
            x = cx + limit * cos * scale;
            y = cy + limit * sin * scale;
        }

        guiGraphics.pose().pushMatrix();
        guiGraphics.pose().translate((float)(x), (float)(y));
        guiGraphics.pose().scale((float)(0.7f), (float)(0.7f)); // Scale down slightly to fit on the border nicely

        int textWidth = mc.font.width(letter);
        guiGraphics.text(mc.font, letter, -textWidth / 2, -4, (color & 0xFF000000) == 0 ? (0xFF000000 | color) : color, true);
        guiGraphics.pose().popMatrix();
    }

    /**
     * Draws waypoint item icons on the minimap HUD (staying upright when rotating
     * and clamping to the minimap frame when off-map, just like the navigation pin).
     */
    private void drawWaypointsOnMinimap(GuiGraphicsExtractor guiGraphics, Player player, int mx, int my,
            int size, int borderThickness, float effectiveZoom, float partialTick) {
        java.util.List<WaypointManager.Waypoint> waypoints = WaypointManager.getInstance()
                .getWaypointsForDimension(
                        MapManager.getInstance().getCurrentDimensionResourceId());
        if (waypoints == null || waypoints.isEmpty()) return;

        double dimScale = MapManager.getInstance().getCrossDimensionCoordinateScale();
        double playerX = net.minecraft.util.Mth.lerp(partialTick, player.xo, player.getX()) * dimScale;
        double playerZ = net.minecraft.util.Mth.lerp(partialTick, player.zo, player.getZ()) * dimScale;
        double zoom = effectiveZoom;

        float cx = mx + size / 2.0f;
        float cy = my + size / 2.0f;
        MinimapFramebufferRenderer framebuffer = MinimapFramebufferRenderer.getInstance();

        double cos = 1.0;
        double sin = 0.0;
        if (MapConfig.minimapRotate) {
            float playerYaw = net.minecraft.util.Mth.rotLerp(partialTick,
                    player.yRotO, player.getYRot());
            double angleRad = Math.toRadians(-playerYaw - 180.0f);
            cos = Math.cos(angleRad);
            sin = Math.sin(angleRad);
        }

        float maxCircleRadius = size / 2.0f + borderThickness / 2.0f;
        float squareLimit = size / 2.0f + borderThickness / 2.0f;

        for (WaypointManager.Waypoint wp : waypoints) {
            if (wp == null) continue;
            double worldDX = wp.x - playerX;
            double worldDZ = wp.z - playerZ;

            MinimapFramebufferRenderer.HudPoint wpPoint = framebuffer.projectWorldToHud(wp.x, wp.z);
            float scrDX;
            float scrDZ;
            if (wpPoint != null) {
                scrDX = wpPoint.x() - cx;
                scrDZ = wpPoint.y() - cy;
            } else {
                scrDX = (float) ((worldDX * cos - worldDZ * sin) * zoom);
                scrDZ = (float) ((worldDX * sin + worldDZ * cos) * zoom);
            }
            float dist2D = (float) Math.sqrt(scrDX * scrDX + scrDZ * scrDZ);

            float iconX;
            float iconZ;
            boolean offMap = false;
            if (MapConfig.minimapCircle) {
                if (dist2D <= maxCircleRadius || dist2D <= 0.0001f) {
                    iconX = cx + scrDX;
                    iconZ = cy + scrDZ;
                } else {
                    iconX = cx + (scrDX / dist2D) * maxCircleRadius;
                    iconZ = cy + (scrDZ / dist2D) * maxCircleRadius;
                    offMap = true;
                }
            } else {
                if (Math.abs(scrDX) <= squareLimit && Math.abs(scrDZ) <= squareLimit) {
                    iconX = cx + scrDX;
                    iconZ = cy + scrDZ;
                } else {
                    float maxVal = Math.max(Math.abs(scrDX), Math.abs(scrDZ));
                    float t = maxVal > 0.0001f ? squareLimit / maxVal : 0.0f;
                    iconX = maxVal > 0.0001f ? cx + scrDX * t : cx;
                    iconZ = maxVal > 0.0001f ? cy + scrDZ * t : cy;
                    offMap = true;
                }
            }

            float iconScale = Math.max(0.25f, Math.min(1.25f, 0.10f * MapConfig.waypointScale * wp.scale));
            if (offMap) {
                iconScale *= 0.85f;
            }
            net.minecraft.world.item.ItemStack iconStack =
                    MapRenderer.getInstance().resolveWaypointIconStack(wp);

            float drawX = iconX - 8.0f * iconScale;
            float drawY = iconZ - 8.0f * iconScale;
            if (Math.abs(iconScale - 1.0f) < 0.01f) {
                guiGraphics.fakeItem(iconStack, Math.round(drawX), Math.round(drawY));
            } else {
                guiGraphics.pose().pushMatrix();
                guiGraphics.pose().translate((float)(drawX), (float)(drawY));
                guiGraphics.pose().scale((float)(iconScale), (float)(iconScale));
                guiGraphics.fakeItem(iconStack, 0, 0);
                guiGraphics.pose().popMatrix();
            }
        }
    }

    /**
     * Draws the pin navigation marker on the minimap
     */
    private void drawPinOnMinimap(GuiGraphicsExtractor guiGraphics, Player player, int mx, int my,
            int size, int borderThickness, float effectiveZoom, float partialTick) {
        double dimScale = MapManager.getInstance().getCrossDimensionCoordinateScale();
        double playerX = net.minecraft.util.Mth.lerp(partialTick, player.xo, player.getX()) * dimScale;
        double playerZ = net.minecraft.util.Mth.lerp(partialTick, player.zo, player.getZ()) * dimScale;
        double zoom = effectiveZoom;

        float cx = mx + size / 2.0f;
        float cy = my + size / 2.0f;
        double worldDX = MapConfig.pinWorldX - playerX;
        double worldDZ = MapConfig.pinWorldZ - playerZ;

        // Prefer the exact retained-FBO composition transform. Terrain can reuse a
        // snapped physical-pixel anchor for many HUD frames; projecting the pin from
        // an independently rounded live formula is mathematically close but can
        // oscillate by one logical pixel relative to the texture. Reading the final
        // crop/scale/yaw transform pins the marker to the same map pixels.
        MinimapFramebufferRenderer framebuffer = MinimapFramebufferRenderer.getInstance();
        MinimapFramebufferRenderer.HudPoint pinPoint = framebuffer.projectWorldToHud(
                MapConfig.pinWorldX, MapConfig.pinWorldZ);

        double cos = 1.0;
        double sin = 0.0;
        if (MapConfig.minimapRotate) {
            float playerYaw = net.minecraft.util.Mth.rotLerp(partialTick,
                    player.yRotO, player.getYRot());
            double angleRad = Math.toRadians(-playerYaw - 180.0f);
            cos = Math.cos(angleRad);
            sin = Math.sin(angleRad);
        }
        float scrDX;
        float scrDZ;
        if (pinPoint != null) {
            scrDX = pinPoint.x() - cx;
            scrDZ = pinPoint.y() - cy;
        } else {
            scrDX = (float) ((worldDX * cos - worldDZ * sin) * zoom);
            scrDZ = (float) ((worldDX * sin + worldDZ * cos) * zoom);
        }
        float dist2D = (float) Math.sqrt(scrDX * scrDX + scrDZ * scrDZ);

        float iconX;
        float iconZ;
        boolean offMap = false;
        if (MapConfig.minimapCircle) {
            float maxCircleRadius = size / 2.0f + borderThickness / 2.0f;
            if (dist2D <= maxCircleRadius || dist2D <= 0.0001f) {
                iconX = cx + scrDX;
                iconZ = cy + scrDZ;
            } else {
                iconX = cx + (scrDX / dist2D) * maxCircleRadius;
                iconZ = cy + (scrDZ / dist2D) * maxCircleRadius;
                offMap = true;
            }
        } else {
            float limit = size / 2.0f + borderThickness / 2.0f;
            if (Math.abs(scrDX) <= limit && Math.abs(scrDZ) <= limit) {
                iconX = cx + scrDX;
                iconZ = cy + scrDZ;
            } else {
                float maxVal = Math.max(Math.abs(scrDX), Math.abs(scrDZ));
                float t = maxVal > 0.0001f ? limit / maxVal : 0.0f;
                iconX = maxVal > 0.0001f ? cx + scrDX * t : cx;
                iconZ = maxVal > 0.0001f ? cy + scrDZ * t : cy;
                offMap = true;
            }
        }

        int markerSize = Math.max(2, (int) (8 * MapConfig.pinScale));
        int halfSize = markerSize / 2;

        // Navigation geometry is always live player -> destination. Dot phase is
        // destination-anchored and selected only after the complete world segment is
        // known, so offscreen clipping cannot re-space the guide line.
        PinNavigation.Route route = PinNavigation.currentRoute(playerX, playerZ);
        if (route != null && zoom > 0.0001) {
            double halfWorld = (size * 0.5 + borderThickness + 2.0)
                    * 1.5 / zoom;
            PinNavigation.DotRange dots = PinNavigation.visibleDots(route,
                    playerX - halfWorld, playerX + halfWorld,
                    playerZ - halfWorld, playerZ + halfWorld,
                    5.0 / zoom, PinNavigation.MAX_VISIBLE_ROUTE_DOTS);
            if (!dots.isEmpty()) {
                int pointerColor = MapRenderer.getInstance().getActualPointerColor(
                        MapConfig.playerPointerColor);
                int routeColor = (pointerColor & 0x00FFFFFF) | 0xCC000000;
                float routeLimit = Math.max(1.0f, size * 0.5f - 1.0f);
                for (int index = dots.firstIndex();
                        index <= dots.lastIndex(); index += dots.stride()) {
                    double dotWorldX = PinNavigation.dotWorldX(route, index);
                    double dotWorldZ = PinNavigation.dotWorldZ(route, index);
                    MinimapFramebufferRenderer.HudPoint dotPoint =
                            framebuffer.projectWorldToHud(dotWorldX, dotWorldZ);
                    float dotScreenX;
                    float dotScreenZ;
                    if (dotPoint != null) {
                        dotScreenX = dotPoint.x() - cx;
                        dotScreenZ = dotPoint.y() - cy;
                    } else {
                        double dotDX = dotWorldX - playerX;
                        double dotDZ = dotWorldZ - playerZ;
                        dotScreenX = (float) ((dotDX * cos - dotDZ * sin) * zoom);
                        dotScreenZ = (float) ((dotDX * sin + dotDZ * cos) * zoom);
                    }
                    boolean inside = MapConfig.minimapCircle
                            ? dotScreenX * dotScreenX + dotScreenZ * dotScreenZ
                                    <= routeLimit * routeLimit
                            : Math.abs(dotScreenX) <= routeLimit
                                    && Math.abs(dotScreenZ) <= routeLimit;
                    if (!inside) continue;
                    guiGraphics.pose().pushMatrix();
                    guiGraphics.pose().translate((float)(cx + dotScreenX), (float)(cy + dotScreenZ));
                    guiGraphics.fill(0, 0, 1, 1, routeColor);
                    guiGraphics.pose().popMatrix();
                }
            }
        }
        // Keep the icon on the fractional HUD coordinate. Rounding the marker while
        // the retained texture scrolls subpixel was the remaining visible jitter.
        //? if >=1.21.11 {
        guiGraphics.pose().pushMatrix();
        guiGraphics.pose().translate((float)(iconX), (float)(iconZ));
        if (offMap) {
            guiGraphics.blit(RenderPipelines.GUI_TEXTURED, PLAYER_OFF_MAP_TEXTURE, -halfSize, -halfSize, 0.0f, 0.0f, markerSize, markerSize, 8, 8, 8, 8, 0xFFFF0000);
        } else {
            guiGraphics.blit(RenderPipelines.GUI_TEXTURED, RED_X_TEXTURE, -halfSize, -halfSize, 0.0f, 0.0f, markerSize, markerSize, 8, 8, 8, 8);
        }
        guiGraphics.pose().popMatrix();
        //?} else {
        /*com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        guiGraphics.pose().pushPose();
        guiGraphics.pose().translate(iconX, iconZ, 0.0f);
        if (offMap) {
            com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1.0f, 0.0f, 0.0f, 1.0f);
            guiGraphics.blit(PLAYER_OFF_MAP_TEXTURE,
                    -halfSize, -halfSize, markerSize, markerSize,
                    0.0f, 0.0f, 8, 8, 8, 8);
            com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        } else {
            guiGraphics.blit(RED_X_TEXTURE,
                    -halfSize, -halfSize, markerSize, markerSize,
                    0.0f, 0.0f, 8, 8, 8, 8);
        }
        guiGraphics.pose().popPose();*/
        //?}

        double dist3D = Math.sqrt(worldDX * worldDX + worldDZ * worldDZ);
        String label;
        if (dist3D >= 1000) {
            long tenths = Math.round(dist3D / 100.0);
            label = net.minecraft.network.chat.Component.translatable("gui.simplemap.distance.k_blocks",
                    (tenths / 10) + "." + Math.abs(tenths % 10)).getString();
        } else {
            label = (int) dist3D + "m";
        }
        Minecraft mc = Minecraft.getInstance();
        float textScale = 0.6f * (MapConfig.pinScale / 0.5f);

        guiGraphics.pose().pushMatrix();
        guiGraphics.pose().translate((float)(iconX), (float)(iconZ + halfSize + 2.0f));
        guiGraphics.pose().scale((float)(textScale), (float)(textScale));
        int rawWidth = mc.font.width(label);
        guiGraphics.fill(-rawWidth / 2 - 2, -1, rawWidth / 2 + 2, 8, 0xAA000000);
        guiGraphics.text(mc.font, label, -rawWidth / 2, 0, 0xFFFFFFFF, false);
        guiGraphics.pose().popMatrix();
    }
    public void drawSolidCircle(GuiGraphicsExtractor guiGraphics, float cx, float cy, float radius, int numSegments,
            int color) {
        //? if >=1.21.11 {
        MapScreen.drawSolidCircleHelper(guiGraphics, cx, cy, radius, numSegments, color, 0.0f);
        //?} elif >=1.21.1 {
        /*float a = ((color >> 24) & 0xFF) / 255.0f;
        float r = ((color >> 16) & 0xFF) / 255.0f;
        float g = ((color >> 8) & 0xFF) / 255.0f;
        float b = (color & 0xFF) / 255.0f;

        org.joml.Matrix4f matrix = guiGraphics.pose().last().pose();
        net.minecraft.client.renderer.MultiBufferSource bufferSource = guiGraphics.bufferSource();
        com.mojang.blaze3d.vertex.VertexConsumer consumer = bufferSource
                .getBuffer(net.minecraft.client.renderer.RenderType.gui());

        double angleStep = 2.0 * Math.PI / numSegments;
        for (int i = 0; i < numSegments; i++) {
            float cos1 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_COS[i] : (float) Math.cos(i * angleStep);
            float sin1 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_SIN[i] : (float) Math.sin(i * angleStep);
            float cos2 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_COS[i + 1] : (float) Math.cos((i + 1) * angleStep);
            float sin2 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_SIN[i + 1] : (float) Math.sin((i + 1) * angleStep);

            float x1 = cx + radius * cos1;
            float y1 = cy + radius * sin1;
            float x2 = cx + radius * cos2;
            float y2 = cy + radius * sin2;

            consumer.addVertex(matrix, cx, cy, 0.0f).setColor(r, g, b, a);
            consumer.addVertex(matrix, x2, y2, 0.0f).setColor(r, g, b, a);
            consumer.addVertex(matrix, x1, y1, 0.0f).setColor(r, g, b, a);
            consumer.addVertex(matrix, cx, cy, 0.0f).setColor(r, g, b, a);
        }*/
        //?} else {
        /*float a = ((color >> 24) & 0xFF) / 255.0f;
        float r = ((color >> 16) & 0xFF) / 255.0f;
        float g = ((color >> 8) & 0xFF) / 255.0f;
        float b = (color & 0xFF) / 255.0f;

        org.joml.Matrix4f matrix = guiGraphics.pose().last().pose();
        net.minecraft.client.renderer.MultiBufferSource bufferSource = guiGraphics.bufferSource();
        com.mojang.blaze3d.vertex.VertexConsumer consumer = bufferSource
                .getBuffer(net.minecraft.client.renderer.RenderType.gui());

        double angleStep = 2.0 * Math.PI / numSegments;
        for (int i = 0; i < numSegments; i++) {
            float cos1 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_COS[i] : (float) Math.cos(i * angleStep);
            float sin1 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_SIN[i] : (float) Math.sin(i * angleStep);
            float cos2 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_COS[i + 1] : (float) Math.cos((i + 1) * angleStep);
            float sin2 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_SIN[i + 1] : (float) Math.sin((i + 1) * angleStep);

            float x1 = cx + radius * cos1;
            float y1 = cy + radius * sin1;
            float x2 = cx + radius * cos2;
            float y2 = cy + radius * sin2;

            consumer.vertex(matrix, cx, cy, 0.0f).color(r, g, b, a).endVertex();
            consumer.vertex(matrix, x2, y2, 0.0f).color(r, g, b, a).endVertex();
            consumer.vertex(matrix, x1, y1, 0.0f).color(r, g, b, a).endVertex();
            consumer.vertex(matrix, cx, cy, 0.0f).color(r, g, b, a).endVertex();
        }*/
        //?}
    }

    public void drawCircleRing(GuiGraphicsExtractor guiGraphics, float cx, float cy, float r1, float r2, int numSegments,
            int color) {
        //? if >=1.21.11 {
        MapScreen.drawCircleRing(guiGraphics, cx, cy, r1, r2, numSegments, color);
        //?} elif >=1.21.1 {
        /*float a = ((color >> 24) & 0xFF) / 255.0f;
        float r = ((color >> 16) & 0xFF) / 255.0f;
        float g = ((color >> 8) & 0xFF) / 255.0f;
        float b = (color & 0xFF) / 255.0f;

        org.joml.Matrix4f matrix = guiGraphics.pose().last().pose();
        net.minecraft.client.renderer.MultiBufferSource bufferSource = guiGraphics.bufferSource();
        com.mojang.blaze3d.vertex.VertexConsumer consumer = bufferSource
                .getBuffer(net.minecraft.client.renderer.RenderType.gui());

        double angleStep = 2.0 * Math.PI / numSegments;
        for (int i = 0; i < numSegments; i++) {
            float cos1 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_COS[i] : (float) Math.cos(i * angleStep);
            float sin1 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_SIN[i] : (float) Math.sin(i * angleStep);
            float cos2 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_COS[i + 1] : (float) Math.cos((i + 1) * angleStep);
            float sin2 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_SIN[i + 1] : (float) Math.sin((i + 1) * angleStep);

            float innerR = Math.min(r1, r2);
            float outerR = Math.max(r1, r2);
            consumer.addVertex(matrix, cx + innerR * cos1, cy + innerR * sin1, 0.0f).setColor(r, g, b, a);
            consumer.addVertex(matrix, cx + innerR * cos2, cy + innerR * sin2, 0.0f).setColor(r, g, b, a);
            consumer.addVertex(matrix, cx + outerR * cos2, cy + outerR * sin2, 0.0f).setColor(r, g, b, a);
            consumer.addVertex(matrix, cx + outerR * cos1, cy + outerR * sin1, 0.0f).setColor(r, g, b, a);
        }*/
        //?} else {
        /*float a = ((color >> 24) & 0xFF) / 255.0f;
        float r = ((color >> 16) & 0xFF) / 255.0f;
        float g = ((color >> 8) & 0xFF) / 255.0f;
        float b = (color & 0xFF) / 255.0f;

        org.joml.Matrix4f matrix = guiGraphics.pose().last().pose();
        net.minecraft.client.renderer.MultiBufferSource bufferSource = guiGraphics.bufferSource();
        com.mojang.blaze3d.vertex.VertexConsumer consumer = bufferSource
                .getBuffer(net.minecraft.client.renderer.RenderType.gui());

        double angleStep = 2.0 * Math.PI / numSegments;
        for (int i = 0; i < numSegments; i++) {
            float cos1 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_COS[i] : (float) Math.cos(i * angleStep);
            float sin1 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_SIN[i] : (float) Math.sin(i * angleStep);
            float cos2 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_COS[i + 1] : (float) Math.cos((i + 1) * angleStep);
            float sin2 = numSegments == CIRCLE_SEGMENTS
                    ? CIRCLE_SIN[i + 1] : (float) Math.sin((i + 1) * angleStep);

            float innerR = Math.min(r1, r2);
            float outerR = Math.max(r1, r2);
            consumer.vertex(matrix, cx + innerR * cos1, cy + innerR * sin1, 0.0f).color(r, g, b, a).endVertex();
            consumer.vertex(matrix, cx + innerR * cos2, cy + innerR * sin2, 0.0f).color(r, g, b, a).endVertex();
            consumer.vertex(matrix, cx + outerR * cos2, cy + outerR * sin2, 0.0f).color(r, g, b, a).endVertex();
            consumer.vertex(matrix, cx + outerR * cos1, cy + outerR * sin1, 0.0f).color(r, g, b, a).endVertex();
        }*/
        //?}
    }


    private final java.util.Map<Object, Float> hudWaypointFocusLerp = new java.util.IdentityHashMap<>();
    private long lastHudWaypointFrameNanos;

    private static final class ProjectedHudWaypoint {
        final com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint wp;
        final boolean isPin;
        final float sx;
        final float sy;
        final double dist;
        final float distToCrosshair;

        ProjectedHudWaypoint(com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint wp,
                boolean isPin, float sx, float sy, double dist, float distToCrosshair) {
            this.wp = wp;
            this.isPin = isPin;
            this.sx = sx;
            this.sy = sy;
            this.dist = dist;
            this.distToCrosshair = distToCrosshair;
        }
    }

    private void renderHudWaypoints(GuiGraphicsExtractor guiGraphics, Minecraft mc, float partialTick) {
        int mode = MapConfig.hudWaypointMode;
        if (mode <= 0 || !MapConfig.waypointsVisible) return;
        Player player = mc.player;
        if (player == null || mc.level == null) return;

        String liveDim = MapManager.getInstance().getLiveDimensionResourceId();
        java.util.List<com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint> waypoints =
                com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.getInstance()
                        .getWaypointsForDimension(liveDim);
        boolean hasPin = MapConfig.pinActive;
        if ((waypoints == null || waypoints.isEmpty()) && !hasPin) return;

        int screenWidth = mc.getWindow().getGuiScaledWidth();
        int screenHeight = mc.getWindow().getGuiScaledHeight();
        net.minecraft.client.Camera camera = mc.gameRenderer != null ? mc.gameRenderer.mainCamera() : null;
        double camX;
        double camY;
        double camZ;
        float camYaw;
        float camPitch;
        if (camera != null && camera.isInitialized()) {
            //? if >=1.21.11 {
            net.minecraft.world.phys.Vec3 camPos = camera.position();
            camX = camPos.x;
            camY = camPos.y;
            camZ = camPos.z;
            camYaw = camera.yRot();
            camPitch = camera.xRot();
            //?} else {
            /*net.minecraft.world.phys.Vec3 camPos = camera.getPosition();
            camX = camPos.x;
            camY = camPos.y;
            camZ = camPos.z;
            camYaw = camera.getYRot();
            camPitch = camera.getXRot();*/
            //?}
        } else {
            camX = net.minecraft.util.Mth.lerp(partialTick, player.xo, player.getX());
            camY = net.minecraft.util.Mth.lerp(partialTick, player.yo, player.getY()) + player.getEyeHeight();
            camZ = net.minecraft.util.Mth.lerp(partialTick, player.zo, player.getZ());
            camYaw = net.minecraft.util.Mth.rotLerp(partialTick, player.yRotO, player.getYRot());
            camPitch = net.minecraft.util.Mth.rotLerp(partialTick, player.xRotO, player.getXRot());
        }

        if (mode == 1) {
            renderLocatorBarWaypoints(guiGraphics, mc, player, waypoints, hasPin,
                    screenWidth, screenHeight, camX, camZ, camYaw);
        } else if (mode == 2) {
            renderInWorldWaypoints(guiGraphics, mc, waypoints, hasPin,
                    screenWidth, screenHeight, camX, camY, camZ, camYaw, camPitch);
        }
    }

    private void renderLocatorBarWaypoints(GuiGraphicsExtractor guiGraphics, Minecraft mc, Player player,
            java.util.List<com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint> waypoints,
            boolean hasPin, int screenWidth, int screenHeight,
            double camX, double camZ, float camYaw) {
        int barWidth = 182;
        int barX = (screenWidth - barWidth) / 2;
        int barY = screenHeight - 29;
        if (player.isCreative() || player.isSpectator()) {
            guiGraphics.fill(barX, barY, barX + barWidth, barY + 5, 0x66000000);
            guiGraphics.fill(barX, barY, barX + barWidth, barY + 1, 0x44FFFFFF);
        }

        float focusedAbsYaw = 11.0f;
        String focusedLabel = null;
        float focusedX = 0.0f;

        if (waypoints != null) {
            for (com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint wp : waypoints) {
                double dx = wp.x - camX;
                double dz = wp.z - camZ;
                double dist = Math.hypot(dx, dz);
                if (dist < 2.5) continue;
                float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                float relYaw = net.minecraft.util.Mth.wrapDegrees(targetYaw - camYaw);
                float absYaw = Math.abs(relYaw);
                float clamped = Math.max(-90.0f, Math.min(90.0f, relYaw));
                float markerX = barX + 4.0f + ((clamped + 90.0f) / 180.0f) * (barWidth - 8.0f);
                float markerY = barY + 2.5f;
                float iconScale = absYaw <= 10.0f ? 0.68f : (absYaw >= 88.0f ? 0.42f : 0.52f);
                drawHudWaypointIcon(guiGraphics, wp, markerX, markerY, iconScale);
                if (absYaw < focusedAbsYaw) {
                    focusedAbsYaw = absYaw;
                    String name = (wp.name != null && !wp.name.isBlank()) ? wp.name : "Waypoint";
                    focusedLabel = name + " (" + Math.round(dist) + "m)";
                    focusedX = markerX;
                }
            }
        }

        if (hasPin) {
            double dx = MapConfig.pinWorldX - camX;
            double dz = MapConfig.pinWorldZ - camZ;
            double dist = Math.hypot(dx, dz);
            if (dist >= 2.5) {
                float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                float relYaw = net.minecraft.util.Mth.wrapDegrees(targetYaw - camYaw);
                float absYaw = Math.abs(relYaw);
                float clamped = Math.max(-90.0f, Math.min(90.0f, relYaw));
                float pinX = barX + 4.0f + ((clamped + 90.0f) / 180.0f) * (barWidth - 8.0f);
                float pinY = barY + 2.5f;
                float pinScale = absYaw <= 10.0f ? 1.15f : (absYaw >= 88.0f ? 0.75f : 0.90f);
                guiGraphics.pose().pushMatrix();
                guiGraphics.pose().translate(pinX, pinY);
                guiGraphics.pose().scale(pinScale, pinScale);
                MapRenderer.drawRedXIcon(guiGraphics);
                guiGraphics.pose().popMatrix();
                if (absYaw < focusedAbsYaw) {
                    focusedAbsYaw = absYaw;
                    focusedLabel = "Pin (" + Math.round(dist) + "m)";
                    focusedX = pinX;
                }
            }
        }

        if (focusedLabel != null) {
            guiGraphics.pose().pushMatrix();
            guiGraphics.pose().translate(focusedX, (float) (barY - 9));
            guiGraphics.pose().scale(0.75f, 0.75f);
            int tw = mc.font.width(focusedLabel);
            int tx = -tw / 2;
            guiGraphics.fill(tx - 2, -2, tx + tw + 2, 9, 0x99000000);
            guiGraphics.text(mc.font, focusedLabel, tx, 0, 0xFFFFFFFF, false);
            guiGraphics.pose().popMatrix();
        }
    }

    private void renderInWorldWaypoints(GuiGraphicsExtractor guiGraphics, Minecraft mc,
            java.util.List<com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint> waypoints,
            boolean hasPin, int screenWidth, int screenHeight,
            double camX, double camY, double camZ, float camYaw, float camPitch) {
        long nowNanos = System.nanoTime();
        double dtSec = lastHudWaypointFrameNanos == 0L ? 0.016
                : Math.min(0.05, Math.max(0.001, (nowNanos - lastHudWaypointFrameNanos) / 1_000_000_000.0));
        lastHudWaypointFrameNanos = nowNanos;
        float lerpAlpha = (float) (1.0 - Math.exp(-16.0 * dtSec));

        double yawRad = Math.toRadians(camYaw);
        double pitchRad = Math.toRadians(camPitch);
        double sinYaw = Math.sin(yawRad);
        double cosYaw = Math.cos(yawRad);
        double sinPitch = Math.sin(pitchRad);
        double cosPitch = Math.cos(pitchRad);

        double lookX = -sinYaw * cosPitch;
        double lookY = -sinPitch;
        double lookZ = cosYaw * cosPitch;
        double rightX = -cosYaw;
        double rightZ = -sinYaw;
        double upX = -sinYaw * sinPitch;
        double upY = cosPitch;
        double upZ = cosYaw * sinPitch;

        double vFovRad = Math.toRadians(Math.max(30.0, Math.min(110.0, mc.options.fov().get())));
        double tanHalfV = Math.tan(vFovRad * 0.5);
        double aspect = (double) screenWidth / (double) Math.max(1, screenHeight);
        double tanHalfH = tanHalfV * aspect;

        float centerScreenX = screenWidth * 0.5f;
        float centerScreenY = screenHeight * 0.5f;
        java.util.List<ProjectedHudWaypoint> projected = new java.util.ArrayList<>();

        if (waypoints != null) {
            for (com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint wp : waypoints) {
                double wpY = wp.hasY ? (wp.y + 1.0) : camY;
                double dx = (wp.x + 0.5) - camX;
                double dy = wpY - camY;
                double dz = (wp.z + 0.5) - camZ;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (dist < 2.5) continue;
                double forward = dx * lookX + dy * lookY + dz * lookZ;
                if (forward <= 0.5) continue;
                double right = dx * rightX + dz * rightZ;
                double up = dx * upX + dy * upY + dz * upZ;
                double ndcX = right / (forward * tanHalfH);
                double ndcY = up / (forward * tanHalfV);
                float sx = (float) ((ndcX * 0.5 + 0.5) * screenWidth);
                float sy = (float) ((0.5 - ndcY * 0.5) * screenHeight);
                if (sx < -24.0f || sx > screenWidth + 24.0f || sy < -24.0f || sy > screenHeight + 24.0f) continue;
                float distToCrosshair = (float) Math.hypot(sx - centerScreenX, sy - centerScreenY);
                projected.add(new ProjectedHudWaypoint(wp, false, sx, sy, dist, distToCrosshair));
            }
        }

        if (hasPin) {
            double dx = MapConfig.pinWorldX - camX;
            double dy = 0.0;
            double dz = MapConfig.pinWorldZ - camZ;
            double dist = Math.hypot(dx, dz);
            if (dist >= 2.5) {
                double forward = dx * lookX + dy * lookY + dz * lookZ;
                if (forward > 0.5) {
                    double right = dx * rightX + dz * rightZ;
                    double up = dx * upX + dy * upY + dz * upZ;
                    double ndcX = right / (forward * tanHalfH);
                    double ndcY = up / (forward * tanHalfV);
                    float sx = (float) ((ndcX * 0.5 + 0.5) * screenWidth);
                    float sy = (float) ((0.5 - ndcY * 0.5) * screenHeight);
                    if (sx >= -24.0f && sx <= screenWidth + 24.0f && sy >= -24.0f && sy <= screenHeight + 24.0f) {
                        float distToCrosshair = (float) Math.hypot(sx - centerScreenX, sy - centerScreenY);
                        projected.add(new ProjectedHudWaypoint(null, true, sx, sy, dist, distToCrosshair));
                    }
                }
            }
        }

        if (projected.isEmpty()) return;

        // Pick at most one focused waypoint closest to the crosshair within 42px.
        ProjectedHudWaypoint focused = null;
        float bestCrosshairDist = 42.0f;
        for (ProjectedHudWaypoint item : projected) {
            if (item.distToCrosshair < bestCrosshairDist) {
                bestCrosshairDist = item.distToCrosshair;
                focused = item;
            }
        }

        // Depth-sort far -> near, with the focused waypoint always drawn last (on top).
        final ProjectedHudWaypoint focusedRef = focused;
        projected.sort((a, b) -> {
            if (a == focusedRef) return 1;
            if (b == focusedRef) return -1;
            return Double.compare(b.dist, a.dist);
        });

        if (hudWaypointFocusLerp.size() > 128) {
            hudWaypointFocusLerp.clear();
        }

        for (ProjectedHudWaypoint item : projected) {
            boolean isFocused = (item == focusedRef);
            Object key = item.isPin ? MapConfig.class : item.wp;
            float prevFocus = hudWaypointFocusLerp.getOrDefault(key, 0.0f);
            float focusT = prevFocus + ((isFocused ? 1.0f : 0.0f) - prevFocus) * lerpAlpha;
            if (focusT < 0.005f) focusT = 0.0f;
            else if (focusT > 0.995f) focusT = 1.0f;
            hudWaypointFocusLerp.put(key, focusT);

            if (item.isPin) {
                float pinUserScale = Math.max(0.60f, Math.min(1.80f, MapConfig.pinScale * 1.60f));
                float pinDistFactor = item.dist <= 80.0 ? 1.0f : (float) Math.max(0.75, 1.0 - (item.dist - 80.0) / 1400.0);
                float pinStateScale = 0.75f + 0.45f * focusT;
                float pinScale = pinUserScale * pinDistFactor * pinStateScale;
                guiGraphics.pose().pushMatrix();
                guiGraphics.pose().translate(item.sx, item.sy);
                guiGraphics.pose().scale(pinScale, pinScale);
                MapRenderer.drawRedXIcon(guiGraphics);
                guiGraphics.pose().popMatrix();
                if (isFocused) {
                    int halfPinPx = Math.max(4, Math.round(4.0f * pinScale));
                    String distText = Math.round(item.dist) + "m";
                    guiGraphics.pose().pushMatrix();
                    guiGraphics.pose().translate(item.sx, (float) (item.sy + halfPinPx + 2));
                    guiGraphics.pose().scale(0.72f, 0.72f);
                    int dw = mc.font.width(distText);
                    int dxText = -dw / 2;
                    guiGraphics.fill(dxText - 2, -1, dxText + dw + 2, 8, 0x88000000);
                    guiGraphics.text(mc.font, distText, dxText, 0, 0xFFFF8888, false);
                    guiGraphics.pose().popMatrix();
                }
                continue;
            }

            // Respect per-waypoint scale and global waypointScale (5.0 = 1.0x), clamped safely.
            float userScale = Math.max(0.45f, Math.min(1.50f, 0.20f * MapConfig.waypointScale * item.wp.scale));
            float distFactor = item.dist <= 80.0 ? 1.0f : (float) Math.max(0.75, 1.0 - (item.dist - 80.0) / 1400.0);
            float stateScale = 0.50f + 0.40f * focusT;
            float iconScale = userScale * distFactor * stateScale;
            drawHudWaypointIcon(guiGraphics, item.wp, item.sx, item.sy, iconScale);

            if (isFocused) {
                int halfIconPx = Math.max(5, Math.round(8.0f * iconScale));
                String distText = Math.round(item.dist) + "m";
                guiGraphics.pose().pushMatrix();
                guiGraphics.pose().translate(item.sx, (float) (item.sy + halfIconPx + 2));
                guiGraphics.pose().scale(0.72f, 0.72f);
                int dw = mc.font.width(distText);
                int dxText = -dw / 2;
                guiGraphics.fill(dxText - 2, -1, dxText + dw + 2, 8, 0x88000000);
                guiGraphics.text(mc.font, distText, dxText, 0, 0xFFE0E0E0, false);
                guiGraphics.pose().popMatrix();

                if (item.wp.name != null && !item.wp.name.isBlank()) {
                    guiGraphics.pose().pushMatrix();
                    guiGraphics.pose().translate(item.sx, (float) (item.sy - halfIconPx - 9));
                    guiGraphics.pose().scale(0.78f, 0.78f);
                    int nw = mc.font.width(item.wp.name);
                    int nxText = -nw / 2;
                    guiGraphics.fill(nxText - 2, -1, nxText + nw + 2, 9, 0x99000000);
                    guiGraphics.text(mc.font, item.wp.name, nxText, 0, 0xFFFFFFFF, false);
                    guiGraphics.pose().popMatrix();
                }
            }
        }
    }

    private void drawHudWaypointIcon(GuiGraphicsExtractor guiGraphics,
            com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint wp,
            float screenX, float screenY, float iconScale) {
        // Always use MapRenderer.resolveWaypointIconStack so death points (red X) and custom
        // item icons render identically to the minimap and fullscreen map.
        net.minecraft.world.item.ItemStack iconStack = MapRenderer.getInstance().resolveWaypointIconStack(wp);
        float drawX = screenX - 8.0f * iconScale;
        float drawY = screenY - 8.0f * iconScale;
        if (Math.abs(iconScale - 1.0f) < 0.01f) {
            guiGraphics.fakeItem(iconStack, Math.round(drawX), Math.round(drawY));
        } else {
            guiGraphics.pose().pushMatrix();
            guiGraphics.pose().translate((float)(drawX), (float)(drawY));
            guiGraphics.pose().scale((float)(iconScale), (float)(iconScale));
            guiGraphics.fakeItem(iconStack, 0, 0);
            guiGraphics.pose().popMatrix();
        }
    }

    public static final class MinimapService {
        public record Summary(long ringGeneration, int diameter,
                long requests, long skipped, long lastGoodRevision,
                boolean lastGoodAvailable) { }

        private static final MinimapService INSTANCE = new MinimapService();
        private static final int RING_DIAMETER = 13;

        private final FixedTileRing ring = new FixedTileRing(RING_DIAMETER);
        private final ColumnSignatureStore signatures =
                new ColumnSignatureStore(RING_DIAMETER * 16 * RING_DIAMETER * 16);
        private long requests;
        private long skipped;
        private long lastGoodRevision;
        private boolean lastGoodAvailable;
        private long lastRequestNanos;
        private long sessionId;

        private MinimapService() { }

        public static MinimapService getInstance() { return INSTANCE; }

        public void update(double centerX, double centerZ, float zoom) {
            RevisionStamp stamp = MapSessionManager.getInstance().activeStamp();
            if (stamp == null || !stamp.isCurrent()) return;
            if (sessionId != stamp.sessionId()) resetForSession(stamp.sessionId());
            int chunkX = ((int) Math.floor(centerX)) >> 4;
            int chunkZ = ((int) Math.floor(centerZ)) >> 4;
            boolean moved = ring.recenter(chunkX, chunkZ);
            long now = System.nanoTime();
            if (!moved && now - lastRequestNanos < 50_000_000L) {
                skipped++;
                return;
            }
            lastRequestNanos = now;
            requests++;
        }

        public synchronized void markLastGood(long revision) {
            lastGoodRevision = Math.max(lastGoodRevision, Math.max(1L, revision));
            lastGoodAvailable = true;
        }

        public synchronized boolean hasLastGood() { return lastGoodAvailable; }

        public synchronized Summary summary() {
            return new Summary(ring.generation(), ring.diameter(), requests,
                    skipped, lastGoodRevision, lastGoodAvailable);
        }

        public synchronized void clear() {
            sessionId = 0L;
            signatures.clear();
            lastGoodRevision = 0L;
            lastGoodAvailable = false;
            lastRequestNanos = 0L;
        }

        private synchronized void resetForSession(long newSessionId) {
            sessionId = newSessionId;
            signatures.clear();
            lastGoodRevision = 0L;
            lastGoodAvailable = false;
        }

        public static final class ColumnSignatureStore {
            private final java.util.concurrent.atomic.AtomicLongArray signatures;
            private final java.util.concurrent.atomic.AtomicIntegerArray colors;
            private final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();

            public ColumnSignatureStore(int pixels) {
                int len = Math.max(1, pixels);
                signatures = new java.util.concurrent.atomic.AtomicLongArray(len);
                colors = new java.util.concurrent.atomic.AtomicIntegerArray(len);
                for (int i = 0; i < len; i++) {
                    signatures.set(i, Long.MIN_VALUE);
                }
            }

            public boolean update(int index, long signature, int color) {
                if (index < 0 || index >= signatures.length()) return false;
                if (signatures.get(index) == signature && colors.get(index) == color) return false;
                signatures.set(index, signature);
                colors.set(index, color);
                revision.incrementAndGet();
                return true;
            }

            public int color(int index) {
                return index < 0 || index >= colors.length() ? 0 : colors.get(index);
            }

            public long signature(int index) {
                return index < 0 || index >= signatures.length()
                        ? Long.MIN_VALUE : signatures.get(index);
            }

            public long revision() { return revision.get(); }

            public int[] snapshotColors() {
                int len = colors.length();
                int[] copy = new int[len];
                for (int i = 0; i < len; i++) copy[i] = colors.get(i);
                return copy;
            }

            public void clear() {
                int len = signatures.length();
                for (int i = 0; i < len; i++) {
                    signatures.set(i, Long.MIN_VALUE);
                    colors.set(i, 0);
                }
                revision.incrementAndGet();
            }

            public static long signature(int materialId, int biomeId, int topY,
                    int light, int slope, int flags, long styleRevision) {
                long value = materialId & 0xFFFFFL;
                value = value * 0x9E3779B97F4A7C15L + (biomeId & 0xFFFFL);
                value = value * 0x9E3779B97F4A7C15L + (topY & 0xFFFFL);
                value = value * 0x9E3779B97F4A7C15L + (light & 0xFFL);
                value = value * 0x9E3779B97F4A7C15L + (slope & 0xFFL);
                value = value * 0x9E3779B97F4A7C15L + (flags & 0xFFL);
                return value ^ Long.rotateLeft(styleRevision, 17);
            }
        }
    }

    /** Resolves a minimap position relative to a stable screen anchor. */
    public static final class MinimapPosition {
        private static final int EDGE_MARGIN = 2;

        private MinimapPosition() {
        }

        public static int[] resolve(int screenWidth, int screenHeight, int size) {
            if (MapConfig.legacyMinimapPositionPending) {
                int oldX = clamp((int) (screenWidth * MapConfig.minimapXPercent), EDGE_MARGIN,
                        screenWidth - size - EDGE_MARGIN);
                int oldY = clamp((int) (screenHeight * MapConfig.minimapYPercent), EDGE_MARGIN,
                        screenHeight - size - EDGE_MARGIN);
                setFromTopLeft(oldX, oldY, screenWidth, screenHeight, size);
                MapConfig.legacyMinimapPositionPending = false;
                MapConfig.save();
            }

            String anchor = sanitizeAnchor(MapConfig.minimapAnchor);
            int x = baseX(anchor, screenWidth, size) + MapConfig.minimapOffsetX;
            int y = baseY(anchor, screenHeight, size) + MapConfig.minimapOffsetY;
            return new int[] {
                    clamp(x, EDGE_MARGIN, screenWidth - size - EDGE_MARGIN),
                    clamp(y, EDGE_MARGIN, screenHeight - size - EDGE_MARGIN)
            };
        }

        public static void setFromTopLeft(int x, int y, int screenWidth, int screenHeight, int size) {
            String horizontal = nearestAxis(x,
                    EDGE_MARGIN,
                    (screenWidth - size) / 2,
                    screenWidth - size - EDGE_MARGIN,
                    "LEFT", "CENTER", "RIGHT");
            String vertical = nearestAxis(y,
                    EDGE_MARGIN,
                    (screenHeight - size) / 2,
                    screenHeight - size - EDGE_MARGIN,
                    "TOP", "MIDDLE", "BOTTOM");

            MapConfig.minimapAnchor = vertical + "_" + horizontal;
            MapConfig.minimapOffsetX = x - baseX(MapConfig.minimapAnchor, screenWidth, size);
            MapConfig.minimapOffsetY = y - baseY(MapConfig.minimapAnchor, screenHeight, size);
        }

        public static String sanitizeAnchor(String anchor) {
            if (anchor == null) return "TOP_RIGHT";
            return switch (anchor) {
                case "TOP_LEFT", "TOP_CENTER", "TOP_RIGHT",
                        "MIDDLE_LEFT", "MIDDLE_CENTER", "MIDDLE_RIGHT",
                        "BOTTOM_LEFT", "BOTTOM_CENTER", "BOTTOM_RIGHT" -> anchor;
                default -> "TOP_RIGHT";
            };
        }

        private static int baseX(String anchor, int screenWidth, int size) {
            if (anchor.endsWith("_LEFT")) return EDGE_MARGIN;
            if (anchor.endsWith("_CENTER")) return (screenWidth - size) / 2;
            return screenWidth - size - EDGE_MARGIN;
        }

        private static int baseY(String anchor, int screenHeight, int size) {
            if (anchor.startsWith("TOP_")) return EDGE_MARGIN;
            if (anchor.startsWith("MIDDLE_")) return (screenHeight - size) / 2;
            return screenHeight - size - EDGE_MARGIN;
        }

        private static String nearestAxis(int value, int first, int middle, int last,
                String firstName, String middleName, String lastName) {
            int firstDistance = Math.abs(value - first);
            int middleDistance = Math.abs(value - middle);
            int lastDistance = Math.abs(value - last);
            if (firstDistance <= middleDistance && firstDistance <= lastDistance) return firstName;
            if (middleDistance <= lastDistance) return middleName;
            return lastName;
        }

        private static int clamp(int value, int min, int max) {
            if (max < min) return min;
            return Math.max(min, Math.min(value, max));
        }
    }


    public static final class FixedTileRing {
    private final int diameter;
    private final long[] chunkKeys;
    private int centerChunkX = Integer.MIN_VALUE;
    private int centerChunkZ = Integer.MIN_VALUE;
    private long generation;

    public FixedTileRing(int diameter) {
        if (diameter < 3 || (diameter & 1) == 0) {
            throw new IllegalArgumentException("diameter must be odd and >= 3");
        }
        this.diameter = diameter;
        this.chunkKeys = new long[diameter * diameter];
        Arrays.fill(chunkKeys, Long.MIN_VALUE);
    }

    public synchronized boolean recenter(int chunkX, int chunkZ) {
        if (chunkX == centerChunkX && chunkZ == centerChunkZ) return false;
        centerChunkX = chunkX;
        centerChunkZ = chunkZ;
        int radius = diameter / 2;
        int index = 0;
        for (int z = -radius; z <= radius; z++) {
            for (int x = -radius; x <= radius; x++) {
                chunkKeys[index++] = pack(chunkX + x, chunkZ + z);
            }
        }
        generation++;
        return true;
    }

    public synchronized long generation() { return generation; }
    public int diameter() { return diameter; }
    public synchronized int centerChunkX() { return centerChunkX; }
    public synchronized int centerChunkZ() { return centerChunkZ; }
    public synchronized long[] snapshotKeys() {
        return Arrays.copyOf(chunkKeys, chunkKeys.length);
    }

    public static long pack(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    public static int unpackX(long key) { return (int) (key >> 32); }
    public static int unpackZ(long key) { return (int) key; }
}

}
