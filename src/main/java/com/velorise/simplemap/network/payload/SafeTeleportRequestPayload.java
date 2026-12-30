package com.velorise.simplemap.network.payload;
//? if >=1.21.1 {

import com.velorise.simplemap.SimpleMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record SafeTeleportRequestPayload(String dimension, int x, int z) implements CustomPacketPayload {
    public static final Type<SafeTeleportRequestPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(SimpleMap.MODID, "safe_teleport_request"));

    public static final StreamCodec<FriendlyByteBuf, SafeTeleportRequestPayload> STREAM_CODEC = StreamCodec.of(
            (buf, val) -> {
                buf.writeUtf(val.dimension, 128);
                buf.writeInt(val.x);
                buf.writeInt(val.z);
            },
            buf -> new SafeTeleportRequestPayload(buf.readUtf(128), buf.readInt(), buf.readInt())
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

public record SafeTeleportRequestPayload(String dimension, int x, int z) implements SimpleMapPayload {
    public static final ResourceLocation ID = new ResourceLocation(SimpleMap.MODID, "safe_teleport_request");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(dimension, 128);
        buf.writeInt(x);
        buf.writeInt(z);
    }

    public static SafeTeleportRequestPayload read(FriendlyByteBuf buf) {
        return new SafeTeleportRequestPayload(buf.readUtf(128), buf.readInt(), buf.readInt());
    }
}
*///?}
