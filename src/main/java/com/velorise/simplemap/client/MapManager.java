package com.velorise.simplemap.client;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import com.velorise.simplemap.client.color.SurfaceColorizer.MapVisualClassifier;
import java.util.BitSet;
import com.velorise.simplemap.client.renderer.*;
import com.velorise.simplemap.client.color.SurfaceColorizer.MapColorProfile;
import com.velorise.simplemap.client.RegionDataStore.SurfaceChunkCoverage;
import com.velorise.simplemap.client.RegionDataStore.RegionContainerV2;
import com.velorise.simplemap.client.MapWorkScheduler.MapProcessor;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint;
import com.velorise.simplemap.client.gpu.GpuPageTable.MapUploadEngine;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager.CaveStateClassifier;
import com.velorise.simplemap.client.color.SurfaceColorizer.SurfaceTintData;
import com.velorise.simplemap.client.cave.*;
import com.velorise.simplemap.client.color.*;
import com.velorise.simplemap.client.gpu.*;
import com.velorise.simplemap.client.MinimapRenderer.MinimapService;

import com.velorise.simplemap.client.RegionDataStore.RegionContainerV2.MapPersistenceV2Service;
import com.velorise.simplemap.client.gui.*;
import com.velorise.simplemap.client.waypoint.*;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.velorise.simplemap.client.MapWorkScheduler.MapWorkGraph;
import com.velorise.simplemap.client.MapWorkScheduler.MapWorkGraph.MapWorkKey;
import com.velorise.simplemap.client.MapWorkScheduler.MapWorkGraph.MapWorkStage;
import com.velorise.simplemap.client.MapWorkScheduler.MapWorkGraph.RevisionStamp;
import com.velorise.simplemap.client.MapWorkScheduler.MapWorkGraph.RegionRecord;
import com.velorise.simplemap.client.session.MapSessionManager;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.Writer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/** Central, lazy-loaded surface map data store. */
public class MapManager {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final MapManager INSTANCE = new MapManager();
    private static final int MAX_LOADED_REGIONS = 64;
    private static final int GAMEPLAY_RETAINED_REGIONS = 25;
    private static final int PIXEL_COUNT = 512 * 512;
    /** One corrupt live chunk is enough evidence; isolated legacy fallback pixels are not. */
    private static final int FOREIGN_DIMENSION_COLUMN_THRESHOLD = 64;
    private static volatile boolean remoteMultiplayerSimulation;

    public static void setRemoteMultiplayerSimulation(boolean enabled) {
        remoteMultiplayerSimulation = enabled;
    }

    public static boolean isRemoteMultiplayerSimulation() {
        return remoteMultiplayerSimulation;
    }

    public static boolean hasLocalServerAccess(Minecraft mc) {
        return !remoteMultiplayerSimulation
                && mc != null && mc.isLocalServer() && mc.getSingleplayerServer() != null;
    }

    // Saved surface region reads share the global IO control plane.


    /* Region coordinates are queried for every viewport candidate. String keys
     * ("rx,rz") allocated on each lookup and dominated render-thread allocation. */
    private final Long2ObjectLinkedOpenHashMap<Region> loadedRegions =
            new Long2ObjectLinkedOpenHashMap<>(16);
    private final LongOpenHashSet dirtyRegions = new LongOpenHashSet();
    private final Long2BooleanOpenHashMap regionFileExists =
            new Long2BooleanOpenHashMap();
    private volatile int knownMinRegionX = Integer.MAX_VALUE;
    private volatile int knownMaxRegionX = Integer.MIN_VALUE;
    private volatile int knownMinRegionZ = Integer.MAX_VALUE;
    private volatile int knownMaxRegionZ = Integer.MIN_VALUE;
    private volatile boolean hasKnownRegions = false;
    private final AtomicLong worldGeneration = new AtomicLong(1L);
    private final java.util.concurrent.atomic.AtomicBoolean serverCornerScanInFlight =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final int MAX_CACHED_REGIONS_PER_DIMENSION = 64;
    private final Map<String, Map<Long, RegionSnapshot>> dimensionRegionCache =
            new ConcurrentHashMap<>();
    private static final String ANVIL_VERIFIED_STAMPS_FILE = "anvil_verified_stamps.txt";
    private final Object anvilVerifiedStampsIoLock = new Object();
    private final Map<String, String> anvilVerifiedMcaStamps =
            new ConcurrentHashMap<>();

    public record KnownRegionBounds(int minRegionX, int maxRegionX,
            int minRegionZ, int maxRegionZ, boolean empty) {
        private static final KnownRegionBounds EMPTY = new KnownRegionBounds(
                0, -1, 0, -1, true);
    }

    private void resetKnownRegionBoundsLocked() {
        knownMinRegionX = Integer.MAX_VALUE;
        knownMaxRegionX = Integer.MIN_VALUE;
        knownMinRegionZ = Integer.MAX_VALUE;
        knownMaxRegionZ = Integer.MIN_VALUE;
        hasKnownRegions = false;
    }

    private void expandKnownRegionBoundsLocked(int rx, int rz) {
        if (!hasKnownRegions) {
            knownMinRegionX = rx;
            knownMaxRegionX = rx;
            knownMinRegionZ = rz;
            knownMaxRegionZ = rz;
            hasKnownRegions = true;
            return;
        }
        if (rx < knownMinRegionX) knownMinRegionX = rx;
        if (rx > knownMaxRegionX) knownMaxRegionX = rx;
        if (rz < knownMinRegionZ) knownMinRegionZ = rz;
        if (rz > knownMaxRegionZ) knownMaxRegionZ = rz;
    }

    public KnownRegionBounds knownRegionBounds() {
        if (!hasKnownRegions) {
            File dir = currentDimensionDir;
            if (dir != null && lastRegionDirectoryScanMs == 0L) {
                scanRegionFiles(dir);
            }
        }
        if (!hasKnownRegions) return KnownRegionBounds.EMPTY;
        return new KnownRegionBounds(knownMinRegionX, knownMaxRegionX,
                knownMinRegionZ, knownMaxRegionZ, false);
    }

    public boolean hasKnownRegionInBounds(int minRx, int maxRx, int minRz, int maxRz) {
        KnownRegionBounds bounds = knownRegionBounds();
        if (bounds.empty()) return false;
        int clampedMinX = Math.max(minRx, bounds.minRegionX());
        int clampedMaxX = Math.min(maxRx, bounds.maxRegionX());
        int clampedMinZ = Math.max(minRz, bounds.minRegionZ());
        int clampedMaxZ = Math.min(maxRz, bounds.maxRegionZ());
        if (clampedMinX > clampedMaxX || clampedMinZ > clampedMaxZ) return false;
        long span = (long) (clampedMaxX - clampedMinX + 1)
                * (long) (clampedMaxZ - clampedMinZ + 1);
        if (span > 64L) return true;
        for (int rz = clampedMinZ; rz <= clampedMaxZ; rz++) {
            for (int rx = clampedMinX; rx <= clampedMaxX; rx++) {
                if (hasRegionFile(rx, rz) || isRegionLoadedInCache(rx, rz)) {
                    return true;
                }
            }
        }
        return false;
    }

    private volatile File currentDimensionDir;
    private volatile File currentWorldDir;
    private String currentWorldId = "";
    /** Directory-safe dimension key used by the cache layout. */
    private String currentDimensionId = "";
    /** Canonical registry id, e.g. minecraft:the_nether or modid:moon. */
    private volatile String currentDimensionResourceId = "minecraft:overworld";
    /** Persisted target-dimension metadata; never borrowed from a remote live level. */
    private volatile DimensionMapProfile currentDimensionProfile =
            DimensionMapProfile.fallback("minecraft:overworld");
    private String liveDimensionId = "overworld";
    private String liveDimensionResourceId = "minecraft:overworld";
    /** Per-ClientLevel world identity cache. This method is called every client
     * tick; resolving/normalising the same server root repeatedly created GiB of
     * Path objects during Cave profiling. */
    private Level observedIdentityLevel;
    private String observedWorldId = "";
    private File observedWorldDirectory;
    private String observedLiveDimensionId = "overworld";
    private String observedLiveDimensionResourceId = "minecraft:overworld";
    /** Non-null while the fullscreen map is browsing a dimension other than the live level. */
    private String viewDimensionOverride;
    private long lastSaveTime;
    private volatile boolean currentDimensionHasSavedData;
    private volatile long lastSavedDataProbeMs;
    private volatile long lastRegionDirectoryScanMs;

    private static final class SurfaceLoadBuffers {
        final long[] pixels = new long[PIXEL_COUNT];
        final int[] tints = new int[PIXEL_COUNT];
        final long[] completeChunks = new long[RegionDataStore.COMPLETE_CHUNK_WORDS];
        final byte[] mcaHeader = new byte[4096];
        byte[] mcaChunkData = new byte[65536];
    }
    private static final ThreadLocal<SurfaceLoadBuffers> SURFACE_LOAD_BUFFERS =
            ThreadLocal.withInitial(SurfaceLoadBuffers::new);

    private static final long PERSIST_ACTIVE_RETRY_MS = 1_000L;
    private static final long PERSIST_SURFACE_IDLE_INTERVAL_MS = 10_000L;
    private static final long PERSIST_LIGHT_IDLE_INTERVAL_MS = 10_000L;
    private static final long PERSIST_PLAYER_IDLE_BEFORE_SAVE_MS = 3_000L;
    private static final double PERSIST_MOVEMENT_EPSILON_SQ = 0.0001D;

    private long nextSurfacePumpMs;
    private long nextLightPumpMs;
    private long lastPlayerMovementMs;
    private double lastPlayerX = Double.NaN;
    private double lastPlayerZ = Double.NaN;
    private int nextSubsystem;
    /** Immutable filesystem discovery snapshot. Never walk cache directories from
     * minimap/fullscreen rendering or waypoint lookup. */
    private volatile List<String> discoveredDimensionsSnapshot = List.of();
    private final Set<String> visitedDimensionsInWorld = ConcurrentHashMap.newKeySet();

    private boolean hasLearnedMap;
    private String lastLearnedBookId = "";

    private MapManager() {
    }

    public static MapManager getInstance() {
        return INSTANCE;
    }

    public long getGeneration() {
        return worldGeneration.get();
    }

    public boolean isGenerationCurrent(long generation) {
        return generation == worldGeneration.get();
    }

    public boolean hasLearnedMap() {
        return !MapConfig.serverRequireMapBook || hasLearnedMap;
    }

    public String getLastLearnedBookId() {
        return lastLearnedBookId;
    }

    public void setLastLearnedBookId(String bookId) {
        lastLearnedBookId = isCanonicalBookId(bookId) ? bookId.toLowerCase(Locale.ROOT) : "";
        saveLearningState(hasLearnedMap);
    }

    public void openMapScreen() {
        Minecraft.getInstance().gui.setScreen(new MapScreen());
    }

    public void setHasLearnedMap(boolean learned) {
        hasLearnedMap = learned;
        saveLearningState(learned);
    }

    private synchronized void saveLearningState(boolean learned) {
        if (currentWorldDir == null) return;
        Path worldPath = currentWorldDir.toPath();
        Path learnedFile = worldPath.resolve("map_learned.dat");
        Path idFile = worldPath.resolve("last_book_id.dat");
        try {
            Files.createDirectories(worldPath);
            if (!learned) {
                Files.deleteIfExists(learnedFile);
                Files.deleteIfExists(idFile);
                return;
            }

            writeUtf8Atomic(learnedFile, "learned\n");
            if (isCanonicalBookId(lastLearnedBookId)) {
                writeUtf8Atomic(idFile, lastLearnedBookId + "\n");
            } else {
                Files.deleteIfExists(idFile);
            }
        } catch (IOException exception) {
            LOGGER.error("Failed to update map learning state atomically", exception);
        }
    }

    public synchronized void updateWorldAndDimension(Minecraft minecraft) {
        Level level = minecraft.level;
        if (level == null) {
            if (currentDimensionDir != null) flushAndClear();
            else clearObservedWorldIdentity();
            return;
        }

        if (level == observedIdentityLevel && observedWorldDirectory != null
                && !observedWorldId.isEmpty()) {
            liveDimensionId = observedLiveDimensionId;
            liveDimensionResourceId = observedLiveDimensionResourceId;
            visitedDimensionsInWorld.add(liveDimensionResourceId);
            if (viewDimensionOverride != null) return;
            if (!liveDimensionId.equals(currentDimensionId)) {
                switchDimensionData(liveDimensionId, liveDimensionResourceId, true);
            }
            return;
        }

        String worldId;
        File worldDirectory;
        boolean isSingleplayer = false;
        String singleplayerName = "";
        WorldIdentityManager.ResolvedWorld resolvedMp = null;
        if (minecraft.isLocalServer() && minecraft.getSingleplayerServer() != null) {
            isSingleplayer = true;
            singleplayerName = minecraft.getSingleplayerServer().getWorldData().getLevelName();
            try {
                var root = minecraft.getSingleplayerServer().getWorldPath(
                        net.minecraft.world.level.storage.LevelResource.ROOT);
                worldId = "sp_" + safePathComponent(root.toAbsolutePath().normalize().toString());
                worldDirectory = root.resolve("simplemap").toFile();
            } catch (Exception exception) {
                worldId = "sp_" + safePathComponent(singleplayerName);
                worldDirectory = new File(minecraft.gameDirectory, "simplemap/saves/" + worldId);
            }
        } else if (minecraft.getCurrentServer() != null) {
            String address = minecraft.getCurrentServer().ip;
            String defaultWorldId = multiplayerWorldId(address);
            File defaultWorldDir = resolveMultiplayerWorldDirectory(minecraft, address, defaultWorldId);
            resolvedMp = WorldIdentityManager.getInstance()
                    .resolveMultiplayerWorld(minecraft, address, defaultWorldId, defaultWorldDir);
            worldId = resolvedMp.worldId();
            worldDirectory = resolvedMp.worldDir();
        } else {
            worldId = "dim_" + safePathComponent(level.dimension().identifier().toString());
            worldDirectory = new File(minecraft.gameDirectory, "simplemap/saves/" + worldId);
        }

        String liveResourceId = canonicalDimensionId(level.dimension().identifier().toString());
        String liveStorageId = dimensionStorageId(liveResourceId);
        boolean liveDimensionChanged = !liveStorageId.equals(observedLiveDimensionId)
                && !observedLiveDimensionId.isEmpty();
        liveDimensionResourceId = liveResourceId;
        liveDimensionId = liveStorageId;
        if (liveDimensionChanged) {
            viewDimensionOverride = null;
        }

        boolean worldChanged = !worldId.equals(currentWorldId)
                || currentWorldDir == null
                || !currentWorldDir.getAbsoluteFile().equals(worldDirectory.getAbsoluteFile());
        if (worldChanged) {
            LOGGER.info("SimpleMap world changed [{}/{}] -> [{}/{}]",
                    currentWorldId, currentDimensionId, worldId, liveStorageId);
            flushAndClear();
            visitedDimensionsInWorld.clear();
            visitedDimensionsInWorld.add(liveResourceId);
            viewDimensionOverride = null;
            currentWorldId = worldId;
            currentWorldDir = worldDirectory;
            if (!worldDirectory.exists() && !worldDirectory.mkdirs()) {
                LOGGER.warn("Could not create SimpleMap world directory {}", worldDirectory);
            }
            loadLearningState(worldDirectory);
            WaypointManager.getInstance().updateWorldDir(worldDirectory);
            configureDimension(liveStorageId, liveResourceId);
            observeLiveDimensionProfile(level, worldDirectory, liveStorageId, liveResourceId);
            MapSessionManager.getInstance().open(currentWorldId, liveResourceId);
            rememberObservedWorldIdentity(level, worldId, worldDirectory,
                    liveStorageId, liveResourceId);
            if (isSingleplayer) {
                WorldIdentityManager.getInstance().observeSingleplayerWorld(
                        minecraft, level, worldDirectory, singleplayerName);
            } else if (resolvedMp != null) {
                WorldIdentityManager.getInstance().observeMultiplayerWorld(
                        minecraft, level, resolvedMp);
            }
            return;
        }

        if (isSingleplayer) {
            WorldIdentityManager.getInstance().observeSingleplayerWorld(
                    minecraft, level, worldDirectory, singleplayerName);
        } else if (resolvedMp != null) {
            WorldIdentityManager.getInstance().observeMultiplayerWorld(
                    minecraft, level, resolvedMp);
        }

        visitedDimensionsInWorld.add(liveResourceId);
        observeLiveDimensionProfile(level, worldDirectory, liveStorageId, liveResourceId);
        rememberObservedWorldIdentity(level, worldId, worldDirectory,
                liveStorageId, liveResourceId);
        if (viewDimensionOverride != null) return;
        if (!liveStorageId.equals(currentDimensionId)) {
            switchDimensionData(liveStorageId, liveResourceId, true);
        }
    }

    private void observeLiveDimensionProfile(Level level, File worldDirectory,
            String storageId, String resourceId) {
        if (level == null || worldDirectory == null) return;
        DimensionMapProfile observed = DimensionMapProfile.fromLevel(level, resourceId);
        File dimensionDirectory = new File(worldDirectory, storageId);
        observed.save(dimensionDirectory.toPath());
        if (resourceId.equals(currentDimensionResourceId)) {
            currentDimensionProfile = observed;
        }
    }

    private void rememberObservedWorldIdentity(Level level, String worldId,
            File worldDirectory, String liveStorageId, String liveResourceId) {
        observedIdentityLevel = level;
        observedWorldId = worldId;
        observedWorldDirectory = worldDirectory;
        observedLiveDimensionId = liveStorageId;
        observedLiveDimensionResourceId = liveResourceId;
    }

    public File getCurrentWorldDir() {
        return currentWorldDir;
    }

    public void forceRefreshWorldIdentity(Minecraft mc) {
        flushAndClear();
        clearObservedWorldIdentity();
        currentWorldId = "";
        currentWorldDir = null;
        if (mc != null && mc.level != null) {
            updateWorldAndDimension(mc);
        }
    }

    private void clearObservedWorldIdentity() {
        observedIdentityLevel = null;
        observedWorldId = "";
        observedWorldDirectory = null;
        observedLiveDimensionId = "overworld";
        observedLiveDimensionResourceId = "minecraft:overworld";
    }

    /** Switches the map data source without changing the player's actual level. */
    public synchronized void switchToDimension(String dimensionId) {
        if (currentWorldDir == null || dimensionId == null || dimensionId.isBlank()) return;
        String canonical = canonicalDimensionId(dimensionId);
        boolean live = canonical.equals(liveDimensionResourceId)
                || "LIVE".equalsIgnoreCase(dimensionId);
        if (live) {
            viewDimensionOverride = null;
            canonical = liveDimensionResourceId;
        } else {
            viewDimensionOverride = canonical;
        }
        String storageId = live ? liveDimensionId : dimensionStorageId(canonical);
        if (storageId.equals(currentDimensionId)
                && canonical.equals(currentDimensionResourceId)) return;
        switchDimensionData(storageId, canonical, true);
    }

    public synchronized void returnToLiveDimension(Minecraft minecraft) {
        viewDimensionOverride = null;
        if (minecraft != null && minecraft.level != null) {
            liveDimensionResourceId = canonicalDimensionId(
                    minecraft.level.dimension().identifier().toString());
            liveDimensionId = dimensionStorageId(liveDimensionResourceId);
        }
        if (currentWorldDir != null && (!liveDimensionId.equals(currentDimensionId)
                || !liveDimensionResourceId.equals(currentDimensionResourceId))) {
            switchDimensionData(liveDimensionId, liveDimensionResourceId, true);
        }
    }

    /** Switches mutable source ownership while retaining dimension-keyed immutable
     * texture/LOD caches. Old worker commits are rejected by session/generation
     * stamps; inactive GPU pages are reclaimed by the shared residency manager. */
    private void stashLoadedRegionsForDimension(String outgoingStorageId) {
        if (outgoingStorageId == null || outgoingStorageId.isBlank()) return;
        Map<Long, RegionSnapshot> snapshots = new LinkedHashMap<>();
        synchronized (loadedRegions) {
            int skip = Math.max(0, loadedRegions.size() - MAX_CACHED_REGIONS_PER_DIMENSION);
            int idx = 0;
            for (Long2ObjectMap.Entry<Region> entry : loadedRegions.long2ObjectEntrySet()) {
                if (idx++ < skip) continue;
                Region region = entry.getValue();
                if (region != null && region.isLoaded() && region.hasAnyData()) {
                    snapshots.put(entry.getLongKey(), region.snapshot());
                }
            }
        }
        if (!snapshots.isEmpty()) {
            dimensionRegionCache.put(outgoingStorageId, snapshots);
        }
    }

    private void restoreCachedRegionsForDimension(String incomingStorageId, long generation) {
        if (incomingStorageId == null || incomingStorageId.isBlank()) return;
        Map<Long, RegionSnapshot> snapshots = dimensionRegionCache.get(incomingStorageId);
        if (snapshots == null || snapshots.isEmpty()) return;
        synchronized (loadedRegions) {
            for (Map.Entry<Long, RegionSnapshot> entry : snapshots.entrySet()) {
                long k = entry.getKey();
                if (loadedRegions.containsKey(k)) continue;
                int rx = regionX(k);
                int rz = regionZ(k);
                RegionSnapshot snap = entry.getValue();
                Region restored = new Region(rx, rz, generation);
                restored.applyLoadedData(
                        Arrays.copyOf(snap.pixels(), snap.pixels().length),
                        Arrays.copyOf(snap.tints(), snap.tints().length),
                        Arrays.copyOf(snap.completeChunks(), snap.completeChunks().length),
                        new ArrayList<>(Arrays.asList(snap.biomePalette())),
                        new ArrayList<>(Arrays.asList(snap.blockPalette())));
                restored.markLoaded();
                loadedRegions.putAndMoveToLast(k, restored);
                synchronized (regionFileExists) {
                    regionFileExists.put(k, true);
                    expandKnownRegionBoundsLocked(rx, rz);
                }
            }
        }
    }

    private void switchDimensionData(String storageId, String resourceId, boolean preserveTextures) {
        // Cancel before clearing managers so no old worker can publish while the
        // dimension-bound stores are in transition.
        String outgoingStorageId = currentDimensionId;
        MapSessionManager.getInstance().closeActive();
        if (preserveTextures) {
            stashLoadedRegionsForDimension(outgoingStorageId);
        }
        saveDirtyRegionsAsync();
        resetPersistence();
        long nextGeneration = worldGeneration.incrementAndGet();
        // Packet callbacks target the player's live ClientLevel, not the remote
        // dimension selected by the fullscreen map. Never carry their compact
        // cursors across a map-dimension ownership change.
        MapMutationBus.getInstance().reset();
        MapProcessor.getInstance().clear();
        clearSurfaceDimensionData();
        SurfaceRegionSourceDatabase.getInstance().clear();
        RegionSurfaceLodService.getInstance().clear();
        if (!preserveTextures) {
            MapTextureManager.getInstance().clearCache();
            MapOverviewTextureManager.getInstance().clearCache();
        }
        MapLightManager.getInstance().flushAndClear();
        CaveMapManager.getInstance().flushDataForDimensionSwitch();
        CaveTextureManager.getInstance().suspendForDimensionSwitch();
        ChunkScanner.getInstance().reset();
        com.velorise.simplemap.client.renderer.FullscreenMapFramebufferRenderer.getInstance().invalidate();
        com.velorise.simplemap.client.renderer.MinimapFramebufferRenderer.getInstance().invalidate();
        MapRenderer.getInstance().clearFullscreenFallback();
        configureDimension(storageId, resourceId);
        MapSessionManager.getInstance().open(currentWorldId, resourceId);
        if (preserveTextures) {
            restoreCachedRegionsForDimension(storageId, nextGeneration);
            MapTextureManager.getInstance().suspendForDimensionSwitch(storageId, nextGeneration);
            MapOverviewTextureManager.getInstance().suspendForDimensionSwitch();
        }
    }

    private void clearSurfaceDimensionData() {
        synchronized (loadedRegions) {
            for (Region region : loadedRegions.values()) region.close();
            loadedRegions.clear();
        }
        synchronized (dirtyRegions) {
            dirtyRegions.clear();
        }
        synchronized (regionFileExists) {
            regionFileExists.clear();
            resetKnownRegionBoundsLocked();
            lastRegionDirectoryScanMs = 0L;
        }
        currentDimensionDir = null;
    }

    private void configureDimension(String storageId, String resourceId) {
        currentDimensionId = storageId;
        currentDimensionResourceId = resourceId;
        currentDimensionDir = new File(currentWorldDir, storageId);
        if (!currentDimensionDir.exists() && !currentDimensionDir.mkdirs()) {
            LOGGER.warn("Could not create SimpleMap dimension directory {}", currentDimensionDir);
        }
        writeDimensionMetadata(currentDimensionDir, resourceId);
        currentDimensionProfile = DimensionMapProfile.resolve(
                currentDimensionDir.toPath(), resourceId);

        MapLightManager.getInstance().setCacheDirectory(
                new File(currentWorldDir, "light_cache/" + storageId));
        // Cave storage is dimension-scoped, but never dimension-disabled. The engine
        // keeps the same per-dimension index for Surface, Layered and Full modes;
        // the selected cave-start controls projection without destroying or
        // bypassing the archive. Open dimensions such as The End therefore retain
        // their index while AUTO normally resolves to the surface view.
        CaveMapManager.getInstance().setBaseDirectory(
                new File(currentWorldDir, "caves/" + storageId), currentDimensionDir);
        scanRegionFiles(currentDimensionDir);
        loadAnvilVerifiedMcaStamps(currentDimensionDir);
        currentDimensionHasSavedData = !regionFileExists.isEmpty()
                || hasAnyMapFiles(currentDimensionDir)
                || hasAnyMapFiles(new File(currentWorldDir, "caves/" + storageId));
        lastSavedDataProbeMs = System.currentTimeMillis();
        discoveredDimensionsSnapshot = List.copyOf(scanDiscoveredDimensions());
        loadPin();
        LOGGER.info("SimpleMap view switched to dimension {} at {}", resourceId, currentDimensionDir);
    }

    /** Canonical ids available to the switcher. Only
     * dimensions that have been visited or have saved map data on disk are selectable. */
    public List<String> getSelectableDimensions() {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (liveDimensionResourceId != null && !liveDimensionResourceId.isBlank()) {
            result.add(canonicalDimensionId(liveDimensionResourceId));
        }
        for (String visited : visitedDimensionsInWorld) {
            if (visited != null && !visited.isBlank()) {
                result.add(canonicalDimensionId(visited));
            }
        }
        List<String> discovered = scanDiscoveredDimensions();
        discoveredDimensionsSnapshot = List.copyOf(discovered);
        result.addAll(discovered);
        return new ArrayList<>(result);
    }

    /** Canonical ids of all known dimensions (explored + vanilla defaults + client/server registry),
     * used by the hidden Shift+Click dimension switcher to inspect unexplored dimensions. */
    public List<String> getAllKnownDimensions(Minecraft mc) {
        LinkedHashSet<String> result = new LinkedHashSet<>(getSelectableDimensions());
        result.add("minecraft:overworld");
        result.add("minecraft:the_nether");
        result.add("minecraft:the_end");
        if (mc != null && mc.player != null && mc.player.connection != null) {
            for (var key : mc.player.connection.levels()) {
                if (key != null) {
                    result.add(canonicalDimensionId(key.identifier().toString()));
                }
            }
        }
        if (mc != null && mc.isLocalServer() && mc.getSingleplayerServer() != null) {
            for (var key : mc.getSingleplayerServer().levelKeys()) {
                if (key != null) {
                    result.add(canonicalDimensionId(key.identifier().toString()));
                }
            }
        }
        return new ArrayList<>(result);
    }

    public List<String> getDiscoveredDimensions() {
        return new ArrayList<>(discoveredDimensionsSnapshot);
    }

    private List<String> scanDiscoveredDimensions() {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (currentWorldDir == null || !currentWorldDir.isDirectory()) return new ArrayList<>();
        File[] subFiles = currentWorldDir.listFiles();
        if (subFiles != null) {
            for (File file : subFiles) {
                if (!file.isDirectory() || file.getName().startsWith(".")
                        || file.getName().equals("light_cache") || file.getName().equals("caves")) continue;
                File caveDir = new File(currentWorldDir, "caves/" + file.getName());
                if (hasAnyMapFiles(file) || hasAnyMapFiles(caveDir)) {
                    result.add(readDimensionMetadata(file, inferDimensionResourceId(file.getName())));
                }
            }
        }
        File cavesDir = new File(currentWorldDir, "caves");
        File[] caveSub = cavesDir.listFiles();
        if (caveSub != null) {
            for (File file : caveSub) {
                if (!file.isDirectory() || file.getName().startsWith(".")) continue;
                File surfaceDir = new File(currentWorldDir, file.getName());
                if (hasAnyMapFiles(file) || hasAnyMapFiles(surfaceDir)) {
                    result.add(readDimensionMetadata(surfaceDir,
                            inferDimensionResourceId(file.getName())));
                }
            }
        }
        return new ArrayList<>(result);
    }

    public boolean isViewingLiveDimension() {
        return viewDimensionOverride == null;
    }

    public String getViewDimensionOverride() {
        return viewDimensionOverride;
    }

    public synchronized void setViewDimensionOverride(String dimensionOverride) {
        this.viewDimensionOverride = dimensionOverride;
    }

    /**
     * Returns the coordinate scale multiplier from the player's live dimension
     * to the currently viewed map dimension (e.g., 8.0 when in Nether viewing Overworld,
     * or 0.125 when in Overworld viewing Nether).
     */
    public double getCrossDimensionCoordinateScale() {
        if (viewDimensionOverride == null) return 1.0;
        DimensionMapProfile liveProfile = getDimensionProfile(liveDimensionResourceId);
        DimensionMapProfile viewedProfile = currentDimensionProfile != null
                ? currentDimensionProfile : getDimensionProfile(currentDimensionResourceId);
        double liveScale = liveProfile != null ? liveProfile.coordinateScale() : 1.0;
        double viewedScale = viewedProfile != null ? viewedProfile.coordinateScale() : 1.0;
        double ratio = liveScale / Math.max(0.0001, viewedScale);
        return (Double.isFinite(ratio) && ratio > 0.0) ? ratio : 1.0;
    }

    /**
     * Dimension fence for data sampled from the live ClientLevel.
     *
     * <p>The fullscreen map can point this manager at a saved remote dimension
     * while packets continue to mutate Minecraft's live level. Callers that own
     * live block/light samples must pass this fence immediately before committing;
     * otherwise Overworld samples can be persisted into an End/Nether region.</p>
     */
    public boolean acceptsLiveLevel(Level level) {
        return level != null
                && viewDimensionOverride == null
                && canonicalDimensionId(level.dimension().identifier().toString())
                        .equals(currentDimensionResourceId);
    }

    public String getCurrentDimensionResourceId() {
        return currentDimensionResourceId;
    }

    /** Metadata of the map dimension currently being rendered/browsed. */
    public DimensionMapProfile getCurrentDimensionProfile() {
        return currentDimensionProfile;
    }

    /** Persisted metadata for any discovered dimension in the current world. */
    public synchronized DimensionMapProfile getDimensionProfile(String dimensionId) {
        String canonical = canonicalDimensionId(dimensionId);
        if (canonical.equals(currentDimensionResourceId)) return currentDimensionProfile;
        if (currentWorldDir == null) return DimensionMapProfile.fallback(canonical);
        File directory = new File(currentWorldDir, dimensionStorageId(canonical));
        return DimensionMapProfile.resolve(directory.toPath(), canonical);
    }

