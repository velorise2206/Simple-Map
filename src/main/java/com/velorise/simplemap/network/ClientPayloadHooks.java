//? if fabric && >=1.21.1 {
package com.velorise.simplemap.network;

import com.velorise.simplemap.network.payload.LearnBookCompletePayload;
import com.velorise.simplemap.network.payload.RequestRegionFilePayload;
import com.velorise.simplemap.network.payload.SaveBookCompletePayload;
import com.velorise.simplemap.network.payload.SendLearnRegionPayload;
import com.velorise.simplemap.network.payload.SyncConfigPayload;
import com.velorise.simplemap.network.payload.WorldIdentityPayload;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;

// Common-side dispatch bridge for play-to-client payload handlers.
// The physical client installs real handlers during its dedicated mod bootstrap.
public final class ClientPayloadHooks {
    private static final BiConsumer<SyncConfigPayload, Executor> NO_SYNC = (payload, executor) -> {
    };
    private static final BiConsumer<WorldIdentityPayload, Executor> NO_WORLD_ID = (payload, executor) -> {
    };
    private static final BiConsumer<RequestRegionFilePayload, Executor> NO_REGION_REQUEST =
            (payload, executor) -> {
            };
    private static final BiConsumer<SaveBookCompletePayload, Executor> NO_SAVE_COMPLETE =
            (payload, executor) -> {
            };
    private static final BiConsumer<SendLearnRegionPayload, Executor> NO_LEARN_REGION =
            (payload, executor) -> {
            };
    private static final BiConsumer<LearnBookCompletePayload, Executor> NO_LEARN_COMPLETE =
            (payload, executor) -> {
            };

    private static volatile BiConsumer<SyncConfigPayload, Executor> syncConfig = NO_SYNC;
    private static volatile BiConsumer<WorldIdentityPayload, Executor> worldIdentity = NO_WORLD_ID;
    private static volatile BiConsumer<RequestRegionFilePayload, Executor> requestRegion = NO_REGION_REQUEST;
    private static volatile BiConsumer<SaveBookCompletePayload, Executor> saveComplete = NO_SAVE_COMPLETE;
    private static volatile BiConsumer<SendLearnRegionPayload, Executor> learnRegion = NO_LEARN_REGION;
    private static volatile BiConsumer<LearnBookCompletePayload, Executor> learnComplete = NO_LEARN_COMPLETE;

    private ClientPayloadHooks() {
    }

    public static void install(
            BiConsumer<SyncConfigPayload, Executor> syncConfigHandler,
            BiConsumer<RequestRegionFilePayload, Executor> requestRegionHandler,
            BiConsumer<SaveBookCompletePayload, Executor> saveCompleteHandler,
            BiConsumer<SendLearnRegionPayload, Executor> learnRegionHandler,
            BiConsumer<LearnBookCompletePayload, Executor> learnCompleteHandler) {
        syncConfig = Objects.requireNonNull(syncConfigHandler, "syncConfigHandler");
        requestRegion = Objects.requireNonNull(requestRegionHandler, "requestRegionHandler");
        saveComplete = Objects.requireNonNull(saveCompleteHandler, "saveCompleteHandler");
        learnRegion = Objects.requireNonNull(learnRegionHandler, "learnRegionHandler");
        learnComplete = Objects.requireNonNull(learnCompleteHandler, "learnCompleteHandler");
    }

    public static void installWorldIdentity(BiConsumer<WorldIdentityPayload, Executor> handler) {
        worldIdentity = Objects.requireNonNull(handler, "worldIdentityHandler");
    }

    public static void handleWorldIdentity(WorldIdentityPayload payload, Executor executor) {
        worldIdentity.accept(payload, executor);
    }

    public static void handleSyncConfig(SyncConfigPayload payload, Executor executor) {
        syncConfig.accept(payload, executor);
    }

    public static void handleRequestRegion(RequestRegionFilePayload payload, Executor executor) {
        requestRegion.accept(payload, executor);
    }

    public static void handleSaveComplete(SaveBookCompletePayload payload, Executor executor) {
        saveComplete.accept(payload, executor);
    }

    public static void handleLearnRegion(SendLearnRegionPayload payload, Executor executor) {
        learnRegion.accept(payload, executor);
    }

