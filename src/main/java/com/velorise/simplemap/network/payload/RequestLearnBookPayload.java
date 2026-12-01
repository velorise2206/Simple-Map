package com.velorise.simplemap.network.payload;
//? if >=1.21.1 {

import com.velorise.simplemap.SimpleMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record RequestLearnBookPayload(String bookId) implements CustomPacketPayload {
    public static final Type<RequestLearnBookPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(SimpleMap.MODID, "request_learn_book"));

    public static final StreamCodec<FriendlyByteBuf, RequestLearnBookPayload> STREAM_CODEC = StreamCodec.of(
            (buf, val) -> buf.writeUtf(val.bookId, 36),
            buf -> new RequestLearnBookPayload(buf.readUtf(36))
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

public record RequestLearnBookPayload(String bookId) implements SimpleMapPayload {
    public static final ResourceLocation ID = new ResourceLocation(SimpleMap.MODID, "request_learn_book");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(bookId, 36);
    }

    public static RequestLearnBookPayload read(FriendlyByteBuf buf) {
        return new RequestLearnBookPayload(buf.readUtf(36));
    }
}
*///?}