    public String getLiveDimensionResourceId() {
        return liveDimensionResourceId;
    }

    /** Stable namespace for texture-cache keys. */
    public String getDimensionCacheKey() {
        return currentDimensionId == null || currentDimensionId.isBlank()
                ? "unknown" : currentDimensionId;
    }

    public boolean hasSavedDataForCurrentDimension() {
        if (!regionFileExists.isEmpty() || currentDimensionHasSavedData) return true;
        long now = System.currentTimeMillis();
        if (now - lastSavedDataProbeMs < 1_000L) return false;
        lastSavedDataProbeMs = now;
        File cave = currentWorldDir == null ? null
                : new File(currentWorldDir, "caves/" + currentDimensionId);
        currentDimensionHasSavedData = hasAnyMapFiles(currentDimensionDir)
                || hasAnyMapFiles(cave)
                || CaveMapManager.getInstance().hasAnyMcaFilesForCurrentDimension();
        return currentDimensionHasSavedData;
    }

    private static String translateOrFallback(String key, String fallback) {
        try {
            net.minecraft.locale.Language lang = net.minecraft.locale.Language.getInstance();
            if (lang != null && lang.has(key)) {
                return Component.translatable(key).getString();
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    public static String displayDimensionName(String resourceId) {
        String canonical = canonicalDimensionId(resourceId);
        if (canonical.equals("minecraft:overworld")) return translateOrFallback("gui.simplemap.dim.overworld", "Overworld");
        if (canonical.equals("minecraft:the_nether")) return translateOrFallback("gui.simplemap.dim.the_nether", "Nether");
        if (canonical.equals("minecraft:the_end")) return translateOrFallback("gui.simplemap.dim.the_end", "The End");
        int colon = canonical.indexOf(':');
        String namespace = colon >= 0 ? canonical.substring(0, colon) : "minecraft";
        String path = colon >= 0 ? canonical.substring(colon + 1) : canonical;
        String pretty = java.util.Arrays.stream(path.split("[_/.-]+"))
                .filter(part -> !part.isBlank())
                .map(part -> Character.toUpperCase(part.charAt(0)) + part.substring(1))
                .collect(java.util.stream.Collectors.joining(" "));
        return namespace.equals("minecraft") ? pretty : pretty + " (" + namespace + ")";
    }

    private boolean hasAnyMapFiles(File dir) {
        return hasAnyMapFiles(dir, 0);
    }

    private boolean hasAnyMapFiles(File dir, int depth) {
        if (dir == null || !dir.isDirectory() || depth > 4) return false;
        File[] files = dir.listFiles();
        if (files == null) return false;
        for (File file : files) {
            if (file.isFile()) {
                String name = file.getName().toLowerCase(Locale.ROOT);
                if (name.endsWith(".smdat") || name.endsWith(".scdat")) return true;
            } else if (file.isDirectory() && hasAnyMapFiles(file, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private boolean isCeilingDimension(String resourceId, DimensionMapProfile profile) {
        return (profile != null && profile.hasCeiling())
                || "minecraft:the_nether".equals(resourceId);
    }

    private File getMcaDirectory(String targetDimId) {
        Minecraft mc = Minecraft.getInstance();
        if (!hasLocalServerAccess(mc)) return null;
        try {
            var server = mc.getSingleplayerServer();
            var root = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
            String dimId = (targetDimId == null || targetDimId.isBlank())
                    ? currentDimensionResourceId : targetDimId;
            net.minecraft.resources.Identifier rl = net.minecraft.resources.Identifier.tryParse(dimId);
            if (rl != null) {
                var dimKey = net.minecraft.resources.ResourceKey.create(
                        net.minecraft.core.registries.Registries.DIMENSION, rl);
                return net.minecraft.world.level.dimension.DimensionType
                        .getStorageFolder(dimKey, root)
                        .resolve("region").toFile();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private boolean hasMcaRegionFile(String targetDimId, int rx, int rz) {
        File mcaDir = getMcaDirectory(targetDimId);
        if (mcaDir == null || !mcaDir.isDirectory()) return false;
        File mca = new File(mcaDir, "r." + rx + "." + rz + ".mca");
        return mca.isFile() && mca.length() >= 8192L;
    }

    private void scanRegionFiles(File directory) {
        synchronized (regionFileExists) {
            regionFileExists.clear();
            resetKnownRegionBoundsLocked();
            lastRegionDirectoryScanMs = System.currentTimeMillis();
            if (directory != null && directory.isDirectory()) {
                String[] files = directory.list();
                if (files != null) {
                    for (String name : files) {
                        if (name.startsWith("r.") && name.endsWith(".smdat")) {
                            String[] parts = name.split("\\.");
                            if (parts.length == 4) {
                                try {
                                    int rx = Integer.parseInt(parts[1]);
                                    int rz = Integer.parseInt(parts[2]);
                                    regionFileExists.put(key(rx, rz), true);
                                    expandKnownRegionBoundsLocked(rx, rz);
                                } catch (NumberFormatException ignored) {}
                            }
                        }
                    }
                }
            }
            if ("minecraft:overworld".equals(currentDimensionResourceId)
                    && currentWorldDir != null && currentWorldDir.isDirectory()) {
                String[] legacyFiles = currentWorldDir.list();
                if (legacyFiles != null) {
                    for (String name : legacyFiles) {
                        if (name.startsWith("r.") && name.endsWith(".smdat")) {
                            String[] parts = name.split("\\.");
                            if (parts.length == 4) {
                                try {
                                    int rx = Integer.parseInt(parts[1]);
                                    int rz = Integer.parseInt(parts[2]);
                                    regionFileExists.put(key(rx, rz), true);
                                    expandKnownRegionBoundsLocked(rx, rz);
                                } catch (NumberFormatException ignored) {}
                            }
                        }
                    }
                }
            }
            File mcaDir = getMcaDirectory(currentDimensionResourceId);
            if (mcaDir != null && mcaDir.isDirectory()) {
                String[] mcaNames = mcaDir.list();
                if (mcaNames != null) {
                    for (String name : mcaNames) {
                        if (name.startsWith("r.") && name.endsWith(".mca")) {
                            String[] parts = name.split("\\.");
                            if (parts.length == 4) {
                                try {
                                    int rx = Integer.parseInt(parts[1]);
                                    int rz = Integer.parseInt(parts[2]);
                                    regionFileExists.put(key(rx, rz), true);
                                    expandKnownRegionBoundsLocked(rx, rz);
                                } catch (NumberFormatException ignored) {}
                            }
                        }
                    }
                }
            }
            synchronized (dirtyRegions) {
                var iterator = dirtyRegions.iterator();
                while (iterator.hasNext()) {
                    long dirtyKey = iterator.nextLong();
                    regionFileExists.put(dirtyKey, true);
                    expandKnownRegionBoundsLocked((int) (dirtyKey >> 32), (int) dirtyKey);
                }
            }
        }
    }

    private void loadLearningState(File worldDirectory) {
        File learnedFile = new File(worldDirectory, "map_learned.dat");
        hasLearnedMap = learnedFile.exists();
        File idFile = new File(worldDirectory, "last_book_id.dat");
        if (!idFile.exists()) {
            lastLearnedBookId = "";
            return;
        }
        try {
            String storedId = Files.readString(idFile.toPath(), StandardCharsets.UTF_8).trim();
            lastLearnedBookId = isCanonicalBookId(storedId) ? storedId : "";
            if (lastLearnedBookId.isEmpty()) Files.deleteIfExists(idFile.toPath());
        } catch (IOException exception) {
            lastLearnedBookId = "";
        }
    }

    public List<String> getLoadedRegionKeysSnapshot() {
        synchronized (loadedRegions) {
            List<String> keys = new ArrayList<>(loadedRegions.size());
            LongIterator iterator = loadedRegions.keySet().iterator();
            while (iterator.hasNext()) {
                long packed = iterator.nextLong();
                keys.add(regionX(packed) + "," + regionZ(packed));
            }
            return keys;
        }
    }

    public MapBlockData getBlockData(int blockX, int blockZ) {
        Region region = getRegion(blockX >> 9, blockZ >> 9, false);
        if (region != null && region.isLoaded()) {
            MapBlockData data = region.getBlockData(blockX & 511, blockZ & 511);
            if (data != null && !data.isEmpty()) return data;
        }
        return SurfaceRegionSourceDatabase.getInstance().getBlockData(blockX, blockZ);
    }

    /**
     * Hot-path counterpart to {@link #getBlockData}. Unknown/empty columns return
     * {@link MapBlockData#EMPTY_PACKED}; callers that only inspect flags/heights do
     * not need to allocate a decoded object.
     */
    public long getPackedBlockData(int blockX, int blockZ) {
        Region region = getRegion(blockX >> 9, blockZ >> 9, false);
        if (region != null && region.isLoaded()) {
            long packed = region.getPackedBlockData(blockX & 511, blockZ & 511);
            if (!MapBlockData.isEmpty(packed)) return packed;
        }
        return SurfaceRegionSourceDatabase.getInstance().getPackedBlockData(blockX, blockZ);
    }

    public int getSurfaceTint(int blockX, int blockZ) {
        Region region = getRegion(blockX >> 9, blockZ >> 9, false);
        if (region == null || !region.isLoaded()) return SurfaceTintData.UNKNOWN;
        return region.getTint(blockX & 511, blockZ & 511);
    }

    public String getBlockId(int blockX, int blockZ) {
        Region region = getRegion(blockX >> 9, blockZ >> 9, false);
        if (region != null && region.isLoaded()) {
            String blockId = region.getBlockId(blockX & 511, blockZ & 511);
            if (blockId != null && !blockId.isBlank()) return blockId;
        }
        return SurfaceRegionSourceDatabase.getInstance().getBlockId(blockX, blockZ);
    }

    public String getBiomeId(int blockX, int blockZ) {
        Region region = getRegion(blockX >> 9, blockZ >> 9, false);
        if (region != null && region.isLoaded()) {
            String biomeId = region.getBiomeId(blockX & 511, blockZ & 511);
            if (biomeId != null && !biomeId.isBlank()) return biomeId;
        }
        return SurfaceRegionSourceDatabase.getInstance().getBiomeId(blockX, blockZ);
    }

    /** O(1) chunk-completion probe used by the chunk-granular live writer. */
    public boolean isChunkSurfaceComplete(int chunkX, int chunkZ) {
        int blockX = chunkX << 4;
        int blockZ = chunkZ << 4;
        Region region = getRegion(blockX >> 9, blockZ >> 9, false);
        return region != null && region.isLoaded()
                && region.isChunkSurfaceComplete((blockX & 511) >>> 4,
                        (blockZ & 511) >>> 4);
    }

    /** O(1) count used to reject legacy/placeholder chunks completed as all EMPTY. */
    public int knownSurfaceColumnCount(int chunkX, int chunkZ) {
        int blockX = chunkX << 4;
        int blockZ = chunkZ << 4;
        Region region = getRegion(blockX >> 9, blockZ >> 9, false);
        return region == null || !region.isLoaded() ? 0
                : region.knownSurfaceColumnCount((blockX & 511) >>> 4,
                        (blockZ & 511) >>> 4);
    }

    public int getColor(int blockX, int blockZ) {
        long packed = getPackedBlockData(blockX, blockZ);
        if (MapBlockData.isEmpty(packed)) return 0;
        Region region = getRegion(blockX >> 9, blockZ >> 9, false);
        if (region == null) return 0;
        List<String> palette = region.snapshotBlockPalette();
        int index = MapBlockData.blockId(packed) & 0xFFFF;
        if (index >= palette.size()) return 0;
        Integer argb = MapTextureManager.getInstance().getBlockColor(palette.get(index));
        if (argb == null) return 0;
        return argbToAbgr(argb);
    }

    public void setBlockData(int blockX, int blockZ, MapBlockData data) {
        setBlockData(blockX, blockZ, data, SurfaceTintData.UNKNOWN);
    }

    public void setBlockData(int blockX, int blockZ, MapBlockData data, int tint) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.level != null && !acceptsLiveLevel(mc.level)) return;
        int regionX = blockX >> 9;
        int regionZ = blockZ >> 9;
        Region region = getRegion(regionX, regionZ, true);
        if (region == null || !region.isLoaded()) return;
        if (region.setBlockData(blockX & 511, blockZ & 511, data, tint)) {
            markColumnDirty(blockX, blockZ);
            RevisionStamp stamp = MapSessionManager.getInstance().activeStamp();
            if (stamp != null) {
                int localChunkX = (blockX & 511) >>> 4;
                int localChunkZ = (blockZ & 511) >>> 4;
                int localChunkIndex = localChunkZ * 32 + localChunkX;
                MapWorkGraph.getInstance().markSourceChunkDirty(stamp,
                        regionX, regionZ, localChunkIndex,
                        region.sourceRevision());
                SurfaceRegionSourceDatabase.getInstance().markChunkDirty(
                        regionX, regionZ, localChunkIndex);
            }
        }
    }

    /**
     * Commits one contiguous row-major slice of a Minecraft 16x16 chunk as a
     * single Surface transaction. Column scanners still resolve the authoritative
     * block/biome/tint payload on the client thread. Region storage is committed
     * once per slice; exact-page invalidation, persistence and retained-source
     * publication happen only when the full 16x16 transaction reaches cursor 256.
     */
    public SurfaceChunkCommit commitSurfaceChunkSlice(int chunkX, int chunkZ,
            int startColumn, long[] packedPixels, int[] surfaceTints,
            boolean[] validColumns, int sourceOffset, int count) {
        if (packedPixels == null || surfaceTints == null || validColumns == null
                || startColumn < 0 || startColumn >= 256 || sourceOffset < 0
                || count <= 0 || sourceOffset + count > packedPixels.length
                || sourceOffset + count > surfaceTints.length
                || sourceOffset + count > validColumns.length) {
            return SurfaceChunkCommit.empty();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.level != null && !acceptsLiveLevel(mc.level)) {
            return SurfaceChunkCommit.empty();
        }
        int safeCount = Math.min(count, 256 - startColumn);
        int blockX = chunkX << 4;
        int blockZ = chunkZ << 4;
        int regionX = blockX >> 9;
        int regionZ = blockZ >> 9;
        Region region = getRegion(regionX, regionZ, true);
        if (region == null || !region.isLoaded()) return SurfaceChunkCommit.empty();
        int localChunkX = (blockX & 511) >>> 4;
        int localChunkZ = (blockZ & 511) >>> 4;
        SurfaceChunkCommit result = region.commitSurfaceChunkSlice(
                localChunkX, localChunkZ, startColumn, packedPixels,
                surfaceTints, validColumns, sourceOffset, safeCount);
        // Exact/source/persistence authority remains on the previous complete
        // 16x16 tile until finishSurfaceChunkTransaction() at cursor 256.
        return result;
    }

    /** Publishes one completed 16x16 Surface scan transaction to downstream work. */
    public SurfaceChunkCommit finishSurfaceChunkTransaction(int chunkX, int chunkZ) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.level != null && !acceptsLiveLevel(mc.level)) {
            return SurfaceChunkCommit.empty();
        }
        int blockX = chunkX << 4;
        int blockZ = chunkZ << 4;
        int regionX = blockX >> 9;
        int regionZ = blockZ >> 9;
        Region region = getRegion(regionX, regionZ, false);
        if (region == null || !region.isLoaded()) return SurfaceChunkCommit.empty();
        int localChunkX = (blockX & 511) >>> 4;
        int localChunkZ = (blockZ & 511) >>> 4;
        long revision = region.finishSurfaceChunkTransaction(localChunkX, localChunkZ);
        if (revision <= 0L) return new SurfaceChunkCommit(0, false, revision);
        markRegionStorageDirty(regionX, regionZ);
        MapTextureManager.getInstance().markPageDirtyForChunk(chunkX, chunkZ);
        RevisionStamp stamp = MapSessionManager.getInstance().activeStamp();
        if (stamp != null) {
            int localChunkIndex = localChunkZ * 32 + localChunkX;
            MapWorkGraph.getInstance().markSourceChunkDirty(stamp,
                    regionX, regionZ, localChunkIndex, revision);
            SurfaceRegionSourceDatabase.getInstance().markChunkDirty(
                    regionX, regionZ, localChunkIndex);
        }
        return new SurfaceChunkCommit(0, true, revision);
    }

    public void markRegionDirty(int regionX, int regionZ) {
        markRegionStorageDirty(regionX, regionZ);
        MapTextureManager.getInstance().markRegionDirty(regionX, regionZ);
        // Far-zoom standalone overview textures are a compatibility/fallback path
        // beside the page-rooted LOD tree. Keep their source revision in sync with
        // live scans so they do not remain stale until MapScreen is opened.
        MapOverviewTextureManager.getInstance().markSurfaceRegionDirty(regionX, regionZ);
    }

    private void markColumnDirty(int blockX, int blockZ) {
        int regionX = blockX >> 9;
        int regionZ = blockZ >> 9;
        markRegionStorageDirty(regionX, regionZ);
        MapTextureManager.getInstance().markPageDirtyForBlock(blockX, blockZ);
    }

    private void markRegionStorageDirty(int regionX, int regionZ) {
        long key = key(regionX, regionZ);
        synchronized (dirtyRegions) {
            dirtyRegions.add(key);
        }
        synchronized (regionFileExists) {
            regionFileExists.put(key, true);
            expandKnownRegionBoundsLocked(regionX, regionZ);
        }
    }

    public Region getRegion(int regionX, int regionZ, boolean loadIfMissing) {
        long key = key(regionX, regionZ);
        synchronized (loadedRegions) {
            Region existing = loadedRegions.getAndMoveToLast(key);
            if (existing != null || !loadIfMissing || currentDimensionDir == null) return existing;

            long generation = worldGeneration.get();
            Region created = new Region(regionX, regionZ, generation);
            loadedRegions.putAndMoveToLast(key, created);
            synchronized (regionFileExists) {
                expandKnownRegionBoundsLocked(regionX, regionZ);
            }
            File directory = currentDimensionDir;
            if (hasRegionFile(regionX, regionZ)) {
                loadRegionAsync(created, directory, generation);
            } else {
                created.markLoaded();
            }
            evictOldRegions();
            return created;
        }
    }

    public void requestRegionLoad(int regionX, int regionZ) {
        getRegion(regionX, regionZ, true);
    }

    /**
     * M2 bridge: keep SOURCE_READ running until this region's async disk read
     * has actually committed its CPU data. A queue admission is not a source
     * completion.
     */
    public boolean requestRegionLoad(MapWorkKey workKey, long sourceRevision) {
        if (workKey == null || !isGenerationCurrent(sourceRevision)) return false;
        Region region = getRegion(workKey.regionX(), workKey.regionZ(), true);
        if (region == null) return false;
        region.registerSourceCompletion(workKey, sourceRevision);
        return true;
    }

    public void unloadRegion(int regionX, int regionZ) {
        long key = key(regionX, regionZ);
        Region removed;
        synchronized (loadedRegions) {
            removed = loadedRegions.remove(key);
        }
        synchronized (dirtyRegions) {
            dirtyRegions.remove(key);
        }
        synchronized (regionFileExists) {
            regionFileExists.remove(key);
            lastRegionDirectoryScanMs = 0L;
        }
        if (removed != null) removed.close();
    }

    public void invalidateRegionFile(int regionX, int regionZ) {
        synchronized (regionFileExists) {
            regionFileExists.remove(key(regionX, regionZ));
            lastRegionDirectoryScanMs = 0L;
        }
    }

    /**
     * O(1) directory-indexed region existence check synchronized with CaveMapManager's
     * cache design. Never executes per-coordinate File.isFile() OS syscalls on the
     * Render Thread for empty void regions; directory listings are refreshed at most
     * once every 3,000 ms while in-memory pending saves are checked in O(1).
     */
    public boolean hasRegionFile(int regionX, int regionZ) {
        File directory = currentDimensionDir;
        if (directory == null) return false;
        long key = key(regionX, regionZ);
        synchronized (regionFileExists) {
            long now = System.currentTimeMillis();
            if (now - lastRegionDirectoryScanMs >= 3_000L) {
                scanRegionFiles(directory);
            }
            if (regionFileExists.get(key)) {
                return true;
            }
        }
        if (RegionDataStore.hasPending(directory, regionX, regionZ)
                || ("minecraft:overworld".equals(currentDimensionResourceId)
                        && currentWorldDir != null
                        && RegionDataStore.hasPending(currentWorldDir, regionX, regionZ))) {
            synchronized (regionFileExists) {
                regionFileExists.put(key, true);
                expandKnownRegionBoundsLocked(regionX, regionZ);
            }
            return true;
        }
        return false;
    }

    public boolean isRegionLoadedInCache(int regionX, int regionZ) {
        synchronized (loadedRegions) {
            return loadedRegions.containsKey(key(regionX, regionZ));
        }
    }

    public String getCurrentDimensionId() {
        return currentDimensionId;
    }

    /** Resolves vanilla names, cache folder ids and advertised modded ids to a registry id. */
    public synchronized String resolveDimensionResourceId(String value) {
        if (value == null || value.isBlank() || "LIVE".equalsIgnoreCase(value)) {
            return liveDimensionResourceId;
        }
        if (value.equals(currentDimensionId)) return currentDimensionResourceId;
        if (value.equals(liveDimensionId)) return liveDimensionResourceId;
        // Render overlays pass canonical registry ids. Return those without
        // connection reflection or a cache-directory discovery walk.
        if (value.indexOf(':') >= 0) return canonicalDimensionId(value);
        for (String candidate : getSelectableDimensions()) {
            if (value.equals(candidate) || value.equals(dimensionStorageId(candidate))) {
                return canonicalDimensionId(candidate);
            }
        }
        return canonicalDimensionId(value);
    }

    public static String normalizeDimensionResourceId(String value) {
        return canonicalDimensionId(value);
    }

    public File getCurrentDimensionDir() {
        return currentDimensionDir;
    }

    public String getCurrentWorldId() {
        return currentWorldId == null ? "" : currentWorldId;
    }

    public static Long getIntegratedServerOverworldSeed(Minecraft mc) {
        if (!hasLocalServerAccess(mc)) {
            return null;
        }
        try {
            var overworld = mc.getSingleplayerServer().overworld();
            return overworld != null ? overworld.getSeed() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public Long resolveActiveSlimeSeed(Minecraft mc) {
        Long spSeed = getIntegratedServerOverworldSeed(mc);
        if (spSeed != null) return spSeed;
        return MapConfig.parseSeedInput(MapConfig.getWorldSlimeSeedRaw(getCurrentWorldId()));
    }

    /** Reads a region's raw surface arrays for offline/async PNG export without polluting live cache. */
    public RegionDataStore.StoredRegion readRegionSnapshotForExport(int regionX, int regionZ) {
        Region resident = getRegion(regionX, regionZ, false);
        if (resident != null && resident.hasAnyData()) {
            long[] pixels = resident.snapshotPackedPixels();
            int[] tints = resident.snapshotTints();
            String[] biomePalette = resident.snapshotBiomePalette().toArray(new String[0]);
            String[] blockPalette = resident.snapshotBlockPalette().toArray(new String[0]);
            return new RegionDataStore.StoredRegion(pixels, tints, biomePalette, blockPalette);
        }
        File dir = currentDimensionDir;
        String fileName = "r." + regionX + "." + regionZ + ".smdat";
        File candidate = dir == null ? null : new File(dir, fileName);
        if ((candidate == null || !candidate.isFile())
                && "minecraft:overworld".equals(currentDimensionResourceId)
                && currentWorldDir != null) {
            File legacy = new File(currentWorldDir, fileName);
            if (legacy.isFile()) candidate = legacy;
        }
        if (candidate != null && candidate.isFile()) {
            try {
                return RegionDataStore.read(candidate);
            } catch (Exception e) {
                LOGGER.debug("Skipping unreadable region {} for export: {}", candidate, e.getMessage());
            }
        }
        // Singleplayer fallback: reconstruct Surface region directly from .mca when .smdat is absent.
        if (hasMcaRegionFile(currentDimensionResourceId, regionX, regionZ)) {
            long[] pixels = new long[512 * 512];
            Arrays.fill(pixels, MapBlockData.EMPTY_PACKED);
            int[] tints = new int[512 * 512];
            Arrays.fill(tints, SurfaceTintData.UNKNOWN);
            long[] completeChunks = new long[RegionDataStore.COMPLETE_CHUNK_WORDS];
            List<String> biomePalette = new ArrayList<>();
            List<String> blockPalette = new ArrayList<>();
            if (backfillCeilingSurfaceFromAnvil(regionX, regionZ, currentDimensionResourceId,
                    pixels, tints, completeChunks, biomePalette, blockPalette)) {
                return new RegionDataStore.StoredRegion(
                        pixels, tints,
                        biomePalette.toArray(new String[0]),
                        blockPalette.toArray(new String[0]));
            }
        }
        return null;
    }

    /**
     * Re-colors and reloads all saved regions without removing the currently
     * displayed image. Existing CPU/GPU pages remain the visual fallback while
     * replacement revisions are built and uploaded region by region.
     */
    public List<Long> loadedRegionCoordinates() {
        List<Long> coords = new ArrayList<>();
        synchronized (loadedRegions) {
            for (Region region : loadedRegions.values()) {
                if (region != null && region.isLoaded() && region.hasAnyData()) {
                    coords.add(key(region.rx, region.rz));
                }
            }
        }
        return coords;
    }

    /**
     * Lightweight visual refresh when cycling Map Brightness (Day / Auto / Night).
     * Never invalidates SurfaceLodTree, disk caches, or region textures.
     */
    public void onNightModeChanged() {
        com.velorise.simplemap.client.renderer.FullscreenMapFramebufferRenderer.getInstance().invalidate();
        com.velorise.simplemap.client.renderer.MinimapFramebufferRenderer.getInstance().invalidate();
    }

    public void reloadAllRegions() {
        onVisualStyleChanged(true, true);
    }

    /**
     * Surgical style refresh: avoids wiping block-sprite caches, .scvr archives,
     * and live chunk scans when only post-color or slope shading changed.
     */
    public void onVisualStyleChanged(boolean rescanChunks, boolean clearBlockColorCaches) {
        MapSessionManager.getInstance().bumpStyleGeneration();
        if (clearBlockColorCaches) {
            MapTextureManager.getInstance().clearDerivedColorCaches();
            com.velorise.simplemap.client.color.SurfaceColorizer.BlockTextureColorSampler.clearCache();
            MapVisualClassifier.getInstance().clear();
            MapVisualClassifier.MapBlockEntityVisualResolver.getInstance().clear();
            com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager.CaveStateClassifier.getInstance().clear();
        }

        // Do not increment worldGeneration and do not clear any texture/data store.
        // Generation changes are reserved for a real world/dimension replacement.
        SurfaceRegionSourceDatabase.getInstance().invalidateStyle();
        MapTextureManager.getInstance().invalidateStyle(clearBlockColorCaches);
        MapOverviewTextureManager.getInstance().invalidateStyle();
        CaveTextureManager.getInstance().invalidateStyle(clearBlockColorCaches);
        com.velorise.simplemap.client.renderer.FullscreenMapFramebufferRenderer.getInstance().invalidate();
        com.velorise.simplemap.client.renderer.MinimapFramebufferRenderer.getInstance().invalidate();
        MapRenderer.getInstance().clearFullscreenFallback();

        Minecraft mc = Minecraft.getInstance();
        boolean needsLiveRescan = rescanChunks
                || (mc != null && mc.level != null && mc.player != null
                        && CaveMode.isActive(mc) && !hasLocalServerAccess(mc));
        if (needsLiveRescan && mc != null && mc.level != null && mc.player != null) {
            ChunkScanner.getInstance().requestRefresh(mc);
        }
    }

    /** Includes disk regions plus loaded unsaved regions for map-book snapshots. */
    public List<String> getKnownRegionNamesForBook(int maximum) {
        int limit = Math.max(0, maximum);
        TreeSet<String> names = new TreeSet<>();
        File directory = currentDimensionDir;
        if (directory != null) {
            File[] files = directory.listFiles((ignored, name) ->
                    name != null && name.matches("r\\.-?\\d{1,7}\\.-?\\d{1,7}\\.smdat"));
            if (files != null) {
                for (File file : files) names.add(file.getName());
            }
        }
        synchronized (loadedRegions) {
            for (Region region : loadedRegions.values()) {
                if (region.isLoaded() && region.hasAnyData()) {
                    names.add(RegionDataStore.fileName(region.rx, region.rz));
                }
            }
        }
        List<String> result = new ArrayList<>(Math.min(limit, names.size()));
        for (String name : names) {
            if (result.size() >= limit) break;
            result.add(name);
        }
        return result;
    }

    /** Returns a canonical snapshot of a loaded region, including unsaved edits. */
    public RegionDataStore.StoredRegion snapshotStoredRegion(int rx, int rz) {
        synchronized (loadedRegions) {
            Region region = loadedRegions.get(key(rx, rz));
            if (region == null || !region.isLoaded()) return null;
            RegionSnapshot snapshot = region.snapshot();
            return new RegionDataStore.StoredRegion(snapshot.pixels(), snapshot.tints(),
                    snapshot.biomePalette(), snapshot.blockPalette(),
                    snapshot.completeChunks());
        }
    }

    private boolean hasAnySurfaceSmdatFiles(File directory) {
        if (directory != null && directory.isDirectory()) {
            String[] names = directory.list();
            if (names != null) {
                for (String name : names) {
                    if (name != null && name.startsWith("r.") && name.endsWith(".smdat")) {
                        return true;
                    }
                }
            }
        }
        if ("minecraft:overworld".equals(currentDimensionResourceId)
                && currentWorldDir != null && currentWorldDir.isDirectory()) {
            String[] legacy = currentWorldDir.list();
            if (legacy != null) {
                for (String name : legacy) {
                    if (name != null && name.startsWith("r.") && name.endsWith(".smdat")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean hasAnyNonEmptyPixel(long[] pixels) {
        if (pixels == null) return false;
        for (long packed : pixels) {
            if (!MapBlockData.isEmpty(packed)) return true;
        }
        return false;
    }

    private void loadRegionAsync(Region region, File directory, long generation) {
        if (!region.beginLoad()) return;
        // Keep the same Region object in the loaded map while IO is saturated.
        // The system keeps requested regions in a pull queue; repeatedly removing and
        // recreating them wastes allocations and can leave visible holes near the
        // viewport centre.
        MapWorkScheduler.scheduleIo(0L, TimeUnit.MILLISECONDS,
                MapRequestLane.FULLSCREEN, MapWorkScheduler.WorkType.DISK_READ,
                MapRequestLane.FULLSCREEN.priorityBase(), 24,
                () -> isLoadTargetCurrent(region, directory, generation), () -> {
            try {
                SurfaceLoadBuffers loadBuffers = SURFACE_LOAD_BUFFERS.get();
                long[] pixels = loadBuffers.pixels;
                int[] tints = loadBuffers.tints;
                long[] completeChunks = loadBuffers.completeChunks;
                Arrays.fill(pixels, MapBlockData.EMPTY_PACKED);
                Arrays.fill(tints, SurfaceTintData.UNKNOWN);
                Arrays.fill(completeChunks, 0L);
                List<String> biomePalette = new ArrayList<>();
                List<String> blockPalette = new ArrayList<>();
                File loadDir = directory;
                boolean hasSmdat = RegionDataStore.hasFile(loadDir, region.rx, region.rz);
                if (!hasSmdat && "minecraft:overworld".equals(currentDimensionResourceId)
                        && currentWorldDir != null
                        && RegionDataStore.hasFile(currentWorldDir, region.rx, region.rz)) {
                    loadDir = currentWorldDir;
                    hasSmdat = true;
                }
                boolean loaded = hasSmdat && RegionDataStore.load(loadDir, region.rx, region.rz,
                        pixels, tints, completeChunks, biomePalette, blockPalette);
                boolean scrubbedForeign = false;
                boolean scrubbedCorruptPalette = false;
                boolean scrubbedAnvilBoundary = false;
                if (hasSmdat && !loaded) {
                    quarantineRegion(loadDir, region.rx, region.rz, generation,
                            "corrupt", "unreadable");
                } else if (loaded && isLoadTargetCurrent(region, directory, generation)) {
                    scrubbedCorruptPalette = scrubCorruptAnvilPaletteChunks(
                            pixels, tints, completeChunks, blockPalette);
                    if (scrubbedCorruptPalette) {
                        scrubbedForeign = true;
                        MapDebugRecorder.getInstance().event(
                                "SURFACE_REGION_PALETTE_SCRUBBED",
                                "dimension=" + currentDimensionResourceId
                                        + " region=" + region.rx + ',' + region.rz
                                        + " action=scrub_corrupt_palette");
                        com.velorise.simplemap.client.lod.SurfaceLodTree.invalidatePersistentCache();
                        if (!hasAnyNonEmptyPixel(pixels)) {
                            quarantineRegion(loadDir, region.rx, region.rz, generation,
                                    "corrupt-palette", "empty-after-palette-scrub");
                            Arrays.fill(tints, SurfaceTintData.UNKNOWN);
                            Arrays.fill(completeChunks, 0L);
                            biomePalette.clear();
                            blockPalette.clear();
                            loaded = false;
                        }
                    }
                    int scrubOutcome = loaded ? scrubForeignVanillaBiomeChunks(
                            currentDimensionResourceId, pixels, tints,
                            completeChunks, biomePalette) : 0;
                    if (scrubOutcome == 2) {
                        MapDebugRecorder.getInstance().event(
                                "SURFACE_REGION_DIMENSION_MISMATCH",
                                "dimension=" + currentDimensionResourceId
                                        + " region=" + region.rx + ',' + region.rz
                                        + " action=quarantine_and_rebuild");
                        quarantineRegion(loadDir, region.rx, region.rz, generation,
                                "dimension-mismatch", "cross-dimension");
                        Arrays.fill(pixels, MapBlockData.EMPTY_PACKED);
                        Arrays.fill(tints, SurfaceTintData.UNKNOWN);
                        Arrays.fill(completeChunks, 0L);
                        biomePalette.clear();
                        blockPalette.clear();
                        loaded = false;
                        com.velorise.simplemap.client.lod.SurfaceLodTree.invalidatePersistentCache();
                    } else if (scrubOutcome == 1) {
                        scrubbedForeign = true;
                        MapDebugRecorder.getInstance().event(
                                "SURFACE_REGION_DIMENSION_SCRUBBED",
                                "dimension=" + currentDimensionResourceId
                                        + " region=" + region.rx + ',' + region.rz
                                        + " action=scrub_foreign_chunks");
                        com.velorise.simplemap.client.lod.SurfaceLodTree.invalidatePersistentCache();
                    }
                }
                if (!isLoadTargetCurrent(region, directory, generation)) return;
                String dimId = currentDimensionResourceId;
                DimensionMapProfile dimProfile = currentDimensionProfile;
                File initialMcaDir = getMcaDirectory(dimId);
                File initialMcaFile = initialMcaDir != null
                        ? new File(initialMcaDir, "r." + region.rx + "." + region.rz + ".mca") : null;
                long initialMcaMod = (initialMcaFile != null && initialMcaFile.isFile() && initialMcaFile.length() >= 8192L)
                        ? initialMcaFile.lastModified() : -1L;
                long initialMcaLen = initialMcaMod >= 0L ? initialMcaFile.length() : -1L;
                String mcaKey = dimId + "|" + region.rx + "," + region.rz;
                String mcaStamp = initialMcaMod >= 0L ? (initialMcaMod + ":" + initialMcaLen) : "";
                if (scrubbedCorruptPalette) {
                    anvilVerifiedMcaStamps.remove(mcaKey);
                }
                boolean mcaAlreadyVerified = !scrubbedCorruptPalette && !mcaStamp.isEmpty()
                        && mcaStamp.equals(anvilVerifiedMcaStamps.get(mcaKey));

                if (loaded) {
                    // Publish cached .smdat immediately so Surface sharpens in milliseconds
                    // without blocking the 4-thread IO pool on synchronous .mca Zlib scans.
                    region.applyLoadedData(pixels, tints, completeChunks,
                            biomePalette, blockPalette);
                    region.markLoaded();
                    region.completeSourceCompletions();
                    MapTextureManager.getInstance()
                            .markRegionSourceAvailable(region.rx, region.rz);
                    if (scrubbedForeign || loadDir != directory) {
                        markRegionDirty(region.rx, region.rz);
                    }
                    if (initialMcaMod >= 0L) {
                        if (mcaAlreadyVerified) {
                            region.backfilledMcaMod = initialMcaMod;
                            region.backfilledMcaLen = initialMcaLen;
                        } else {
                            scheduleBackgroundAnvilVerify(region, directory, loadDir, generation,
                                    dimId, dimProfile, initialMcaMod, initialMcaLen, mcaKey, mcaStamp,
                                    scrubbedForeign);
                        }
                    }
                } else {
                    boolean backfilledFromAnvil = backfillCeilingSurfaceFromAnvil(
                            region.rx, region.rz, dimId,
                            pixels, tints, completeChunks, biomePalette, blockPalette);
                    if (initialMcaMod >= 0L) {
                        region.backfilledMcaMod = initialMcaMod;
                        region.backfilledMcaLen = initialMcaLen;
                        if (backfilledFromAnvil) {
                            recordAnvilVerifiedMcaStamp(directory, mcaKey, mcaStamp);
                        }
                    }
                    if (!isLoadTargetCurrent(region, directory, generation)) return;
                    if (backfilledFromAnvil) {
                        region.applyLoadedData(pixels, tints, completeChunks,
                                biomePalette, blockPalette);
                        region.markLoaded();
                        region.completeSourceCompletions();
                        MapTextureManager.getInstance()
                                .markRegionSourceAvailable(region.rx, region.rz);
                        markRegionDirty(region.rx, region.rz);
                    } else {
                        region.markLoaded();
                        region.completeSourceCompletions();
                    }
                }
                synchronized (loadedRegions) {
                    evictOldRegions();
                }
            } finally {
                region.finishLoad();
            }
        });
    }

    private void scheduleBackgroundAnvilVerify(Region region, File directory, File loadDir,
            long generation, String dimId, DimensionMapProfile dimProfile,
            long mcaMod, long mcaLen, String mcaKey, String mcaStamp,
            boolean forceVerify) {
        MapWorkScheduler.scheduleIo(50L, TimeUnit.MILLISECONDS,
                MapRequestLane.BACKGROUND, MapWorkScheduler.WorkType.CACHE_MAINTENANCE,
                MapRequestLane.BACKGROUND.priorityBase(), 24,
                () -> isLoadTargetCurrent(region, directory, generation), () -> {
            if (!isLoadTargetCurrent(region, directory, generation)) return;
            if (!forceVerify && !mcaStamp.isEmpty()
                    && mcaStamp.equals(anvilVerifiedMcaStamps.get(mcaKey))) {
                region.backfilledMcaMod = mcaMod;
                region.backfilledMcaLen = mcaLen;
                return;
            }
            SurfaceLoadBuffers loadBuffers = SURFACE_LOAD_BUFFERS.get();
            long[] pixels = loadBuffers.pixels;
            int[] tints = loadBuffers.tints;
            long[] completeChunks = loadBuffers.completeChunks;
            Arrays.fill(pixels, MapBlockData.EMPTY_PACKED);
            Arrays.fill(tints, SurfaceTintData.UNKNOWN);
            Arrays.fill(completeChunks, 0L);
            List<String> biomePalette = new ArrayList<>();
            List<String> blockPalette = new ArrayList<>();
            boolean loaded = RegionDataStore.load(loadDir, region.rx, region.rz,
                    pixels, tints, completeChunks, biomePalette, blockPalette);
            if (!loaded || !isLoadTargetCurrent(region, directory, generation)) return;

            boolean scrubbedCorruptPalette = scrubCorruptAnvilPaletteChunks(
                    pixels, tints, completeChunks, blockPalette);
            if (scrubbedCorruptPalette) {
                com.velorise.simplemap.client.lod.SurfaceLodTree.invalidatePersistentCache();
            }
            boolean scrubbedAnvilBoundary = false;
            if (!isCeilingDimension(dimId, dimProfile) && !"minecraft:the_end".equals(dimId)) {
                scrubbedAnvilBoundary = scrubAndRepairAnvilBoundaryChunks(
                        region.rx, region.rz, dimId,
                        pixels, tints, completeChunks, biomePalette, blockPalette);
                if (scrubbedAnvilBoundary) {
                    com.velorise.simplemap.client.lod.SurfaceLodTree.invalidatePersistentCache();
                    if (!hasAnyNonEmptyPixel(pixels)) {
                        quarantineRegion(loadDir, region.rx, region.rz, generation,
                                "proto-only", "empty-after-proto-scrub");
                        Arrays.fill(tints, SurfaceTintData.UNKNOWN);
                        Arrays.fill(completeChunks, 0L);
                        biomePalette.clear();
                        blockPalette.clear();
                        loaded = false;
                    }
                }
            }
            if (!isLoadTargetCurrent(region, directory, generation)) return;
            boolean backfilledFromAnvil = backfillCeilingSurfaceFromAnvil(
                    region.rx, region.rz, dimId,
                    pixels, tints, completeChunks, biomePalette, blockPalette);
            region.backfilledMcaMod = mcaMod;
            region.backfilledMcaLen = mcaLen;
            if (loaded || backfilledFromAnvil) {
                recordAnvilVerifiedMcaStamp(directory, mcaKey, mcaStamp);
            }
            if (!isLoadTargetCurrent(region, directory, generation)) return;
            if ((scrubbedCorruptPalette || scrubbedAnvilBoundary || backfilledFromAnvil)
                    && (loaded || backfilledFromAnvil)) {
                region.applyLoadedData(pixels, tints, completeChunks,
                        biomePalette, blockPalette);
                MapTextureManager.getInstance()
                        .markRegionSourceAvailable(region.rx, region.rz);
                markRegionDirty(region.rx, region.rz);
            }
        });
    }

    private void loadAnvilVerifiedMcaStamps(File dimDir) {
        if (dimDir == null) return;
        File file = new File(dimDir, ANVIL_VERIFIED_STAMPS_FILE);
        if (!file.isFile()) return;
        synchronized (anvilVerifiedStampsIoLock) {
            try {
                for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                    int eq = line.indexOf('=');
                    if (eq <= 0 || eq >= line.length() - 1) continue;
                    String key = line.substring(0, eq).trim();
                    String val = line.substring(eq + 1).trim();
                    if (!key.isEmpty() && !val.isEmpty()) {
                        anvilVerifiedMcaStamps.put(key, val);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void recordAnvilVerifiedMcaStamp(File dimDir, String key, String stamp) {
        if (key == null || key.isEmpty() || stamp == null || stamp.isEmpty()) return;
        String prev = anvilVerifiedMcaStamps.put(key, stamp);
        if (stamp.equals(prev) || dimDir == null) return;
        synchronized (anvilVerifiedStampsIoLock) {
            File file = new File(dimDir, ANVIL_VERIFIED_STAMPS_FILE);
            File temp = new File(dimDir, ANVIL_VERIFIED_STAMPS_FILE + ".tmp");
            try {
                String dimPrefix = currentDimensionResourceId + "|";
                StringBuilder sb = new StringBuilder(1024);
                for (Map.Entry<String, String> entry : anvilVerifiedMcaStamps.entrySet()) {
                    if (entry.getKey().startsWith(dimPrefix)) {
                        sb.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
                    }
                }
                Files.writeString(temp.toPath(), sb.toString(), StandardCharsets.UTF_8);
                try {
                    Files.move(temp.toPath(), file.toPath(),
                            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Throwable ignored) {
                try {
                    Files.deleteIfExists(temp.toPath());
                } catch (IOException ignored2) {
                }
            }
        }
    }

    public void ensureCeilingSurfaceRegionsBackfilled() {
        ensureCeilingSurfaceRegionsBackfilled(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
    }

    public void ensureCeilingSurfaceRegionsBackfilled(int viewMinRx, int viewMaxRx, int viewMinRz, int viewMaxRz) {
        File directory = currentDimensionDir;
        long generation = worldGeneration.get();
        File mcaDir = getMcaDirectory(currentDimensionResourceId);
        if (directory == null || mcaDir == null) {
            return;
        }
        // Discover Singleplayer .mca regions inside the active viewport and 3x3 around loaded regions
        // so Surface fills out into a full square automatically without waiting for a Cave Mode toggle.
        List<long[]> neighborCoords = new ArrayList<>();
        Set<Long> seenNew = new HashSet<>();
        synchronized (loadedRegions) {
            if (viewMinRx != Integer.MIN_VALUE && viewMaxRx >= viewMinRx && viewMaxRz >= viewMinRz) {
                int spanX = viewMaxRx - viewMinRx + 1;
                int spanZ = viewMaxRz - viewMinRz + 1;
                if (spanX <= 9 && spanZ <= 9) {
                    for (int rz = viewMinRz; rz <= viewMaxRz; rz++) {
                        for (int rx = viewMinRx; rx <= viewMaxRx; rx++) {
                            long k = key(rx, rz);
                            if (!loadedRegions.containsKey(k) && seenNew.add(k)) {
                                File mca = new File(mcaDir, "r." + rx + "." + rz + ".mca");
                                if (mca.isFile() && mca.length() >= 8192L) {
                                    neighborCoords.add(new long[] { rx, rz });
                                }
                            }
                        }
                    }
                }
            }
            for (Region existing : loadedRegions.values()) {
                if (existing == null) continue;
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dz == 0) continue;
                        int nrx = existing.rx + dx;
                        int nrz = existing.rz + dz;
                        long k = key(nrx, nrz);
                        if (!loadedRegions.containsKey(k) && seenNew.add(k)) {
                            File neighborMca = new File(mcaDir, "r." + nrx + "." + nrz + ".mca");
                            if (neighborMca.isFile() && neighborMca.length() >= 8192L) {
                                neighborCoords.add(new long[] { nrx, nrz });
                            }
                        }
                    }
                }
            }
        }
        if (!neighborCoords.isEmpty()) {
            synchronized (regionFileExists) {
                for (long[] pair : neighborCoords) {
                    int nrx = (int) pair[0];
                    int nrz = (int) pair[1];
                    regionFileExists.put(key(nrx, nrz), true);
                    expandKnownRegionBoundsLocked(nrx, nrz);
                }
            }
        }
        for (long[] pair : neighborCoords) {
            getRegion((int) pair[0], (int) pair[1], true);
        }
        backfillSurfaceCornersFromIntegratedServer();

        // Only re-scan already-loaded regions from .mca on disk for ceiling dimensions
        // (e.g. Nether roof). For Overworld/End, live scans and server RAM backfill keep
        // loaded regions current without firing 64-page dirty storms on every .mca autosave.
        if (!isCeilingDimension(currentDimensionResourceId, currentDimensionProfile)) {
            return;
        }

        List<Region> candidates = new ArrayList<>();
        List<long[]> candidateStamps = new ArrayList<>();
        synchronized (loadedRegions) {
            for (Region region : loadedRegions.values()) {
                if (region == null || !region.isLoaded()) continue;
                File mcaFile = new File(mcaDir, "r." + region.rx + "." + region.rz + ".mca");
                if (!mcaFile.isFile() || mcaFile.length() < 8192L) continue;
                long mcaMod = mcaFile.lastModified();
                long mcaLen = mcaFile.length();
                if (mcaMod == region.backfilledMcaMod && mcaLen == region.backfilledMcaLen) {
                    continue;
                }
                region.backfilledMcaMod = mcaMod;
                region.backfilledMcaLen = mcaLen;
                candidates.add(region);
                candidateStamps.add(new long[] { mcaMod, mcaLen });
            }
        }
        for (int i = 0; i < candidates.size(); i++) {
            Region region = candidates.get(i);
            MapWorkScheduler.scheduleIo(0L, TimeUnit.MILLISECONDS,
                    MapRequestLane.FULLSCREEN, MapWorkScheduler.WorkType.DISK_READ,
                    MapRequestLane.FULLSCREEN.priorityBase(), 24,
                    () -> isLoadTargetCurrent(region, directory, generation), () -> {
                        RegionSnapshot snap = region.snapshot();
                        long[] pixels = snap.pixels();
                        int[] tints = snap.tints();
                        long[] completeChunks = snap.completeChunks();
                        List<String> biomePalette = new ArrayList<>(Arrays.asList(snap.biomePalette()));
                        List<String> blockPalette = new ArrayList<>(Arrays.asList(snap.blockPalette()));
                        if (backfillCeilingSurfaceFromAnvil(region.rx, region.rz,
                                currentDimensionResourceId, pixels, tints, completeChunks,
                                biomePalette, blockPalette)
                                && isLoadTargetCurrent(region, directory, generation)) {
                            region.applyLoadedData(pixels, tints, completeChunks,
                                    biomePalette, blockPalette);
                            MapTextureManager.getInstance()
                                    .markRegionSourceAvailable(region.rx, region.rz);
                            markRegionDirty(region.rx, region.rz);
                        }
                    });
        }
    }

    /**
     * Xaero-style Singleplayer corner backfill: reads already-loaded FULL chunks in the
     * IntegratedServer square around the player (which exist in ServerLevel RAM even before
     * Minecraft autosaves .mca to disk and outside the client's circular render distance).
     * Never forces chunk generation and never overwrites live client-scanned pixels.
     */
    public void backfillSurfaceCornersFromIntegratedServer() {
        Minecraft mc = Minecraft.getInstance();
        if (!hasLocalServerAccess(mc)
                || mc.level == null || mc.player == null || !isViewingLiveDimension()) {
            return;
        }
        if (!serverCornerScanInFlight.compareAndSet(false, true)) {
            return;
        }
        final var server = mc.getSingleplayerServer();
        final var liveDimKey = mc.level.dimension();
        final long generation = worldGeneration.get();
        final String dimId = currentDimensionResourceId;
        final boolean ceilingDim = isCeilingDimension(dimId, currentDimensionProfile);
        final boolean isNether = "minecraft:the_nether".equals(dimId);
        final boolean isEnd = "minecraft:the_end".equals(dimId);
        final boolean showFlowers = MapConfig.displayFlowers;
        final int playerCx = mc.player.getBlockX() >> 4;
        final int playerCz = mc.player.getBlockZ() >> 4;
        final int clientRd = Math.max(2, mc.options.getEffectiveRenderDistance());

        try {
            server.execute(() -> {
                boolean hitBudget = false;
                int scannedChunks = 0;
                try {
                    if (generation != worldGeneration.get()) return;
                    net.minecraft.server.level.ServerLevel serverLevel = server.getLevel(liveDimKey);
                    if (serverLevel == null) return;
                    var chunkSource = serverLevel.getChunkSource();
                    int serverVd = server.getPlayerList() != null
                            ? server.getPlayerList().getViewDistance() : clientRd;
                    int radius = Math.min(24, Math.max(clientRd, serverVd) + 1);
                    int minY = serverLevel.getMinY();
                    int maxY = serverLevel.getMaxY();
                    MapVisualClassifier classifier = MapVisualClassifier.getInstance();
                    short[] topYs = new short[256];
                    short[] floorYs = new short[256];
                    byte[] flagsArr = new byte[256];
                    String[] blkNames = new String[256];
                    String[] bioNames = new String[256];
                    net.minecraft.core.BlockPos.MutableBlockPos mPos =
                            new net.minecraft.core.BlockPos.MutableBlockPos();
                    java.util.Set<Long> dirtyRegionKeys = new java.util.HashSet<>();
                    java.util.List<int[]> dirtyChunks = new java.util.ArrayList<>();
                    long deadlineNanos = System.nanoTime() + 12_000_000L;

                    // Scan outward in concentric Chebyshev square rings (Xaero-style)
                    // and chain a follow-up pass when the per-tick budget is hit so
                    // no corner strips or outer pages are left behind.
                    outer:
                    for (int ring = 0; ring <= radius; ring++) {
                        int sideLen = ring == 0 ? 1 : (ring * 8);
                        for (int step = 0; step < sideLen; step++) {
                            if (scannedChunks >= 128 || System.nanoTime() >= deadlineNanos) {
                                hitBudget = true;
                                break outer;
                            }
                            if (generation != worldGeneration.get()) return;
                            int dx;
                            int dz;
                            if (ring == 0) {
                                dx = 0;
                                dz = 0;
                            } else if (step < ring * 2) {
                                dx = -ring + step;
                                dz = -ring;
                            } else if (step < ring * 4) {
                                dx = ring;
                                dz = -ring + (step - ring * 2);
                            } else if (step < ring * 6) {
                                dx = ring - (step - ring * 4);
                                dz = ring;
                            } else {
                                dx = -ring;
                                dz = ring - (step - ring * 6);
                            }
                            int cx = playerCx + dx;
                            int cz = playerCz + dz;
                            int rx = cx >> 5;
                            int rz = cz >> 5;
                            int localCx = cx & 31;
                            int localCz = cz & 31;
                            Region region = getRegion(rx, rz, true);
                            if (region == null || !region.isLoaded()
                                    || (region.isChunkComplete(localCx, localCz)
                                            && (isEnd || region.knownSurfaceColumnCount(localCx, localCz) > 0))) {
                                continue;
                            }
                            net.minecraft.world.level.chunk.LevelChunk chunk =
                                    chunkSource.getChunkNow(cx, cz);
                            if (chunk == null) continue;

                            // Any LevelChunk returned by ServerChunkCache.getChunkNow is already FULL
                            // (features/trees complete). Mark complete immediately so outer-ring chunks
                            // render as a crisp square instead of staying black waiting for a 9th neighbor.
                            boolean allNeighborsLoaded = true;

                            Arrays.fill(blkNames, null);
                            Arrays.fill(bioNames, null);
                            boolean chunkFilled = false;
                            int baseWorldX = cx << 4;
                            int baseWorldZ = cz << 4;

                            for (int lz = 0; lz < 16; lz++) {
                                int srcRow = lz << 4;
                                int wz = baseWorldZ + lz;
                                for (int lx = 0; lx < 16; lx++) {
                                    int srcIdx = srcRow + lx;
                                    int wx = baseWorldX + lx;
                                    if (ceilingDim) {
                                        int topSearch = Math.min(maxY, 143);
                                        int botSearch = Math.max(minY, 123);
                                        for (int wy = topSearch; wy >= botSearch; wy--) {
                                            mPos.set(wx, wy, wz);
                                            net.minecraft.world.level.block.state.BlockState st =
                                                    chunk.getBlockState(mPos);
                                            if (st.isAir()) continue;
                                            String bName = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                                                    .getKey(st.getBlock()).toString();
                                            if (isAirOrBarrierBlockName(bName)) continue;
                                            String bio = "minecraft:nether_wastes";
                                            var bHolder = chunk.getNoiseBiome(wx >> 2, wy >> 2, wz >> 2);
                                            var keyOpt = bHolder.unwrapKey();
                                            if (keyOpt.isPresent()) {
                                                bio = keyOpt.get().identifier().toString();
                                            }
                                            if ("minecraft:plains".equals(bio)) bio = "minecraft:nether_wastes";
                                            mPos.set(wx, Math.min(maxY, wy + 1), wz);
                                            int bLight = Math.max(
                                                    serverLevel.getBrightness(
                                                            net.minecraft.world.level.LightLayer.BLOCK, mPos),
                                                    st.getLightEmission());
                                            topYs[srcIdx] = (short) wy;
                                            floorYs[srcIdx] = (short) wy;
                                            flagsArr[srcIdx] = (byte) (Math.max(0, Math.min(15, bLight)) & 0x0F);
                                            blkNames[srcIdx] = bName;
                                            bioNames[srcIdx] = bio;
                                            chunkFilled = true;
                                            break;
                                        }
                                        continue;
                                    }

                                    int topStart = Math.min(maxY, Math.max(
                                            chunk.getHeight(
                                                    net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
                                                    lx, lz),
                                            chunk.getHeight(
                                                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                                                    lx, lz)) + 1);
                                    boolean inWater = false;
                                    int waterTopY = Integer.MIN_VALUE;
                                    String waterBio = null;
                                    int waterLight = 0;
                                    int foundY = Integer.MIN_VALUE;
                                    int floorY = Integer.MIN_VALUE;
                                    String blockName = null;
                                    String biomeName = null;
                                    int blockLight = 0;
                                    MapVisualClassifier.VisualInfo surfaceVisual = null;

                                    for (int wy = topStart; wy >= minY; wy--) {
                                        mPos.set(wx, wy, wz);
                                        net.minecraft.world.level.block.state.BlockState st =
                                                chunk.getBlockState(mPos);
                                        if (st.isAir()) continue;
                                        String candidate = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                                                .getKey(st.getBlock()).toString();
                                        if (isAirOrBarrierBlockName(candidate)) continue;
                                        MapVisualClassifier.VisualInfo vInfo = classifier.info(candidate);
                                        boolean isWater = vInfo.water()
                                                || "minecraft:water".equals(candidate)
                                                || "minecraft:bubble_column".equals(candidate)
                                                || "minecraft:kelp".equals(candidate)
                                                || "minecraft:kelp_plant".equals(candidate)
                                                || "minecraft:seagrass".equals(candidate)
                                                || "minecraft:tall_seagrass".equals(candidate);
                                        if (isWater) {
                                            if (!inWater) {
                                                inWater = true;
                                                waterTopY = wy;
                                                var bHolder = chunk.getNoiseBiome(wx >> 2, wy >> 2, wz >> 2);
                                                var keyOpt = bHolder.unwrapKey();
                                                if (keyOpt.isPresent()) waterBio = keyOpt.get().identifier().toString();
                                                mPos.set(wx, Math.min(maxY, wy + 1), wz);
                                                waterLight = serverLevel.getBrightness(
                                                        net.minecraft.world.level.LightLayer.BLOCK, mPos);
                                            }
                                            continue;
                                        }
                                        if (!classifier.isVisibleSurfaceId(candidate, showFlowers)) {
                                            continue;
                                        }
                                        if (inWater) {
                                            floorY = wy;
                                            blockName = candidate;
                                            if (waterBio == null || waterBio.isBlank()) {
                                                var bHolder = chunk.getNoiseBiome(wx >> 2, wy >> 2, wz >> 2);
                                                var keyOpt = bHolder.unwrapKey();
                                                if (keyOpt.isPresent()) waterBio = keyOpt.get().identifier().toString();
                                            }
                                            break;
                                        }
                                        foundY = wy;
                                        floorY = wy;
                                        blockName = candidate;
                                        var bHolder = chunk.getNoiseBiome(wx >> 2, wy >> 2, wz >> 2);
                                        var keyOpt = bHolder.unwrapKey();
                                        if (keyOpt.isPresent()) biomeName = keyOpt.get().identifier().toString();
                                        mPos.set(wx, Math.min(maxY, wy + 1), wz);
                                        blockLight = Math.max(
                                                serverLevel.getBrightness(
                                                        net.minecraft.world.level.LightLayer.BLOCK, mPos),
                                                st.getLightEmission());
                                        surfaceVisual = vInfo;
                                        break;
                                    }

                                    int resultFlags;
                                    if (inWater) {
                                        foundY = waterTopY;
                                        if (blockName == null) {
                                            floorY = waterTopY - 1;
                                            blockName = "minecraft:stone";
                                        }
                                        biomeName = waterBio;
                                        blockLight = waterLight;
                                        resultFlags = (Math.max(0, Math.min(15, blockLight)) & 0x0F) | 0x20;
                                    } else if (foundY != Integer.MIN_VALUE && blockName != null) {
                                        boolean fluid = surfaceVisual != null && surfaceVisual.fluid();
                                        boolean glowing = (surfaceVisual != null && surfaceVisual.emissive())
                                                || "minecraft:lava".equals(blockName)
                                                || "minecraft:magma_block".equals(blockName)
                                                || "minecraft:glowstone".equals(blockName)
                                                || "minecraft:shroomlight".equals(blockName)
                                                || "minecraft:sea_lantern".equals(blockName);
                                        boolean flower = surfaceVisual != null && surfaceVisual.flower();
                                        boolean leaves = surfaceVisual != null && surfaceVisual.leaves();
                                        resultFlags = Math.max(0, Math.min(15, blockLight)) & 0x0F;
                                        if (glowing) resultFlags |= 0x10;
                                        if (fluid) resultFlags |= 0x20;
                                        if (flower) resultFlags |= 0x40;
                                        if (leaves) resultFlags |= 0x80;
                                    } else {
                                        continue;
                                    }

                                    if (biomeName == null || biomeName.isBlank()) {
                                        biomeName = isNether ? "minecraft:nether_wastes"
                                                : (isEnd ? "minecraft:the_end" : "minecraft:plains");
                                    } else if ("minecraft:plains".equals(biomeName)) {
                                        if (isNether) biomeName = "minecraft:nether_wastes";
                                        else if (isEnd) biomeName = "minecraft:the_end";
                                    }
                                    topYs[srcIdx] = (short) foundY;
                                    floorYs[srcIdx] = (short) floorY;
                                    flagsArr[srcIdx] = (byte) resultFlags;
                                    blkNames[srcIdx] = blockName;
                                    bioNames[srcIdx] = biomeName;
                                    chunkFilled = true;
                                }
                            }

                            if ((chunkFilled || isEnd)
                                    && region.applyServerCornerChunk(localCx, localCz,
                                            topYs, floorYs, flagsArr, blkNames, bioNames,
                                            allNeighborsLoaded)) {
                                dirtyRegionKeys.add(key(rx, rz));
                                dirtyChunks.add(new int[] { cx, cz, rx, rz, (localCz << 5) | localCx });
                            }
                            scannedChunks++;
                        }
                    }

                    if (!dirtyChunks.isEmpty() && generation == worldGeneration.get()) {
                        for (long rk : dirtyRegionKeys) {
                            int drx = (int) (rk >> 32);
                            int drz = (int) rk;
                            markRegionStorageDirty(drx, drz);
                            MapOverviewTextureManager.getInstance().markSurfaceRegionDirty(drx, drz);
                        }
                        final java.util.List<int[]> publishList = new java.util.ArrayList<>(dirtyChunks);
                        mc.execute(() -> {
                            if (generation != worldGeneration.get()) return;
                            RevisionStamp activeStamp = MapSessionManager.getInstance().activeStamp();
                            SurfaceRegionSourceDatabase sourceDb = SurfaceRegionSourceDatabase.getInstance();
                            MapTextureManager texMgr = MapTextureManager.getInstance();
                            for (int[] c : publishList) {
                                if (activeStamp != null) {
                                    sourceDb.markChunkDirty(c[2], c[3], c[4]);
                                    if (!sourceDb.publishCompletedChunk(activeStamp, c[0], c[1], MapRequestLane.FULLSCREEN)) {
                                        texMgr.markPageDirtyForChunk(c[0], c[1]);
                                    }
                                } else {
                                    texMgr.markPageDirtyForChunk(c[0], c[1]);
                                }
                            }
                        });
                    }
                } catch (Throwable ignored) {
                } finally {
                    serverCornerScanInFlight.set(false);
                    if (hitBudget && scannedChunks > 0 && generation == worldGeneration.get()) {
                        mc.execute(this::backfillSurfaceCornersFromIntegratedServer);
                    }
                }
            });
        } catch (Throwable ignored) {
            serverCornerScanInFlight.set(false);
        }
    }

    private static net.minecraft.nbt.CompoundTag readChunkCompoundTagFromRaf(
            java.io.RandomAccessFile raf, byte[] header,
            SurfaceLoadBuffers loadBuf, int chunkIndex) throws java.io.IOException {
        int offset = chunkIndex * 4;
        int sectorOffset = ((header[offset] & 0xFF) << 16)
                | ((header[offset + 1] & 0xFF) << 8)
                | (header[offset + 2] & 0xFF);
        int sectorCount = header[offset + 3] & 0xFF;
        if (sectorOffset < 2 || sectorCount == 0) return null;
        long byteOffset = (long) sectorOffset * 4096L;
        if (byteOffset + 5 > raf.length()) return null;
        raf.seek(byteOffset);
        int length = raf.readInt();
        if (length <= 1 || length > sectorCount * 4096) return null;
        byte compressionType = raf.readByte();
        int dataLength = length - 1;
        byte[] chunkDataBuffer = loadBuf.mcaChunkData;
        if (chunkDataBuffer.length < dataLength) {
            chunkDataBuffer = new byte[Math.max(dataLength, chunkDataBuffer.length * 2)];
            loadBuf.mcaChunkData = chunkDataBuffer;
        }
        raf.readFully(chunkDataBuffer, 0, dataLength);
        java.io.InputStream in;
        if (compressionType == 2) {
            in = new java.util.zip.InflaterInputStream(
                    new java.io.ByteArrayInputStream(chunkDataBuffer, 0, dataLength));
        } else if (compressionType == 1) {
            in = new java.util.zip.GZIPInputStream(
                    new java.io.ByteArrayInputStream(chunkDataBuffer, 0, dataLength));
        } else if (compressionType == 3) {
            in = new java.io.ByteArrayInputStream(chunkDataBuffer, 0, dataLength);
        } else {
            return null;
        }
        try (java.io.DataInputStream dis = new java.io.DataInputStream(in)) {
            return net.minecraft.nbt.NbtIo.read(dis, net.minecraft.nbt.NbtAccounter.unlimitedHeap());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isAuthoritativeFullChunkStatus(net.minecraft.nbt.CompoundTag tag) {
        if (tag == null) return false;
        String status = "";
        //? if >=1.21.11 {
        net.minecraft.nbt.CompoundTag retro = tag.getCompound("below_zero_retrogen").orElse(null);
        if (retro != null) {
            status = retro.getString("target_status").orElse("");
        }
        if (status == null || status.isEmpty()) {
            status = tag.getString("Status").orElse("");
            if (status.isEmpty()) {
                status = tag.getString("status").orElse("");
            }
            if (status.isEmpty()) {
                net.minecraft.nbt.CompoundTag levelTag = tag.getCompound("Level").orElse(null);
                if (levelTag != null) {
                    status = levelTag.getString("Status").orElse("");
                }
            }
        }
        //?} else {
        /*if (tag.contains("below_zero_retrogen", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            net.minecraft.nbt.CompoundTag retro = tag.getCompound("below_zero_retrogen");
            if (retro.contains("target_status", net.minecraft.nbt.Tag.TAG_STRING)) {
                status = retro.getString("target_status");
            }
        }
        if (status == null || status.isEmpty()) {
            if (tag.contains("Status", net.minecraft.nbt.Tag.TAG_STRING)) {
                status = tag.getString("Status");
            } else if (tag.contains("Level", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
                net.minecraft.nbt.CompoundTag levelTag = tag.getCompound("Level");
                if (levelTag.contains("Status", net.minecraft.nbt.Tag.TAG_STRING)) {
                    status = levelTag.getString("Status");
                }
            }
        }*/
        //?}
        if (status == null || status.isEmpty()) return false;
        String normalized = status.trim().toLowerCase(java.util.Locale.ROOT);
        return "minecraft:full".equals(normalized) || "full".equals(normalized);
    }

    private static boolean isInRegionAnvilChunkFull(java.io.RandomAccessFile raf,
            byte[] header, SurfaceLoadBuffers loadBuf, byte[] statusCache,
            net.minecraft.nbt.CompoundTag[] tagCache, int cx, int cz) {
        int chunkIndex = (cz << 5) | cx;
        byte cached = statusCache[chunkIndex];
        if (cached != 0) return cached > 0;
        net.minecraft.nbt.CompoundTag tag = null;
        try {
            tag = readChunkCompoundTagFromRaf(raf, header, loadBuf, chunkIndex);
        } catch (Throwable ignored) {
        }
        tagCache[chunkIndex] = tag;
        boolean full = isAuthoritativeFullChunkStatus(tag);
        statusCache[chunkIndex] = (byte) (full ? 1 : -1);
        return full;
    }

    private static boolean isCrossRegionAnvilChunkFull(File mcaDir, int worldChunkX,
            int worldChunkZ, SurfaceLoadBuffers loadBuf,
            Map<Long, Boolean> crossRegionFullCache) {
        long chunkKey = ((long) worldChunkX << 32) | (worldChunkZ & 0xFFFF_FFFFL);
        Boolean cached = crossRegionFullCache.get(chunkKey);
        if (cached != null) return cached;
        int nRx = worldChunkX >> 5;
        int nRz = worldChunkZ >> 5;
        int nCx = worldChunkX & 31;
        int nCz = worldChunkZ & 31;
        File neighborMca = new File(mcaDir, "r." + nRx + "." + nRz + ".mca");
        boolean full = false;
        if (neighborMca.isFile() && neighborMca.length() >= 8192L) {
            try (java.io.RandomAccessFile nRaf = new java.io.RandomAccessFile(neighborMca, "r")) {
                byte[] nHeader = new byte[4096];
                nRaf.readFully(nHeader);
                net.minecraft.nbt.CompoundTag nTag = readChunkCompoundTagFromRaf(
                        nRaf, nHeader, loadBuf, (nCz << 5) | nCx);
                full = isAuthoritativeFullChunkStatus(nTag);
            } catch (Throwable ignored) {
                full = false;
            }
        }
        crossRegionFullCache.put(chunkKey, full);
        return full;
    }

    private static boolean isAnvilChunkAndNeighborsFullOnDemand(
            File mcaDir, int rx, int rz, java.io.RandomAccessFile raf,
            byte[] header, SurfaceLoadBuffers loadBuf, byte[] statusCache,
            net.minecraft.nbt.CompoundTag[] tagCache,
            Map<Long, Boolean> crossRegionFullCache, int cx, int cz) {
        if (!isInRegionAnvilChunkFull(raf, header, loadBuf, statusCache, tagCache, cx, cz)) {
            return false;
        }
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = cx + dx;
                int nz = cz + dz;
                if (nx >= 0 && nx < 32 && nz >= 0 && nz < 32) {
                    if (!isInRegionAnvilChunkFull(raf, header, loadBuf,
                            statusCache, tagCache, nx, nz)) {
                        return false;
                    }
                } else {
                    int worldChunkX = (rx << 5) + nx;
                    int worldChunkZ = (rz << 5) + nz;
                    if (!isCrossRegionAnvilChunkFull(mcaDir, worldChunkX, worldChunkZ,
                            loadBuf, crossRegionFullCache)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean mcaTagHasLeavesInSections(net.minecraft.nbt.CompoundTag tag,
            MapVisualClassifier classifier) {
        //? if >=1.21.11 {
        if (tag == null) return false;
        net.minecraft.nbt.ListTag sections = tag.getList("sections").orElse(null);
        if (sections == null) return false;
        for (int i = 0; i < sections.size(); i++) {
            net.minecraft.nbt.CompoundTag st = sections.getCompound(i).orElse(null);
            if (st == null) continue;
            net.minecraft.nbt.CompoundTag bs = st.getCompound("block_states").orElse(null);
            if (bs == null) continue;
            net.minecraft.nbt.ListTag pal = bs.getList("palette").orElse(null);
            if (pal == null) continue;
            for (int p = 0; p < pal.size(); p++) {
                String name = readPaletteBlockName(pal, p, "");
                if (name != null && !name.isEmpty() && classifier.info(name).leaves()) {
                    return true;
                }
            }
        }
        //?} else {
        /*if (tag == null || !tag.contains("sections", net.minecraft.nbt.Tag.TAG_LIST)) return false;
        net.minecraft.nbt.ListTag sections = tag.getList("sections", net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int i = 0; i < sections.size(); i++) {
            net.minecraft.nbt.CompoundTag st = sections.getCompound(i);
            if (!st.contains("block_states", net.minecraft.nbt.Tag.TAG_COMPOUND)) continue;
            net.minecraft.nbt.CompoundTag bs = st.getCompound("block_states");
            if (!bs.contains("palette", net.minecraft.nbt.Tag.TAG_LIST)) continue;
            net.minecraft.nbt.ListTag pal = bs.getList("palette", net.minecraft.nbt.Tag.TAG_COMPOUND);
            for (int p = 0; p < pal.size(); p++) {
                String name = readPaletteBlockName(pal, p, "");
                if (name != null && !name.isEmpty() && classifier.info(name).leaves()) {
                    return true;
                }
            }
        }*/
        //?}
        return false;
    }

    private static boolean reconstructOpenChunkFromAnvilTag(
            net.minecraft.nbt.CompoundTag tag, boolean isNether, boolean isEnd,
            boolean showFlowers, MapVisualClassifier classifier,
            List<String> biomePalette, Map<String, Integer> biomeMap,
            List<String> blockPalette, Map<String, Integer> blockMap,
            long[] outChunkPixels, int[] outChunkTints) {
        Arrays.fill(outChunkPixels, MapBlockData.EMPTY_PACKED);
        Arrays.fill(outChunkTints, SurfaceTintData.UNKNOWN);
        //? if >=1.21.11 {
        if (tag == null) return false;
        net.minecraft.nbt.ListTag sections = tag.getList("sections").orElse(null);
        if (sections == null || sections.isEmpty()) return false;
        int minSecY = Integer.MAX_VALUE;
        int maxSecY = Integer.MIN_VALUE;
        for (int i = 0; i < sections.size(); i++) {
            net.minecraft.nbt.CompoundTag st = sections.getCompound(i).orElse(null);
            if (st == null || isAllAirSection(st)) continue;
            int sy = st.getByte("Y").orElse((byte) 0);
            if (sy < minSecY) minSecY = sy;
            if (sy > maxSecY) maxSecY = sy;
        }
        if (minSecY > maxSecY) return isEnd;
        int secSpan = maxSecY - minSecY + 1;
        if (secSpan <= 0 || secSpan > 64) return false;
        net.minecraft.nbt.CompoundTag[] secTags = new net.minecraft.nbt.CompoundTag[secSpan];
        AnvilRoofSection[] decodedSecs = new AnvilRoofSection[secSpan];
        for (int i = 0; i < sections.size(); i++) {
            net.minecraft.nbt.CompoundTag st = sections.getCompound(i).orElse(null);
            if (st == null) continue;
            int sy = st.getByte("Y").orElse((byte) 0);
            if (sy >= minSecY && sy <= maxSecY && !isAllAirSection(st)) {
                secTags[sy - minSecY] = st;
            }
        }
        //?} else {
        /*if (tag == null || !tag.contains("sections", net.minecraft.nbt.Tag.TAG_LIST)) return false;
        net.minecraft.nbt.ListTag sections = tag.getList("sections", net.minecraft.nbt.Tag.TAG_COMPOUND);
        if (sections.isEmpty()) return false;
        int minSecY = Integer.MAX_VALUE;
        int maxSecY = Integer.MIN_VALUE;
        for (int i = 0; i < sections.size(); i++) {
            net.minecraft.nbt.CompoundTag st = sections.getCompound(i);
            if (isAllAirSection(st)) continue;
            int sy = st.getByte("Y");
            if (sy < minSecY) minSecY = sy;
            if (sy > maxSecY) maxSecY = sy;
        }
        if (minSecY > maxSecY) return isEnd;
        int secSpan = maxSecY - minSecY + 1;
        if (secSpan <= 0 || secSpan > 64) return false;
        net.minecraft.nbt.CompoundTag[] secTags = new net.minecraft.nbt.CompoundTag[secSpan];
        AnvilRoofSection[] decodedSecs = new AnvilRoofSection[secSpan];
        for (int i = 0; i < sections.size(); i++) {
            net.minecraft.nbt.CompoundTag st = sections.getCompound(i);
            int sy = st.getByte("Y");
            if (sy >= minSecY && sy <= maxSecY && !isAllAirSection(st)) {
                secTags[sy - minSecY] = st;
            }
        }*/
        //?}

        boolean chunkFilled = false;
        for (int lz = 0; lz < 16; lz++) {
            int row = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                int idx = row + lx;
                int foundY = Integer.MIN_VALUE;
                int floorY = Integer.MIN_VALUE;
                String blockName = null;
                String biomeName = null;
                int blockLight = 0;
                boolean inWater = false;
                int waterTopY = Integer.MIN_VALUE;
                String waterBiomeName = null;
                int waterLight = 0;
                String floorBlockName = null;
                MapVisualClassifier.VisualInfo surfaceVisual = null;

                sectionLoop:
                for (int sy = maxSecY; sy >= minSecY; sy--) {
                    AnvilRoofSection sec = getOrDecodeSection(
                            sy, minSecY, secTags, decodedSecs);
                    if (sec == null) continue;
                    for (int ly = 15; ly >= 0; ly--) {
                        String candidate = sec.getBlockName(lx, ly, lz);
                        if (isAirOrBarrierBlockName(candidate)) continue;
                        MapVisualClassifier.VisualInfo vInfo = classifier.info(candidate);
                        int worldY = (sy << 4) + ly;
                        boolean isWater = vInfo.water()
                                || "minecraft:water".equals(candidate)
                                || "minecraft:bubble_column".equals(candidate)
                                || "minecraft:kelp".equals(candidate)
                                || "minecraft:kelp_plant".equals(candidate)
                                || "minecraft:seagrass".equals(candidate)
                                || "minecraft:tall_seagrass".equals(candidate);
                        if (isWater) {
                            if (!inWater) {
                                inWater = true;
                                waterTopY = worldY;
                                waterBiomeName = sec.getBiomeName(lx, ly, lz);
                                waterLight = sampleAnvilBlockLightAbove(
                                        sy, ly, lx, lz, minSecY, maxSecY,
                                        secTags, decodedSecs);
                            }
                            continue;
                        }
                        if (!classifier.isVisibleSurfaceId(candidate, showFlowers)) {
                            continue;
                        }
                        if (inWater) {
                            floorY = worldY;
                            floorBlockName = candidate;
                            if (waterBiomeName == null || waterBiomeName.isBlank()) {
                                waterBiomeName = sec.getBiomeName(lx, ly, lz);
                            }
                            break sectionLoop;
                        }
                        foundY = worldY;
                        floorY = worldY;
                        blockName = candidate;
                        biomeName = sec.getBiomeName(lx, ly, lz);
                        blockLight = sampleAnvilBlockLightAbove(
                                sy, ly, lx, lz, minSecY, maxSecY,
                                secTags, decodedSecs);
                        surfaceVisual = vInfo;
                        break sectionLoop;
                    }
                }

                int resultFlags;
                if (inWater) {
                    foundY = waterTopY;
                    if (floorBlockName == null) {
                        floorY = waterTopY - 1;
                        blockName = "minecraft:stone";
                    } else {
                        blockName = floorBlockName;
                    }
                    biomeName = waterBiomeName;
                    blockLight = waterLight;
                    resultFlags = (Math.max(0, Math.min(15, blockLight)) & 0x0F) | 0x20;
                } else if (foundY != Integer.MIN_VALUE && blockName != null) {
                    boolean fluid = surfaceVisual != null && surfaceVisual.fluid();
                    boolean glowing = (surfaceVisual != null && surfaceVisual.emissive())
                            || "minecraft:lava".equals(blockName)
                            || "minecraft:magma_block".equals(blockName)
                            || "minecraft:glowstone".equals(blockName)
                            || "minecraft:shroomlight".equals(blockName)
                            || "minecraft:sea_lantern".equals(blockName);
                    boolean flower = surfaceVisual != null && surfaceVisual.flower();
                    boolean leaves = surfaceVisual != null && surfaceVisual.leaves();
                    resultFlags = Math.max(0, Math.min(15, blockLight)) & 0x0F;
                    if (glowing) resultFlags |= 0x10;
                    if (fluid) resultFlags |= 0x20;
                    if (flower) resultFlags |= 0x40;
                    if (leaves) resultFlags |= 0x80;
                } else {
                    continue;
                }

                if (biomeName == null || biomeName.isBlank()) {
                    biomeName = isNether ? "minecraft:nether_wastes"
                            : (isEnd ? "minecraft:the_end" : "minecraft:plains");
                } else if ("minecraft:plains".equals(biomeName)) {
                    if (isNether) biomeName = "minecraft:nether_wastes";
                    else if (isEnd) biomeName = "minecraft:the_end";
                }
                int blkIdx = internPaletteEntry(blockName, blockPalette, blockMap, 65534);
                int bioIdx = internPaletteEntry(biomeName, biomePalette, biomeMap, 254);
                outChunkPixels[idx] = MapBlockData.packRaw(
                        (short) foundY, (short) blkIdx, (byte) bioIdx,
                        (byte) resultFlags, (short) floorY);
                outChunkTints[idx] = SurfaceTintData.NONE;
                chunkFilled = true;
            }
        }
        return chunkFilled || isEnd;
    }

    /**
     * Self-heals existing .smdat regions that were previously polluted by Anvil
     * proto-chunk backfill before feature/tree generation completed:
     * 1) Scrubs any chunk in .smdat whose corresponding .mca chunk (or 8-neighbor ring)
     *    has not reached Status = "minecraft:full".
     * 2) Upgrades any 8-neighbor-full chunk in .smdat that was captured as bald terrain
     *    before its tree canopies populated in .mca.
     */
    private boolean scrubAndRepairAnvilBoundaryChunks(int rx, int rz, String dimensionId,
            long[] pixels, int[] tints, long[] completeChunks,
            List<String> biomePalette, List<String> blockPalette) {
        if (pixels == null || tints == null || completeChunks == null) return false;
        File mcaDir = getMcaDirectory(dimensionId);
        if (mcaDir == null) return false;
        File mcaFile = new File(mcaDir, "r." + rx + "." + rz + ".mca");
        if (!mcaFile.isFile() || mcaFile.length() < 8192L) return false;

        boolean isNether = "minecraft:the_nether".equals(dimensionId);
        boolean isEnd = "minecraft:the_end".equals(dimensionId);
        boolean showFlowers = MapConfig.displayFlowers;
        MapVisualClassifier classifier = MapVisualClassifier.getInstance();
        Map<String, Integer> biomeMap = new HashMap<>();
        for (int i = 0; i < biomePalette.size(); i++) biomeMap.put(biomePalette.get(i), i);
        Map<String, Integer> blockMap = new HashMap<>();
        for (int i = 0; i < blockPalette.size(); i++) blockMap.put(blockPalette.get(i), i);

        boolean modified = false;
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(mcaFile, "r")) {
            SurfaceLoadBuffers loadBuf = SURFACE_LOAD_BUFFERS.get();
            byte[] header = loadBuf.mcaHeader;
            raf.readFully(header);
            byte[] statusCache = new byte[32 * 32];
            net.minecraft.nbt.CompoundTag[] tagCache = new net.minecraft.nbt.CompoundTag[32 * 32];
            Map<Long, Boolean> crossRegionFullCache = new HashMap<>();
            long[] tempChunkPixels = new long[16 * 16];
            int[] tempChunkTints = new int[16 * 16];

            for (int cz = 0; cz < 32; cz++) {
                int baseZ = cz << 4;
                for (int cx = 0; cx < 32; cx++) {
                    int chunkIndex = (cz << 5) | cx;
                    int baseX = cx << 4;
                    boolean markedComplete = SurfaceChunkCoverage.isComplete(completeChunks, chunkIndex);
                    boolean hasPixels = false;
                    int existingLeaves = 0;
                    for (int lz = 0; lz < 16; lz++) {
                        int row = (baseZ + lz) * 512 + baseX;
                        for (int lx = 0; lx < 16; lx++) {
                            long packed = pixels[row + lx];
                            if (!MapBlockData.isEmpty(packed)) {
                                hasPixels = true;
                                if (MapBlockData.isLeaves(packed)) existingLeaves++;
                            }
                        }
                    }
                    if (!markedComplete && !hasPixels) continue;

                    boolean readyInAnvil = isInRegionAnvilChunkFull(
                            raf, header, loadBuf, statusCache, tagCache, cx, cz);
                    if (!readyInAnvil) {
                        SurfaceChunkCoverage.clearComplete(completeChunks, chunkIndex);
                        for (int lz = 0; lz < 16; lz++) {
                            int row = (baseZ + lz) * 512 + baseX;
                            for (int lx = 0; lx < 16; lx++) {
                                pixels[row + lx] = MapBlockData.EMPTY_PACKED;
                                tints[row + lx] = SurfaceTintData.UNKNOWN;
                            }
                        }
                        modified = true;
                        continue;
                    }

                    net.minecraft.nbt.CompoundTag tag = tagCache[chunkIndex];
                    if (tag != null && mcaTagHasLeavesInSections(tag, classifier)) {
                        if (reconstructOpenChunkFromAnvilTag(tag, isNether, isEnd,
                                showFlowers, classifier, biomePalette, biomeMap,
                                blockPalette, blockMap, tempChunkPixels, tempChunkTints)) {
                            int reconstructedLeaves = 0;
                            for (int i = 0; i < 256; i++) {
                                long p = tempChunkPixels[i];
                                if (!MapBlockData.isEmpty(p) && MapBlockData.isLeaves(p)) {
                                    reconstructedLeaves++;
                                }
                            }
                            if (reconstructedLeaves > existingLeaves) {
                                for (int lz = 0; lz < 16; lz++) {
                                    int dstRow = (baseZ + lz) * 512 + baseX;
                                    int srcRow = lz << 4;
                                    for (int lx = 0; lx < 16; lx++) {
                                        long p = tempChunkPixels[srcRow + lx];
                                        if (!MapBlockData.isEmpty(p)) {
                                            pixels[dstRow + lx] = p;
                                            tints[dstRow + lx] = tempChunkTints[srcRow + lx];
                                        }
                                    }
                                }
                                SurfaceChunkCoverage.markComplete(completeChunks, chunkIndex);
                                modified = true;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return modified;
    }

    private boolean backfillCeilingSurfaceFromAnvil(int rx, int rz, String dimensionId,
            long[] pixels, int[] tints, long[] completeChunks,
            List<String> biomePalette, List<String> blockPalette) {
        if (pixels == null || tints == null || completeChunks == null) return false;
        boolean ceilingDim = isCeilingDimension(dimensionId, currentDimensionProfile);
        boolean isNether = "minecraft:the_nether".equals(dimensionId);
        boolean isEnd = "minecraft:the_end".equals(dimensionId);
        boolean allComplete = true;
        for (int i = 0; i < completeChunks.length; i++) {
            if (completeChunks[i] != -1L) {
                allComplete = false;
                break;
            }
        }
        if (allComplete) return false;

        File mcaDir = getMcaDirectory(dimensionId);
        if (mcaDir == null) return false;
        File mcaFile = new File(mcaDir, "r." + rx + "." + rz + ".mca");
        if (!mcaFile.isFile() || mcaFile.length() < 8192L) return false;

        Map<String, Integer> biomeMap = new HashMap<>();
        for (int i = 0; i < biomePalette.size(); i++) {
            biomeMap.put(biomePalette.get(i), i);
        }
        Map<String, Integer> blockMap = new HashMap<>();
        for (int i = 0; i < blockPalette.size(); i++) {
            blockMap.put(blockPalette.get(i), i);
        }

        boolean showFlowers = MapConfig.displayFlowers;
        MapVisualClassifier classifier = MapVisualClassifier.getInstance();
        boolean backfilledAny = false;
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(mcaFile, "r")) {
            SurfaceLoadBuffers loadBuf = SURFACE_LOAD_BUFFERS.get();
            byte[] header = loadBuf.mcaHeader;
            raf.readFully(header);
            byte[] statusCache = new byte[32 * 32];
            net.minecraft.nbt.CompoundTag[] tagCache = new net.minecraft.nbt.CompoundTag[32 * 32];
            Map<Long, Boolean> crossRegionFullCache = new HashMap<>();
            long[] tempChunkPixels = new long[16 * 16];
            int[] tempChunkTints = new int[16 * 16];

            for (int cz = 0; cz < 32; cz++) {
                for (int cx = 0; cx < 32; cx++) {
                    int chunkIndex = (cz << 5) | cx;
                    int sampleIdx = ((cz << 4) + 8) * 512 + (cx << 4) + 8;
                    if (SurfaceChunkCoverage.isComplete(completeChunks, chunkIndex)) {
                        if (ceilingDim) {
                            if (!MapBlockData.isEmpty(pixels[sampleIdx])
                                    && MapBlockData.topY(pixels[sampleIdx]) >= 123) {
                                continue;
                            }
                        } else if (isEnd || !MapBlockData.isEmpty(pixels[sampleIdx])) {
                            continue;
                        }
                    }

                    if (!isInRegionAnvilChunkFull(raf, header, loadBuf,
                            statusCache, tagCache, cx, cz)) {
                        continue;
                    }
                    boolean neighborsAllFull = ceilingDim
                            || isAnvilChunkAndNeighborsFullOnDemand(
                                    mcaDir, rx, rz, raf, header, loadBuf,
                                    statusCache, tagCache, crossRegionFullCache, cx, cz);

                    net.minecraft.nbt.CompoundTag tag = tagCache[chunkIndex];
                    //? if >=1.21.11 {
                    net.minecraft.nbt.ListTag sections = tag == null ? null : tag.getList("sections").orElse(null);
                    if (sections == null) { continue; }
                    if (sections.isEmpty()) continue;

                    if (ceilingDim) {
                        net.minecraft.nbt.CompoundTag sec7 = null;
                        net.minecraft.nbt.CompoundTag sec8 = null;
                        for (int i = 0; i < sections.size(); i++) {
                            net.minecraft.nbt.CompoundTag st = sections.getCompound(i).orElse(null);
                            if (st == null) continue;
                            int sy = st.getByte("Y").orElse((byte) 0);
                            if (sy == 7) sec7 = st;
                            else if (sy == 8) sec8 = st;
                        }
                    //?} else {
                    /*if (tag == null || !tag.contains("sections", net.minecraft.nbt.Tag.TAG_LIST)) {
                        continue;
                    }
                    net.minecraft.nbt.ListTag sections = tag.getList(
                            "sections", net.minecraft.nbt.Tag.TAG_COMPOUND);
                    if (sections.isEmpty()) continue;

                    if (ceilingDim) {
                        net.minecraft.nbt.CompoundTag sec7 = null;
                        net.minecraft.nbt.CompoundTag sec8 = null;
                        for (int i = 0; i < sections.size(); i++) {
                            net.minecraft.nbt.CompoundTag st = sections.getCompound(i);
                            int sy = st.getByte("Y");
                            if (sy == 7) sec7 = st;
                            else if (sy == 8) sec8 = st;
                        }*/
                    //?}
                        if (sec7 == null && sec8 == null) continue;

                        AnvilRoofSection roof8 = sec8 != null ? AnvilRoofSection.decode(sec8) : null;
                        AnvilRoofSection roof7 = sec7 != null ? AnvilRoofSection.decode(sec7) : null;
                        if (roof7 == null && roof8 == null) continue;

                        int baseX = cx << 4;
                        int baseZ = cz << 4;
                        boolean chunkFilled = false;
                        for (int lz = 0; lz < 16; lz++) {
                            int row = (baseZ + lz) * 512 + baseX;
                            for (int lx = 0; lx < 16; lx++) {
                                int idx = row + lx;
                                if (!MapBlockData.isEmpty(pixels[idx])
                                        && MapBlockData.topY(pixels[idx]) >= 123) {
                                    chunkFilled = true;
                                    continue;
                                }
                                int foundY = Integer.MIN_VALUE;
                                String blockName = null;
                                String biomeName = null;
                                int blockLight = 0;
                                if (roof8 != null) {
                                    for (int ly = 15; ly >= 0; ly--) {
                                        String candidate = roof8.getBlockName(lx, ly, lz);
                                        if (!isAirOrBarrierBlockName(candidate)) {
                                            foundY = 128 + ly;
                                            blockName = candidate;
                                            biomeName = roof8.getBiomeName(lx, ly, lz);
                                            blockLight = roof8.getBlockLight(lx, Math.min(15, ly + 1), lz);
                                            break;
                                        }
                                    }
                                }
                                if (foundY == Integer.MIN_VALUE && roof7 != null) {
                                    for (int ly = 15; ly >= 11; ly--) {
                                        String candidate = roof7.getBlockName(lx, ly, lz);
                                        if (!isAirOrBarrierBlockName(candidate)) {
                                            foundY = 112 + ly;
                                            blockName = candidate;
                                            biomeName = roof7.getBiomeName(lx, ly, lz);
                                            blockLight = (ly < 15)
                                                    ? roof7.getBlockLight(lx, ly + 1, lz)
                                                    : (roof8 != null ? roof8.getBlockLight(lx, 0, lz) : 0);
                                            break;
                                        }
                                    }
                                }
                                if (foundY == Integer.MIN_VALUE || blockName == null) continue;
                                if (biomeName == null || biomeName.isBlank()
                                        || "minecraft:plains".equals(biomeName)) {
                                    biomeName = "minecraft:nether_wastes";
                                }
                                int blkIdx = internPaletteEntry(blockName, blockPalette, blockMap, 65534);
                                int bioIdx = internPaletteEntry(biomeName, biomePalette, biomeMap, 254);
                                pixels[idx] = MapBlockData.packRaw((short) foundY, (short) blkIdx, (byte) bioIdx, (byte) Math.max(0, Math.min(15, blockLight)));
                                tints[idx] = SurfaceTintData.NONE;
                                chunkFilled = true;
                            }
                        }
                        if (chunkFilled) {
                            SurfaceChunkCoverage.markComplete(completeChunks, chunkIndex);
                            backfilledAny = true;
                        }
                        continue;
                    }

                    if (reconstructOpenChunkFromAnvilTag(tag, isNether, isEnd,
                            showFlowers, classifier, biomePalette, biomeMap,
                            blockPalette, blockMap, tempChunkPixels, tempChunkTints)) {
                        int baseX = cx << 4;
                        int baseZ = cz << 4;
                        for (int lz = 0; lz < 16; lz++) {
                            int row = (baseZ + lz) * 512 + baseX;
                            int srcRow = lz << 4;
                            for (int lx = 0; lx < 16; lx++) {
                                int idx = row + lx;
                                long p = tempChunkPixels[srcRow + lx];
                                if (MapBlockData.isEmpty(p)) continue;
                                long existing = pixels[idx];
                                if (!MapBlockData.isEmpty(existing)
                                        && (!neighborsAllFull
                                                || MapBlockData.topY(p) <= MapBlockData.topY(existing))) {
                                    continue;
                                }
                                pixels[idx] = p;
                                tints[idx] = tempChunkTints[srcRow + lx];
                            }
                        }
                        if (neighborsAllFull) {
                            SurfaceChunkCoverage.markComplete(completeChunks, chunkIndex);
                        }
                        backfilledAny = true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return backfilledAny;
    }

    /**
     * Self-heals .smdat regions polluted by legacy ListTag.getString() SNBT strings
     * (such as "{Name:\"minecraft:air\"}") on <1.21.11.
     */
    private static boolean scrubCorruptAnvilPaletteChunks(long[] pixels, int[] tints,
            long[] completeChunks, List<String> blockPalette) {
        if (pixels == null || tints == null || completeChunks == null
                || blockPalette == null || blockPalette.isEmpty()) {
            return false;
        }
        boolean[] corrupt = new boolean[blockPalette.size()];
        boolean anyCorrupt = false;
        for (int i = 0; i < blockPalette.size(); i++) {
            String entry = blockPalette.get(i);
            if (entry == null || entry.isEmpty()
                    || entry.startsWith("{") || entry.indexOf('"') >= 0) {
                corrupt[i] = true;
                anyCorrupt = true;
            }
        }
        if (!anyCorrupt) return false;

        for (int i = 0; i < PIXEL_COUNT; i++) {
            long packed = pixels[i];
            if (MapBlockData.isEmpty(packed)) continue;
            int bid = MapBlockData.blockId(packed) & 0xFFFF;
            if (bid < corrupt.length && corrupt[bid]) {
                pixels[i] = MapBlockData.EMPTY_PACKED;
                tints[i] = SurfaceTintData.UNKNOWN;
                int chunkX = (i & 511) >>> 4;
                int chunkZ = (i >>> 9) >>> 4;
                int chunkIndex = chunkZ * 32 + chunkX;
                completeChunks[chunkIndex >>> 6] &= ~(1L << (chunkIndex & 63));
            }
        }
        for (int i = 0; i < corrupt.length; i++) {
            if (corrupt[i]) {
                blockPalette.set(i, "minecraft:air");
            }
        }
        return true;
    }

    public static String readPaletteBlockName(net.minecraft.nbt.ListTag pal, int index, String fallback) {
        if (pal == null || index < 0 || index >= pal.size()) return fallback;
        //? if >=1.21.11 {
        String direct = pal.getString(index).orElse(null);
        if (direct != null && !direct.isEmpty()) return direct;
        net.minecraft.nbt.CompoundTag compound = pal.getCompound(index).orElse(null);
        if (compound != null) {
            String id = compound.getString("id")
                    .or(() -> compound.getString("Name"))
                    .or(() -> compound.getString("name"))
                    .orElse(null);
            if (id != null && !id.isEmpty()) return id;
        }
        //?} else {
        /*net.minecraft.nbt.Tag entry = pal.get(index);
        if (entry instanceof net.minecraft.nbt.StringTag stringTag) {
            String direct = stringTag.getAsString();
            if (direct != null && !direct.isEmpty()) return direct;
        } else if (entry instanceof net.minecraft.nbt.CompoundTag compound && !compound.isEmpty()) {
            String id = compound.contains("id", net.minecraft.nbt.Tag.TAG_STRING) ? compound.getString("id")
                    : (compound.contains("Name", net.minecraft.nbt.Tag.TAG_STRING) ? compound.getString("Name")
                    : (compound.contains("name", net.minecraft.nbt.Tag.TAG_STRING) ? compound.getString("name") : null));
            if (id != null && !id.isEmpty()) return id;
        }*/
        //?}
        return fallback;
    }

    private static boolean isAllAirSection(net.minecraft.nbt.CompoundTag secTag) {
        //? if >=1.21.11 {
        if (secTag == null) return true;
        net.minecraft.nbt.CompoundTag bs = secTag.getCompound("block_states").orElse(null);
        if (bs == null) return true;
        net.minecraft.nbt.ListTag pal = bs.getList("palette").orElse(null);
        //?} else {
        /*if (secTag == null || !secTag.contains("block_states", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            return true;
        }
        net.minecraft.nbt.CompoundTag bs = secTag.getCompound("block_states");
        if (!bs.contains("palette", net.minecraft.nbt.Tag.TAG_LIST)) return true;
        net.minecraft.nbt.ListTag pal = bs.getList("palette", net.minecraft.nbt.Tag.TAG_COMPOUND);*/
        //?}
        if (pal == null || pal.isEmpty()) return true;
        if (pal.size() == 1) {
            String onlyName = readPaletteBlockName(pal, 0, "minecraft:air");
            return isAirOrBarrierBlockName(onlyName);
        }
        return false;
    }

    private static AnvilRoofSection getOrDecodeSection(int sy, int minSecY,
            net.minecraft.nbt.CompoundTag[] secTags, AnvilRoofSection[] decodedSecs) {
        int idx = sy - minSecY;
        if (idx < 0 || idx >= secTags.length) return null;
        AnvilRoofSection existing = decodedSecs[idx];
        if (existing != null) return existing;
        net.minecraft.nbt.CompoundTag tag = secTags[idx];
        if (tag == null) return null;
        AnvilRoofSection decoded = AnvilRoofSection.decode(tag);
        decodedSecs[idx] = decoded;
        secTags[idx] = null;
        return decoded;
    }

    private static int sampleAnvilBlockLightAbove(int sy, int ly, int lx, int lz,
            int minSecY, int maxSecY,
            net.minecraft.nbt.CompoundTag[] secTags, AnvilRoofSection[] decodedSecs) {
        if (ly < 15) {
            AnvilRoofSection sec = getOrDecodeSection(sy, minSecY, secTags, decodedSecs);
            return sec != null ? sec.getBlockLight(lx, ly + 1, lz) : 0;
        }
        if (sy + 1 <= maxSecY) {
            AnvilRoofSection above = getOrDecodeSection(sy + 1, minSecY, secTags, decodedSecs);
            return above != null ? above.getBlockLight(lx, 0, lz) : 0;
        }
        return 0;
    }

    private static boolean isAirOrBarrierBlockName(String name) {
        return name == null || name.isEmpty()
                || "minecraft:air".equals(name)
                || "minecraft:cave_air".equals(name)
                || "minecraft:void_air".equals(name)
                || "minecraft:barrier".equals(name)
                || "minecraft:light".equals(name);
    }

    private static int internPaletteEntry(String value, List<String> palette,
            Map<String, Integer> map, int maxIndex) {
        Integer existing = map.get(value);
        if (existing != null) return existing;
        if (palette.size() >= maxIndex) return maxIndex;
        int idx = palette.size();
        palette.add(value);
        map.put(value, idx);
        return idx;
    }

    private static final class AnvilRoofSection {
        final String[] blockNames;
        final long[] data;
        final int bits;
        final int valuesPerLong;
        final long mask;
        final boolean singleBlock;
        final byte[] blockLight;
        final String[] biomeNames;
        final long[] biomeData;
        final int biomeBits;
        final int biomesPerLong;
        final long biomeMask;
        final boolean singleBiome;
        final boolean perBlockBiomes;

        private AnvilRoofSection(String[] blockNames, long[] data, int bits,
                int valuesPerLong, long mask, boolean singleBlock, byte[] blockLight,
                String[] biomeNames, long[] biomeData, int biomeBits,
                int biomesPerLong, long biomeMask, boolean singleBiome, boolean perBlockBiomes) {
            this.blockNames = blockNames;
            this.data = data;
            this.bits = bits;
            this.valuesPerLong = valuesPerLong;
            this.mask = mask;
            this.singleBlock = singleBlock;
            this.blockLight = blockLight;
            this.biomeNames = biomeNames;
            this.biomeData = biomeData;
            this.biomeBits = biomeBits;
            this.biomesPerLong = biomesPerLong;
            this.biomeMask = biomeMask;
            this.singleBiome = singleBiome;
            this.perBlockBiomes = perBlockBiomes;
        }

        static AnvilRoofSection decode(net.minecraft.nbt.CompoundTag secTag) {
            //? if >=1.21.11 {
            net.minecraft.nbt.CompoundTag bs = secTag.getCompound("block_states").orElse(null);
            if (bs == null) return null;
            net.minecraft.nbt.ListTag pal = bs.getList("palette").orElse(null);
            if (pal == null || pal.isEmpty()) return null;
            int size = pal.size();
            String[] names = new String[size];
            for (int i = 0; i < size; i++) {
                names[i] = readPaletteBlockName(pal, i, "minecraft:air");
            }
            byte[] bl = null;
            byte[] rawBl = secTag.getByteArray("BlockLight").orElse(null);
            if (rawBl != null && rawBl.length == 2048) bl = rawBl;
            String[] bNames = null;
            long[] bData = null;
            int bBits = 0;
            int bPerLong = 1;
            long bMask = 0L;
            boolean singleBio = true;
            boolean perBlockBio = false;
            net.minecraft.nbt.CompoundTag bio = secTag.getCompound("biomes").orElse(null);
            if (bio != null) {
                net.minecraft.nbt.ListTag bPal = bio.getList("palette").orElse(null);
                if (bPal != null) {
                    int bSize = bPal.size();
                    if (bSize > 0) {
                        bNames = new String[bSize];
                        for (int i = 0; i < bSize; i++) bNames[i] = bPal.getString(i).orElse("minecraft:plains");
                        long[] rawBio = bSize > 1 ? bio.getLongArray("data").orElse(null) : null;
                        if (rawBio != null) {
                            if (rawBio.length > 0) {
                                bData = rawBio;
                                bBits = Math.max(1, 32 - Integer.numberOfLeadingZeros(bSize - 1));
                                bPerLong = 64 / bBits;
                                bMask = (1L << bBits) - 1L;
                                singleBio = false;
                                perBlockBio = rawBio.length > ((64 + bPerLong - 1) / bPerLong);
                            }
                        }
                    }
                }
            }
            if (size == 1) {
                return new AnvilRoofSection(names, null, 0, 1, 0L, true, bl,
                        bNames, bData, bBits, bPerLong, bMask, singleBio, perBlockBio);
            }
            long[] data = bs.getLongArray("data").orElse(new long[0]);
            //?} else {
            /*if (!secTag.contains("block_states", net.minecraft.nbt.Tag.TAG_COMPOUND)) return null;
            net.minecraft.nbt.CompoundTag bs = secTag.getCompound("block_states");
            if (!bs.contains("palette", net.minecraft.nbt.Tag.TAG_LIST)) return null;
            net.minecraft.nbt.ListTag pal = bs.getList("palette", net.minecraft.nbt.Tag.TAG_COMPOUND);
            int size = pal.size();
            if (size == 0) return null;
            String[] names = new String[size];
            for (int i = 0; i < size; i++) {
                names[i] = readPaletteBlockName(pal, i, "minecraft:air");
            }
            byte[] bl = null;
            if (secTag.contains("BlockLight", net.minecraft.nbt.Tag.TAG_BYTE_ARRAY)) {
                byte[] raw = secTag.getByteArray("BlockLight");
                if (raw.length == 2048) bl = raw;
            }
            String[] bNames = null;
            long[] bData = null;
            int bBits = 0;
            int bPerLong = 1;
            long bMask = 0L;
            boolean singleBio = true;
            boolean perBlockBio = false;
            if (secTag.contains("biomes", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
                net.minecraft.nbt.CompoundTag bio = secTag.getCompound("biomes");
                if (bio.contains("palette", net.minecraft.nbt.Tag.TAG_LIST)) {
                    net.minecraft.nbt.ListTag bPal = bio.getList("palette", net.minecraft.nbt.Tag.TAG_STRING);
                    int bSize = bPal.size();
                    if (bSize > 0) {
                        bNames = new String[bSize];
                        for (int i = 0; i < bSize; i++) bNames[i] = bPal.getString(i);
                        if (bSize > 1 && bio.contains("data", net.minecraft.nbt.Tag.TAG_LONG_ARRAY)) {
                            long[] rawBio = bio.getLongArray("data");
                            if (rawBio.length > 0) {
                                bData = rawBio;
                                bBits = Math.max(1, 32 - Integer.numberOfLeadingZeros(bSize - 1));
                                bPerLong = 64 / bBits;
                                bMask = (1L << bBits) - 1L;
                                singleBio = false;
                                perBlockBio = rawBio.length > ((64 + bPerLong - 1) / bPerLong);
                            }
                        }
                    }
                }
            }
            if (size == 1) {
                return new AnvilRoofSection(names, null, 0, 1, 0L, true, bl,
                        bNames, bData, bBits, bPerLong, bMask, singleBio, perBlockBio);
            }
            long[] data = bs.getLongArray("data");*/
            //?}
            if (data.length == 0) return null;
            int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(size - 1));
            int valuesPerLong = 64 / bits;
            long mask = (1L << bits) - 1L;
            return new AnvilRoofSection(names, data, bits, valuesPerLong, mask, false, bl,
                    bNames, bData, bBits, bPerLong, bMask, singleBio, perBlockBio);
        }

        String getBlockName(int lx, int ly, int lz) {
            if (singleBlock) return blockNames[0];
            int blockIdx = (ly << 8) | (lz << 4) | lx;
            int longIdx = blockIdx / valuesPerLong;
            if (longIdx < 0 || longIdx >= data.length) return blockNames[0];
            int bitOff = (blockIdx % valuesPerLong) * bits;
            int idx = (int) ((data[longIdx] >>> bitOff) & mask);
            return (idx >= 0 && idx < blockNames.length) ? blockNames[idx] : "minecraft:air";
        }

        String getBiomeName(int lx, int ly, int lz) {
            if (biomeNames == null || biomeNames.length == 0) return null;
            if (singleBiome || biomeData == null) return biomeNames[0];
            int bioIdx = perBlockBiomes
                    ? ((ly << 8) | (lz << 4) | lx)
                    : (((ly >> 2) << 4) | ((lz >> 2) << 2) | (lx >> 2));
            int longIdx = bioIdx / biomesPerLong;
            if (longIdx < 0 || longIdx >= biomeData.length) return biomeNames[0];
            int bitOff = (bioIdx % biomesPerLong) * biomeBits;
            int idx = (int) ((biomeData[longIdx] >>> bitOff) & biomeMask);
            return (idx >= 0 && idx < biomeNames.length) ? biomeNames[idx] : biomeNames[0];
        }

        int getBlockLight(int lx, int ly, int lz) {
            if (blockLight == null || blockLight.length < 2048) return 0;
            int blockIdx = (ly << 8) | (lz << 4) | lx;
            int byteIdx = blockIdx >> 1;
            if (byteIdx < 0 || byteIdx >= blockLight.length) return 0;
            int b = blockLight[byteIdx] & 0xFF;
            return (blockIdx & 1) == 0 ? (b & 0x0F) : (b >>> 4);
        }
    }

    private boolean isLoadTargetCurrent(Region region, File directory, long generation) {
        if (!isGenerationCurrent(generation) || currentDimensionDir == null
                || !currentDimensionDir.getAbsoluteFile().equals(directory.getAbsoluteFile())) return false;
        synchronized (loadedRegions) {
            return loadedRegions.get(key(region.rx, region.rz)) == region;
        }
    }

    private boolean wasResourceReloadOverlayActive = false;

    public void tickSave() {
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        boolean reloadOverlay = minecraft.gui != null && minecraft.gui.overlay() instanceof net.minecraft.client.gui.screens.LoadingOverlay;
        if (wasResourceReloadOverlayActive && !reloadOverlay) {
            wasResourceReloadOverlayActive = false;
            if (minecraft.level != null && minecraft.player != null) {
                reloadAllRegions();
            }
        } else {
            wasResourceReloadOverlayActive = reloadOverlay;
        }
        if (MapActivityGate.getInstance().blocksMapWork()) return;
        long now = System.currentTimeMillis();
        if (minecraft.player == null) return;

        double playerX = minecraft.player.getX();
        double playerZ = minecraft.player.getZ();
        if (Double.isNaN(lastPlayerX)) {
            lastPlayerX = playerX;
            lastPlayerZ = playerZ;
            lastPlayerMovementMs = now;
            return;
        }
        double dx = playerX - lastPlayerX;
        double dz = playerZ - lastPlayerZ;
        lastPlayerX = playerX;
        lastPlayerZ = playerZ;
        if (dx * dx + dz * dz > PERSIST_MOVEMENT_EPSILON_SQ) {
            lastPlayerMovementMs = now;
            return;
        }

        if (now - lastPlayerMovementMs < PERSIST_PLAYER_IDLE_BEFORE_SAVE_MS
                || MapMutationBus.getInstance().pendingColumns() != 0
                || MapMutationBus.getInstance().pendingChunks() != 0
                || MapMutationBus.getInstance().pendingRegions() != 0
                || MapWorkScheduler.ioQueuedCount() != 0) {
            return;
        }

        switch (nextSubsystem++ % 3) {
            case 0 -> {
                if (now >= nextSurfacePumpMs) {
                    int remaining = pumpDirtyRegionSaves(1);
                    nextSurfacePumpMs = now + (remaining > 0
                            ? PERSIST_ACTIVE_RETRY_MS : PERSIST_SURFACE_IDLE_INTERVAL_MS);
                }
            }
            case 1 -> {
                if (now >= nextLightPumpMs) {
                    int remaining = MapLightManager.getInstance()
                            .pumpDirtyRegionSaves(1);
                    nextLightPumpMs = now + (remaining > 0
                            ? PERSIST_ACTIVE_RETRY_MS : PERSIST_LIGHT_IDLE_INTERVAL_MS);
                }
            }
            default -> CaveMapManager.getInstance().tickSave();
        }
    }

    public void resetPersistence() {
        nextSurfacePumpMs = 0L;
        nextLightPumpMs = 0L;
        lastPlayerMovementMs = 0L;
        lastPlayerX = Double.NaN;
        lastPlayerZ = Double.NaN;
        nextSubsystem = 0;
    }

    /** Pulls at most {@code maximum} dirty surface regions into persistence. */
    int pumpDirtyRegionSaves(int maximum) {
        File directory = currentDimensionDir;
        if (directory == null || maximum <= 0) return dirtyRegionCount();
        int admitted = 0;
        while (admitted < maximum) {
            long selected;
            synchronized (dirtyRegions) {
                LongIterator iterator = dirtyRegions.iterator();
                if (!iterator.hasNext()) break;
                selected = iterator.nextLong();
                iterator.remove();
            }
            Region region;
            synchronized (loadedRegions) {
                region = loadedRegions.get(selected);
            }
            if (region == null || !region.isLoaded()) continue;
            if (!RegionDataStore.canAcceptSave(directory, region.rx, region.rz)
                    || !saveRegionSnapshot(region, directory, false)) {
                synchronized (dirtyRegions) {
                    dirtyRegions.add(selected);
                }
                break;
            }
            admitted++;
        }
        return dirtyRegionCount();
    }

    int dirtyRegionCount() {
        synchronized (dirtyRegions) {
            return dirtyRegions.size();
        }
    }

    public synchronized void flushAndClear() {
        saveDirtyRegionsAsync();
        MapSessionManager.getInstance().closeActive();
        resetPersistence();
        worldGeneration.incrementAndGet();
        MapProcessor.getInstance().clear();
        clearCache();
        SurfaceRegionSourceDatabase.getInstance().clear();
        RegionSurfaceLodService.getInstance().clear();
        MapTextureManager.getInstance().clearCache();
        MapOverviewTextureManager.getInstance().clearCache();
        MapLightManager.getInstance().flushAndClear();
        CaveMapManager.getInstance().flushAndClear();
        CaveTextureManager.getInstance().clearCache();
        ChunkScanner.getInstance().reset();
        com.velorise.simplemap.client.renderer.FullscreenMapFramebufferRenderer.getInstance().invalidate();
        com.velorise.simplemap.client.renderer.MinimapFramebufferRenderer.getInstance().invalidate();
        MapRenderer.getInstance().clearFullscreenFallback();
    }

    private void clearCache() {
        dimensionRegionCache.clear();
        anvilVerifiedMcaStamps.clear();
        synchronized (loadedRegions) {
            for (Region region : loadedRegions.values()) region.close();
            loadedRegions.clear();
        }
        synchronized (dirtyRegions) {
            dirtyRegions.clear();
        }
        synchronized (regionFileExists) {
            regionFileExists.clear();
            resetKnownRegionBoundsLocked();
            lastRegionDirectoryScanMs = 0L;
        }
        currentDimensionDir = null;
        currentWorldDir = null;
        currentWorldId = "";
        currentDimensionId = "";
        currentDimensionResourceId = "minecraft:overworld";
        currentDimensionProfile = DimensionMapProfile.fallback("minecraft:overworld");
        liveDimensionId = "overworld";
        liveDimensionResourceId = "minecraft:overworld";
        clearObservedWorldIdentity();
        viewDimensionOverride = null;
        currentDimensionHasSavedData = false;
        lastSavedDataProbeMs = 0L;
        discoveredDimensionsSnapshot = List.of();
        MapConfig.pinActive = false;
        MapConfig.pinWorldX = 0;
        MapConfig.pinWorldZ = 0;
        MapConfig.pinRouteStartValid = false;
        MapConfig.pinRouteStartWorldX = 0;
        MapConfig.pinRouteStartWorldZ = 0;
    }

    private void saveDirtyRegionsAsync() {
        File directory = currentDimensionDir;
        if (directory == null) return;
        LongOpenHashSet keys;
        synchronized (dirtyRegions) {
            if (dirtyRegions.isEmpty()) return;
            keys = new LongOpenHashSet(dirtyRegions);
            dirtyRegions.clear();
        }
        // Dimension/world replacement is the rare forced-flush path. Snapshot all
        // remaining dirty regions before their canonical CPU objects are closed.
        LongIterator dirtyIterator = keys.iterator();
        while (dirtyIterator.hasNext()) {
            long key = dirtyIterator.nextLong();
            Region region;
            synchronized (loadedRegions) {
                region = loadedRegions.get(key);
            }
            if (region != null && region.isLoaded()) saveRegionSnapshot(region, directory, true);
        }
    }

    private boolean saveRegionSnapshot(Region region, File directory, boolean force) {
        if (region == null || directory == null || !region.isLoaded()) return false;
        if (!force && !RegionDataStore.canAcceptSave(directory, region.rx, region.rz)) return false;
        RegionSnapshot snapshot = region.snapshot();
        RevisionStamp stamp = MapSessionManager.getInstance().activeStamp();
        MapWorkKey workKey = stamp == null ? null : new MapWorkKey(stamp,
                region.rx, region.rz, MapWorkStage.CACHE_COMMIT, Integer.MIN_VALUE);
        MapWorkGraph graph = MapWorkGraph.getInstance();
        if (workKey != null) graph.request(workKey, snapshot.sourceRevision(),
                RegionRecord.ALL_LEAVES);
        final long persistenceWorldIdentity = (currentWorldId == null ? 0L
                : currentWorldId.hashCode() * 0x9E3779B97F4A7C15L)
                ^ directory.getAbsolutePath().hashCode();
        final long persistenceStyleRevision = stamp == null
                ? 0L : stamp.styleGeneration();

        java.util.function.Consumer<RegionDataStore.SaveResult> completion = result -> {
            if (workKey == null) return;
            if (result.success()) {
                graph.markCacheCommitted(workKey, snapshot.sourceRevision(),
                        RegionRecord.ALL_LEAVES);
                MapPersistenceV2Service.getInstance().appendSurface(directory,
                        persistenceWorldIdentity, region.rx, region.rz,
                        snapshot.sourceRevision(), persistenceStyleRevision,
                        new RegionDataStore.StoredRegion(snapshot.pixels(),
                                snapshot.tints(), snapshot.biomePalette(),
                                snapshot.blockPalette(), snapshot.completeChunks()));
            } else {
                graph.markCacheDirty(workKey, snapshot.sourceRevision(),
                        RegionRecord.ALL_LEAVES);
            }
        };

        boolean accepted;
        if (force) {
            RegionDataStore.saveAsync(directory, region.rx, region.rz,
                    snapshot.pixels(), snapshot.tints(), snapshot.biomePalette(),
                    snapshot.blockPalette(), snapshot.completeChunks(), completion);
            accepted = true;
        } else {
            accepted = RegionDataStore.trySaveOwnedAsync(directory, region.rx, region.rz,
                    snapshot.pixels(), snapshot.tints(), snapshot.biomePalette(),
                    snapshot.blockPalette(), snapshot.completeChunks(), completion);
        }
        if (accepted) regionFileExists.put(key(region.rx, region.rz), true);
        else if (workKey != null) graph.markCacheDirty(workKey,
                snapshot.sourceRevision(), RegionRecord.ALL_LEAVES);
        return accepted;
    }

    public void onFullscreenClosed() {
        Minecraft mc = Minecraft.getInstance();
        int centerRx = 0;
        int centerRz = 0;
        if (mc != null && mc.player != null) {
            centerRx = Math.floorDiv((int) Math.floor(mc.player.getX()), 512);
            centerRz = Math.floorDiv((int) Math.floor(mc.player.getZ()), 512);
        }
        trimLoadedRegionsForGameplay(centerRx, centerRz, GAMEPLAY_RETAINED_REGIONS);
        SurfaceRegionSourceDatabase.getInstance()
                .trimForGameplay(centerRx, centerRz, GAMEPLAY_RETAINED_REGIONS);
        MapTextureManager.getInstance().trimForGameplay(centerRx, centerRz);
    }

    private void trimLoadedRegionsForGameplay(int centerRx, int centerRz, int maxRetained) {
        synchronized (loadedRegions) {
            while (loadedRegions.size() > maxRetained) {
                long selectedKey = Long.MIN_VALUE;
                Region farthest = null;
                int farthestDist = -1;
                for (Long2ObjectMap.Entry<Region> candidate
                        : loadedRegions.long2ObjectEntrySet()) {
                    Region region = candidate.getValue();
                    if (!region.isLoaded()) continue;
                    int dist = Math.max(Math.abs(region.rx - centerRx),
                            Math.abs(region.rz - centerRz));
                    if (dist <= 2) continue; // Keep player's immediate 5x5 region neighborhood
                    if (dist > farthestDist) {
                        farthestDist = dist;
                        selectedKey = candidate.getLongKey();
                        farthest = region;
                    }
                }
                if (farthest == null) return;
                loadedRegions.remove(selectedKey);
                boolean dirty;
                synchronized (dirtyRegions) {
                    dirty = dirtyRegions.remove(selectedKey);
                }
                if (dirty && currentDimensionDir != null
                        && !saveRegionSnapshot(farthest, currentDimensionDir, false)) {
                    loadedRegions.putAndMoveToLast(selectedKey, farthest);
                    synchronized (dirtyRegions) {
                        dirtyRegions.add(selectedKey);
                    }
                    return;
                }
                farthest.close();
            }
        }
    }

    private void evictOldRegions() {
        while (loadedRegions.size() > MAX_LOADED_REGIONS) {
            long selectedKey = Long.MIN_VALUE;
            Region region = null;
            for (Long2ObjectMap.Entry<Region> candidate
                    : loadedRegions.long2ObjectEntrySet()) {
                if (candidate.getValue().isLoaded()) {
                    selectedKey = candidate.getLongKey();
                    region = candidate.getValue();
                    break;
                }
            }
            if (region == null) return;
            loadedRegions.remove(selectedKey);
            boolean dirty;
            synchronized (dirtyRegions) {
                dirty = dirtyRegions.remove(selectedKey);
            }
            if (dirty && currentDimensionDir != null
                    && !saveRegionSnapshot(region, currentDimensionDir, false)) {
                loadedRegions.putAndMoveToLast(selectedKey, region);
                synchronized (dirtyRegions) {
                    dirtyRegions.add(selectedKey);
                }
                return;
            }
            region.close();
        }
    }

    /**
     * Scrubs any 16x16 chunk containing foreign-dimension vanilla biomes.
     *
     * @return 0 if clean, 1 if some foreign chunks were scrubbed while valid chunks
     *         remain, or 2 if the entire region consisted only of foreign data.
     */
    private static int scrubForeignVanillaBiomeChunks(String dimension,
            long[] pixels, int[] tints, long[] completeChunks,
            List<String> biomePalette) {
        if (pixels == null || biomePalette == null || biomePalette.isEmpty()
                || !("minecraft:the_end".equals(dimension)
                        || "minecraft:the_nether".equals(dimension)
                        || "minecraft:overworld".equals(dimension))) return 0;
        boolean anyForeignInPalette = false;
        for (String b : biomePalette) {
            if (isForeignVanillaBiomeForDimension(dimension, b)) {
                anyForeignInPalette = true;
                break;
            }
        }
        if (!anyForeignInPalette) return 0;

        int scrubbedChunks = 0;
        for (int cz = 0; cz < 32; cz++) {
            int baseZ = cz << 4;
            for (int cx = 0; cx < 32; cx++) {
                int baseX = cx << 4;
                boolean chunkForeign = false;
                for (int lz = 0; lz < 16 && !chunkForeign; lz++) {
                    int row = (baseZ + lz) * 512 + baseX;
                    for (int lx = 0; lx < 16; lx++) {
                        long packed = pixels[row + lx];
                        if (MapBlockData.isEmpty(packed)) continue;
                        int bioIdx = MapBlockData.biomeId(packed) & 0xFF;
                        if (bioIdx >= biomePalette.size()) continue;
                        String biome = biomePalette.get(bioIdx);
                        if ("minecraft:the_nether".equals(dimension)
                                && "minecraft:plains".equals(biome)
                                && MapBlockData.topY(packed) >= 120) {
                            continue;
                        }
                        if (isForeignVanillaBiomeForDimension(dimension, biome)) {
                            chunkForeign = true;
                            break;
                        }
                    }
                }
                if (chunkForeign) {
                    scrubbedChunks++;
                    int chunkIndex = (cz << 5) | cx;
                    if (completeChunks != null && (chunkIndex >>> 6) < completeChunks.length) {
                        completeChunks[chunkIndex >>> 6] &= ~(1L << (chunkIndex & 63));
                    }
                    for (int lz = 0; lz < 16; lz++) {
                        int row = (baseZ + lz) * 512 + baseX;
                        for (int lx = 0; lx < 16; lx++) {
                            pixels[row + lx] = MapBlockData.EMPTY_PACKED;
                            if (tints != null) tints[row + lx] = SurfaceTintData.UNKNOWN;
                        }
                    }
                }
            }
        }
        if (scrubbedChunks == 0) return 0;
        for (long packed : pixels) {
            if (!MapBlockData.isEmpty(packed)) return 1;
        }
        return 2;
    }

    private static boolean hasForeignVanillaBiome(String dimension,
            long[] pixels, List<String> biomePalette) {
        if (pixels == null || biomePalette == null
                || !("minecraft:the_end".equals(dimension)
                        || "minecraft:the_nether".equals(dimension)
                        || "minecraft:overworld".equals(dimension))) return false;
        int foreignColumns = 0;
        for (long packed : pixels) {
            if (MapBlockData.isEmpty(packed)) continue;
            int index = MapBlockData.biomeId(packed) & 0xFF;
            if (index >= biomePalette.size()) continue;
            String biome = biomePalette.get(index);
            if (!isForeignVanillaBiome(dimension, biome)) continue;
            if (++foreignColumns >= FOREIGN_DIMENSION_COLUMN_THRESHOLD) return true;
        }
        return false;
    }

    public static boolean isForeignVanillaBiomeForDimension(String dimension, String biome) {
        if (biome == null || !biome.startsWith("minecraft:")) return false;
        boolean end = switch (biome) {
            case "minecraft:the_end", "minecraft:end_highlands",
                    "minecraft:end_midlands", "minecraft:end_barrens",
                    "minecraft:small_end_islands" -> true;
            default -> false;
        };
        boolean nether = switch (biome) {
            case "minecraft:nether_wastes", "minecraft:soul_sand_valley",
                    "minecraft:crimson_forest", "minecraft:warped_forest",
                    "minecraft:basalt_deltas" -> true;
            default -> false;
        };
        if ("minecraft:the_end".equals(dimension)) return !end;
        if ("minecraft:the_nether".equals(dimension)) return !nether;
        if ("minecraft:overworld".equals(dimension)) return end || nether;
        return false;
    }

    private static boolean isForeignVanillaBiome(String dimension, String biome) {
        if (biome == null || !biome.startsWith("minecraft:")
                || ("minecraft:plains".equals(biome) && !"minecraft:the_end".equals(dimension))) return false;
        return isForeignVanillaBiomeForDimension(dimension, biome);
    }

    private void quarantineRegion(File directory, int rx, int rz,
            long requestedGeneration, String suffix, String description) {
        File file = new File(directory, RegionDataStore.fileName(rx, rz));
        if (!file.isFile() || RegionDataStore.hasPending(directory, rx, rz)) return;
        File quarantine = new File(directory,
                file.getName() + "." + suffix + "." + System.currentTimeMillis());
        try {
            Files.move(file.toPath(), quarantine.toPath());
            if (isGenerationCurrent(requestedGeneration)
                    && currentDimensionDir != null
                    && currentDimensionDir.getAbsoluteFile().equals(directory.getAbsoluteFile())) {
                regionFileExists.put(key(rx, rz), false);
            }
            LOGGER.warn("Moved {} SimpleMap region to {}", description,
                    quarantine.getName());
        } catch (IOException exception) {
            if (isGenerationCurrent(requestedGeneration)
                    && currentDimensionDir != null
                    && currentDimensionDir.getAbsoluteFile().equals(directory.getAbsoluteFile())) {
                regionFileExists.remove(key(rx, rz));
            }
            LOGGER.warn("Could not quarantine {} SimpleMap region {}",
                    description, file, exception);
        }
    }


    private static boolean isCanonicalBookId(String value) {
        if (value == null || value.length() != 36) return false;
        try {
            return UUID.fromString(value).toString().equals(value.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static void writeUtf8Atomic(Path target, String contents) throws IOException {
        Path parent = target.toAbsolutePath().normalize().getParent();
        if (parent == null) throw new IOException("Atomic write target has no parent: " + target);
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, target.getFileName().toString() + ".", ".tmp");
        boolean moved = false;
        try {
            Files.writeString(temporary, contents, StandardCharsets.UTF_8);
            moveReplacing(temporary, target);
            moved = true;
        } finally {
            if (!moved) Files.deleteIfExists(temporary);
        }
    }

    private static String multiplayerWorldId(String address) {
        String normalized = address == null ? "unknown" : address.trim().toLowerCase(Locale.ROOT);
        String readable = safePathComponent(normalized);
        if (readable.length() > 48) readable = readable.substring(0, 48);
        return "mp_" + readable + "_" + shortSha256(normalized);
    }

    private static File resolveMultiplayerWorldDirectory(Minecraft minecraft, String address, String worldId) {
        File savesRoot = new File(minecraft.gameDirectory, "simplemap/saves");
        File target = new File(savesRoot, worldId);
        String legacyId = "mp_" + safePathComponent(address);
        File legacy = new File(savesRoot, legacyId);
        if (!target.exists() && legacy.isDirectory() && !legacy.equals(target)) {
            try {
                Files.createDirectories(savesRoot.toPath());
                Files.move(legacy.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
                LOGGER.info("Migrated legacy multiplayer map cache {} -> {}",
                        legacy.getName(), target.getName());
            } catch (IOException atomicFailure) {
                try {
                    Files.move(legacy.toPath(), target.toPath());
                    LOGGER.info("Migrated legacy multiplayer map cache {} -> {}",
                            legacy.getName(), target.getName());
                } catch (IOException moveFailure) {
                    LOGGER.warn("Could not migrate legacy multiplayer map cache {}; continuing to use it",
                            legacy, moveFailure);
                    return legacy;
                }
            }
        }
        return target;
    }

    private static String shortSha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(12);
            for (int index = 0; index < 6; index++) {
                builder.append(String.format("%02x", digest[index] & 0xFF));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException impossible) {
            return Integer.toUnsignedString(value.hashCode(), 16);
        }
    }

    private static String canonicalDimensionId(String value) {
        if (value == null || value.isBlank() || "LIVE".equalsIgnoreCase(value)) {
            return "minecraft:overworld";
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (normalized.equals("overworld") || normalized.equals("minecraft_overworld")) {
            return "minecraft:overworld";
        }
        if (normalized.equals("nether") || normalized.equals("the_nether")
                || normalized.equals("minecraft_the_nether")) {
            return "minecraft:the_nether";
        }
        if (normalized.equals("end") || normalized.equals("the_end")
                || normalized.equals("minecraft_the_end")) {
            return "minecraft:the_end";
        }
        return normalized.contains(":") ? normalized : "minecraft:" + normalized;
    }

    private static String dimensionStorageId(String resourceId) {
        String canonical = canonicalDimensionId(resourceId);
        int colon = canonical.indexOf(':');
        String namespace = colon >= 0 ? canonical.substring(0, colon) : "minecraft";
        String path = colon >= 0 ? canonical.substring(colon + 1) : canonical;
        return namespace.equals("minecraft") ? safePathComponent(path)
                : safePathComponent(namespace + ":" + path);
    }

    private static String inferDimensionResourceId(String storageId) {
        if (storageId == null) return "minecraft:overworld";
        if (storageId.equals("overworld")) return "minecraft:overworld";
        if (storageId.equals("the_nether") || storageId.equals("nether")) return "minecraft:the_nether";
        if (storageId.equals("the_end") || storageId.equals("end")) return "minecraft:the_end";
        // Legacy custom directories replaced ':' with '_'. Metadata written on the
        // next live visit removes this ambiguity; until then preserve the folder id.
        return storageId.contains(":") ? storageId : "simplemap-cache:" + storageId;
    }

    private static void writeDimensionMetadata(File directory, String resourceId) {
        if (directory == null || resourceId == null || resourceId.isBlank()) return;
        try {
            Files.createDirectories(directory.toPath());
            writeUtf8Atomic(directory.toPath().resolve(".dimension_id"),
                    canonicalDimensionId(resourceId) + "\n");
        } catch (IOException exception) {
            LOGGER.debug("Could not write dimension metadata for {}", directory, exception);
        }
    }

    private static String readDimensionMetadata(File directory, String fallback) {
        if (directory == null) return fallback;
        File metadata = new File(directory, ".dimension_id");
        if (!metadata.isFile()) return fallback;
        try {
            String value = Files.readString(metadata.toPath(), StandardCharsets.UTF_8).trim();
            return value.isBlank() ? fallback : canonicalDimensionId(value);
        } catch (IOException exception) {
            return fallback;
        }
    }

    private static String safePathComponent(String value) {
        if (value == null || value.isBlank()) return "unknown";
        String cleaned = value.trim().replaceAll("[^A-Za-z0-9._-]", "_")
                .replaceAll("_+", "_");
        while (cleaned.startsWith(".")) cleaned = cleaned.substring(1);
        while (cleaned.endsWith(".")) cleaned = cleaned.substring(0, cleaned.length() - 1);
        if (cleaned.isBlank()) return "unknown";
        return cleaned.length() > 120 ? cleaned.substring(0, 120) : cleaned;
    }

    private static int argbToAbgr(int argb) {
        int alpha = (argb >>> 24) & 0xFF;
        int red = (argb >>> 16) & 0xFF;
        int green = (argb >>> 8) & 0xFF;
        int blue = argb & 0xFF;
        return (alpha << 24) | (blue << 16) | (green << 8) | red;
    }

    private static long key(int regionX, int regionZ) {
        return ((long) regionX << 32) | (regionZ & 0xFFFF_FFFFL);
    }

    private static int regionX(long key) { return (int) (key >> 32); }
    private static int regionZ(long key) { return (int) key; }

    public static final class Region {
        public final int rx;
        public final int rz;
        private final long generation;
        private final long[] pixels = new long[PIXEL_COUNT];
        private final int[] tints = new int[PIXEL_COUNT];
        private final int[] knownColumnsPerPage = new int[MapPageLayout.PAGES_PER_REGION * MapPageLayout.PAGES_PER_REGION];
        /** One exact count per Minecraft chunk; 256 means the tile is publishable. */
        private final short[] knownColumnsPerChunk = new short[32 * 32];
        /** A completed scan is authoritative even when some/all columns are void. */
        private final long[] completeChunks =
                new long[RegionDataStore.COMPLETE_CHUNK_WORDS];
        /** O(1) explored-data test; maintained with page/chunk coverage counters. */
        private int knownColumnCount;
        private final List<String> biomePalette = new ArrayList<>();
        private final List<String> blockPalette = new ArrayList<>();
        private final Map<String, Integer> biomeIndex = new HashMap<>();
        private final Map<String, Integer> blockIndex = new HashMap<>();
        private final List<SourceCompletion> sourceCompletions = new ArrayList<>();
        private final ReentrantLock lock = new ReentrantLock();
        private volatile boolean loaded;
        private volatile boolean closed;
        private volatile long backfilledMcaMod = -1L;
        private volatile long backfilledMcaLen = -1L;
        private final AtomicBoolean loadScheduled = new AtomicBoolean();
        private long sourceRevision = 1L;
        private long paletteRevision = 1L;
        private final long[] chunkRevisions = new long[32 * 32];
        /** Content changed during the current private 16x16 writer transaction. */
        private final boolean[] surfaceTransactionDirty = new boolean[32 * 32];

        private Region(int rx, int rz, long generation) {
            this.rx = rx;
            this.rz = rz;
            this.generation = generation;
            Arrays.fill(pixels, MapBlockData.EMPTY_PACKED);
            Arrays.fill(tints, SurfaceTintData.UNKNOWN);
        }

        public String getCacheKey() { return rx + "," + rz; }
        public boolean isLoaded() { return loaded && !closed; }
        public long getGeneration() { return generation; }
        public void lock() { lock.lock(); }
        public void unlock() { lock.unlock(); }
        public void close() {
            closed = true;
            deferSourceCompletions();
        }
        boolean beginLoad() { return !closed && loadScheduled.compareAndSet(false, true); }
        void finishLoad() { loadScheduled.set(false); }
        void markLoaded() { if (!closed) loaded = true; }
        void registerSourceCompletion(MapWorkKey key, long revision) {
            if (key == null) return;
            boolean completeNow = false;
            boolean deferNow = false;
            synchronized (sourceCompletions) {
                if (closed) deferNow = true;
                else if (loaded) completeNow = true;
                else sourceCompletions.add(new SourceCompletion(key, revision));
            }
            if (completeNow) MapWorkGraph.getInstance().complete(key, revision);
            if (deferNow) MapWorkGraph.getInstance().defer(key);
        }

        void completeSourceCompletions() {
            synchronized (sourceCompletions) {
                if (sourceCompletions.isEmpty()) return;
                for (int i = 0; i < sourceCompletions.size(); i++) {
                    SourceCompletion completion = sourceCompletions.get(i);
                    MapWorkGraph.getInstance().complete(completion.key(), completion.revision());
                }
                sourceCompletions.clear();
            }
        }

        private void deferSourceCompletions() {
            synchronized (sourceCompletions) {
                if (sourceCompletions.isEmpty()) return;
                for (int i = 0; i < sourceCompletions.size(); i++) {
                    SourceCompletion completion = sourceCompletions.get(i);
                    MapWorkGraph.getInstance().defer(completion.key());
                }
                sourceCompletions.clear();
            }
        }

        private record SourceCompletion(MapWorkKey key, long revision) {
        }

        public MapBlockData getBlockData(int pixelX, int pixelZ) {
            lock.lock();
            try {
                long packed = pixels[pixelZ * 512 + pixelX];
                return MapBlockData.isEmpty(packed) ? null : MapBlockData.unpack(packed);
            } finally {
                lock.unlock();
            }
        }

        public long getPackedBlockData(int pixelX, int pixelZ) {
            lock.lock();
            try {
                return pixels[pixelZ * 512 + pixelX];
            } finally {
                lock.unlock();
            }
        }

        public int getTint(int pixelX, int pixelZ) {
            lock.lock();
            try {
                return tints[pixelZ * 512 + pixelX];
            } finally {
                lock.unlock();
            }
        }

        public String getBlockId(int pixelX, int pixelZ) {
            lock.lock();
            try {
                long packed = pixels[pixelZ * 512 + pixelX];
                if (MapBlockData.isEmpty(packed)) return null;
                int index = MapBlockData.blockId(packed) & 0xFFFF;
                if (index < 0 || index >= blockPalette.size()) {
                    return null;
                }
                return blockPalette.get(index);
            } finally {
                lock.unlock();
            }
        }

        public String getBiomeId(int pixelX, int pixelZ) {
            lock.lock();
            try {
                long packed = pixels[pixelZ * 512 + pixelX];
                if (MapBlockData.isEmpty(packed)) return null;
                int index = MapBlockData.biomeId(packed) & 0xFF;
                if (index == (MapBlockData.NO_BIOME & 0xFF)
                        || index < 0 || index >= biomePalette.size()) {
                    return null;
                }
                return biomePalette.get(index);
            } finally {
                lock.unlock();
            }
        }

        /** O(1) exact-leaf explored-data test used by the fullscreen frontier. */
        public boolean hasAnyDataInPage(int pageX, int pageZ) {
            if (pageX < 0 || pageX >= MapPageLayout.PAGES_PER_REGION
                    || pageZ < 0 || pageZ >= MapPageLayout.PAGES_PER_REGION) {
                return false;
            }
            lock.lock();
            try {
                return knownColumnsPerPage[
                        pageZ * MapPageLayout.PAGES_PER_REGION + pageX] > 0;
            } finally {
                lock.unlock();
            }
        }

        /**
         * Returns the 4x4 chunk mask whose source columns are complete. This is
         * the authoritative target coverage for progressive 16x16 publication.
         */
        public int completeChunkMaskInPage(int pageX, int pageZ) {
            if (pageX < 0 || pageX >= MapPageLayout.PAGES_PER_REGION
                    || pageZ < 0 || pageZ >= MapPageLayout.PAGES_PER_REGION) {
                return 0;
            }
            lock.lock();
            try {
                int result = 0;
                int startChunkX = pageX * MapPageLayout.SUBTILES_PER_PAGE;
                int startChunkZ = pageZ * MapPageLayout.SUBTILES_PER_PAGE;
                for (int localZ = 0; localZ < MapPageLayout.SUBTILES_PER_PAGE; localZ++) {
                    for (int localX = 0; localX < MapPageLayout.SUBTILES_PER_PAGE; localX++) {
                        int chunkIndex = (startChunkZ + localZ) * 32
                                + startChunkX + localX;
                        if (chunkCompleteUnsafe(chunkIndex)) {
                            result |= 1 << MapPageLayout.subtileIndex(localX, localZ);
                        }
                    }
                }
                return result;
            } finally {
                lock.unlock();
            }
        }

        public boolean isChunkSurfaceComplete(int localChunkX, int localChunkZ) {
            if (localChunkX < 0 || localChunkX >= 32
                    || localChunkZ < 0 || localChunkZ >= 32) return false;
            lock.lock();
            try {
                return chunkCompleteUnsafe(localChunkZ * 32 + localChunkX);
            } finally {
                lock.unlock();
            }
        }

        public int knownSurfaceColumnCount(int localChunkX, int localChunkZ) {
            if (localChunkX < 0 || localChunkX >= 32
                    || localChunkZ < 0 || localChunkZ >= 32) return 0;
            lock.lock();
            try {
                return knownColumnsPerChunk[localChunkZ * 32 + localChunkX]
                        & 0xFFFF;
            } finally {
                lock.unlock();
            }
        }

        /**
         * Finishes the private row-major 16x16 writer transaction. A positive
         * revision means this transaction actually published new authority: either
         * some pixel/tint changed, or completion changed from unknown to complete.
         * Re-scanning an already-complete byte-identical chunk returns zero.
         *
         * <p>PASS120 returned the old positive chunk revision for every no-op scan.
         * MapManager interpreted that as a fresh publication and dirtied the exact
         * page plus its halo again, producing 4,084 atomic page refreshes in the
         * supplied ~248 s run. The system only updates a MapTileChunk buffer when its tile
         * transaction actually changed; mirror that invariant here.</p>
         */
        public long finishSurfaceChunkTransaction(int localChunkX, int localChunkZ) {
            if (localChunkX < 0 || localChunkX >= 32
                    || localChunkZ < 0 || localChunkZ >= 32) return 0L;
            lock.lock();
            try {
                int chunkIndex = localChunkZ * 32 + localChunkX;
                boolean contentChanged = surfaceTransactionDirty[chunkIndex];
                surfaceTransactionDirty[chunkIndex] = false;
                boolean completionChanged = SurfaceChunkCoverage.markComplete(
                        completeChunks, chunkIndex);
                if (!contentChanged && !completionChanged) return 0L;
                if (!contentChanged) {
                    // Completion itself is source authority (notably v4->v5 water
                    // migration where retained pixels can compare byte-identical).
                    chunkRevisions[chunkIndex] = ++sourceRevision;
                }
                return chunkRevisions[chunkIndex];
            } finally {
                lock.unlock();
            }
        }

        private boolean chunkCompleteUnsafe(int chunkIndex) {
            return SurfaceChunkCoverage.isComplete(completeChunks, chunkIndex);
        }

        public boolean setBlockData(int pixelX, int pixelZ, MapBlockData data) {
            return setBlockData(pixelX, pixelZ, data, SurfaceTintData.UNKNOWN);
        }

        public boolean setBlockData(int pixelX, int pixelZ, MapBlockData data, int tint) {
            long packed = MapBlockData.pack(data);
            lock.lock();
            try {
                int index = pixelZ * 512 + pixelX;
                long previous = pixels[index];
                if (previous == packed && tints[index] == tint) return false;
                boolean wasKnown = !MapBlockData.isEmpty(previous);
                boolean isKnown = !MapBlockData.isEmpty(packed);
                if (wasKnown != isKnown) {
                    knownColumnCount += isKnown ? 1 : -1;
                    int pageX = pixelX / MapPageLayout.PAGE_SIZE;
                    int pageZ = pixelZ / MapPageLayout.PAGE_SIZE;
                    int pageIndex = pageZ * MapPageLayout.PAGES_PER_REGION + pageX;
                    knownColumnsPerPage[pageIndex] += isKnown ? 1 : -1;
                    int chunkIndex = (pixelZ >>> 4) * 32 + (pixelX >>> 4);
                    knownColumnsPerChunk[chunkIndex] += isKnown ? 1 : -1;
                }
                pixels[index] = packed;
                tints[index] = tint;
                long revision = ++sourceRevision;
                int chunkIndex = (pixelZ >>> 4) * 32 + (pixelX >>> 4);
                chunkRevisions[chunkIndex] = revision;
                return true;
            } finally {
                lock.unlock();
            }
        }

        /** Applies one slice of one 16x16 chunk while holding the region lock once. */
        public SurfaceChunkCommit commitSurfaceChunkSlice(int localChunkX,
                int localChunkZ, int startColumn, long[] packedPixels,
                int[] surfaceTints, boolean[] validColumns,
                int sourceOffset, int count) {
            if (localChunkX < 0 || localChunkX >= 32
                    || localChunkZ < 0 || localChunkZ >= 32
                    || startColumn < 0 || startColumn >= 256
                    || count <= 0) return SurfaceChunkCommit.empty();
            int safeCount = Math.min(count, 256 - startColumn);
            lock.lock();
            try {
                int changed = 0;
                int chunkIndex = localChunkZ * 32 + localChunkX;
                int chunkStartX = localChunkX << 4;
                int chunkStartZ = localChunkZ << 4;
                for (int offset = 0; offset < safeCount; offset++) {
                    int sourceIndex = sourceOffset + offset;
                    if (!validColumns[sourceIndex]) continue;
                    int column = startColumn + offset;
                    int pixelX = chunkStartX + (column & 15);
                    int pixelZ = chunkStartZ + (column >>> 4);
                    int index = pixelZ * 512 + pixelX;
                    long packed = packedPixels[sourceIndex];
                    int tint = surfaceTints[sourceIndex];
                    long previous = pixels[index];
                    // Preserve a durable non-empty observation if a transient live
                    // scan fails to find a surface while the chunk is changing.
                    if (MapBlockData.isEmpty(packed)
                            && !MapBlockData.isEmpty(previous)) continue;
                    if (previous == packed && tints[index] == tint) continue;
                    boolean wasKnown = !MapBlockData.isEmpty(previous);
                    boolean isKnown = !MapBlockData.isEmpty(packed);
                    if (wasKnown != isKnown) {
                        knownColumnCount += isKnown ? 1 : -1;
                        int pageX = pixelX / MapPageLayout.PAGE_SIZE;
                        int pageZ = pixelZ / MapPageLayout.PAGE_SIZE;
                        knownColumnsPerPage[pageZ * MapPageLayout.PAGES_PER_REGION
                                + pageX] += isKnown ? 1 : -1;
                        knownColumnsPerChunk[chunkIndex] += isKnown ? 1 : -1;
                    }
                    pixels[index] = packed;
                    tints[index] = tint;
                    changed++;
                }
                if (changed > 0) {
                    long revision = ++sourceRevision;
                    chunkRevisions[chunkIndex] = revision;
                    surfaceTransactionDirty[chunkIndex] = true;
                }
                return new SurfaceChunkCommit(changed,
                        chunkCompleteUnsafe(chunkIndex),
                        chunkRevisions[chunkIndex]);
            } finally {
                lock.unlock();
            }
        }

        /** Resolves both Surface palette indices under one region lock. */
        public long getOrAddSurfacePaletteIndices(String biomeId, String blockId) {
            String safeBiome = biomeId == null || biomeId.isBlank()
                    ? "minecraft:plains" : biomeId;
            String safeBlock = blockId == null || blockId.isBlank()
                    ? "minecraft:air" : blockId;
            lock.lock();
            try {
                Integer biome = biomeIndex.get(safeBiome);
                if (biome == null) {
                    biome = biomePalette.size() >= 255 ? 254 : biomePalette.size();
                    if (biome < 254 || biomePalette.size() < 255) {
                        biomePalette.add(safeBiome);
                        biomeIndex.put(safeBiome, biome);
                        paletteRevision++;
                    }
                }
                Integer block = blockIndex.get(safeBlock);
                if (block == null) {
                    block = blockPalette.size() >= 65_535
                            ? 65_534 : blockPalette.size();
                    if (block < 65_534 || blockPalette.size() < 65_535) {
                        blockPalette.add(safeBlock);
                        blockIndex.put(safeBlock, block);
                        paletteRevision++;
                    }
                }
                return ((long) biome << 32) | (block & 0xFFFF_FFFFL);
            } finally {
                lock.unlock();
            }
        }

        public int getOrAddBiomeIndex(String biomeId) {
            String safeId = biomeId == null || biomeId.isBlank() ? "minecraft:plains" : biomeId;
            lock.lock();
            try {
                Integer existing = biomeIndex.get(safeId);
                if (existing != null) return existing;
                if (biomePalette.size() >= 255) return 254;
                int index = biomePalette.size();
                biomePalette.add(safeId);
                biomeIndex.put(safeId, index);
                paletteRevision++;
                return index;
            } finally {
                lock.unlock();
            }
        }

        public int getOrAddBlockIndex(String blockId) {
            String safeId = blockId == null || blockId.isBlank() ? "minecraft:air" : blockId;
            lock.lock();
            try {
                Integer existing = blockIndex.get(safeId);
                if (existing != null) return existing;
                if (blockPalette.size() >= 65_535) return 65_534;
                int index = blockPalette.size();
                blockPalette.add(safeId);
                blockIndex.put(safeId, index);
                paletteRevision++;
                return index;
            } finally {
                lock.unlock();
            }
        }

        public long sourceRevision() {
            lock.lock();
            try { return sourceRevision; }
            finally { lock.unlock(); }
        }

        public long chunkRevision(int localChunkX, int localChunkZ) {
            if (localChunkX < 0 || localChunkX >= 32
                    || localChunkZ < 0 || localChunkZ >= 32) return 0L;
            lock.lock();
            try { return chunkRevisions[localChunkZ * 32 + localChunkX]; }
            finally { lock.unlock(); }
        }

        public RegionSourcePalette snapshotSourcePalette() {
            return snapshotSourcePaletteIfChanged(Long.MIN_VALUE);
        }

        public RegionSourcePalette snapshotSourcePaletteIfChanged(
                long knownPaletteRevision) {
            lock.lock();
            try {
                if (knownPaletteRevision >= paletteRevision) return null;
                return RegionSourcePalette.owned(sourceRevision, paletteRevision,
                        biomePalette.toArray(new String[0]),
                        blockPalette.toArray(new String[0]));
            } finally {
                lock.unlock();
            }
        }

        public RegionChunkSnapshot snapshotChunk(int localChunkX, int localChunkZ,
                byte[] lightLevels) {
            if (localChunkX < 0 || localChunkX >= 32
                    || localChunkZ < 0 || localChunkZ >= 32) return null;
            lock.lock();
            try {
                int chunkIndex = localChunkZ * 32 + localChunkX;
                // The system exposes a MapTile only after its complete 16x16 payload is
                // available. Completion is observation state, not a count of
                // non-void blocks: a fully scanned End-island edge (or an entirely
                // void chunk) is authoritative even though fewer than 256 columns
                // contain a block. Requiring knownColumns == 256 permanently
                // rejected those chunks and produced the solid End-stone ribbons
                // surrounded by black tiles.
                if (!chunkCompleteUnsafe(chunkIndex)) return null;
                long[] chunkPixels = new long[16 * 16];
                int[] chunkTints = new int[16 * 16];
                int startX = localChunkX * 16;
                int startZ = localChunkZ * 16;
                byte[] resolvedLights = new byte[16 * 16];
                for (int z = 0; z < 16; z++) {
                    int source = (startZ + z) * 512 + startX;
                    int target = z * 16;
                    System.arraycopy(pixels, source, chunkPixels, target, 16);
                    System.arraycopy(tints, source, chunkTints, target, 16);
                    for (int x = 0; x < 16; x++) {
                        int idx = target + x;
                        long packed = chunkPixels[idx];
                        int packedLight = MapBlockData.isEmpty(packed) ? 0
                                : (MapBlockData.isGlowing(packed) ? 15 : MapBlockData.getBlockLight(packed));
                        int externalLight = (lightLevels != null && idx < lightLevels.length)
                                ? (lightLevels[idx] & 0xFF) : 0;
                        resolvedLights[idx] = (byte) Math.max(packedLight, externalLight);
                    }
                }
                return RegionChunkSnapshot.owned(localChunkX, localChunkZ,
                        chunkRevisions[chunkIndex],
                        chunkPixels, chunkTints, resolvedLights);
            } finally {
                lock.unlock();
            }
        }

        /**
         * Captures a supersampled level-0 fallback source for this 512x512
         * region. PASS117 took one centre sample for every 8x8 output texel. That
         * point sampling aliased ocean-floor detail into the regular dashed/grid
         * pattern visible at wide zoom. PASS118 samples every 4 blocks (128x128)
         * and the worker linearly reduces 2x2 styled samples into each 8x8 output
         * texel, matching filtered child-to-branch minification much more
         * closely without cloning the full 512x512 region.
         */
        public RegionLodSnapshot snapshotLodLevel0() {
            final int outputSize = 128;
            final int halo = 1;
            final int stride = outputSize + halo * 2;
            final int sampleStep = 4;
            lock.lock();
            try {
                long[] sampledPixels = new long[stride * stride];
                int[] sampledTints = new int[stride * stride];
                byte[] sampledKnown = new byte[stride * stride];
                int knownCells = 0;
                for (int sampleZ = 0; sampleZ < stride; sampleZ++) {
                    int localZ = Math.max(0, Math.min(511,
                            (sampleZ - halo) * sampleStep + sampleStep / 2));
                    int sourceRow = localZ * 512;
                    int targetRow = sampleZ * stride;
                    for (int sampleX = 0; sampleX < stride; sampleX++) {
                        int localX = Math.max(0, Math.min(511,
                                (sampleX - halo) * sampleStep + sampleStep / 2));
                        int target = targetRow + sampleX;
                        sampledPixels[target] = pixels[sourceRow + localX];
                        sampledTints[target] = tints[sourceRow + localX];
                        int chunkIndex = (localZ >>> 4) * 32 + (localX >>> 4);
                        if (chunkCompleteUnsafe(chunkIndex)) {
                            sampledKnown[target] = 1;
                            if (sampleX >= halo && sampleX < stride - halo
                                    && sampleZ >= halo && sampleZ < stride - halo) {
                                knownCells++;
                            }
                        }
                    }
                }
                return RegionLodSnapshot.owned(rx, rz, sourceRevision,
                        stride, halo, sampleStep, knownCells,
                        sampledPixels, sampledTints,
                        sampledKnown, biomePalette.toArray(new String[0]),
                        blockPalette.toArray(new String[0]));
            } finally {
                lock.unlock();
            }
        }

        public boolean hasAnyData() {
            lock.lock();
            try { return knownColumnCount > 0; }
            finally { lock.unlock(); }
        }

        public long[] snapshotPackedPixels() {
            lock.lock();
            try {
                return Arrays.copyOf(pixels, pixels.length);
            } finally {
                lock.unlock();
            }
        }

        public int[] snapshotTints() {
            lock.lock();
            try {
                return Arrays.copyOf(tints, tints.length);
            } finally {
                lock.unlock();
            }
        }

        /**
         * Copies only the requested local region rectangle. Page-rooted texture
         * jobs use this instead of cloning all 512x512 columns for every 64x64
         * leaf update. Palette arrays belong to this immutable window and allow
         * the caller to remap indices when a halo crosses a region boundary.
         */
        public RegionWindow snapshotWindow(int minX, int minZ, int width, int height) {
            if (minX < 0 || minZ < 0 || width <= 0 || height <= 0
                    || minX + width > MapPageLayout.REGION_SIZE
                    || minZ + height > MapPageLayout.REGION_SIZE) {
                throw new IllegalArgumentException("Invalid region window "
                        + minX + "," + minZ + " " + width + "x" + height);
            }
            lock.lock();
            try {
                long[] windowPixels = new long[width * height];
                int[] windowTints = new int[width * height];
                byte[] windowKnown = new byte[width * height];
                for (int z = 0; z < height; z++) {
                    int source = (minZ + z) * MapPageLayout.REGION_SIZE + minX;
                    int target = z * width;
                    System.arraycopy(pixels, source, windowPixels, target, width);
                    System.arraycopy(tints, source, windowTints, target, width);
                    int localZ = minZ + z;
                    for (int x = 0; x < width; x++) {
                        int chunkIndex = (localZ >>> 4) * 32
                                + ((minX + x) >>> 4);
                        if (chunkCompleteUnsafe(chunkIndex)) {
                            windowKnown[target + x] = 1;
                        }
                    }
                }
                return new RegionWindow(windowPixels, windowTints, windowKnown,
                        width, height,
                        biomePalette.toArray(new String[0]),
                        blockPalette.toArray(new String[0]));
            } finally {
                lock.unlock();
            }
        }

        /** Legacy snapshot API retained for compatibility with external code. */
        public MapBlockData[] snapshotPixels() {
            lock.lock();
            try {
                MapBlockData[] result = new MapBlockData[pixels.length];
                for (int i = 0; i < pixels.length; i++) {
                    if (!MapBlockData.isEmpty(pixels[i])) result[i] = MapBlockData.unpack(pixels[i]);
                }
                return result;
            } finally {
                lock.unlock();
            }
        }

        public List<String> snapshotBiomePalette() {
            lock.lock();
            try { return new ArrayList<>(biomePalette); }
            finally { lock.unlock(); }
        }

        public List<String> snapshotBlockPalette() {
            lock.lock();
            try { return new ArrayList<>(blockPalette); }
            finally { lock.unlock(); }
        }

        private RegionSnapshot snapshot() {
            lock.lock();
            try {
                return new RegionSnapshot(Arrays.copyOf(pixels, pixels.length),
                        Arrays.copyOf(tints, tints.length),
                        biomePalette.toArray(new String[0]), blockPalette.toArray(new String[0]),
                        Arrays.copyOf(completeChunks, completeChunks.length),
                        sourceRevision);
            } finally {
                lock.unlock();
            }
        }

        private void applyLoadedData(long[] loadedPixels, int[] loadedTints,
                long[] loadedCompleteChunks, List<String> biomes,
                List<String> blocks) {
            lock.lock();
            try {
                if (closed) return;
                if (knownColumnCount > 0 && (!biomePalette.isEmpty() || !blockPalette.isEmpty())) {
                    Map<String, Integer> bioMap = new HashMap<>();
                    for (int i = 0; i < biomes.size(); i++) bioMap.put(biomes.get(i), i);
                    Map<String, Integer> blkMap = new HashMap<>();
                    for (int i = 0; i < blocks.size(); i++) blkMap.put(blocks.get(i), i);
                    for (int i = 0; i < pixels.length; i++) {
                        long existing = pixels[i];
                        if (MapBlockData.isEmpty(existing)) continue;
                        int oldBlk = MapBlockData.blockId(existing) & 0xFFFF;
                        int oldBio = MapBlockData.biomeId(existing) & 0xFF;
                        String blkName = (oldBlk >= 0 && oldBlk < blockPalette.size())
                                ? blockPalette.get(oldBlk) : "minecraft:stone";
                        String bioName = (oldBio >= 0 && oldBio < biomePalette.size())
                                ? biomePalette.get(oldBio) : "minecraft:plains";
                        int newBlk = internPaletteEntry(blkName, blocks, blkMap, 65534);
                        int newBio = internPaletteEntry(bioName, biomes, bioMap, 254);
                        loadedPixels[i] = MapBlockData.packRaw(
                                MapBlockData.topY(existing),
                                (short) newBlk,
                                (byte) newBio,
                                MapBlockData.flags(existing),
                                MapBlockData.floorY(existing));
                        loadedTints[i] = tints[i];
                    }
                    if (loadedCompleteChunks != null
                            && loadedCompleteChunks.length == completeChunks.length) {
                        for (int w = 0; w < completeChunks.length; w++) {
                            loadedCompleteChunks[w] |= completeChunks[w];
                        }
                    }
                }
                System.arraycopy(loadedPixels, 0, pixels, 0, pixels.length);
                System.arraycopy(loadedTints, 0, tints, 0, tints.length);
                Arrays.fill(knownColumnsPerPage, 0);
                Arrays.fill(knownColumnsPerChunk, (short) 0);
                Arrays.fill(completeChunks, 0L);
                if (loadedCompleteChunks != null
                        && loadedCompleteChunks.length == completeChunks.length) {
                    System.arraycopy(loadedCompleteChunks, 0, completeChunks, 0,
                            completeChunks.length);
                }
                knownColumnCount = 0;
                for (int z = 0; z < 512; z++) {
                    int pageZ = z / MapPageLayout.PAGE_SIZE;
                    int row = z * 512;
                    for (int x = 0; x < 512; x++) {
                        if (MapBlockData.isEmpty(pixels[row + x])) continue;
                        knownColumnCount++;
                        int pageX = x / MapPageLayout.PAGE_SIZE;
                        knownColumnsPerPage[
                                pageZ * MapPageLayout.PAGES_PER_REGION + pageX]++;
                        knownColumnsPerChunk[(z >>> 4) * 32 + (x >>> 4)]++;
                    }
                }
                biomePalette.clear();
                biomePalette.addAll(biomes);
                blockPalette.clear();
                blockPalette.addAll(blocks);
                biomeIndex.clear();
                for (int i = 0; i < biomePalette.size(); i++) biomeIndex.put(biomePalette.get(i), i);
                blockIndex.clear();
                for (int i = 0; i < blockPalette.size(); i++) blockIndex.put(blockPalette.get(i), i);
                paletteRevision++;
                long loadedRevision = ++sourceRevision;
                Arrays.fill(chunkRevisions, loadedRevision);
            } finally {
                lock.unlock();
            }
        }

        private boolean isChunkComplete(int cx, int cz) {
            int chunkIndex = (cz << 5) | cx;
            lock.lock();
            try {
                return SurfaceChunkCoverage.isComplete(completeChunks, chunkIndex);
            } finally {
                lock.unlock();
            }
        }

        private boolean applyServerCornerChunk(int cx, int cz, short[] topYs, short[] floorYs,
                byte[] flagsArr, String[] blkNames, String[] bioNames, boolean markComplete) {
            int chunkIndex = (cz << 5) | cx;
            lock.lock();
            try {
                if (closed) return false;
                if (SurfaceChunkCoverage.isComplete(completeChunks, chunkIndex)
                        && (knownColumnsPerChunk[chunkIndex] & 0xFFFF) > 0) return false;
                int baseX = cx << 4;
                int baseZ = cz << 4;
                int pageX = baseX / MapPageLayout.PAGE_SIZE;
                int pageZ = baseZ / MapPageLayout.PAGE_SIZE;
                int pageIdx = pageZ * MapPageLayout.PAGES_PER_REGION + pageX;
                boolean modified = false;
                for (int lz = 0; lz < 16; lz++) {
                    int row = (baseZ + lz) * 512 + baseX;
                    int srcRow = lz << 4;
                    for (int lx = 0; lx < 16; lx++) {
                        int srcIdx = srcRow + lx;
                        String blkName = blkNames[srcIdx];
                        if (blkName == null) continue;
                        int idx = row + lx;
                        long existing = pixels[idx];
                        boolean wasEmpty = MapBlockData.isEmpty(existing);
                        if (!wasEmpty && (!markComplete || topYs[srcIdx] <= MapBlockData.topY(existing))) continue;
                        String safeBio = bioNames[srcIdx] == null || bioNames[srcIdx].isBlank()
                                ? "minecraft:plains" : bioNames[srcIdx];
                        Integer bio = biomeIndex.get(safeBio);
                        if (bio == null) {
                            bio = biomePalette.size() >= 255 ? 254 : biomePalette.size();
                            if (bio < 254 || biomePalette.size() < 255) {
                                biomePalette.add(safeBio);
                                biomeIndex.put(safeBio, bio);
                                paletteRevision++;
                            }
                        }
                        Integer blk = blockIndex.get(blkName);
                        if (blk == null) {
                            blk = blockPalette.size() >= 65_535 ? 65_534 : blockPalette.size();
                            if (blk < 65_534 || blockPalette.size() < 65_535) {
                                blockPalette.add(blkName);
                                blockIndex.put(blkName, blk);
                                paletteRevision++;
                            }
                        }
                        pixels[idx] = MapBlockData.packRaw(
                                topYs[srcIdx], (short) blk.intValue(), (byte) bio.intValue(),
                                flagsArr[srcIdx], floorYs[srcIdx]);
                        tints[idx] = SurfaceTintData.NONE;
                        if (wasEmpty) {
                            knownColumnCount++;
                            knownColumnsPerPage[pageIdx]++;
                            knownColumnsPerChunk[chunkIndex]++;
                        }
                        modified = true;
                    }
                }
                if (markComplete) {
                    SurfaceChunkCoverage.markComplete(completeChunks, chunkIndex);
                }
                if (modified) {
                    long rev = ++sourceRevision;
                    chunkRevisions[chunkIndex] = rev;
                }
                return modified;
            } finally {
                lock.unlock();
            }
        }
    }

    public record RegionWindow(long[] pixels, int[] tints, byte[] known,
            int width, int height,
            String[] biomePalette, String[] blockPalette) {
    }

    /** Immutable, ownership-transferred source for a 64x64 region LOD build. */
    public static final class RegionLodSnapshot {
        private final int regionX;
        private final int regionZ;
        private final long sourceRevision;
        private final int stride;
        private final int halo;
        private final int sampleStep;
        private final int knownCells;
        private final long[] pixels;
        private final int[] tints;
        private final byte[] known;
        private final String[] biomePalette;
        private final String[] blockPalette;

        private RegionLodSnapshot(int regionX, int regionZ,
                long sourceRevision, int stride, int halo, int sampleStep,
                int knownCells, long[] pixels, int[] tints, byte[] known,
                String[] biomePalette, String[] blockPalette) {
            this.regionX = regionX;
            this.regionZ = regionZ;
            this.sourceRevision = Math.max(1L, sourceRevision);
            this.stride = stride;
            this.halo = halo;
            this.sampleStep = Math.max(1, sampleStep);
            this.knownCells = Math.max(0, knownCells);
            this.pixels = pixels;
            this.tints = tints;
            this.known = known;
            this.biomePalette = biomePalette;
            this.blockPalette = blockPalette;
        }

        static RegionLodSnapshot owned(int regionX, int regionZ,
                long sourceRevision, int stride, int halo, int sampleStep,
                int knownCells, long[] pixels, int[] tints, byte[] known,
                String[] biomePalette, String[] blockPalette) {
            return new RegionLodSnapshot(regionX, regionZ, sourceRevision,
                    stride, halo, sampleStep, knownCells, pixels, tints, known,
                    biomePalette, blockPalette);
        }

        public int regionX() { return regionX; }
        public int regionZ() { return regionZ; }
        public long sourceRevision() { return sourceRevision; }
        public int stride() { return stride; }
        public int halo() { return halo; }
        public int sampleStep() { return sampleStep; }
        public int knownCells() { return knownCells; }
        public long[] pixelsUnsafe() { return pixels; }
        public int[] tintsUnsafe() { return tints; }
        public byte[] knownUnsafe() { return known; }
        public String[] biomePaletteUnsafe() { return biomePalette; }
        public String[] blockPaletteUnsafe() { return blockPalette; }
    }

    public record SurfaceChunkCommit(int changedColumns,
            boolean chunkComplete, long chunkRevision) {
        private static SurfaceChunkCommit empty() {
            return new SurfaceChunkCommit(0, false, 0L);
        }
    }

    public static final class RegionSourcePalette {
        private final long sourceRevision;
        private final long paletteRevision;
        private final String[] biomePalette;
        private final String[] blockPalette;

        public RegionSourcePalette(long sourceRevision,
                String[] biomePalette, String[] blockPalette) {
            this(sourceRevision, sourceRevision, biomePalette, blockPalette, true);
        }

        public RegionSourcePalette(long sourceRevision, long paletteRevision,
                String[] biomePalette, String[] blockPalette) {
            this(sourceRevision, paletteRevision, biomePalette, blockPalette, true);
        }

        private RegionSourcePalette(long sourceRevision, long paletteRevision,
                String[] biomePalette, String[] blockPalette, boolean copy) {
            this.sourceRevision = Math.max(1L, sourceRevision);
            this.paletteRevision = Math.max(1L, paletteRevision);
            String[] safeBiomes = biomePalette == null ? new String[0] : biomePalette;
            String[] safeBlocks = blockPalette == null ? new String[0] : blockPalette;
            this.biomePalette = copy
                    ? Arrays.copyOf(safeBiomes, safeBiomes.length) : safeBiomes;
            this.blockPalette = copy
                    ? Arrays.copyOf(safeBlocks, safeBlocks.length) : safeBlocks;
        }

        static RegionSourcePalette owned(long sourceRevision,
                long paletteRevision, String[] biomePalette,
                String[] blockPalette) {
            return new RegionSourcePalette(sourceRevision, paletteRevision,
                    biomePalette, blockPalette, false);
        }

        public long sourceRevision() { return sourceRevision; }
        public long paletteRevision() { return paletteRevision; }
        public String[] biomePalette() {
            return Arrays.copyOf(biomePalette, biomePalette.length);
        }
        public String[] blockPalette() {
            return Arrays.copyOf(blockPalette, blockPalette.length);
        }
        String[] biomePaletteUnsafe() { return biomePalette; }
        String[] blockPaletteUnsafe() { return blockPalette; }
    }

    public static final class RegionChunkSnapshot {
        private final int localChunkX;
        private final int localChunkZ;
        private final long sourceRevision;
        private final long[] packedPixels;
        private final int[] tints;
        private final byte[] lightLevels;

        public RegionChunkSnapshot(int localChunkX, int localChunkZ,
                long sourceRevision, long[] packedPixels, int[] tints,
                byte[] lightLevels) {
            this(localChunkX, localChunkZ, sourceRevision,
                    packedPixels, tints, lightLevels, true);
        }

        private RegionChunkSnapshot(int localChunkX, int localChunkZ,
                long sourceRevision, long[] packedPixels, int[] tints,
                byte[] lightLevels, boolean copy) {
            if (packedPixels == null || packedPixels.length != 256
                    || tints == null || tints.length != 256
                    || (lightLevels != null && lightLevels.length != 256)) {
                throw new IllegalArgumentException("Region chunk snapshot requires 256 columns");
            }
            this.localChunkX = localChunkX;
            this.localChunkZ = localChunkZ;
            this.sourceRevision = Math.max(1L, sourceRevision);
            this.packedPixels = copy
                    ? Arrays.copyOf(packedPixels, packedPixels.length) : packedPixels;
            this.tints = copy ? Arrays.copyOf(tints, tints.length) : tints;
            this.lightLevels = lightLevels == null ? null
                    : copy ? Arrays.copyOf(lightLevels, lightLevels.length)
                    : lightLevels;
        }

        static RegionChunkSnapshot owned(int localChunkX, int localChunkZ,
                long sourceRevision, long[] packedPixels, int[] tints,
                byte[] lightLevels) {
            return new RegionChunkSnapshot(localChunkX, localChunkZ,
                    sourceRevision, packedPixels, tints, lightLevels, false);
        }

        public int localChunkX() { return localChunkX; }
        public int localChunkZ() { return localChunkZ; }
        public long sourceRevision() { return sourceRevision; }
        public long[] packedPixels() {
            return Arrays.copyOf(packedPixels, packedPixels.length);
        }
        public int[] tints() { return Arrays.copyOf(tints, tints.length); }
        public byte[] lightLevels() { return lightLevels == null ? null
                : Arrays.copyOf(lightLevels, lightLevels.length); }
        long[] packedPixelsUnsafe() { return packedPixels; }
        int[] tintsUnsafe() { return tints; }
        byte[] lightLevelsUnsafe() { return lightLevels; }
    }

    private record RegionSnapshot(long[] pixels, int[] tints,
            String[] biomePalette, String[] blockPalette, long[] completeChunks,
            long sourceRevision) {
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static class PinData {
        public boolean active;
        public double x;
        public double z;
        // Nullable for backward compatibility with pre-PASS128 pin.json files.
        public Boolean routeStartValid;
        public Double routeStartX;
        public Double routeStartZ;
    }

    private void loadPin() {
        if (currentDimensionDir == null) {
            resetPinState();
            return;
        }
        File file = new File(currentDimensionDir, "pin.json");
        if (!file.exists()) {
            resetPinState();
            return;
        }
        try (var reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            PinData data = GSON.fromJson(reader, PinData.class);
            if (data == null || !validPinCoordinate(data.x)
                    || !validPinCoordinate(data.z)) {
                throw new IOException("Invalid pin coordinates");
            }
            MapConfig.pinActive = data.active;
            MapConfig.pinWorldX = data.x;
            MapConfig.pinWorldZ = data.z;
            boolean validRouteStart = Boolean.TRUE.equals(data.routeStartValid)
                    && data.routeStartX != null && data.routeStartZ != null
                    && validPinCoordinate(data.routeStartX)
                    && validPinCoordinate(data.routeStartZ);
            MapConfig.pinRouteStartValid = data.active && validRouteStart;
            MapConfig.pinRouteStartWorldX = validRouteStart ? data.routeStartX : 0.0;
            MapConfig.pinRouteStartWorldZ = validRouteStart ? data.routeStartZ : 0.0;
        } catch (Exception exception) {
            LOGGER.error("Failed to load pin data; preserving unreadable file", exception);
            resetPinState();
            quarantineSmallJson(file);
        }
    }

    private static boolean validPinCoordinate(double value) {
        return Double.isFinite(value) && Math.abs(value) <= 30_000_000.0;
    }

    private static void resetPinState() {
        MapConfig.pinActive = false;
        MapConfig.pinWorldX = 0.0;
        MapConfig.pinWorldZ = 0.0;
        MapConfig.pinRouteStartValid = false;
        MapConfig.pinRouteStartWorldX = 0.0;
        MapConfig.pinRouteStartWorldZ = 0.0;
    }

    public synchronized void savePin() {
        if (currentDimensionDir == null) return;
        File file = new File(currentDimensionDir, "pin.json");
        Path temporary = null;
        try {
            Files.createDirectories(currentDimensionDir.toPath());
            temporary = Files.createTempFile(currentDimensionDir.toPath(), "pin.", ".tmp");
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                PinData data = new PinData();
                boolean validCoordinates = validPinCoordinate(MapConfig.pinWorldX)
                        && validPinCoordinate(MapConfig.pinWorldZ);
                boolean validRouteStart = MapConfig.pinRouteStartValid
                        && validPinCoordinate(MapConfig.pinRouteStartWorldX)
                        && validPinCoordinate(MapConfig.pinRouteStartWorldZ);
                data.active = MapConfig.pinActive && validCoordinates;
                data.x = validCoordinates ? MapConfig.pinWorldX : 0.0;
                data.z = validCoordinates ? MapConfig.pinWorldZ : 0.0;
                data.routeStartValid = data.active && validRouteStart;
                data.routeStartX = validRouteStart
                        ? MapConfig.pinRouteStartWorldX : null;
                data.routeStartZ = validRouteStart
                        ? MapConfig.pinRouteStartWorldZ : null;
                GSON.toJson(data, writer);
            }
            moveReplacing(temporary, file.toPath());
            temporary = null;
        } catch (IOException exception) {
            LOGGER.error("Failed to save pin data atomically", exception);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static void quarantineSmallJson(File file) {
        if (file == null || !file.isFile()) return;
        Path source = file.toPath();
        Path quarantine = source.resolveSibling(file.getName() + ".corrupt." + System.currentTimeMillis());
        try {
            moveReplacing(source, quarantine);
        } catch (IOException exception) {
            LOGGER.warn("Could not quarantine unreadable file {}", file, exception);
        }
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException atomicFailed) {
            try {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveFailed) {
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                Files.deleteIfExists(source);
            }
        }
    }

    public record DimensionMapProfile(String resourceId, int minY, int maxY,
            boolean hasSkyLight, boolean hasCeiling, boolean forceBrightLightmap,
            float ambientLight, double coordinateScale, boolean known) {
        private static final int VERSION = 2;
        private static final String FILE_NAME = ".dimension_profile";

        public DimensionMapProfile {
            resourceId = normalize(resourceId);
            if (maxY < minY) maxY = minY;
            if (!Float.isFinite(ambientLight)) ambientLight = 0.0f;
            ambientLight = Math.max(0.0f, Math.min(1.0f, ambientLight));
            if (!Double.isFinite(coordinateScale) || coordinateScale <= 0.0) {
                coordinateScale = 1.0;
            }
        }

        public static DimensionMapProfile fromLevel(Level level, String resourceId) {
            if (level == null) return fallback(resourceId);
            boolean forceBright = queryForceBrightLightmap(level);
            double scale = queryCoordinateScale(level);
            float ambient = queryAmbientLight(level);
            return new DimensionMapProfile(resourceId,
                    level.getMinY(), level.getMaxY(),
                    level.dimensionType().hasSkyLight(),
                    level.dimensionType().hasCeiling(), forceBright, ambient, scale, true);
        }

        public static DimensionMapProfile resolve(Path dimensionDirectory,
                String resourceId) {
            DimensionMapProfile saved = load(dimensionDirectory, resourceId);
            if (saved.known()) return saved;
            DimensionMapProfile integrated = fromIntegratedServer(resourceId);
            if (integrated != null) {
                integrated.save(dimensionDirectory);
                return integrated;
            }
            return saved;
        }

        public static DimensionMapProfile load(Path dimensionDirectory,
                String resourceId) {
            Path file = dimensionDirectory == null ? null
                    : dimensionDirectory.resolve(FILE_NAME);
            if (file == null || !Files.isRegularFile(file)) return fallback(resourceId);
            java.util.Properties values = new java.util.Properties();
            try (java.io.InputStream input = Files.newInputStream(file)) {
                values.load(input);
                int version = parseInt(values.getProperty("version"), 0);
                if (version < 1 || version > VERSION) return fallback(resourceId);
                String id = normalize(values.getProperty("resource_id", resourceId));
                DimensionMapProfile fallback = fallback(id);
                return new DimensionMapProfile(id,
                        parseInt(values.getProperty("min_y"), fallback.minY()),
                        parseInt(values.getProperty("max_y"), fallback.maxY()),
                        Boolean.parseBoolean(values.getProperty("has_skylight")),
                        Boolean.parseBoolean(values.getProperty("has_ceiling")),
                        Boolean.parseBoolean(values.getProperty("force_bright_lightmap")),
                        version >= 2
                                ? parseFloat(values.getProperty("ambient_light"), fallback.ambientLight())
                                : fallback.ambientLight(),
                        parseDouble(values.getProperty("coordinate_scale"), 1.0),
                        true);
            } catch (IOException | RuntimeException ignored) {
                return fallback(resourceId);
            }
        }

        public void save(Path dimensionDirectory) {
            if (dimensionDirectory == null || !known) return;
            try {
                Files.createDirectories(dimensionDirectory);
                Path file = dimensionDirectory.resolve(FILE_NAME);
                Path temp = dimensionDirectory.resolve(FILE_NAME + ".tmp");
                java.util.Properties values = new java.util.Properties();
                values.setProperty("version", Integer.toString(VERSION));
                values.setProperty("resource_id", resourceId);
                values.setProperty("min_y", Integer.toString(minY));
                values.setProperty("max_y", Integer.toString(maxY));
                values.setProperty("has_skylight", Boolean.toString(hasSkyLight));
                values.setProperty("has_ceiling", Boolean.toString(hasCeiling));
                values.setProperty("force_bright_lightmap",
                        Boolean.toString(forceBrightLightmap));
                values.setProperty("ambient_light", Float.toString(ambientLight));
                values.setProperty("coordinate_scale", Double.toString(coordinateScale));
                try (java.io.OutputStream output = Files.newOutputStream(temp)) {
                    values.store(output, "SimpleMap dimension profile v" + VERSION);
                }
                try {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException ignored) {
            }
        }

        public int clampY(int y) {
            return Math.max(minY, Math.min(maxY, y));
        }

        public static DimensionMapProfile fallback(String resourceId) {
            String id = normalize(resourceId);
            return switch (id) {
                case "minecraft:overworld" -> new DimensionMapProfile(id,
                        -64, 319, true, false, false, 0.0f, 1.0, true);
                case "minecraft:the_nether" -> new DimensionMapProfile(id,
                        0, 255, false, true, false, 0.1f, 8.0, true);
                case "minecraft:the_end" -> new DimensionMapProfile(id,
                        0, 255, false, false, true, 0.0f, 1.0, true);
                default -> new DimensionMapProfile(id,
                        -64, 319, false, false, false, 0.0f, 1.0, false);
            };
        }

        private static DimensionMapProfile fromIntegratedServer(String resourceId) {
            String target = normalize(resourceId);
            try {
                Object server = Minecraft.getInstance().getSingleplayerServer();
                if (server == null) return null;
                Object levels = server.getClass().getMethod("getAllLevels").invoke(server);
                if (!(levels instanceof Iterable<?> iterable)) return null;
                for (Object candidate : iterable) {
                    if (!(candidate instanceof Level level)) continue;
                    if (!target.equals(normalize(level.dimension().identifier().toString()))) continue;
                    return fromLevel(level, target);
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
            }
            return null;
        }

        private static float queryAmbientLight(Level level) {
            try {
                return level.dimensionType().ambientLight();
            } catch (Throwable ignored) {
                return 0.0f;
            }
        }

        private static double queryCoordinateScale(Level level) {
            try {
                return level.dimensionType().coordinateScale();
            } catch (Throwable ignored) {
                return 1.0;
            }
        }

        private static boolean queryForceBrightLightmap(Level level) {
            //? if >=26.1 {
            try {
                var dimensionType = level.dimensionType();
                return dimensionType.skybox() == net.minecraft.world.level.dimension.DimensionType.Skybox.END
                        || dimensionType.ambientLight() >= 0.95f;
            } catch (RuntimeException ignored) {
                return level.dimension() == Level.END;
            }
            //?} else {
            /*try {
                Object effects = level.getClass().getMethod("effects").invoke(level);
                if (effects == null) return false;
                Object result = effects.getClass().getMethod("forceBrightLightmap").invoke(effects);
                return result instanceof Boolean value && value;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                return level.dimension() == Level.END;
            }
            *///?}
        }

        private static int parseInt(String value, int fallback) {
            try { return Integer.parseInt(value); }
            catch (RuntimeException ignored) { return fallback; }
        }

        private static float parseFloat(String value, float fallback) {
            try { return Float.parseFloat(value); }
            catch (RuntimeException ignored) { return fallback; }
        }

        private static double parseDouble(String value, double fallback) {
            try { return Double.parseDouble(value); }
            catch (RuntimeException ignored) { return fallback; }
        }

        private static String normalize(String id) {
            if (id == null || id.isBlank()) return "minecraft:overworld";
            return id.trim().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * Server-authoritative map teleport helper.
     */
    public static final class MapTeleportController {
        private MapTeleportController() {
        }

        public static boolean canTeleport(Minecraft minecraft) {
            if (minecraft == null || minecraft.player == null
                    || minecraft.player.connection == null) {
                return false;
            }
            //? if >=26.4 {
            /*String custom = MapConfig.customTeleportCommand == null
                    ? "" : MapConfig.customTeleportCommand.trim();
            var box = minecraft.player.connection.commandSuggestions();
            var provider = minecraft.player.connection.getSuggestionsProvider();
            if (box == null || provider == null) {
                return !custom.isEmpty();
            }
            if (!custom.isEmpty()) {
                String rootCmd = custom.startsWith("/") ? custom.substring(1).trim() : custom;
                int sp = rootCmd.indexOf(' ');
                if (sp > 0) rootCmd = rootCmd.substring(0, sp);
                return (!rootCmd.isEmpty()
                        && !box.parse(rootCmd, provider).parseResults().getContext().getNodes().isEmpty())
                        || !box.parse("teleport", provider).parseResults().getContext().getNodes().isEmpty();
            }
            return !box.parse("teleport", provider).parseResults().getContext().getNodes().isEmpty();
            *///?} else {
            String custom = MapConfig.customTeleportCommand == null
                    ? "" : MapConfig.customTeleportCommand.trim();
            if (!custom.isEmpty()) {
                String rootCmd = custom.startsWith("/") ? custom.substring(1).trim() : custom;
                int sp = rootCmd.indexOf(' ');
                if (sp > 0) rootCmd = rootCmd.substring(0, sp);
                var commands = minecraft.player.connection.getCommands();
                if (commands == null || commands.getRoot() == null) return true;
                return commands.getRoot().getChild(rootCmd) != null
                        || commands.getRoot().getChild("teleport") != null;
            }
            var commands = minecraft.player.connection.getCommands();
            return commands != null
                    && commands.getRoot() != null
                    && commands.getRoot().getChild("teleport") != null;
            //?}
        }

        public static int defaultTargetY(String dimension) {
            String normalized = MapManager.normalizeDimensionResourceId(dimension)
                    .toLowerCase(java.util.Locale.ROOT);
            if (normalized.equals("minecraft:the_nether") || normalized.endsWith(":the_nether")
                    || normalized.endsWith(":nether")) {
                return 65;
            }
            if (normalized.equals("minecraft:the_end") || normalized.endsWith(":the_end")
                    || normalized.endsWith(":end")) {
                return 80;
            }
            return 100;
        }

        private static boolean hasCommand(Minecraft minecraft, String rootCmd) {
            if (minecraft == null || minecraft.player == null || minecraft.player.connection == null
                    || rootCmd == null || rootCmd.isEmpty()) {
                return false;
            }
            //? if >=26.4 {
            /*var box = minecraft.player.connection.commandSuggestions();
            var provider = minecraft.player.connection.getSuggestionsProvider();
            if (box == null || provider == null) return false;
            return !box.parse(rootCmd, provider).parseResults().getContext().getNodes().isEmpty();
            *///?} else {
            var commands = minecraft.player.connection.getCommands();
            return commands != null && commands.getRoot() != null
                    && commands.getRoot().getChild(rootCmd) != null;
            //?}
        }

        private static boolean isCeilingDimensionId(String dimension) {
            String normalized = MapManager.normalizeDimensionResourceId(dimension)
                    .toLowerCase(java.util.Locale.ROOT);
            return normalized.equals("minecraft:the_nether")
                    || normalized.endsWith(":the_nether")
                    || normalized.endsWith(":nether");
        }

        private static boolean isEndDimensionId(String dimension) {
            String normalized = MapManager.normalizeDimensionResourceId(dimension)
                    .toLowerCase(java.util.Locale.ROOT);
            return normalized.equals("minecraft:the_end")
                    || normalized.endsWith(":the_end")
                    || normalized.endsWith(":end");
        }

        private record PendingSafeTeleport(String targetDimension, int x, int z,
                long startedNanos, long timeoutNanos) {}

        private static volatile PendingSafeTeleport pendingSafeTeleport;
        private static volatile String pendingSafeTeleportDim;
        private static volatile int pendingSafeTeleportX;
        private static volatile int pendingSafeTeleportZ;
        private static volatile boolean pendingSafeTeleportPayload;

        public static boolean teleport(Minecraft minecraft, String dimension,
                int x, int y, int z) {
            return teleport(minecraft, dimension, x, y, z, true);
        }

        public static boolean teleport(Minecraft minecraft, String dimension,
                int x, int y, int z, boolean heightKnown) {
            if (minecraft == null || minecraft.player == null
                    || minecraft.player.connection == null) {
                return false;
            }
            if (!canTeleport(minecraft)) {
                //? if >=26.1 {
                minecraft.player.sendSystemMessage(Component.translatable("gui.simplemap.msg.teleport_permission"));
                //?} else {
                /*minecraft.player.displayClientMessage(Component.translatable("gui.simplemap.msg.teleport_permission"), false);
                *///?}
                return false;
            }

            MapManager manager = MapManager.getInstance();
            String targetDimension = manager.resolveDimensionResourceId(dimension);
            net.minecraft.resources.Identifier targetId = net.minecraft.resources.Identifier.tryParse(targetDimension);
            if (targetId == null) {
                //? if >=26.1 {
                minecraft.player.sendSystemMessage(Component.translatable("gui.simplemap.msg.invalid_dimension", targetDimension));
                //?} else {
                /*minecraft.player.displayClientMessage(Component.translatable("gui.simplemap.msg.invalid_dimension", targetDimension), false);
                *///?}
                return false;
            }

            String liveDimension = MapManager.normalizeDimensionResourceId(
                    manager.getLiveDimensionResourceId());
            boolean crossDimension = !targetId.toString().equals(liveDimension);
            String customTemplate = MapConfig.customTeleportCommand == null
                    ? "" : MapConfig.customTeleportCommand.trim();
            boolean useSafe = MapConfig.safeTeleport && customTemplate.isEmpty();

            if (!customTemplate.isEmpty()) {
                String raw = customTemplate.startsWith("/")
                        ? customTemplate.substring(1).trim() : customTemplate;
                String playerName = minecraft.player.getScoreboardName();
                String command = raw
                        .replace("{x}", Integer.toString(x))
                        .replace("{y}", Integer.toString(y))
                        .replace("{z}", Integer.toString(z))
                        .replace("{dim}", targetId.toString())
                        .replace("{player}", playerName == null ? "@s" : playerName);
                if (crossDimension) {
                    startTransition(targetId.toString(), command);
                    return true;
                }
                minecraft.player.connection.sendCommand(command);
                return true;
            }

            // Tier 1: Server extension (mod or Paper plugin or Singleplayer) handles safe teleport
            if (useSafe && com.velorise.simplemap.network.ClientNetworkHandler.isServerExtensionAvailable()) {
                if (crossDimension) {
                    startSafePayloadTransition(targetId.toString(), x, z);
                    return true;
                }
                if (com.velorise.simplemap.network.ClientNetworkHandler.sendToServer(
                        new com.velorise.simplemap.network.payload.SafeTeleportRequestPayload(
                                targetId.toString(), x, z))) {
                    return true;
                }
            }

            // Tier 2: Known surface/waypoint height -> direct single teleport
            if (!useSafe || heightKnown) {
                String command = crossDimension
                        ? String.format(java.util.Locale.ROOT,
                                "execute in %s run teleport @s %d %d %d",
                                targetId, x, y, z)
                        : String.format(java.util.Locale.ROOT,
                                "teleport %d %d %d", x, y, z);
                if (crossDimension) {
                    startTransition(targetId.toString(), command);
                } else {
                    minecraft.player.connection.sendCommand(command);
                }
                return true;
            }

            // Tier 3: Client-only unexplored dark region
            boolean isSurvivalOrAdv = !minecraft.player.getAbilities().instabuild
                    && !minecraft.player.isSpectator();
            boolean canSpread = hasCommand(minecraft, "spreadplayers")
                    && (!crossDimension || hasCommand(minecraft, "execute"));
            if (isSurvivalOrAdv && canSpread) {
                String baseCmd = isCeilingDimensionId(targetId.toString())
                        ? String.format(java.util.Locale.ROOT,
                                "spreadplayers %d %d 0 1 under 125 false @s", x, z)
                        : String.format(java.util.Locale.ROOT,
                                "spreadplayers %d %d 0 1 false @s", x, z);
                String command = crossDimension
                        ? "execute in " + targetId + " run " + baseCmd
                        : baseCmd;
                if (crossDimension) {
                    startTransition(targetId.toString(), command);
                } else {
                    minecraft.player.connection.sendCommand(command);
                }
                return true;
            }

            // Tier 3 Fallback: Two-step /tp with slow_falling (if Survival & /effect available)
            if (isSurvivalOrAdv && hasCommand(minecraft, "effect")) {
                minecraft.player.connection.sendCommand("effect give @s minecraft:slow_falling 8 0 true");
            }
            int probeY = isCeilingDimensionId(targetId.toString())
                    ? 100 : (isEndDimensionId(targetId.toString()) ? 120 : 319);
            String probeCmd = crossDimension
                    ? String.format(java.util.Locale.ROOT,
                            "execute in %s run teleport @s %d %d %d",
                            targetId, x, probeY, z)
                    : String.format(java.util.Locale.ROOT,
                            "teleport %d %d %d", x, probeY, z);
            pendingSafeTeleport = new PendingSafeTeleport(
                    targetId.toString(), x, z, System.nanoTime(), 4_000_000_000L);
            if (crossDimension) {
                startTransition(targetId.toString(), probeCmd);
            } else {
                minecraft.player.connection.sendCommand(probeCmd);
            }
            return true;
        }

        private static final long COMMAND_DELAY_NANOS = 220_000_000L;
        private static final long DURATION_NANOS = 900_000_000L;
        private static volatile long startedAtNanos;
        private static volatile int tintRgb = 0x6D3AA8;
        private static volatile String pendingCommand;

        private static void startSafePayloadTransition(String targetDimension, int x, int z) {
            setTransitionTint(targetDimension);
            pendingCommand = null;
            pendingSafeTeleportDim = targetDimension;
            pendingSafeTeleportX = x;
            pendingSafeTeleportZ = z;
            pendingSafeTeleportPayload = true;
            startedAtNanos = System.nanoTime();
        }

        private static void setTransitionTint(String targetDimension) {
            String id = targetDimension == null ? "" : targetDimension.toLowerCase(java.util.Locale.ROOT);
            if (id.contains("nether")) tintRgb = 0x7B245E;
            else if (id.contains("end")) tintRgb = 0xD8D29B;
            else tintRgb = 0x397A9A;
        }

        public static void startTransition(String targetDimension, String command) {
            setTransitionTint(targetDimension);
            pendingSafeTeleportPayload = false;
            pendingCommand = command;
            startedAtNanos = System.nanoTime();
        }

        public static void tickTransition() {
            Minecraft minecraft = Minecraft.getInstance();
            long start = startedAtNanos;
            if (start != 0L && System.nanoTime() - start >= COMMAND_DELAY_NANOS) {
                if (pendingSafeTeleportPayload) {
                    pendingSafeTeleportPayload = false;
                    String targetDim = pendingSafeTeleportDim;
                    int tx = pendingSafeTeleportX;
                    int tz = pendingSafeTeleportZ;
                    if (minecraft.player != null && minecraft.player.connection != null) {
                        if (!com.velorise.simplemap.network.ClientNetworkHandler.sendToServer(
                                new com.velorise.simplemap.network.payload.SafeTeleportRequestPayload(
                                        targetDim, tx, tz))) {
                            int fallbackY = defaultTargetY(targetDim);
                            minecraft.player.connection.sendCommand(String.format(java.util.Locale.ROOT,
                                    "execute in %s run teleport @s %d %d %d", targetDim, tx, fallbackY, tz));
                        }
                    }
                } else {
                    String command = pendingCommand;
                    if (command != null) {
                        pendingCommand = null;
                        if (minecraft.player != null && minecraft.player.connection != null) {
                            minecraft.player.connection.sendCommand(command);
                        }
                    }
                }
            }

            // Tier 3 two-step client-side safe ground probe completion
            PendingSafeTeleport pending = pendingSafeTeleport;
            if (pending != null) {
                if (minecraft.player == null || minecraft.level == null
                        || minecraft.player.connection == null
                        || System.nanoTime() - pending.startedNanos > pending.timeoutNanos) {
                    pendingSafeTeleport = null;
                    return;
                }
                String liveDim = MapManager.normalizeDimensionResourceId(
                        MapManager.getInstance().getLiveDimensionResourceId());
                if (pending.targetDimension.equals(liveDim)
                        && minecraft.level.hasChunk(pending.x >> 4, pending.z >> 4)) {
                    int[] safe = findSafeClientSpot(minecraft.level, pending.targetDimension,
                            pending.x, pending.z);
                    pendingSafeTeleport = null;
                    if (safe != null) {
                        minecraft.player.connection.sendCommand(String.format(java.util.Locale.ROOT,
                                "teleport %d %d %d", safe[0], safe[1], safe[2]));
                    }
                }
            }
        }

        private static int[] findSafeClientSpot(net.minecraft.world.level.Level level,
                String targetDim, int centerX, int centerZ) {
            boolean ceiling = isCeilingDimensionId(targetDim);
            int minY = level.getMinY();
            int maxY = minY + level.getHeight() - 2;
            int startY = ceiling ? Math.min(124, maxY) : maxY;
            int endY = ceiling ? Math.max(32, minY + 1) : minY + 1;
            int[] waterFallback = null;
            net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
            for (int r = 0; r <= 2; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    for (int dx = -r; dx <= r; dx++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                        int x = centerX + dx;
                        int z = centerZ + dz;
                        if (!level.hasChunk(x >> 4, z >> 4)) continue;
                        for (int y = startY; y >= endY; y--) {
                            pos.set(x, y - 1, z);
                            var below = level.getBlockState(pos);
                            if (below.isAir() || !below.getFluidState().isEmpty()) {
                                if (waterFallback == null && below.getFluidState().is(
                                        net.minecraft.world.level.material.Fluids.WATER)) {
                                    pos.set(x, y, z);
                                    var a1 = level.getBlockState(pos);
                                    pos.set(x, y + 1, z);
                                    var a2 = level.getBlockState(pos);
                                    if (a1.isAir() && a2.isAir()) {
                                        waterFallback = new int[] { x, y, z };
                                    }
                                }
                                continue;
                            }
                            if (isClientHazard(below) || below.getCollisionShape(level, pos).isEmpty()) continue;
                            pos.set(x, y, z);
                            var feet = level.getBlockState(pos);
                            if (!feet.getFluidState().isEmpty() || isClientHazard(feet) || !feet.getCollisionShape(level, pos).isEmpty()) continue;
                            pos.set(x, y + 1, z);
                            var head = level.getBlockState(pos);
                            if (!head.getFluidState().isEmpty() || isClientHazard(head) || !head.getCollisionShape(level, pos).isEmpty()) continue;
                            return new int[] { x, y, z };
                        }
                    }
                }
            }
            return waterFallback;
        }

        private static boolean isClientHazard(net.minecraft.world.level.block.state.BlockState state) {
            return state.is(net.minecraft.world.level.block.Blocks.LAVA)
                    || state.is(net.minecraft.world.level.block.Blocks.FIRE)
                    || state.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE)
                    || state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                    || state.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
                    || state.is(net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE)
                    || state.is(net.minecraft.world.level.block.Blocks.CACTUS)
                    || state.is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH)
                    || state.is(net.minecraft.world.level.block.Blocks.WITHER_ROSE)
                    || state.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                    || state.getFluidState().is(net.minecraft.tags.FluidTags.LAVA);
        }

        public static void renderTransition(GuiGraphicsExtractor graphics) {
            long start = startedAtNanos;
            if (start == 0L || graphics == null) return;
            long elapsed = System.nanoTime() - start;
            if (elapsed < 0L || elapsed >= DURATION_NANOS) {
                startedAtNanos = 0L;
                pendingCommand = null;
                return;
            }

            Minecraft minecraft = Minecraft.getInstance();
            int width = minecraft.getWindow().getGuiScaledWidth();
            int height = minecraft.getWindow().getGuiScaledHeight();
            float progress = elapsed / (float) DURATION_NANOS;
            float pulse = progress < 0.45f
                    ? progress / 0.45f
                    : Math.max(0.0f, 1.0f - (progress - 0.45f) / 0.55f);
            int overlayAlpha = Math.min(150, Math.max(0, Math.round(112.0f * pulse)));
            graphics.fill(0, 0, width, height, (overlayAlpha << 24) | tintRgb);

            int centerX = width / 2;
            int centerY = height / 2;
            int maximumRadius = Math.max(20, Math.min(width, height) / 3);
            int radius = Math.max(10, Math.round(maximumRadius * (0.25f + progress * 0.75f)));
            int phase = (int) ((elapsed / 70_000_000L) & 15L);
            int dotSize = Math.max(2, Math.min(6, Math.round(Math.min(width, height) / 180.0f)));

            for (int i = 0; i < 16; i++) {
                double angle = ((i + phase) & 15) * (Math.PI * 2.0 / 16.0);
                int x = centerX + (int) Math.round(Math.cos(angle) * radius);
                int y = centerY + (int) Math.round(Math.sin(angle) * radius * 0.62);
                int trail = (i - phase + 16) & 15;
                int alpha = trail == 0 ? 0xFF : trail <= 3 ? 0xB0 : 0x50;
                int color = (alpha << 24) | 0x00F2F2F2;
                graphics.fill(x - dotSize, y - dotSize,
                        x + dotSize, y + dotSize, color);
            }
        }
    }

    /**
     * Cross-milestone lifecycle boundary for the architecture stack.
     * Subsystems remain independently testable and never infer session ownership
     * from a late callback.
     */
    public static final class MapArchitectureCoordinator {
        public record Summary(GpuPageTable.MapGpuPageTableService.Summary pageTable,
                MapUploadEngine.Summary uploads,
                MinimapService.Summary minimap,
                SurfaceRegionSourceDatabase.Snapshot surfaceSource,
                com.velorise.simplemap.client.RegionSurfaceLodService.RegionLodGraph.Summary surfaceProjection,
                long surfaceRequests,
                MapPersistenceV2Service.Summary persistence) { }

        private static final MapArchitectureCoordinator INSTANCE =
                new MapArchitectureCoordinator();
        private long lastFrameId = Long.MIN_VALUE;

        private MapArchitectureCoordinator() { }
        public static MapArchitectureCoordinator getInstance() { return INSTANCE; }

        public void onWorldJoin() {
            lastFrameId = Long.MIN_VALUE;
        }

        public void onFrameBoundary(long frameId) {
            if (frameId == lastFrameId) return;
            lastFrameId = frameId;
            MapUploadEngine.getInstance().drain(
                    System.nanoTime() + 1_000_000L, 2 * 1024 * 1024);
            GpuPageTable.MapGpuPageTableService.getInstance().swapAtFrameBoundary();
            MapTextureManager.getInstance().onPageTableFrameBoundary();
            MapOverviewTextureManager.getInstance().onPageTableFrameBoundary();
            CaveTextureManager.getInstance().endRenderBatch();
        }

        public void onWorldLeave() {
            MinimapService.getInstance().clear();
            RegionSurfaceLodService.getInstance().clear();
            SurfaceRegionSourceDatabase.getInstance().clear();
            MapUploadEngine.getInstance().clear();
            GpuPageTable.MapGpuPageTableService.getInstance().clear();
            lastFrameId = Long.MIN_VALUE;
        }

        public Summary summary() {
            return new Summary(
                    GpuPageTable.MapGpuPageTableService.getInstance().summary(),
                    MapUploadEngine.getInstance().summary(),
                    MinimapService.getInstance().summary(),
                    SurfaceRegionSourceDatabase.getInstance().snapshot(),
                    RegionSurfaceLodService.getInstance().summary(),
                    MapViewportCoordinator.getInstance().getSubmittedSurfaceRequests(),
                    MapPersistenceV2Service.getInstance().summary());
        }
    }





    /**
 * Local surface block-light cache. Disk work is asynchronous and every result
 * is guarded by a world-generation token so old dimensions cannot publish into
 * the newly active map.
 */
public static final class MapLightManager {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final MapLightManager INSTANCE = new MapLightManager();
    private static final int PIXEL_COUNT = 512 * 512;
    private static final int MAX_REGIONS = 96;
    private static final int MAX_PENDING_SAVES = 12;
    private static final long SAVE_RETRY_DELAY_MS = 500L;

    private final Map<String, LightRegion> regions = new LinkedHashMap<>(16, 0.75f, true);
    private final Set<String> dirtyRegions = new HashSet<>();
    private final Map<String, Boolean> fileExists = new ConcurrentHashMap<>();
    private final AtomicLong generation = new AtomicLong();
    private final Map<String, LightSaveRequest> pendingSaves = new ConcurrentHashMap<>();
    private final Map<String, LightSaveRequest> inFlightSaves = new ConcurrentHashMap<>();
    private final AtomicBoolean saveDrainScheduled = new AtomicBoolean();
    private volatile File cacheDirectory;
    private long lastSaveTime;

    public static MapLightManager getInstance() {
        return INSTANCE;
    }

    private MapLightManager() {
    }

    public void setLight(int blockX, int blockZ, int light) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.level != null && !MapManager.getInstance().acceptsLiveLevel(mc.level)) return;
        int rx = blockX >> 9;
        int rz = blockZ >> 9;
        LightRegion region = getRegion(rx, rz, true);
        if (region == null) return;
        int px = blockX & 511;
        int pz = blockZ & 511;
        if (region.setLight(px, pz, light)) {
            synchronized (dirtyRegions) {
                dirtyRegions.add(key(rx, rz));
            }
            MapTextureManager.getInstance().markPageDirtyForBlock(blockX, blockZ);
            int localChunkIndex = ((blockZ & 511) >>> 4) * 32
                    + ((blockX & 511) >>> 4);
            SurfaceRegionSourceDatabase.getInstance().markChunkDirty(
                    rx, rz, localChunkIndex);
        }
    }

    /**
     * Commits one contiguous row-major slice of a 16x16 chunk under a single
     * region lock. Light packets used to call {@link #setLight} for every column,
     * causing up to 256 lock/unlock and dirty-notification cycles per chunk.
     */
    public void setChunkLightSlice(int chunkX, int chunkZ, int startColumn,
            byte[] source, int sourceOffset, int count) {
        setChunkLightSlice(chunkX, chunkZ, startColumn,
                source, sourceOffset, count, true);
    }

    /**
     * Batched light commit with optional downstream invalidation. Geometry chunk
     * transactions pass {@code false} and publish Surface/source dirtiness once at
     * cursor 256; light-only packets retain the immediate default path.
     */
    public boolean setChunkLightSlice(int chunkX, int chunkZ, int startColumn,
            byte[] source, int sourceOffset, int count, boolean publishDirty) {
        if (source == null || startColumn < 0 || startColumn >= 256
                || sourceOffset < 0 || count <= 0
                || sourceOffset + count > source.length) return false;
        int safeCount = Math.min(count, 256 - startColumn);
        int blockX = chunkX << 4;
        int blockZ = chunkZ << 4;
        int rx = blockX >> 9;
        int rz = blockZ >> 9;
        LightRegion region = getRegion(rx, rz, true);
        if (region == null) return false;
        int localChunkX = (blockX & 511) >>> 4;
        int localChunkZ = (blockZ & 511) >>> 4;
        if (!region.setChunkSlice(localChunkX, localChunkZ, startColumn,
                source, sourceOffset, safeCount)) return false;
        synchronized (dirtyRegions) {
            dirtyRegions.add(key(rx, rz));
        }
        if (publishDirty) {
            MapTextureManager.getInstance().markPageDirtyForChunk(chunkX, chunkZ);
            int localChunkIndex = localChunkZ * 32 + localChunkX;
            SurfaceRegionSourceDatabase.getInstance().markChunkDirty(
                    rx, rz, localChunkIndex);
        }
        return true;
    }

    public LightRegion getRegion(int rx, int rz, boolean create) {
        String key = key(rx, rz);
        synchronized (regions) {
            LightRegion existing = regions.get(key);
            if (existing != null || !create || cacheDirectory == null) return existing;

            long token = generation.get();
            LightRegion created = new LightRegion(rx, rz, token);
            regions.put(key, created);
            File directory = cacheDirectory;
            File file = new File(directory, fileName(rx, rz));
            LightSaveRequest pending = latestSave(directory, rx, rz);
            boolean exists = pending != null || fileExists.computeIfAbsent(key, ignored -> file.isFile());
            if (pending != null) {
                created.applyLoaded(pending.levels());
                created.markLoaded();
            } else if (exists) loadRegionAsync(created, directory, token);
            else created.markLoaded();
            evictOldRegions(directory);
            return created;
        }
    }

    public synchronized void setCacheDirectory(File directory) {
        File normalized = directory == null ? null : directory.getAbsoluteFile();
        if (sameFile(cacheDirectory, normalized)) return;
        flushCurrentDirectory();
        generation.incrementAndGet();
        closeAndClearRegions();
        fileExists.clear();
        cacheDirectory = normalized;
        if (normalized != null) {
            try {
                Files.createDirectories(normalized.toPath());
            } catch (IOException exception) {
                LOGGER.warn("Could not create SimpleMap light-cache directory {}", normalized, exception);
            }
        }
    }

    public void tickSave() {
        long now = System.currentTimeMillis();
        if (now - lastSaveTime < 10_000L) return;
        lastSaveTime = now;
        pumpDirtyRegionSaves(2);
    }

    /** Pulls only a small number of dirty light regions into the IO queue. */
    int pumpDirtyRegionSaves(int maximum) {
        File directory = cacheDirectory;
        if (directory == null || maximum <= 0) return dirtyRegionCount();
        int admitted = 0;
        while (admitted < maximum) {
            String selected;
            synchronized (dirtyRegions) {
                Iterator<String> iterator = dirtyRegions.iterator();
                if (!iterator.hasNext()) break;
                selected = iterator.next();
                iterator.remove();
            }
            LightRegion region;
            synchronized (regions) {
                region = regions.get(selected);
            }
            if (region == null || region.closed) continue;
            if (!saveRegionAsync(region, directory, false)) {
                synchronized (dirtyRegions) {
                    dirtyRegions.add(selected);
                }
                break;
            }
            admitted++;
        }
        return dirtyRegionCount();
    }

    int dirtyRegionCount() {
        synchronized (dirtyRegions) {
            return dirtyRegions.size();
        }
    }

    int pendingSaveCount() {
        return pendingSaves.size();
    }

    int inFlightSaveCount() {
        return inFlightSaves.size();
    }

    public synchronized void flushAndClear() {
        flushCurrentDirectory();
        generation.incrementAndGet();
        closeAndClearRegions();
        fileExists.clear();
        cacheDirectory = null;
    }

    private void loadRegionAsync(LightRegion region, File directory, long token) {
        if (!region.beginLoad()) return;
        File file = new File(directory, fileName(region.rx, region.rz));
        MapWorkScheduler.scheduleIo(0L, TimeUnit.MILLISECONDS,
                MapRequestLane.FULLSCREEN, MapWorkScheduler.WorkType.DISK_READ,
                MapRequestLane.FULLSCREEN.priorityBase(), 10,
                () -> isCurrent(region, directory, token), () -> {
            try {
                byte[] bytes = null;
                LightSaveRequest pending = latestSave(directory, region.rx, region.rz);
                if (pending != null) {
                    bytes = Arrays.copyOf(pending.levels(), pending.levels().length);
                } else {
                    try {
                        long length = Files.size(file.toPath());
                        if (length == PIXEL_COUNT) {
                            bytes = Files.readAllBytes(file.toPath());
                        } else {
                            throw new IOException("Invalid light-cache size " + length);
                        }
                    } catch (IOException exception) {
                        LOGGER.warn("Failed to read light cache {}", file.getName(), exception);
                        quarantineCorruptFile(file);
                        if (token == generation.get() && sameFile(cacheDirectory, directory)) {
                            fileExists.remove(key(region.rx, region.rz));
                        }
                    }
                }
                if (!isCurrent(region, directory, token)) return;
                if (bytes != null) region.applyLoaded(bytes);
                region.markLoaded();
                MapTextureManager.getInstance()
                        .markRegionSourceAvailable(region.rx, region.rz);
            } finally {
                region.finishLoad();
            }
        });
    }

    private boolean isCurrent(LightRegion region, File directory, long token) {
        if (token != generation.get() || !sameFile(cacheDirectory, directory) || region.closed) return false;
        synchronized (regions) {
            return regions.get(key(region.rx, region.rz)) == region;
        }
    }

    private void flushCurrentDirectory() {
        File directory = cacheDirectory;
        if (directory == null) return;
        Set<String> keys;
        synchronized (dirtyRegions) {
            keys = new HashSet<>(dirtyRegions);
            dirtyRegions.clear();
        }
        synchronized (regions) {
            for (String key : keys) {
                LightRegion region = regions.get(key);
                if (region != null && !region.closed) saveRegionAsync(region, directory, true);
            }
        }
    }

    private boolean saveRegionAsync(LightRegion region, File directory, boolean force) {
        if (directory == null || region == null || region.closed) return false;
        String saveKey = saveKey(directory, region.rx, region.rz);
        if (!force && !pendingSaves.containsKey(saveKey)
                && !inFlightSaves.containsKey(saveKey)
                && pendingSaves.size() >= MAX_PENDING_SAVES) return false;
        LightSaveRequest request = new LightSaveRequest(directory, region.rx, region.rz,
                region.getGeneration(), region.snapshot());
        pendingSaves.put(request.key(), request);
        scheduleSaveDrain(0L);
        return true;
    }

    private void scheduleSaveDrain(long delayMs) {
        if (!saveDrainScheduled.compareAndSet(false, true)) return;
        MapWorkScheduler.scheduleIo(Math.max(0L, delayMs), TimeUnit.MILLISECONDS,
                MapRequestLane.BACKGROUND, MapWorkScheduler.WorkType.DISK_WRITE,
                0, 12, () -> true, () -> {
            boolean failed = false;
            LightSaveRequest request = null;
            try {
                Iterator<LightSaveRequest> iterator = pendingSaves.values().iterator();
                if (iterator.hasNext()) request = iterator.next();
                if (request == null || !pendingSaves.remove(request.key(), request)) return;
                inFlightSaves.put(request.key(), request);
                try {
                    if (!writeSaveRequest(request)) {
                        failed = true;
                        pendingSaves.putIfAbsent(request.key(), request);
                    }
                } finally {
                    inFlightSaves.remove(request.key(), request);
                }
            } finally {
                saveDrainScheduled.set(false);
                if (!pendingSaves.isEmpty()) {
                    scheduleSaveDrain(failed ? SAVE_RETRY_DELAY_MS : 2L);
                }
            }
        });
    }

    private boolean writeSaveRequest(LightSaveRequest request) {
        File directory = request.directory();
        File file = new File(directory, fileName(request.rx(), request.rz()));
        File temporary = null;
        try {
            Files.createDirectories(directory.toPath());
            temporary = Files.createTempFile(directory.toPath(), file.getName() + ".", ".tmp").toFile();
            Files.write(temporary.toPath(), request.levels());
            atomicReplace(temporary, file);
            if (request.generation() == generation.get() && sameFile(cacheDirectory, directory)) {
                fileExists.put(key(request.rx(), request.rz()), true);
            }
            return true;
        } catch (IOException exception) {
            LOGGER.warn("Failed to write light cache {}", file.getName(), exception);
            return false;
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary.toPath());
                } catch (IOException ignored) {
                }
            }
        }
    }

    private LightSaveRequest latestSave(File directory, int rx, int rz) {
        String saveKey = saveKey(directory, rx, rz);
        LightSaveRequest request = pendingSaves.get(saveKey);
        return request != null ? request : inFlightSaves.get(saveKey);
    }

    private void evictOldRegions(File directory) {
        while (regions.size() > MAX_REGIONS) {
            Iterator<Map.Entry<String, LightRegion>> iterator = regions.entrySet().iterator();
            if (!iterator.hasNext()) return;
            Map.Entry<String, LightRegion> eldest = iterator.next();
            iterator.remove();
            boolean dirty;
            synchronized (dirtyRegions) {
                dirty = dirtyRegions.remove(eldest.getKey());
            }
            if (dirty && directory != null
                    && !saveRegionAsync(eldest.getValue(), directory, false)) {
                // Do not evict the only authoritative dirty copy merely because
                // the bounded save queue is full. It will be reconsidered later.
                regions.put(eldest.getKey(), eldest.getValue());
                synchronized (dirtyRegions) {
                    dirtyRegions.add(eldest.getKey());
                }
                return;
            }
            eldest.getValue().close();
        }
    }

    private void closeAndClearRegions() {
        synchronized (regions) {
            for (LightRegion region : regions.values()) region.close();
            regions.clear();
        }
        synchronized (dirtyRegions) {
            dirtyRegions.clear();
        }
    }



    private static void quarantineCorruptFile(File file) {
        if (file == null || !file.isFile()) return;
        File quarantine = new File(file.getParentFile(),
                file.getName() + ".corrupt." + System.currentTimeMillis());
        try {
            Files.move(file.toPath(), quarantine.toPath(), StandardCopyOption.REPLACE_EXISTING);
            LOGGER.warn("Moved unreadable light cache to {}", quarantine.getName());
        } catch (IOException exception) {
            LOGGER.warn("Could not quarantine unreadable light cache {}", file, exception);
        }
    }

    private static void atomicReplace(File source, File target) throws IOException {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean sameFile(File first, File second) {
        if (first == second) return true;
        if (first == null || second == null) return false;
        return first.toPath().toAbsolutePath().normalize()
                .equals(second.toPath().toAbsolutePath().normalize());
    }

    private static String key(int rx, int rz) {
        return rx + "," + rz;
    }

    private static String fileName(int rx, int rz) {
        return "l." + rx + "." + rz + ".bin";
    }

    private static String saveKey(File directory, int rx, int rz) {
        return new File(directory, fileName(rx, rz)).toPath().toAbsolutePath().normalize().toString();
    }

    private record LightSaveRequest(File directory, int rx, int rz, long generation, byte[] levels) {
        private LightSaveRequest {
            levels = Arrays.copyOf(levels, levels.length);
        }

        private String key() {
            return saveKey(directory, rx, rz);
        }
    }

    public static final class LightRegion {
        private final int rx;
        private final int rz;
        private final long generation;
        private final byte[] levels = new byte[PIXEL_COUNT];
        private final BitSet modifiedBeforeLoad = new BitSet(PIXEL_COUNT);
        private final ReentrantLock lock = new ReentrantLock();
        private volatile boolean loaded;
        private volatile boolean closed;
        private final AtomicBoolean loadScheduled = new AtomicBoolean();

        private LightRegion(int rx, int rz, long generation) {
            this.rx = rx;
            this.rz = rz;
            this.generation = generation;
        }

        public void lock() {
            lock.lock();
        }

        public void unlock() {
            lock.unlock();
        }

        public byte[] getLevelsDirect() {
            return levels;
        }

        /** Copies a small immutable light rectangle for a page + halo job. */
        public byte[] snapshotWindow(int minX, int minZ, int width, int height) {
            if (minX < 0 || minZ < 0 || width <= 0 || height <= 0
                    || minX + width > MapPageLayout.REGION_SIZE
                    || minZ + height > MapPageLayout.REGION_SIZE) {
                throw new IllegalArgumentException("Invalid light window "
                        + minX + "," + minZ + " " + width + "x" + height);
            }
            lock.lock();
            try {
                byte[] result = new byte[width * height];
                for (int z = 0; z < height; z++) {
                    System.arraycopy(levels,
                            (minZ + z) * MapPageLayout.REGION_SIZE + minX,
                            result, z * width, width);
                }
                return result;
            } finally {
                lock.unlock();
            }
        }

        public boolean isLoaded() {
            return loaded && !closed;
        }

        public long getGeneration() {
            return generation;
        }

        private boolean beginLoad() {
            return !closed && loadScheduled.compareAndSet(false, true);
        }

        private void finishLoad() {
            loadScheduled.set(false);
        }

        private void markLoaded() {
            if (!closed) loaded = true;
        }

        private void close() {
            closed = true;
        }

        private void applyLoaded(byte[] source) {
            lock.lock();
            try {
                if (closed) return;
                for (int i = 0; i < levels.length; i++) {
                    if (!modifiedBeforeLoad.get(i)) levels[i] = source[i];
                }
                modifiedBeforeLoad.clear();
            } finally {
                lock.unlock();
            }
        }

        private byte[] snapshot() {
            lock.lock();
            try {
                return Arrays.copyOf(levels, levels.length);
            } finally {
                lock.unlock();
            }
        }

        private boolean setLight(int px, int pz, int light) {
            int clamped = Math.max(0, Math.min(15, light));
            int index = pz * 512 + px;
            lock.lock();
            try {
                if (closed || (levels[index] & 0xFF) == clamped) return false;
                levels[index] = (byte) clamped;
                if (!loaded) modifiedBeforeLoad.set(index);
                return true;
            } finally {
                lock.unlock();
            }
        }

        private boolean setChunkSlice(int localChunkX, int localChunkZ,
                int startColumn, byte[] source, int sourceOffset, int count) {
            lock.lock();
            try {
                if (closed) return false;
                boolean changed = false;
                for (int index = 0; index < count; index++) {
                    int column = startColumn + index;
                    int localX = column & 15;
                    int localZ = column >>> 4;
                    int destination = (localChunkZ * 16 + localZ) * 512
                            + localChunkX * 16 + localX;
                    int light = source[sourceOffset + index] & 0xFF;
                    int clamped = Math.max(0, Math.min(15, light));
                    if ((levels[destination] & 0xFF) == clamped) continue;
                    levels[destination] = (byte) clamped;
                    if (!loaded) modifiedBeforeLoad.set(destination);
                    changed = true;
                }
                return changed;
            } finally {
                lock.unlock();
            }
        }
    }
}

}
