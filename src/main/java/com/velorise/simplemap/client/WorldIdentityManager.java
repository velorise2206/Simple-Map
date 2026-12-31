package com.velorise.simplemap.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.velorise.simplemap.SimpleMapCommon;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint;
import com.velorise.simplemap.mixin.SimpleMapBiomeManagerAccessor;
import com.velorise.simplemap.network.ServerWorldIdentityHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Manages multiplayer world identity across three layers:
 * 1) Server-sent persistent World UUID (mod / Paper plugin).
 * 2) Client-side vanilla biomeZoomSeed (hashedSeed) auto-detection with user confirmation.
 * 3) Manual World Profile aliasing & safe backup-first merging (world-aliases.json).
 */
public final class WorldIdentityManager {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String ALIASES_FILE_NAME = "world-aliases.json";
    private static final String IDENTITY_FILE_NAME = "world_identity.json";
    private static final String BACKUPS_DIR_NAME = "_backups";

    private static final WorldIdentityManager INSTANCE = new WorldIdentityManager();

    public static WorldIdentityManager getInstance() {
        return INSTANCE;
    }

    public record WorldProfile(
            String id,
            File directory,
            String displayName,
            String serverWorldUuid,
            long hashedSeed,
            boolean hasHashedSeed,
            List<String> addresses,
            long lastPlayedMs,
            long totalBytes,
            int regionCount,
            boolean singleplayer,
            boolean active,
            boolean sameSeed) {
    }

    public record ResolvedWorld(
            String worldId,
            File worldDir,
            boolean fromManualAlias,
            boolean fromServerUuid,
            String normalizedAddress) {
    }

    public record MergeResult(
            boolean success,
            String message,
            int mergedRegions,
            int copiedRegions,
            int mergedWaypoints,
            File backupDir) {
    }

    private static final class AliasStoreData {
        Map<String, String> aliases = new LinkedHashMap<>();
        Map<String, List<String>> dismissedSuggestions = new LinkedHashMap<>();
    }

    private static final class WorldIdentityData {
        String displayName = "";
        String serverWorldUuid = "";
        long hashedSeed = 0L;
        boolean hasHashedSeed = false;
        List<String> addresses = new ArrayList<>();
        long lastPlayedMs = 0L;
    }

    private final Object lock = new Object();
    private File loadedAliasesFile;
    private AliasStoreData aliasStore = new AliasStoreData();

    private volatile String activeServerWorldUuid = "";
    private volatile String currentNormalizedAddress = "";
    private volatile File currentWorldDir;
    private volatile boolean currentIsSingleplayer;
    private volatile boolean currentResolvedFromAlias;
    private volatile long currentHashedSeed;
    private volatile boolean currentHashedSeedValid;
    private volatile boolean seedCheckedForSession;
    private volatile String observedSeedDirKey = "";
    private volatile WorldProfile pendingSeedSuggestion;

    private WorldIdentityManager() {
    }

