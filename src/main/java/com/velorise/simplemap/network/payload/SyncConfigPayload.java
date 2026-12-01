package com.velorise.simplemap.network.payload;
//? if >=1.21.1 {

import com.velorise.simplemap.SimpleMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record SyncConfigPayload(boolean requireMapBook, int caveMapMode) implements CustomPacketPayload {
    public static final Type<SyncConfigPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(SimpleMap.MODID, "sync_config"));

    public static final StreamCodec<FriendlyByteBuf, SyncConfigPayload> STREAM_CODEC = StreamCodec.of(
            (buf, val) -> {
                buf.writeBoolean(val.requireMapBook());
                buf.writeByte(val.caveMapMode());
            },
            buf -> new SyncConfigPayload(buf.readBoolean(), buf.readUnsignedByte())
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

public record SyncConfigPayload(boolean requireMapBook, int caveMapMode) implements SimpleMapPayload {
    public static final ResourceLocation ID = new ResourceLocation(SimpleMap.MODID, "sync_config");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeBoolean(requireMapBook);
        buf.writeByte(caveMapMode);
    }

    public static SyncConfigPayload read(FriendlyByteBuf buf) {
        return new SyncConfigPayload(buf.readBoolean(), buf.readUnsignedByte());
    }
}
*///?}
