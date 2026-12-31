package com.velorise.simplemap.network.payload;
//? if >=1.21.1 {

import com.velorise.simplemap.SimpleMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record WorldIdentityPayload(String worldUuid) implements CustomPacketPayload {
    public static final Type<WorldIdentityPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(SimpleMap.MODID, "world_identity"));

    public static final StreamCodec<FriendlyByteBuf, WorldIdentityPayload> STREAM_CODEC = StreamCodec.of(
            (buf, val) -> buf.writeUtf(val.worldUuid() == null ? "" : val.worldUuid(), 64),
            buf -> new WorldIdentityPayload(buf.readUtf(64))
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
//?} else {
/*
import com.velorise.simplemap.SimpleMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

public record WorldIdentityPayload(String worldUuid) implements SimpleMapPayload {
    public static final ResourceLocation ID = new ResourceLocation(SimpleMap.MODID, "world_identity");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(worldUuid == null ? "" : worldUuid, 64);
    }

    public static WorldIdentityPayload read(FriendlyByteBuf buf) {
        return new WorldIdentityPayload(buf.readUtf(64));
    }
}
*///?}