    public static String normalizeAddress(String raw) {
        if (raw == null || raw.isBlank()) return "";
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    public String getCurrentNormalizedAddress() {
        return currentNormalizedAddress;
    }

    public File getCurrentWorldDir() {
        return currentWorldDir;
    }

    public boolean isCurrentSingleplayer() {
        return currentIsSingleplayer;
    }

    public boolean hasManualAliasForCurrentAddress() {
        String addr = currentNormalizedAddress;
        if (addr.isEmpty()) return false;
        synchronized (lock) {
            return aliasStore.aliases != null && aliasStore.aliases.containsKey(addr);
        }
    }

    public boolean hasManualAliasForAddress(Minecraft mc, String address) {
        String addr = normalizeAddress(address);
        if (addr.isEmpty()) return false;
        synchronized (lock) {
            ensureAliasesLoadedLocked(mc);
            return aliasStore.aliases != null && aliasStore.aliases.containsKey(addr);
        }
    }

    public WorldProfile getPendingSeedSuggestion() {
        return pendingSeedSuggestion;
    }

    public String getActiveServerWorldUuid() {
        return activeServerWorldUuid;
    }

    public void onServerWorldIdentity(String rawUuid) {
        String sanitized = ServerWorldIdentityHelper.sanitizeWorldUuid(rawUuid);
        if (sanitized.isEmpty()) return;
        this.activeServerWorldUuid = sanitized;
        LOGGER.info("[SimpleMap] Received server world identity: {}", sanitized);
    }

    public void onDisconnect() {
        activeServerWorldUuid = "";
        currentNormalizedAddress = "";
        currentWorldDir = null;
        currentIsSingleplayer = false;
        currentResolvedFromAlias = false;
        currentHashedSeed = 0L;
        currentHashedSeedValid = false;
        seedCheckedForSession = false;
        observedSeedDirKey = "";
        pendingSeedSuggestion = null;
    }

    public ResolvedWorld resolveMultiplayerWorld(Minecraft mc, String rawAddress,
            String defaultWorldId, File defaultWorldDir) {
        String normalized = normalizeAddress(rawAddress);
        File savesRoot = new File(mc.gameDirectory, "simplemap/saves");

        String aliasTarget;
        synchronized (lock) {
            ensureAliasesLoadedLocked(mc);
            aliasTarget = aliasStore.aliases.get(normalized);
        }

        if (aliasTarget != null && !aliasTarget.isBlank()) {
            File aliasedDir = resolveAliasTargetFile(savesRoot, aliasTarget);
            if (aliasedDir != null) {
                boolean isExternalAbsolute = new File(aliasTarget).isAbsolute();
                if (!isExternalAbsolute || aliasedDir.isDirectory()) {
                    String safeId = "alias_" + safeKey(aliasedDir.getAbsolutePath());
                    return new ResolvedWorld(safeId, aliasedDir, true, false, normalized);
                }
            }
        }

        String serverUuid = activeServerWorldUuid;
        if (serverUuid != null && !serverUuid.isEmpty()) {
            String uuidWorldId = "mp_world_" + serverUuid;
            File uuidDir = new File(savesRoot, uuidWorldId);
            if (!uuidDir.exists() && defaultWorldDir != null
                    && defaultWorldDir.isDirectory() && hasMapData(defaultWorldDir)) {
                try {
                    Files.createDirectories(savesRoot.toPath());
                    try {
                        Files.move(defaultWorldDir.toPath(), uuidDir.toPath(),
                                StandardCopyOption.ATOMIC_MOVE);
                    } catch (IOException atomicFailure) {
                        Files.move(defaultWorldDir.toPath(), uuidDir.toPath());
                    }
                    LOGGER.info("[SimpleMap] Adopted multiplayer map folder {} -> {}",
                            defaultWorldDir.getName(), uuidDir.getName());
                } catch (IOException moveFailure) {
                    LOGGER.warn("[SimpleMap] Could not adopt {} -> {}; using existing folder",
                            defaultWorldDir, uuidDir, moveFailure);
                    return new ResolvedWorld(defaultWorldId, defaultWorldDir, false, true, normalized);
                }
            }
            return new ResolvedWorld(uuidWorldId, uuidDir, false, true, normalized);
        }

        return new ResolvedWorld(defaultWorldId, defaultWorldDir, false, false, normalized);
    }

    public void observeSingleplayerWorld(Minecraft mc, Level level,
            File worldDir, String levelName) {
        if (mc == null || level == null || worldDir == null) return;
        currentNormalizedAddress = "";
        currentWorldDir = worldDir;
        currentIsSingleplayer = true;
        currentResolvedFromAlias = false;
        pendingSeedSuggestion = null;
        observeSeedAndPersist(mc, level, worldDir,
                levelName == null || levelName.isBlank() ? worldDir.getName() : levelName,
                "", "", false);
    }

    public void observeMultiplayerWorld(Minecraft mc, Level level, ResolvedWorld resolved) {
        if (mc == null || level == null || resolved == null || resolved.worldDir() == null) return;
        boolean changedDir = currentWorldDir == null
                || !currentWorldDir.getAbsoluteFile().equals(resolved.worldDir().getAbsoluteFile());
        currentNormalizedAddress = resolved.normalizedAddress();
        currentWorldDir = resolved.worldDir();
        currentIsSingleplayer = false;
        currentResolvedFromAlias = resolved.fromManualAlias();
        if (changedDir || resolved.fromManualAlias() || resolved.fromServerUuid()) {
            pendingSeedSuggestion = null;
        }
        String defaultName = resolved.normalizedAddress().isEmpty()
                ? resolved.worldDir().getName()
                : resolved.normalizedAddress();
        observeSeedAndPersist(mc, level, resolved.worldDir(), defaultName,
                resolved.normalizedAddress(), activeServerWorldUuid,
                !resolved.fromManualAlias() && !resolved.fromServerUuid());
    }

    private void observeSeedAndPersist(Minecraft mc, Level level, File worldDir,
            String defaultDisplayName, String address, String serverUuid,
            boolean shouldAutoDetect) {
        long seed = 0L;
        boolean hasSeed = false;
        //? if <26.4 {
        try {
            seed = ((SimpleMapBiomeManagerAccessor) level.getBiomeManager())
                    .simplemap$getBiomeZoomSeed();
            hasSeed = true;
        } catch (Throwable ignored) {
        }
        //?}

        if (hasSeed) {
            currentHashedSeed = seed;
            currentHashedSeedValid = true;
        }

        String dirKey = worldDir.getAbsolutePath().toLowerCase(Locale.ROOT)
                + "|" + hasSeed + "|" + seed + "|" + serverUuid + "|" + address;
        if (!dirKey.equals(observedSeedDirKey)) {
            observedSeedDirKey = dirKey;
            final long finalSeed = seed;
            final boolean finalHasSeed = hasSeed;
            final long nowMs = System.currentTimeMillis();
            CompletableFuture.runAsync(() -> {
                WorldIdentityData data = readIdentityData(worldDir);
                boolean dirty = false;
                if (data.displayName == null || data.displayName.isBlank()) {
                    data.displayName = defaultDisplayName;
                    dirty = true;
                }
                if (finalHasSeed && (!data.hasHashedSeed || data.hashedSeed != finalSeed)) {
                    data.hashedSeed = finalSeed;
                    data.hasHashedSeed = true;
                    dirty = true;
                }
                if (serverUuid != null && !serverUuid.isEmpty()
                        && !serverUuid.equals(data.serverWorldUuid)) {
                    data.serverWorldUuid = serverUuid;
                    dirty = true;
                }
                if (address != null && !address.isEmpty()) {
                    if (data.addresses == null) data.addresses = new ArrayList<>();
                    if (!data.addresses.contains(address)) {
                        data.addresses.add(address);
                        dirty = true;
                    }
                }
                if (nowMs - data.lastPlayedMs > 60_000L) {
                    data.lastPlayedMs = nowMs;
                    dirty = true;
                }
                if (dirty) {
                    writeIdentityData(worldDir, data);
                }
            });
        }

        if (shouldAutoDetect && hasSeed && !seedCheckedForSession
                && address != null && !address.isEmpty()) {
            seedCheckedForSession = true;
            final long finalSeed = seed;
            CompletableFuture.runAsync(() -> runSeedAutoDetect(mc, worldDir, address, finalSeed));
        }
    }

    private void runSeedAutoDetect(Minecraft mc, File activeDir, String address, long seed) {
        try {
            if (countSmdatFiles(activeDir) > 2
                    || new File(activeDir, "waypoints.json").isFile()) {
                return;
            }
            List<String> dismissed;
            synchronized (lock) {
                ensureAliasesLoadedLocked(mc);
                List<String> list = aliasStore.dismissedSuggestions.get(address);
                dismissed = list == null ? List.of() : List.copyOf(list);
            }

            List<WorldProfile> profiles = scanProfilesInternal(mc, activeDir, true, seed);
            WorldProfile best = null;
            for (WorldProfile profile : profiles) {
                if (profile.active() || !profile.sameSeed()) continue;
                if (profile.regionCount() <= 0 && !new File(profile.directory(), "waypoints.json").isFile()) {
                    continue;
                }
                if (dismissed.contains(profile.id())) continue;
                if (best == null
                        || profile.regionCount() > best.regionCount()
                        || (profile.regionCount() == best.regionCount()
                            && profile.totalBytes() > best.totalBytes())
                        || (profile.regionCount() == best.regionCount()
                            && profile.totalBytes() == best.totalBytes()
                            && profile.lastPlayedMs() > best.lastPlayedMs())) {
                    best = profile;
                }
            }
            if (best == null) return;

            final WorldProfile candidate = best;
            mc.execute(() -> {
                if (!address.equals(currentNormalizedAddress) || currentResolvedFromAlias) return;
                pendingSeedSuggestion = candidate;
                if (mc.player != null) {
                    MutableComponent msg = Component.literal("[SimpleMap] ")
                            .withStyle(ChatFormatting.AQUA)
                            .append(Component.translatable("gui.simplemap.seed_match.chat",
                                    candidate.displayName()).withStyle(ChatFormatting.WHITE))
                            .append(Component.literal(" "))
                            .append(Component.translatable("gui.simplemap.seed_match.open_action")
                                    .withStyle(style -> style
                                            .withColor(ChatFormatting.GREEN)
                                            .withUnderlined(true)
                                            .withClickEvent(SimpleMapCommon.runCommandClickEvent(
                                                    "/simplemap_profiles"))));
                    //? if >=26.1 {
                    mc.player.sendSystemMessage(msg);
                    //?} else {
                    /*mc.player.displayClientMessage(msg, false);*/
                    //?}
                }
            });
        } catch (Throwable t) {
            LOGGER.debug("[SimpleMap] Seed auto-detect failed", t);
        }
    }

    public void acceptSeedSuggestion(Minecraft mc) {
        WorldProfile suggestion = pendingSeedSuggestion;
        String address = currentNormalizedAddress;
        if (suggestion == null || address.isEmpty() || mc == null) return;
        linkAddressToProfile(mc, address, suggestion);
    }

    public void dismissSeedSuggestion() {
        WorldProfile suggestion = pendingSeedSuggestion;
        String address = currentNormalizedAddress;
        pendingSeedSuggestion = null;
        if (suggestion == null || address.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        synchronized (lock) {
            ensureAliasesLoadedLocked(mc);
            List<String> list = aliasStore.dismissedSuggestions.computeIfAbsent(
                    address, k -> new ArrayList<>());
            if (!list.contains(suggestion.id())) {
                list.add(suggestion.id());
                saveAliasesLocked();
            }
        }
    }

    public List<WorldProfile> listProfiles(Minecraft mc) {
        return scanProfilesInternal(mc, currentWorldDir, currentHashedSeedValid, currentHashedSeed);
    }

    private List<WorldProfile> scanProfilesInternal(Minecraft mc, File activeDir,
            boolean hasActiveSeed, long activeSeed) {
        List<WorldProfile> result = new ArrayList<>();
        if (mc == null || mc.gameDirectory == null) return result;
        Set<String> seenPaths = new LinkedHashSet<>();

        File mpSaves = new File(mc.gameDirectory, "simplemap/saves");
        if (mpSaves.isDirectory()) {
            File[] children = mpSaves.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!child.isDirectory()) continue;
                    String name = child.getName();
                    if (name.startsWith("_backup")) continue;
                    String normPath = child.getAbsoluteFile().toPath().normalize().toString();
                    if (!seenPaths.add(normPath.toLowerCase(Locale.ROOT))) continue;
                    result.add(buildProfile(child, name, false, activeDir, hasActiveSeed, activeSeed));
                }
            }
        }

