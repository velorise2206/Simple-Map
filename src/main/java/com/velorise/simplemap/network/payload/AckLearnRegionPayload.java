package com.velorise.simplemap.network.payload;
//? if >=1.21.1 {

import com.velorise.simplemap.SimpleMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record AckLearnRegionPayload(String bookId, int nextIdx, boolean accepted) implements CustomPacketPayload {
    public static final Type<AckLearnRegionPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(SimpleMap.MODID, "ack_learn_region"));

    public static final StreamCodec<FriendlyByteBuf, AckLearnRegionPayload> STREAM_CODEC = StreamCodec.of(
            (buf, val) -> {
                buf.writeUtf(val.bookId, 36);
                buf.writeInt(val.nextIdx);
                buf.writeBoolean(val.accepted);
            },
            buf -> new AckLearnRegionPayload(buf.readUtf(36), buf.readInt(), buf.readBoolean())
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

public record AckLearnRegionPayload(String bookId, int nextIdx, boolean accepted) implements SimpleMapPayload {
    public static final ResourceLocation ID = new ResourceLocation(SimpleMap.MODID, "ack_learn_region");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(bookId, 36);
        buf.writeInt(nextIdx);
        buf.writeBoolean(accepted);
    }

    public static AckLearnRegionPayload read(FriendlyByteBuf buf) {
        return new AckLearnRegionPayload(buf.readUtf(36), buf.readInt(), buf.readBoolean());
    }
}
*///?}
