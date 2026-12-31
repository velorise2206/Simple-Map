//? if fabric && >=1.21.1 {
package com.velorise.simplemap.network;

import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapTextureManager;
import com.velorise.simplemap.client.RegionDataStore;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import com.velorise.simplemap.client.cave.CaveMode;
import com.velorise.simplemap.network.payload.AckLearnRegionPayload;
import com.velorise.simplemap.network.payload.InitSaveBookPayload;
import com.velorise.simplemap.network.payload.LearnBookCompletePayload;
import com.velorise.simplemap.network.payload.RequestRegionFilePayload;
import com.velorise.simplemap.network.payload.SaveBookCompletePayload;
import com.velorise.simplemap.network.payload.SendLearnRegionPayload;
import com.velorise.simplemap.network.payload.SendRegionFilePayload;
import com.velorise.simplemap.network.payload.SyncConfigPayload;
import com.velorise.simplemap.network.payload.WorldIdentityPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.Executor;

// Client-only half of Simple Map's optional server extension protocol.
// Keeping Minecraft client references out of {@link NetworkHandler} prevents
// common/server class loading from touching client classes on a dedicated server.
public final class ClientNetworkHandler {
    private static final Logger LOGGER = LogManager.getLogger();
    private static boolean receiversRegistered = false;

    private ClientNetworkHandler() {
    }

    // Installs all play-to-client handlers without exposing this class to common code.
    public static synchronized void installPayloadHooks() {
        ClientPayloadHooks.install(
                ClientNetworkHandler::handleSyncConfig,
                ClientNetworkHandler::handleRequestRegionFile,
                ClientNetworkHandler::handleSaveBookComplete,
                ClientNetworkHandler::handleSendLearnRegion,
                ClientNetworkHandler::handleLearnBookComplete);
        ClientPayloadHooks.installWorldIdentity(ClientNetworkHandler::handleWorldIdentity);

        if (receiversRegistered) return;
        receiversRegistered = true;

        ClientPlayNetworking.registerGlobalReceiver(SyncConfigPayload.TYPE,
                (payload, context) -> ClientPayloadHooks.handleSyncConfig(payload, context.client()));
        ClientPlayNetworking.registerGlobalReceiver(WorldIdentityPayload.TYPE,
                (payload, context) -> ClientPayloadHooks.handleWorldIdentity(payload, context.client()));
        ClientPlayNetworking.registerGlobalReceiver(RequestRegionFilePayload.TYPE,
                (payload, context) -> ClientPayloadHooks.handleRequestRegion(payload, context.client()));
        ClientPlayNetworking.registerGlobalReceiver(SaveBookCompletePayload.TYPE,
                (payload, context) -> ClientPayloadHooks.handleSaveComplete(payload, context.client()));
        ClientPlayNetworking.registerGlobalReceiver(SendLearnRegionPayload.TYPE,
                (payload, context) -> ClientPayloadHooks.handleLearnRegion(payload, context.client()));
        ClientPlayNetworking.registerGlobalReceiver(LearnBookCompletePayload.TYPE,
                (payload, context) -> ClientPayloadHooks.handleLearnComplete(payload, context.client()));
    }

    // True only when the connected server advertises Simple Map's optional C2S payloads.
    public static boolean isServerExtensionAvailable() {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null
                && (MapConfig.serverExtensionAvailable
                        || ClientPlayNetworking.canSend(InitSaveBookPayload.TYPE));
    }