        File spSaves = new File(mc.gameDirectory, "saves");
        if (spSaves.isDirectory()) {
            File[] worlds = spSaves.listFiles();
            if (worlds != null) {
                for (File world : worlds) {
                    if (!world.isDirectory()) continue;
                    File mapDir = new File(world, "simplemap");
                    if (!mapDir.isDirectory() || !hasMapData(mapDir)) continue;
                    String normPath = mapDir.getAbsoluteFile().toPath().normalize().toString();
                    if (!seenPaths.add(normPath.toLowerCase(Locale.ROOT))) continue;
                    String id = "sp:" + world.getName();
                    WorldProfile profile = buildProfile(mapDir, id, true, activeDir, hasActiveSeed, activeSeed);
                    if (profile.displayName().equals(mapDir.getName())) {
                        profile = new WorldProfile(profile.id(), profile.directory(),
                                world.getName(), profile.serverWorldUuid(),
                                profile.hashedSeed(), profile.hasHashedSeed(),
                                profile.addresses(), profile.lastPlayedMs(),
                                profile.totalBytes(), profile.regionCount(),
                                true, profile.active(), profile.sameSeed());
                    }
                    result.add(profile);
                }
            }
        }

        result.sort(Comparator
                .comparing(WorldProfile::active).reversed()
                .thenComparing(WorldProfile::sameSeed).reversed()
                .thenComparing(Comparator.comparingLong(WorldProfile::lastPlayedMs).reversed())
                .thenComparing(WorldProfile::displayName, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    private WorldProfile buildProfile(File dir, String id, boolean singleplayer,
            File activeDir, boolean hasActiveSeed, long activeSeed) {
        WorldIdentityData data = readIdentityData(dir);
        String name = (data.displayName != null && !data.displayName.isBlank())
                ? data.displayName : dir.getName();
        long[] stats = computeDirStats(dir);
        boolean active = activeDir != null
                && activeDir.getAbsoluteFile().toPath().normalize()
                .equals(dir.getAbsoluteFile().toPath().normalize());
        long lastPlayed = data.lastPlayedMs > 0L ? data.lastPlayedMs : dir.lastModified();
        boolean sameSeed = hasActiveSeed && data.hasHashedSeed && data.hashedSeed == activeSeed;
        List<String> addrs = data.addresses == null ? List.of() : List.copyOf(data.addresses);
        return new WorldProfile(
                id,
                dir,
                name,
                data.serverWorldUuid == null ? "" : data.serverWorldUuid,
                data.hashedSeed,
                data.hasHashedSeed,
                addrs,
                lastPlayed,
                stats[0],
                (int) stats[1],
                singleplayer,
                active,
                sameSeed);
    }

    public void linkAddressToProfile(Minecraft mc, String address, WorldProfile target) {
        String normalized = normalizeAddress(address);
        if (mc == null || normalized.isEmpty() || target == null || target.directory() == null) return;
        File savesRoot = new File(mc.gameDirectory, "simplemap/saves");
        String targetValue = aliasTargetValue(savesRoot, target.directory());
        synchronized (lock) {
            ensureAliasesLoadedLocked(mc);
            aliasStore.aliases.put(normalized, targetValue);
            saveAliasesLocked();
        }
        pendingSeedSuggestion = null;
        if (mc.isSameThread()) {
            MapManager.getInstance().forceRefreshWorldIdentity(mc);
        } else {
            mc.execute(() -> MapManager.getInstance().forceRefreshWorldIdentity(mc));
        }
    }

    public void unlinkAddress(Minecraft mc, String address) {
        String normalized = normalizeAddress(address);
        if (mc == null || normalized.isEmpty()) return;
        synchronized (lock) {
            ensureAliasesLoadedLocked(mc);
            aliasStore.aliases.remove(normalized);
            saveAliasesLocked();
        }
        pendingSeedSuggestion = null;
        if (mc.isSameThread()) {
            MapManager.getInstance().forceRefreshWorldIdentity(mc);
        } else {
            mc.execute(() -> MapManager.getInstance().forceRefreshWorldIdentity(mc));
        }
    }

    public boolean renameProfile(WorldProfile profile, String newName) {
        if (profile == null || profile.directory() == null || newName == null || newName.isBlank()) {
            return false;
        }
        WorldIdentityData data = readIdentityData(profile.directory());
        data.displayName = newName.trim();
        return writeIdentityData(profile.directory(), data);
    }

    public boolean deleteProfile(Minecraft mc, WorldProfile profile) {
        if (mc == null || profile == null || profile.active() || profile.singleplayer()) {
            return false;
        }
        File dir = profile.directory();
        if (dir == null || !dir.isDirectory()) return false;
        File backupsRoot = new File(mc.gameDirectory, "simplemap/saves/" + BACKUPS_DIR_NAME);
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
        File dest = new File(backupsRoot, stamp + "_deleted_" + dir.getName());
        try {
            Files.createDirectories(backupsRoot.toPath());
            Files.move(dir.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
            File savesRoot = new File(mc.gameDirectory, "simplemap/saves");
            String normalizedDeleted = dir.getAbsoluteFile().toPath().normalize().toString();
            synchronized (lock) {
                ensureAliasesLoadedLocked(mc);
                aliasStore.aliases.entrySet().removeIf(entry -> {
                    File target = resolveAliasTargetFile(savesRoot, entry.getValue());
                    return target != null && target.getAbsoluteFile().toPath().normalize()
                            .toString().equalsIgnoreCase(normalizedDeleted);
                });
                saveAliasesLocked();
            }
            return true;
        } catch (IOException exception) {
            LOGGER.warn("[SimpleMap] Failed to move deleted profile {} to backup", dir, exception);
            return false;
        }
    }

    public CompletableFuture<MergeResult> mergeProfilesAsync(Minecraft mc,
            File sourceDir, File targetDir, Consumer<MergeResult> callback) {
        CompletableFuture<MergeResult> future = new CompletableFuture<>();
        if (mc == null || sourceDir == null || targetDir == null) {
            MergeResult fail = new MergeResult(false, "Invalid directories", 0, 0, 0, null);
            future.complete(fail);
            if (callback != null) callback.accept(fail);
            return future;
        }
        Path srcNorm = sourceDir.getAbsoluteFile().toPath().normalize();
        Path dstNorm = targetDir.getAbsoluteFile().toPath().normalize();
        if (srcNorm.equals(dstNorm)) {
            MergeResult fail = new MergeResult(false, "Source and target are identical", 0, 0, 0, null);
            future.complete(fail);
            if (callback != null) callback.accept(fail);
            return future;
        }

        Runnable flushAction = () -> {
            File cur = MapManager.getInstance().getCurrentWorldDir();
            if (cur != null) {
                Path curNorm = cur.getAbsoluteFile().toPath().normalize();
                if (curNorm.equals(srcNorm) || curNorm.equals(dstNorm)) {
                    MapManager.getInstance().flushAndClear();
                }
            }
        };

        Runnable runMerge = () -> {
            MergeResult result = executeMerge(mc, sourceDir, targetDir);
            future.complete(result);
            mc.execute(() -> {
                if (result.success()) {
                    MapManager.getInstance().forceRefreshWorldIdentity(mc);
                }
                if (callback != null) callback.accept(result);
            });
        };

        if (mc.isSameThread()) {
            flushAction.run();
            CompletableFuture.runAsync(runMerge);
        } else {
            mc.execute(() -> {
                flushAction.run();
                CompletableFuture.runAsync(runMerge);
            });
        }
        return future;
    }

    private MergeResult executeMerge(Minecraft mc, File sourceDir, File targetDir) {
        File savesRoot = new File(mc.gameDirectory, "simplemap/saves");
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
        File backupDir = new File(savesRoot, BACKUPS_DIR_NAME + "/" + stamp + "_merge");
        int mergedRegions = 0;
        int copiedRegions = 0;
        int mergedWaypoints = 0;
        try {
            // 1. Back up both folders (skipping bulky containers-v2)
            copyDirectorySkippingV2(sourceDir.toPath(),
                    backupDir.toPath().resolve("source_" + sourceDir.getName()));
            copyDirectorySkippingV2(targetDir.toPath(),
                    backupDir.toPath().resolve("target_" + targetDir.getName()));

            // 2. Merge dimension subdirectories containing .smdat or .dimension_id
            File[] srcEntries = sourceDir.listFiles();
            if (srcEntries != null) {
                for (File srcSub : srcEntries) {
                    if (!srcSub.isDirectory()) continue;
                    String name = srcSub.getName();
                    if ("containers-v2".equals(name)) continue;
                    File dstSub = new File(targetDir, name);
                    if ("caves".equals(name) || "light_cache".equals(name)) {
                        mergeAuxiliaryTree(srcSub.toPath(), dstSub.toPath());
                    } else if (isDimensionDirectory(srcSub)) {
                        int[] counts = mergeDimensionDirectory(srcSub, dstSub);
                        copiedRegions += counts[0];
                        mergedRegions += counts[1];
                    }
                }
            }

            // 3. Merge waypoints.json
            File srcWp = new File(sourceDir, "waypoints.json");
            File dstWp = new File(targetDir, "waypoints.json");
            if (srcWp.isFile()) {
                List<Waypoint> baseList = WaypointManager.readWaypointsFromFile(dstWp);
                List<Waypoint> addList = WaypointManager.readWaypointsFromFile(srcWp);
                List<Waypoint> union = new ArrayList<>(baseList);
                Set<String> seen = new LinkedHashSet<>();
                for (Waypoint wp : baseList) {
                    seen.add(waypointDedupKey(wp));
                }
                for (Waypoint wp : addList) {
                    if (seen.add(waypointDedupKey(wp))) {
                        union.add(wp);
                        mergedWaypoints++;
                    }
                }
                WaypointManager.writeWaypointsToFile(dstWp, union);
            }

            // 4. Merge world_identity.json
            WorldIdentityData srcId = readIdentityData(sourceDir);
            WorldIdentityData dstId = readIdentityData(targetDir);
            if (dstId.displayName == null || dstId.displayName.isBlank()) {
                dstId.displayName = (srcId.displayName != null && !srcId.displayName.isBlank())
                        ? srcId.displayName : targetDir.getName();
            }
            if ((dstId.serverWorldUuid == null || dstId.serverWorldUuid.isEmpty())
                    && srcId.serverWorldUuid != null && !srcId.serverWorldUuid.isEmpty()) {
                dstId.serverWorldUuid = srcId.serverWorldUuid;
            }
            if (!dstId.hasHashedSeed && srcId.hasHashedSeed) {
                dstId.hasHashedSeed = true;
                dstId.hashedSeed = srcId.hashedSeed;
            }
            if (dstId.addresses == null) dstId.addresses = new ArrayList<>();
            if (srcId.addresses != null) {
                for (String a : srcId.addresses) {
                    if (a != null && !a.isBlank() && !dstId.addresses.contains(a)) {
                        dstId.addresses.add(a);
                    }
                }
            }
            dstId.lastPlayedMs = Math.max(dstId.lastPlayedMs, srcId.lastPlayedMs);
            writeIdentityData(targetDir, dstId);

            // 5. Repoint aliases referencing sourceDir -> targetDir, and link current address -> targetDir
            String targetAliasValue = aliasTargetValue(savesRoot, targetDir);
            String srcNormStr = sourceDir.getAbsoluteFile().toPath().normalize().toString();
            synchronized (lock) {
                ensureAliasesLoadedLocked(mc);
                for (Map.Entry<String, String> entry : aliasStore.aliases.entrySet()) {
                    File mapped = resolveAliasTargetFile(savesRoot, entry.getValue());
                    if (mapped != null && mapped.getAbsoluteFile().toPath().normalize()
                            .toString().equalsIgnoreCase(srcNormStr)) {
                        entry.setValue(targetAliasValue);
                    }
                }
                if (!currentNormalizedAddress.isEmpty()) {
                    aliasStore.aliases.put(currentNormalizedAddress, targetAliasValue);
                }
                saveAliasesLocked();
            }
            pendingSeedSuggestion = null;
            return new MergeResult(true, "OK", mergedRegions, copiedRegions, mergedWaypoints, backupDir);
        } catch (Exception ex) {
            LOGGER.warn("[SimpleMap] Failed to merge {} -> {}", sourceDir, targetDir, ex);
            return new MergeResult(false, ex.getMessage() == null ? ex.toString() : ex.getMessage(),
                    mergedRegions, copiedRegions, mergedWaypoints, backupDir);
        }
    }

    private static String waypointDedupKey(Waypoint wp) {
        String name = wp.name == null ? "" : wp.name.trim().toLowerCase(Locale.ROOT);
        String dim = wp.dimension == null ? "" : wp.dimension.trim().toLowerCase(Locale.ROOT);
        return name + "|" + dim + "|" + Math.round(wp.x) + "|" + Math.round(wp.z);
    }

    private static int[] mergeDimensionDirectory(File srcDir, File dstDir) throws IOException {
        int copied = 0;
        int merged = 0;
        Files.createDirectories(dstDir.toPath());
        File[] files = srcDir.listFiles();
        if (files == null) return new int[] { 0, 0 };
        for (File file : files) {
            String name = file.getName();
            if ("containers-v2".equals(name)) continue;
            if (file.isDirectory()) {
                mergeAuxiliaryTree(file.toPath(), new File(dstDir, name).toPath());
                continue;
            }
            File dstFile = new File(dstDir, name);
            if (name.endsWith(".smdat")) {
                if (!dstFile.isFile()) {
                    Files.copy(file.toPath(), dstFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    copied++;
                } else {
                    try {
                        RegionDataStore.StoredRegion srcReg = RegionDataStore.read(file);
                        RegionDataStore.StoredRegion dstReg = RegionDataStore.read(dstFile);
                        boolean srcNewer = file.lastModified() >= dstFile.lastModified();
                        RegionDataStore.StoredRegion out = srcNewer
                                ? RegionDataStore.merge(dstReg, srcReg)
                                : RegionDataStore.merge(srcReg, dstReg);
                        RegionDataStore.writeAtomic(dstFile, out);
                        merged++;
                    } catch (IOException corrupt) {
                        if (file.length() > dstFile.length()) {
                            Files.copy(file.toPath(), dstFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                            copied++;
                        }
                    }
                }
            } else if (!dstFile.isFile()) {
                Files.copy(file.toPath(), dstFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return new int[] { copied, merged };
    }

    private static void mergeAuxiliaryTree(Path srcRoot, Path dstRoot) throws IOException {
        if (!Files.isDirectory(srcRoot)) return;
        Files.walk(srcRoot).forEach(src -> {
            try {
                Path rel = srcRoot.relativize(src);
                Path dst = dstRoot.resolve(rel);
                if (Files.isDirectory(src)) {
                    Files.createDirectories(dst);
                } else if (!Files.exists(dst)) {
                    if (dst.getParent() != null) Files.createDirectories(dst.getParent());
                    Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                } else {
                    long srcLen = Files.size(src);
                    long dstLen = Files.size(dst);
                    if (srcLen > dstLen || (srcLen == dstLen
                            && Files.getLastModifiedTime(src).toMillis()
                                > Files.getLastModifiedTime(dst).toMillis())) {
                        Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            } catch (IOException ignored) {
            }
        });
    }

    private static void copyDirectorySkippingV2(Path srcRoot, Path dstRoot) throws IOException {
        if (!Files.isDirectory(srcRoot)) return;
        Files.walk(srcRoot)
                .filter(p -> {
                    Path rel = srcRoot.relativize(p);
                    for (Path part : rel) {
                        if ("containers-v2".equals(part.toString())) return false;
                    }
                    return true;
                })
                .forEach(src -> {
                    try {
                        Path dst = dstRoot.resolve(srcRoot.relativize(src));
                        if (Files.isDirectory(src)) {
                            Files.createDirectories(dst);
                        } else {
                            if (dst.getParent() != null) Files.createDirectories(dst.getParent());
                            Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                        }
                    } catch (IOException ignored) {
                    }
                });
    }

    private static boolean isDimensionDirectory(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        String name = dir.getName();
        if ("overworld".equals(name) || "the_nether".equals(name) || "the_end".equals(name)) {
            return true;
        }
        File[] files = dir.listFiles();
        if (files == null) return false;
        for (File f : files) {
            String fn = f.getName();
            if (fn.endsWith(".smdat") || ".dimension_id".equals(fn) || ".dimension_profile".equals(fn)) {
                return true;
            }
        }
        return false;
    }

    private void ensureAliasesLoadedLocked(Minecraft mc) {
        if (mc == null || mc.gameDirectory == null) return;
        File file = new File(mc.gameDirectory, "simplemap/" + ALIASES_FILE_NAME);
        if (loadedAliasesFile != null && loadedAliasesFile.equals(file)) return;
        loadedAliasesFile = file;
        aliasStore = new AliasStoreData();
        if (!file.isFile()) return;
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            AliasStoreData parsed = GSON.fromJson(reader, AliasStoreData.class);
            if (parsed != null) {
                if (parsed.aliases != null) aliasStore.aliases = new LinkedHashMap<>(parsed.aliases);
                if (parsed.dismissedSuggestions != null) {
                    aliasStore.dismissedSuggestions = new LinkedHashMap<>(parsed.dismissedSuggestions);
                }
            }
        } catch (Exception ex) {
            LOGGER.warn("[SimpleMap] Failed to read {}", file, ex);
        }
    }

    private void saveAliasesLocked() {
        if (loadedAliasesFile == null) return;
        writeJsonAtomic(loadedAliasesFile, aliasStore);
    }

    private static WorldIdentityData readIdentityData(File worldDir) {
        File file = new File(worldDir, IDENTITY_FILE_NAME);
        if (!file.isFile()) return new WorldIdentityData();
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            WorldIdentityData parsed = GSON.fromJson(reader, WorldIdentityData.class);
            return parsed != null ? parsed : new WorldIdentityData();
        } catch (Exception ignored) {
            return new WorldIdentityData();
        }
    }

    private static boolean writeIdentityData(File worldDir, WorldIdentityData data) {
        return writeJsonAtomic(new File(worldDir, IDENTITY_FILE_NAME), data);
    }

    private static boolean writeJsonAtomic(File file, Object value) {
        Path target = file.toPath();
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            if (target.getParent() != null) Files.createDirectories(target.getParent());
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                GSON.toJson(value, writer);
            }
            try {
                Files.move(temp, target,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException ex) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
            }
            return false;
        }
    }

    private static File resolveAliasTargetFile(File savesRoot, String aliasTarget) {
        File f = new File(aliasTarget);
        if (f.isAbsolute()) return f;
        Path resolved = savesRoot.toPath().resolve(aliasTarget).normalize();
        if (!resolved.startsWith(savesRoot.toPath().normalize())) return null;
        return resolved.toFile();
    }

    private static String aliasTargetValue(File savesRoot, File targetDir) {
        Path rootNorm = savesRoot.toPath().toAbsolutePath().normalize();
        Path targetNorm = targetDir.toPath().toAbsolutePath().normalize();
        if (targetNorm.getParent() != null && targetNorm.getParent().equals(rootNorm)) {
            return targetNorm.getFileName().toString();
        }
        return targetNorm.toString();
    }

    private static boolean hasMapData(File dir) {
        return countSmdatFiles(dir) > 0 || new File(dir, "waypoints.json").isFile();
    }

    private static int countSmdatFiles(File dir) {
        if (dir == null || !dir.isDirectory()) return 0;
        int[] count = { 0 };
        File[] children = dir.listFiles();
        if (children == null) return 0;
        for (File child : children) {
            if (child.isDirectory() && !"containers-v2".equals(child.getName())) {
                File[] inner = child.listFiles();
                if (inner == null) continue;
                for (File f : inner) {
                    if (f.isFile() && f.getName().endsWith(".smdat")) count[0]++;
                }
            }
        }
        return count[0];
    }

    private static long[] computeDirStats(File dir) {
        long bytes = 0L;
        long regions = 0L;
        if (dir == null || !dir.isDirectory()) return new long[] { 0L, 0L };
        try (var stream = Files.walk(dir.toPath())) {
            for (Path p : (Iterable<Path>) stream::iterator) {
                if (!Files.isRegularFile(p)) continue;
                try {
                    bytes += Files.size(p);
                } catch (IOException ignored) {
                }
                if (p.getFileName().toString().endsWith(".smdat")) {
                    regions++;
                }
            }
        } catch (IOException ignored) {
        }
        return new long[] { bytes, regions };
    }

    private static String safeKey(String value) {
        if (value == null) return "unknown";
        String cleaned = value.replaceAll("[^a-zA-Z0-9._-]", "_");
        return cleaned.length() > 48 ? cleaned.substring(cleaned.length() - 48) : cleaned;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.ROOT, "%.1f MB", mb);
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }
}