    public static void handleLearnComplete(LearnBookCompletePayload payload, Executor executor) {
        learnComplete.accept(payload, executor);
    }
}
//?} elif neoforge && >=1.21.1 {
/*
package com.velorise.simplemap.network;

import com.velorise.simplemap.network.payload.LearnBookCompletePayload;
import com.velorise.simplemap.network.payload.RequestRegionFilePayload;
import com.velorise.simplemap.network.payload.SaveBookCompletePayload;
import com.velorise.simplemap.network.payload.SendLearnRegionPayload;
import com.velorise.simplemap.network.payload.SyncConfigPayload;
import com.velorise.simplemap.network.payload.WorldIdentityPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Objects;
import java.util.function.BiConsumer;

// Common-side dispatch bridge for play-to-client payload handlers.
// The physical client installs real handlers during its dedicated mod bootstrap.
public final class ClientPayloadHooks {
    private static final BiConsumer<SyncConfigPayload, IPayloadContext> NO_SYNC = (payload, context) -> {
    };
    private static final BiConsumer<WorldIdentityPayload, IPayloadContext> NO_WORLD_ID = (payload, context) -> {
    };
    private static final BiConsumer<RequestRegionFilePayload, IPayloadContext> NO_REGION_REQUEST =
            (payload, context) -> {
            };
    private static final BiConsumer<SaveBookCompletePayload, IPayloadContext> NO_SAVE_COMPLETE =
            (payload, context) -> {
            };
    private static final BiConsumer<SendLearnRegionPayload, IPayloadContext> NO_LEARN_REGION =
            (payload, context) -> {
            };
    private static final BiConsumer<LearnBookCompletePayload, IPayloadContext> NO_LEARN_COMPLETE =
            (payload, context) -> {
            };

    private static volatile BiConsumer<SyncConfigPayload, IPayloadContext> syncConfig = NO_SYNC;
    private static volatile BiConsumer<WorldIdentityPayload, IPayloadContext> worldIdentity = NO_WORLD_ID;
    private static volatile BiConsumer<RequestRegionFilePayload, IPayloadContext> requestRegion = NO_REGION_REQUEST;
    private static volatile BiConsumer<SaveBookCompletePayload, IPayloadContext> saveComplete = NO_SAVE_COMPLETE;
    private static volatile BiConsumer<SendLearnRegionPayload, IPayloadContext> learnRegion = NO_LEARN_REGION;
    private static volatile BiConsumer<LearnBookCompletePayload, IPayloadContext> learnComplete = NO_LEARN_COMPLETE;

    private ClientPayloadHooks() {
    }

    public static void install(
            BiConsumer<SyncConfigPayload, IPayloadContext> syncConfigHandler,
            BiConsumer<RequestRegionFilePayload, IPayloadContext> requestRegionHandler,
            BiConsumer<SaveBookCompletePayload, IPayloadContext> saveCompleteHandler,
            BiConsumer<SendLearnRegionPayload, IPayloadContext> learnRegionHandler,
            BiConsumer<LearnBookCompletePayload, IPayloadContext> learnCompleteHandler) {
        syncConfig = Objects.requireNonNull(syncConfigHandler, "syncConfigHandler");
        requestRegion = Objects.requireNonNull(requestRegionHandler, "requestRegionHandler");
        saveComplete = Objects.requireNonNull(saveCompleteHandler, "saveCompleteHandler");
        learnRegion = Objects.requireNonNull(learnRegionHandler, "learnRegionHandler");
        learnComplete = Objects.requireNonNull(learnCompleteHandler, "learnCompleteHandler");
    }

    public static void installWorldIdentity(BiConsumer<WorldIdentityPayload, IPayloadContext> handler) {
        worldIdentity = Objects.requireNonNull(handler, "worldIdentityHandler");
    }

    public static void handleWorldIdentity(WorldIdentityPayload payload, IPayloadContext context) {
        worldIdentity.accept(payload, context);
    }

    public static void handleSyncConfig(SyncConfigPayload payload, IPayloadContext context) {
        syncConfig.accept(payload, context);
    }

    public static void handleRequestRegion(RequestRegionFilePayload payload, IPayloadContext context) {
        requestRegion.accept(payload, context);
    }

    public static void handleSaveComplete(SaveBookCompletePayload payload, IPayloadContext context) {
        saveComplete.accept(payload, context);
    }

    public static void handleLearnRegion(SendLearnRegionPayload payload, IPayloadContext context) {
        learnRegion.accept(payload, context);
    }

    public static void handleLearnComplete(LearnBookCompletePayload payload, IPayloadContext context) {
        learnComplete.accept(payload, context);
    }
}
*/
//?} else {
/*
package com.velorise.simplemap.network;

import com.velorise.simplemap.network.payload.LearnBookCompletePayload;
import com.velorise.simplemap.network.payload.RequestRegionFilePayload;
import com.velorise.simplemap.network.payload.SaveBookCompletePayload;
import com.velorise.simplemap.network.payload.SendLearnRegionPayload;
import com.velorise.simplemap.network.payload.SyncConfigPayload;
import com.velorise.simplemap.network.payload.WorldIdentityPayload;

import java.util.Objects;
import java.util.function.Consumer;

// Common-side dispatch bridge for play-to-client payload handlers on 1.20.1.
public final class ClientPayloadHooks {
    private static final Consumer<SyncConfigPayload> NO_SYNC = payload -> {};
    private static final Consumer<WorldIdentityPayload> NO_WORLD_ID = payload -> {};
    private static final Consumer<RequestRegionFilePayload> NO_REGION_REQUEST = payload -> {};
    private static final Consumer<SaveBookCompletePayload> NO_SAVE_COMPLETE = payload -> {};
    private static final Consumer<SendLearnRegionPayload> NO_LEARN_REGION = payload -> {};
    private static final Consumer<LearnBookCompletePayload> NO_LEARN_COMPLETE = payload -> {};

    private static volatile Consumer<SyncConfigPayload> syncConfig = NO_SYNC;
    private static volatile Consumer<WorldIdentityPayload> worldIdentity = NO_WORLD_ID;
    private static volatile Consumer<RequestRegionFilePayload> requestRegion = NO_REGION_REQUEST;
    private static volatile Consumer<SaveBookCompletePayload> saveComplete = NO_SAVE_COMPLETE;
    private static volatile Consumer<SendLearnRegionPayload> learnRegion = NO_LEARN_REGION;
    private static volatile Consumer<LearnBookCompletePayload> learnComplete = NO_LEARN_COMPLETE;

    private ClientPayloadHooks() {
    }

    public static void install(
            Consumer<SyncConfigPayload> syncConfigHandler,
            Consumer<RequestRegionFilePayload> requestRegionHandler,
            Consumer<SaveBookCompletePayload> saveCompleteHandler,
            Consumer<SendLearnRegionPayload> learnRegionHandler,
            Consumer<LearnBookCompletePayload> learnCompleteHandler) {
        syncConfig = Objects.requireNonNull(syncConfigHandler, "syncConfigHandler");
        requestRegion = Objects.requireNonNull(requestRegionHandler, "requestRegionHandler");
        saveComplete = Objects.requireNonNull(saveCompleteHandler, "saveCompleteHandler");
        learnRegion = Objects.requireNonNull(learnRegionHandler, "learnRegionHandler");
        learnComplete = Objects.requireNonNull(learnCompleteHandler, "learnCompleteHandler");
    }

    public static void installWorldIdentity(Consumer<WorldIdentityPayload> handler) {
        worldIdentity = Objects.requireNonNull(handler, "worldIdentityHandler");
    }

    public static void handleWorldIdentity(WorldIdentityPayload payload) {
        worldIdentity.accept(payload);
    }

    public static void handleSyncConfig(SyncConfigPayload payload) {
        syncConfig.accept(payload);
    }

    public static void handleRequestRegion(RequestRegionFilePayload payload) {
        requestRegion.accept(payload);
    }

    public static void handleSaveComplete(SaveBookCompletePayload payload) {
        saveComplete.accept(payload);
    }

    public static void handleLearnRegion(SendLearnRegionPayload payload) {
        learnRegion.accept(payload);
    }

    public static void handleLearnComplete(LearnBookCompletePayload payload) {
        learnComplete.accept(payload);
    }
}
*/
//?}