    // Sends only when the remote server supports the exact optional payload.
    public static boolean sendToServer(CustomPacketPayload payload) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null || payload == null || !ClientPlayNetworking.canSend(payload.type())) {
            return false;
        }
        ClientPlayNetworking.send(payload);
        return true;
    }

    static void handleWorldIdentity(WorldIdentityPayload payload, Executor executor) {
        executor.execute(() -> {
            if (Minecraft.getInstance().getConnection() == null) return;
            String uuid = ServerWorldIdentityHelper.sanitizeWorldUuid(payload.worldUuid());
            if (uuid.isEmpty()) return;
            com.velorise.simplemap.client.WorldIdentityManager.getInstance().onServerWorldIdentity(uuid);
            if (Minecraft.getInstance().level != null) {
                MapManager.getInstance().updateWorldAndDimension(Minecraft.getInstance());
            }
        });
    }

    static void handleSyncConfig(SyncConfigPayload payload, Executor executor) {
        executor.execute(() -> {
            if (Minecraft.getInstance().getConnection() == null) return;
            MapConfig.applyServerSyncConfig(payload.requireMapBook(), payload.caveMapMode());
            if (MapConfig.serverCaveMapMode == 0) {
                CaveMapManager.getInstance().deactivate();
            }
            CaveMode.notifyModeChanged();
            LOGGER.info("SimpleMap synced server config: requireBook={}, caveMode={}",
                    payload.requireMapBook(), MapConfig.serverCaveMapMode);
        });
    }

    static void handleRequestRegionFile(RequestRegionFilePayload payload, Executor executor) {
        executor.execute(() -> {
            if (!NetworkHandler.validTransferMetadata(payload.bookId(), payload.regionName(),
                    payload.currentIdx(), payload.totalCount())) {
                LOGGER.warn("[SimpleMap] Rejected invalid region request from server");
                return;
            }

            MapManager mapManager = MapManager.getInstance();
            if (!mapManager.isViewingLiveDimension()) {
                mapManager.setViewDimensionOverride(null);
                mapManager.updateWorldAndDimension(Minecraft.getInstance());
            }
            File directory = mapManager.getCurrentDimensionDir();
            if (directory == null) {
                sendEmptySaveReply(payload);
                return;
            }
            File file = new File(directory, payload.regionName());
            if (!NetworkHandler.isPathContained(file.toPath(), directory.toPath())) {
                LOGGER.warn("[SimpleMap] Client region path escaped map directory");
                sendEmptySaveReply(payload);
                return;
            }

            int[] coordinates = NetworkHandler.parseRegionCoordinates(payload.regionName());
            RegionDataStore.StoredRegion loadedSnapshot = coordinates == null ? null
                    : MapManager.getInstance().snapshotStoredRegion(coordinates[0], coordinates[1]);

            NetworkHandler.BOOK_IO_POOL.execute(() -> {
                byte[] data = new byte[0];
                try {
                    RegionDataStore.StoredRegion snapshot = loadedSnapshot;
                    if (snapshot == null && coordinates != null) {
                        snapshot = RegionDataStore.latestPending(directory,
                                coordinates[0], coordinates[1]);
                    }
                    if (snapshot != null) {
                        byte[] encoded = RegionDataStore.toBytes(snapshot);
                        if (encoded.length <= NetworkHandler.MAX_REGION_FILE_BYTES) data = encoded;
                    } else if (file.isFile()
                            && Files.size(file.toPath()) <= NetworkHandler.MAX_REGION_FILE_BYTES) {
                        RegionDataStore.read(file);
                        data = Files.readAllBytes(file.toPath());
                    }
                } catch (IOException exception) {
                    LOGGER.warn("Failed to read map-book region {}", file.getName(), exception);
                }

                byte[] result = data;
                Minecraft.getInstance().execute(() -> sendToServer(new SendRegionFilePayload(
                        payload.bookId(), payload.regionName(), result, payload.currentIdx(),
                        payload.totalCount(), payload.mainHand())));
            });
        });
    }

    private static void sendEmptySaveReply(RequestRegionFilePayload payload) {
        sendToServer(new SendRegionFilePayload(payload.bookId(), payload.regionName(), new byte[0],
                payload.currentIdx(), payload.totalCount(), payload.mainHand()));
    }

    static void handleSaveBookComplete(SaveBookCompletePayload payload, Executor executor) {
        executor.execute(() -> {
            if (NetworkHandler.isValidBookId(payload.bookId(), false)) {
                MapManager.getInstance().setHasLearnedMap(true);
                MapManager.getInstance().setLastLearnedBookId(payload.bookId());
            }
        });
    }

    static void handleSendLearnRegion(SendLearnRegionPayload payload, Executor executor) {
        executor.execute(() -> {
            if (!NetworkHandler.validTransferMetadata(payload.bookId(), payload.regionName(),
                    payload.currentIdx(), payload.totalCount())
                    || payload.data().length > NetworkHandler.MAX_REGION_FILE_BYTES) {
                LOGGER.warn("[SimpleMap] Rejected malformed learned region from server");
                return;
            }

            MapManager mapManager = MapManager.getInstance();
            if (!mapManager.isViewingLiveDimension()) {
                mapManager.setViewDimensionOverride(null);
                mapManager.updateWorldAndDimension(Minecraft.getInstance());
            }
            File directory = mapManager.getCurrentDimensionDir();
            long mapGeneration = mapManager.getGeneration();
            int[] parsedCoords = NetworkHandler.parseRegionCoordinates(payload.regionName());
            RegionDataStore.StoredRegion liveSnapshot = parsedCoords == null ? null
                    : mapManager.snapshotStoredRegion(parsedCoords[0], parsedCoords[1]);
            byte[] data = Arrays.copyOf(payload.data(), payload.data().length);
            NetworkHandler.BOOK_IO_POOL.execute(() -> {
                int[] coordinates = parsedCoords;
                boolean merged = false;
                try {
                    if (directory == null || coordinates == null || data.length == 0) {
                        throw new IOException("No active map directory or usable learned region data");
                    }
                    File localFile = new File(directory, payload.regionName());
                    if (!NetworkHandler.isPathContained(localFile.toPath(), directory.toPath())) {
                        throw new IOException("Learned region escaped map directory");
                    }
                    Files.createDirectories(directory.toPath());
                    if (liveSnapshot != null) {
                        byte[] liveBytes = RegionDataStore.toBytes(liveSnapshot);
                        if (liveBytes.length <= NetworkHandler.MAX_REGION_FILE_BYTES) {
                            RegionDataStore.mergeIntoFile(localFile, liveBytes);
                        }
                    }
                    RegionDataStore.mergeIntoFile(localFile, data);
                    merged = true;
                } catch (IOException exception) {
                    LOGGER.error("Failed to merge learned region {}", payload.regionName(), exception);
                }

                boolean diskMergeSucceeded = merged;
                Minecraft.getInstance().execute(() -> {
                    MapManager currentManager = MapManager.getInstance();
                    boolean stillCurrent = diskMergeSucceeded
                            && currentManager.isGenerationCurrent(mapGeneration)
                            && NetworkHandler.sameFile(currentManager.getCurrentDimensionDir(), directory);
                    if (stillCurrent) {
                        currentManager.unloadRegion(coordinates[0], coordinates[1]);
                        currentManager.invalidateRegionFile(coordinates[0], coordinates[1]);
                        MapTextureManager.getInstance().markRegionDirty(coordinates[0], coordinates[1]);
                    }
                    sendToServer(new AckLearnRegionPayload(payload.bookId(),
                            payload.currentIdx() + 1, stillCurrent));
                });
            });
        });
    }

    static void handleLearnBookComplete(LearnBookCompletePayload payload, Executor executor) {
        executor.execute(() -> {
            if (!NetworkHandler.isValidBookId(payload.bookId(), false)) return;
            MapManager.getInstance().setHasLearnedMap(true);
            MapManager.getInstance().setLastLearnedBookId(payload.bookId());
            com.velorise.simplemap.client.SurfaceRegionSourceDatabase.getInstance().clear();
            com.velorise.simplemap.client.RegionSurfaceLodService.getInstance().clear();
            MapTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.MapOverviewTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.cave.CaveTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.renderer.FullscreenMapFramebufferRenderer.getInstance().invalidate();
            com.velorise.simplemap.client.renderer.MinimapFramebufferRenderer.getInstance().invalidate();
            com.velorise.simplemap.client.MapRenderer.getInstance().clearFullscreenFallback();
            com.velorise.simplemap.client.MapViewportCoordinator.getInstance().onLayerChanged();
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != null && minecraft.player != null) {
                com.velorise.simplemap.client.ChunkScanner.getInstance().requestRefresh(minecraft);
                //? if >=26.1 {
                minecraft.player.sendSystemMessage(Component.translatable("gui.simplemap.book.learn_success"));
                //?} else {
                /*minecraft.player.displayClientMessage(Component.translatable("gui.simplemap.book.learn_success"), false);
                *///?}
            }
        });
    }
}
//?} elif fabric {
/*
package com.velorise.simplemap.network;

import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapTextureManager;
import com.velorise.simplemap.client.RegionDataStore;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import com.velorise.simplemap.client.cave.CaveMode;
import com.velorise.simplemap.network.payload.AckLearnRegionPayload;
import com.velorise.simplemap.network.payload.LearnBookCompletePayload;
import com.velorise.simplemap.network.payload.RequestRegionFilePayload;
import com.velorise.simplemap.network.payload.SaveBookCompletePayload;
import com.velorise.simplemap.network.payload.SendLearnRegionPayload;
import com.velorise.simplemap.network.payload.SendRegionFilePayload;
import com.velorise.simplemap.network.payload.SimpleMapPayload;
import com.velorise.simplemap.network.payload.SyncConfigPayload;
import com.velorise.simplemap.network.payload.WorldIdentityPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;

// Client-only half of Simple Map's optional server extension protocol.
public final class ClientNetworkHandler {
    private static final Logger LOGGER = LogManager.getLogger();
    private static boolean clientReceiversRegistered = false;

    private ClientNetworkHandler() {
    }

    // Installs all play-to-client handlers without exposing this class to common code.
    public static synchronized void installPayloadHooks() {
        ClientPayloadHooks.install(
                ClientNetworkHandler::handleSyncConfig,
                ClientNetworkHandler::handleRequestRegionFile,
                ClientNetworkHandler::handleSaveBookComplete,
                ClientNetworkHandler::handleSendLearnRegion,
                ClientNetworkHandler::handleLearnBookComplete);
        ClientPayloadHooks.installWorldIdentity(ClientNetworkHandler::handleWorldIdentity);

        if (clientReceiversRegistered) return;
        clientReceiversRegistered = true;

        ClientPlayNetworking.registerGlobalReceiver(SyncConfigPayload.ID,
                (client, handler, buf, responseSender) -> {
                    SyncConfigPayload payload = SyncConfigPayload.read(buf);
                    client.execute(() -> ClientPayloadHooks.handleSyncConfig(payload));
                });
        ClientPlayNetworking.registerGlobalReceiver(WorldIdentityPayload.ID,
                (client, handler, buf, responseSender) -> {
                    WorldIdentityPayload payload = WorldIdentityPayload.read(buf);
                    client.execute(() -> ClientPayloadHooks.handleWorldIdentity(payload));
                });
        ClientPlayNetworking.registerGlobalReceiver(RequestRegionFilePayload.ID,
                (client, handler, buf, responseSender) -> {
                    RequestRegionFilePayload payload = RequestRegionFilePayload.read(buf);
                    client.execute(() -> ClientPayloadHooks.handleRequestRegion(payload));
                });
        ClientPlayNetworking.registerGlobalReceiver(SaveBookCompletePayload.ID,
                (client, handler, buf, responseSender) -> {
                    SaveBookCompletePayload payload = SaveBookCompletePayload.read(buf);
                    client.execute(() -> ClientPayloadHooks.handleSaveComplete(payload));
                });
        ClientPlayNetworking.registerGlobalReceiver(SendLearnRegionPayload.ID,
                (client, handler, buf, responseSender) -> {
                    SendLearnRegionPayload payload = SendLearnRegionPayload.read(buf);
                    client.execute(() -> ClientPayloadHooks.handleLearnRegion(payload));
                });
        ClientPlayNetworking.registerGlobalReceiver(LearnBookCompletePayload.ID,
                (client, handler, buf, responseSender) -> {
                    LearnBookCompletePayload payload = LearnBookCompletePayload.read(buf);
                    client.execute(() -> ClientPayloadHooks.handleLearnComplete(payload));
                });
    }

    // True only when the connected server advertises Simple Map's optional payloads.
    public static boolean isServerExtensionAvailable() {
        return Minecraft.getInstance().getConnection() != null
                && (MapConfig.serverExtensionAvailable
                        || ClientPlayNetworking.canSend( com.velorise.simplemap.network.payload.InitSaveBookPayload.ID ));
    }

    // Sends only when the remote server supports the exact optional payload.
    public static boolean sendToServer(SimpleMapPayload payload) {
        if (Minecraft.getInstance().getConnection() == null
                || payload == null
                || !ClientPlayNetworking.canSend(payload.id())) return false;
        FriendlyByteBuf buf = PacketByteBufs.create();
        payload.write(buf);
        ClientPlayNetworking.send(payload.id(), buf);
        return true;
    }

    static void handleWorldIdentity(WorldIdentityPayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().getConnection() == null) return;
            String uuid = ServerWorldIdentityHelper.sanitizeWorldUuid(payload.worldUuid());
            if (uuid.isEmpty()) return;
            com.velorise.simplemap.client.WorldIdentityManager.getInstance().onServerWorldIdentity(uuid);
            if (Minecraft.getInstance().level != null) {
                MapManager.getInstance().updateWorldAndDimension(Minecraft.getInstance());
            }
        });
    }

    static void handleSyncConfig(SyncConfigPayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().getConnection() == null) return;
            MapConfig.applyServerSyncConfig(payload.requireMapBook(), payload.caveMapMode());
            if (MapConfig.serverCaveMapMode == 0) {
                CaveMapManager.getInstance().deactivate();
            }
            CaveMode.notifyModeChanged();
            LOGGER.info("SimpleMap synced server config: requireBook={}, caveMode={}",
                    payload.requireMapBook(), MapConfig.serverCaveMapMode);
        });
    }

    static void handleRequestRegionFile(RequestRegionFilePayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (!NetworkHandler.validTransferMetadata(payload.bookId(), payload.regionName(),
                    payload.currentIdx(), payload.totalCount())) {
                LOGGER.warn("[SimpleMap] Rejected invalid region request from server");
                return;
            }

            MapManager mapManager = MapManager.getInstance();
            if (!mapManager.isViewingLiveDimension()) {
                mapManager.setViewDimensionOverride(null);
                mapManager.updateWorldAndDimension(Minecraft.getInstance());
            }
            File directory = mapManager.getCurrentDimensionDir();
            if (directory == null) {
                sendEmptySaveReply(payload);
                return;
            }
            File file = new File(directory, payload.regionName());
            if (!NetworkHandler.isPathContained(file.toPath(), directory.toPath())) {
                LOGGER.warn("[SimpleMap] Client region path escaped map directory");
                sendEmptySaveReply(payload);
                return;
            }

            int[] coordinates = NetworkHandler.parseRegionCoordinates(payload.regionName());
            RegionDataStore.StoredRegion loadedSnapshot = coordinates == null ? null
                    : MapManager.getInstance().snapshotStoredRegion(coordinates[0], coordinates[1]);

            NetworkHandler.BOOK_IO_POOL.execute(() -> {
                byte[] data = new byte[0];
                try {
                    RegionDataStore.StoredRegion snapshot = loadedSnapshot;
                    if (snapshot == null && coordinates != null) {
                        snapshot = RegionDataStore.latestPending(directory,
                                coordinates[0], coordinates[1]);
                    }
                    if (snapshot != null) {
                        byte[] encoded = RegionDataStore.toBytes(snapshot);
                        if (encoded.length <= NetworkHandler.MAX_REGION_FILE_BYTES) data = encoded;
                    } else if (file.isFile()
                            && Files.size(file.toPath()) <= NetworkHandler.MAX_REGION_FILE_BYTES) {
                        RegionDataStore.read(file);
                        data = Files.readAllBytes(file.toPath());
                    }
                } catch (IOException exception) {
                    LOGGER.warn("Failed to read map-book region {}", file.getName(), exception);
                }

                byte[] result = data;
                Minecraft.getInstance().execute(() -> sendToServer(new SendRegionFilePayload(
                        payload.bookId(), payload.regionName(), result, payload.currentIdx(),
                        payload.totalCount(), payload.mainHand())));
            });
        });
    }

    private static void sendEmptySaveReply(RequestRegionFilePayload payload) {
        sendToServer(new SendRegionFilePayload(payload.bookId(), payload.regionName(), new byte[0],
                payload.currentIdx(), payload.totalCount(), payload.mainHand()));
    }

    static void handleSaveBookComplete(SaveBookCompletePayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (NetworkHandler.isValidBookId(payload.bookId(), false)) {
                MapManager.getInstance().setHasLearnedMap(true);
                MapManager.getInstance().setLastLearnedBookId(payload.bookId());
            }
        });
    }

    static void handleSendLearnRegion(SendLearnRegionPayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (!NetworkHandler.validTransferMetadata(payload.bookId(), payload.regionName(),
                    payload.currentIdx(), payload.totalCount())
                    || payload.data().length > NetworkHandler.MAX_REGION_FILE_BYTES) {
                LOGGER.warn("[SimpleMap] Rejected malformed learned region from server");
                return;
            }

            MapManager mapManager = MapManager.getInstance();
            if (!mapManager.isViewingLiveDimension()) {
                mapManager.setViewDimensionOverride(null);
                mapManager.updateWorldAndDimension(Minecraft.getInstance());
            }
            File directory = mapManager.getCurrentDimensionDir();
            long mapGeneration = mapManager.getGeneration();
            int[] parsedCoords = NetworkHandler.parseRegionCoordinates(payload.regionName());
            RegionDataStore.StoredRegion liveSnapshot = parsedCoords == null ? null
                    : mapManager.snapshotStoredRegion(parsedCoords[0], parsedCoords[1]);
            byte[] data = Arrays.copyOf(payload.data(), payload.data().length);
            NetworkHandler.BOOK_IO_POOL.execute(() -> {
                int[] coordinates = parsedCoords;
                boolean merged = false;
                try {
                    if (directory == null || coordinates == null || data.length == 0) {
                        throw new IOException("No active map directory or usable learned region data");
                    }
                    File localFile = new File(directory, payload.regionName());
                    if (!NetworkHandler.isPathContained(localFile.toPath(), directory.toPath())) {
                        throw new IOException("Learned region escaped map directory");
                    }
                    Files.createDirectories(directory.toPath());
                    if (liveSnapshot != null) {
                        byte[] liveBytes = RegionDataStore.toBytes(liveSnapshot);
                        if (liveBytes.length <= NetworkHandler.MAX_REGION_FILE_BYTES) {
                            RegionDataStore.mergeIntoFile(localFile, liveBytes);
                        }
                    }
                    RegionDataStore.mergeIntoFile(localFile, data);
                    merged = true;
                } catch (IOException exception) {
                    LOGGER.error("Failed to merge learned region {}", payload.regionName(), exception);
                }

                boolean diskMergeSucceeded = merged;
                Minecraft.getInstance().execute(() -> {
                    MapManager currentManager = MapManager.getInstance();
                    boolean stillCurrent = diskMergeSucceeded
                            && currentManager.isGenerationCurrent(mapGeneration)
                            && NetworkHandler.sameFile(currentManager.getCurrentDimensionDir(), directory);
                    if (stillCurrent) {
                        currentManager.unloadRegion(coordinates[0], coordinates[1]);
                        currentManager.invalidateRegionFile(coordinates[0], coordinates[1]);
                        MapTextureManager.getInstance().markRegionDirty(coordinates[0], coordinates[1]);
                    }
                    sendToServer(new AckLearnRegionPayload(payload.bookId(),
                            payload.currentIdx() + 1, stillCurrent));
                });
            });
        });
    }

    static void handleLearnBookComplete(LearnBookCompletePayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (!NetworkHandler.isValidBookId(payload.bookId(), false)) return;
            MapManager.getInstance().setHasLearnedMap(true);
            MapManager.getInstance().setLastLearnedBookId(payload.bookId());
            com.velorise.simplemap.client.SurfaceRegionSourceDatabase.getInstance().clear();
            com.velorise.simplemap.client.RegionSurfaceLodService.getInstance().clear();
            MapTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.MapOverviewTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.cave.CaveTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.renderer.FullscreenMapFramebufferRenderer.getInstance().invalidate();
            com.velorise.simplemap.client.renderer.MinimapFramebufferRenderer.getInstance().invalidate();
            com.velorise.simplemap.client.MapRenderer.getInstance().clearFullscreenFallback();
            com.velorise.simplemap.client.MapViewportCoordinator.getInstance().onLayerChanged();
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != null && minecraft.player != null) {
                com.velorise.simplemap.client.ChunkScanner.getInstance().requestRefresh(minecraft);
                minecraft.player.sendSystemMessage(Component.translatable("gui.simplemap.book.learn_success"));
            }
        });
    }
}
*///?} elif neoforge {
/*
package com.velorise.simplemap.network;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import com.velorise.simplemap.client.RegionDataStore;
import com.velorise.simplemap.client.cave.*;

import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.MapTextureManager;
import com.velorise.simplemap.network.payload.AckLearnRegionPayload;
import com.velorise.simplemap.network.payload.LearnBookCompletePayload;
import com.velorise.simplemap.network.payload.RequestRegionFilePayload;
import com.velorise.simplemap.network.payload.SaveBookCompletePayload;
import com.velorise.simplemap.network.payload.SendLearnRegionPayload;
import com.velorise.simplemap.network.payload.SendRegionFilePayload;
import com.velorise.simplemap.network.payload.SyncConfigPayload;
import com.velorise.simplemap.network.payload.WorldIdentityPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;

// Client-only half of Simple Map's optional server extension protocol.
// Keeping Minecraft client references out of NetworkHandler prevents
// common/server class loading from touching client classes on a dedicated server.
public final class ClientNetworkHandler {
    private static final Logger LOGGER = LogManager.getLogger();

    private ClientNetworkHandler() {
    }

    // Installs all play-to-client handlers without exposing this class to common code.
    public static void installPayloadHooks() {
        ClientPayloadHooks.install(
                ClientNetworkHandler::handleSyncConfig,
                ClientNetworkHandler::handleRequestRegionFile,
                ClientNetworkHandler::handleSaveBookComplete,
                ClientNetworkHandler::handleSendLearnRegion,
                ClientNetworkHandler::handleLearnBookComplete);
        ClientPayloadHooks.installWorldIdentity(ClientNetworkHandler::handleWorldIdentity);
    }

    // True only when the connected server advertises Simple Map's optional payloads.
    public static boolean isServerExtensionAvailable() {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null
                && (MapConfig.serverExtensionAvailable
                        || connection.hasChannel(new com.velorise.simplemap.network.payload.InitSaveBookPayload(java.util.List.of(), true, ""))
                        || connection.hasChannel(new SyncConfigPayload(false, 0)));
    }

    // Sends only when the remote server supports the exact optional payload.
    public static boolean sendToServer(CustomPacketPayload payload) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null || payload == null || !connection.hasChannel(payload)) return false;
        //? if >=1.21.11 {
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(payload);
        //?} else {
        // net.neoforged.neoforge.network.PacketDistributor.sendToServer(payload);
        //?}
        return true;
    }

    static void handleWorldIdentity(WorldIdentityPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (Minecraft.getInstance().getConnection() == null) return;
            String uuid = ServerWorldIdentityHelper.sanitizeWorldUuid(payload.worldUuid());
            if (uuid.isEmpty()) return;
            com.velorise.simplemap.client.WorldIdentityManager.getInstance().onServerWorldIdentity(uuid);
            if (Minecraft.getInstance().level != null) {
                MapManager.getInstance().updateWorldAndDimension(Minecraft.getInstance());
            }
        });
    }

    static void handleSyncConfig(SyncConfigPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (Minecraft.getInstance().getConnection() == null) return;
            MapConfig.applyServerSyncConfig(payload.requireMapBook(), payload.caveMapMode());
            if (MapConfig.serverCaveMapMode == 0) {
                // Server permission gates rendering only. Preserve the per-dimension
                // OFF/CAVE/FULL type and manual cave start for the next allowed world.
                CaveMapManager.getInstance().deactivate();
            }
            CaveMode.notifyModeChanged();
            LOGGER.info("SimpleMap synced server config: requireBook={}, caveMode={}",
                    payload.requireMapBook(), MapConfig.serverCaveMapMode);
        });
    }

    static void handleRequestRegionFile(RequestRegionFilePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!NetworkHandler.validTransferMetadata(payload.bookId(), payload.regionName(),
                    payload.currentIdx(), payload.totalCount())) {
                LOGGER.warn("[SimpleMap] Rejected invalid region request from server");
                return;
            }

            MapManager mapManager = MapManager.getInstance();
            if (!mapManager.isViewingLiveDimension()) {
                mapManager.setViewDimensionOverride(null);
                mapManager.updateWorldAndDimension(Minecraft.getInstance());
            }
            File directory = mapManager.getCurrentDimensionDir();
            if (directory == null) {
                sendEmptySaveReply(payload);
                return;
            }
            File file = new File(directory, payload.regionName());
            if (!NetworkHandler.isPathContained(file.toPath(), directory.toPath())) {
                LOGGER.warn("[SimpleMap] Client region path escaped map directory");
                sendEmptySaveReply(payload);
                return;
            }

            int[] coordinates = NetworkHandler.parseRegionCoordinates(payload.regionName());
            RegionDataStore.StoredRegion loadedSnapshot = coordinates == null ? null
                    : MapManager.getInstance().snapshotStoredRegion(coordinates[0], coordinates[1]);

            NetworkHandler.BOOK_IO_POOL.execute(() -> {
                byte[] data = new byte[0];
                try {
                    RegionDataStore.StoredRegion snapshot = loadedSnapshot;
                    if (snapshot == null && coordinates != null) {
                        snapshot = RegionDataStore.latestPending(directory,
                                coordinates[0], coordinates[1]);
                    }
                    if (snapshot != null) {
                        byte[] encoded = RegionDataStore.toBytes(snapshot);
                        if (encoded.length <= NetworkHandler.MAX_REGION_FILE_BYTES) data = encoded;
                    } else if (file.isFile()
                            && Files.size(file.toPath()) <= NetworkHandler.MAX_REGION_FILE_BYTES) {
                        RegionDataStore.read(file);
                        data = Files.readAllBytes(file.toPath());
                    }
                } catch (IOException exception) {
                    LOGGER.warn("Failed to read map-book region {}", file.getName(), exception);
                }

                byte[] result = data;
                Minecraft.getInstance().execute(() -> sendToServer(new SendRegionFilePayload(
                        payload.bookId(), payload.regionName(), result, payload.currentIdx(),
                        payload.totalCount(), payload.mainHand())));
            });
        });
    }

    private static void sendEmptySaveReply(RequestRegionFilePayload payload) {
        sendToServer(new SendRegionFilePayload(payload.bookId(), payload.regionName(), new byte[0],
                payload.currentIdx(), payload.totalCount(), payload.mainHand()));
    }

    static void handleSaveBookComplete(SaveBookCompletePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (NetworkHandler.isValidBookId(payload.bookId(), false)) {
                MapManager.getInstance().setHasLearnedMap(true);
                MapManager.getInstance().setLastLearnedBookId(payload.bookId());
            }
        });
    }

    static void handleSendLearnRegion(SendLearnRegionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!NetworkHandler.validTransferMetadata(payload.bookId(), payload.regionName(),
                    payload.currentIdx(), payload.totalCount())
                    || payload.data().length > NetworkHandler.MAX_REGION_FILE_BYTES) {
                LOGGER.warn("[SimpleMap] Rejected malformed learned region from server");
                return;
            }

            MapManager mapManager = MapManager.getInstance();
            if (!mapManager.isViewingLiveDimension()) {
                mapManager.setViewDimensionOverride(null);
                mapManager.updateWorldAndDimension(Minecraft.getInstance());
            }
            File directory = mapManager.getCurrentDimensionDir();
            long mapGeneration = mapManager.getGeneration();
            int[] parsedCoords = NetworkHandler.parseRegionCoordinates(payload.regionName());
            RegionDataStore.StoredRegion liveSnapshot = parsedCoords == null ? null
                    : mapManager.snapshotStoredRegion(parsedCoords[0], parsedCoords[1]);
            byte[] data = Arrays.copyOf(payload.data(), payload.data().length);
            NetworkHandler.BOOK_IO_POOL.execute(() -> {
                int[] coordinates = parsedCoords;
                boolean merged = false;
                try {
                    if (directory == null || coordinates == null || data.length == 0) {
                        throw new IOException("No active map directory or usable learned region data");
                    }
                    File localFile = new File(directory, payload.regionName());
                    if (!NetworkHandler.isPathContained(localFile.toPath(), directory.toPath())) {
                        throw new IOException("Learned region escaped map directory");
                    }
                    Files.createDirectories(directory.toPath());
                    if (liveSnapshot != null) {
                        byte[] liveBytes = RegionDataStore.toBytes(liveSnapshot);
                        if (liveBytes.length <= NetworkHandler.MAX_REGION_FILE_BYTES) {
                            RegionDataStore.mergeIntoFile(localFile, liveBytes);
                        }
                    }
                    RegionDataStore.mergeIntoFile(localFile, data);
                    merged = true;
                } catch (IOException exception) {
                    LOGGER.error("Failed to merge learned region {}", payload.regionName(), exception);
                }

                boolean diskMergeSucceeded = merged;
                Minecraft.getInstance().execute(() -> {
                    MapManager currentManager = MapManager.getInstance();
                    boolean stillCurrent = diskMergeSucceeded
                            && currentManager.isGenerationCurrent(mapGeneration)
                            && NetworkHandler.sameFile(currentManager.getCurrentDimensionDir(), directory);
                    if (stillCurrent) {
                        currentManager.unloadRegion(coordinates[0], coordinates[1]);
                        currentManager.invalidateRegionFile(coordinates[0], coordinates[1]);
                        MapTextureManager.getInstance().markRegionDirty(coordinates[0], coordinates[1]);
                    }
                    sendToServer(new AckLearnRegionPayload(payload.bookId(),
                            payload.currentIdx() + 1, stillCurrent));
                });
            });
        });
    }

    static void handleLearnBookComplete(LearnBookCompletePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!NetworkHandler.isValidBookId(payload.bookId(), false)) return;
            MapManager.getInstance().setHasLearnedMap(true);
            MapManager.getInstance().setLastLearnedBookId(payload.bookId());
            com.velorise.simplemap.client.SurfaceRegionSourceDatabase.getInstance().clear();
            com.velorise.simplemap.client.RegionSurfaceLodService.getInstance().clear();
            MapTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.MapOverviewTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.cave.CaveTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.renderer.FullscreenMapFramebufferRenderer.getInstance().invalidate();
            com.velorise.simplemap.client.renderer.MinimapFramebufferRenderer.getInstance().invalidate();
            com.velorise.simplemap.client.MapRenderer.getInstance().clearFullscreenFallback();
            com.velorise.simplemap.client.MapViewportCoordinator.getInstance().onLayerChanged();
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != null && minecraft.player != null) {
                com.velorise.simplemap.client.ChunkScanner.getInstance().requestRefresh(minecraft);
                //? if >=26.1 {
                minecraft.player.sendSystemMessage(Component.translatable("gui.simplemap.book.learn_success"));
                //?} else {
                //minecraft.player.displayClientMessage(Component.translatable("gui.simplemap.book.learn_success"), false);
                //?}
            }
        });
    }
}
*///?} else {
/*
package com.velorise.simplemap.network;

import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapTextureManager;
import com.velorise.simplemap.client.RegionDataStore;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import com.velorise.simplemap.client.cave.CaveMode;
import com.velorise.simplemap.network.payload.AckLearnRegionPayload;
import com.velorise.simplemap.network.payload.LearnBookCompletePayload;
import com.velorise.simplemap.network.payload.RequestRegionFilePayload;
import com.velorise.simplemap.network.payload.SaveBookCompletePayload;
import com.velorise.simplemap.network.payload.SendLearnRegionPayload;
import com.velorise.simplemap.network.payload.SendRegionFilePayload;
import com.velorise.simplemap.network.payload.SimpleMapPayload;
import com.velorise.simplemap.network.payload.SyncConfigPayload;
import com.velorise.simplemap.network.payload.WorldIdentityPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;

// Client-only half of Simple Map's optional server extension protocol.
public final class ClientNetworkHandler {
    private static final Logger LOGGER = LogManager.getLogger();
    private static boolean clientReceiversRegistered = false;

    private ClientNetworkHandler() {
    }

    // Installs all play-to-client handlers without exposing this class to common code.
    public static synchronized void installPayloadHooks() {
        ClientPayloadHooks.install(
                ClientNetworkHandler::handleSyncConfig,
                ClientNetworkHandler::handleRequestRegionFile,
                ClientNetworkHandler::handleSaveBookComplete,
                ClientNetworkHandler::handleSendLearnRegion,
                ClientNetworkHandler::handleLearnBookComplete);

        ClientPayloadHooks.installWorldIdentity(ClientNetworkHandler::handleWorldIdentity);
    }

    // True only when the connected server advertises Simple Map's optional payloads.
    public static boolean isServerExtensionAvailable() {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null
                && (MapConfig.serverExtensionAvailable
                        || NetworkHandler.CHANNEL.isRemotePresent(connection.getConnection()));
    }

    // Sends only when the remote server supports the exact optional payload.
    public static boolean sendToServer(SimpleMapPayload payload) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null || payload == null
                || !NetworkHandler.CHANNEL.isRemotePresent(connection.getConnection())) return false;
        NetworkHandler.CHANNEL.sendToServer(payload);
        return true;
    }

    static void handleWorldIdentity(WorldIdentityPayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().getConnection() == null) return;
            String uuid = ServerWorldIdentityHelper.sanitizeWorldUuid(payload.worldUuid());
            if (uuid.isEmpty()) return;
            com.velorise.simplemap.client.WorldIdentityManager.getInstance().onServerWorldIdentity(uuid);
            if (Minecraft.getInstance().level != null) {
                MapManager.getInstance().updateWorldAndDimension(Minecraft.getInstance());
            }
        });
    }

    static void handleSyncConfig(SyncConfigPayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().getConnection() == null) return;
            MapConfig.applyServerSyncConfig(payload.requireMapBook(), payload.caveMapMode());
            if (MapConfig.serverCaveMapMode == 0) {
                CaveMapManager.getInstance().deactivate();
            }
            CaveMode.notifyModeChanged();
            LOGGER.info("SimpleMap synced server config: requireBook={}, caveMode={}",
                    payload.requireMapBook(), MapConfig.serverCaveMapMode);
        });
    }

    static void handleRequestRegionFile(RequestRegionFilePayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (!NetworkHandler.validTransferMetadata(payload.bookId(), payload.regionName(),
                    payload.currentIdx(), payload.totalCount())) {
                LOGGER.warn("[SimpleMap] Rejected invalid region request from server");
                return;
            }

            MapManager mapManager = MapManager.getInstance();
            if (!mapManager.isViewingLiveDimension()) {
                mapManager.setViewDimensionOverride(null);
                mapManager.updateWorldAndDimension(Minecraft.getInstance());
            }
            File directory = mapManager.getCurrentDimensionDir();
            if (directory == null) {
                sendEmptySaveReply(payload);
                return;
            }
            File file = new File(directory, payload.regionName());
            if (!NetworkHandler.isPathContained(file.toPath(), directory.toPath())) {
                LOGGER.warn("[SimpleMap] Client region path escaped map directory");
                sendEmptySaveReply(payload);
                return;
            }

            int[] coordinates = NetworkHandler.parseRegionCoordinates(payload.regionName());
            RegionDataStore.StoredRegion loadedSnapshot = coordinates == null ? null
                    : MapManager.getInstance().snapshotStoredRegion(coordinates[0], coordinates[1]);

            NetworkHandler.BOOK_IO_POOL.execute(() -> {
                byte[] data = new byte[0];
                try {
                    RegionDataStore.StoredRegion snapshot = loadedSnapshot;
                    if (snapshot == null && coordinates != null) {
                        snapshot = RegionDataStore.latestPending(directory,
                                coordinates[0], coordinates[1]);
                    }
                    if (snapshot != null) {
                        byte[] encoded = RegionDataStore.toBytes(snapshot);
                        if (encoded.length <= NetworkHandler.MAX_REGION_FILE_BYTES) data = encoded;
                    } else if (file.isFile()
                            && Files.size(file.toPath()) <= NetworkHandler.MAX_REGION_FILE_BYTES) {
                        RegionDataStore.read(file);
                        data = Files.readAllBytes(file.toPath());
                    }
                } catch (IOException exception) {
                    LOGGER.warn("Failed to read map-book region {}", file.getName(), exception);
                }

                byte[] result = data;
                Minecraft.getInstance().execute(() -> sendToServer(new SendRegionFilePayload(
                        payload.bookId(), payload.regionName(), result, payload.currentIdx(),
                        payload.totalCount(), payload.mainHand())));
            });
        });
    }

    private static void sendEmptySaveReply(RequestRegionFilePayload payload) {
        sendToServer(new SendRegionFilePayload(payload.bookId(), payload.regionName(), new byte[0],
                payload.currentIdx(), payload.totalCount(), payload.mainHand()));
    }

    static void handleSaveBookComplete(SaveBookCompletePayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (NetworkHandler.isValidBookId(payload.bookId(), false)) {
                MapManager.getInstance().setHasLearnedMap(true);
                MapManager.getInstance().setLastLearnedBookId(payload.bookId());
            }
        });
    }

    static void handleSendLearnRegion(SendLearnRegionPayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (!NetworkHandler.validTransferMetadata(payload.bookId(), payload.regionName(),
                    payload.currentIdx(), payload.totalCount())
                    || payload.data().length > NetworkHandler.MAX_REGION_FILE_BYTES) {
                LOGGER.warn("[SimpleMap] Rejected malformed learned region from server");
                return;
            }

            MapManager mapManager = MapManager.getInstance();
            if (!mapManager.isViewingLiveDimension()) {
                mapManager.setViewDimensionOverride(null);
                mapManager.updateWorldAndDimension(Minecraft.getInstance());
            }
            File directory = mapManager.getCurrentDimensionDir();
            long mapGeneration = mapManager.getGeneration();
            int[] parsedCoords = NetworkHandler.parseRegionCoordinates(payload.regionName());
            RegionDataStore.StoredRegion liveSnapshot = parsedCoords == null ? null
                    : mapManager.snapshotStoredRegion(parsedCoords[0], parsedCoords[1]);
            byte[] data = Arrays.copyOf(payload.data(), payload.data().length);
            NetworkHandler.BOOK_IO_POOL.execute(() -> {
                int[] coordinates = parsedCoords;
                boolean merged = false;
                try {
                    if (directory == null || coordinates == null || data.length == 0) {
                        throw new IOException("No active map directory or usable learned region data");
                    }
                    File localFile = new File(directory, payload.regionName());
                    if (!NetworkHandler.isPathContained(localFile.toPath(), directory.toPath())) {
                        throw new IOException("Learned region escaped map directory");
                    }
                    Files.createDirectories(directory.toPath());
                    if (liveSnapshot != null) {
                        byte[] liveBytes = RegionDataStore.toBytes(liveSnapshot);
                        if (liveBytes.length <= NetworkHandler.MAX_REGION_FILE_BYTES) {
                            RegionDataStore.mergeIntoFile(localFile, liveBytes);
                        }
                    }
                    RegionDataStore.mergeIntoFile(localFile, data);
                    merged = true;
                } catch (IOException exception) {
                    LOGGER.error("Failed to merge learned region {}", payload.regionName(), exception);
                }

                boolean diskMergeSucceeded = merged;
                Minecraft.getInstance().execute(() -> {
                    MapManager currentManager = MapManager.getInstance();
                    boolean stillCurrent = diskMergeSucceeded
                            && currentManager.isGenerationCurrent(mapGeneration)
                            && NetworkHandler.sameFile(currentManager.getCurrentDimensionDir(), directory);
                    if (stillCurrent) {
                        currentManager.unloadRegion(coordinates[0], coordinates[1]);
                        currentManager.invalidateRegionFile(coordinates[0], coordinates[1]);
                        MapTextureManager.getInstance().markRegionDirty(coordinates[0], coordinates[1]);
                    }
                    sendToServer(new AckLearnRegionPayload(payload.bookId(),
                            payload.currentIdx() + 1, stillCurrent));
                });
            });
        });
    }

    static void handleLearnBookComplete(LearnBookCompletePayload payload) {
        Minecraft.getInstance().execute(() -> {
            if (!NetworkHandler.isValidBookId(payload.bookId(), false)) return;
            MapManager.getInstance().setHasLearnedMap(true);
            MapManager.getInstance().setLastLearnedBookId(payload.bookId());
            com.velorise.simplemap.client.SurfaceRegionSourceDatabase.getInstance().clear();
            com.velorise.simplemap.client.RegionSurfaceLodService.getInstance().clear();
            MapTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.MapOverviewTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.cave.CaveTextureManager.getInstance().clearCache();
            com.velorise.simplemap.client.renderer.FullscreenMapFramebufferRenderer.getInstance().invalidate();
            com.velorise.simplemap.client.renderer.MinimapFramebufferRenderer.getInstance().invalidate();
            com.velorise.simplemap.client.MapRenderer.getInstance().clearFullscreenFallback();
            com.velorise.simplemap.client.MapViewportCoordinator.getInstance().onLayerChanged();
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != null && minecraft.player != null) {
                com.velorise.simplemap.client.ChunkScanner.getInstance().requestRefresh(minecraft);
                minecraft.player.sendSystemMessage(Component.translatable("gui.simplemap.book.learn_success"));
            }
        });
    }
}
*///?}
