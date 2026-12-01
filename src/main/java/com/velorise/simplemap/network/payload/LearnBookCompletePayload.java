package com.velorise.simplemap.network.payload;
//? if >=1.21.1 {

import com.velorise.simplemap.SimpleMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record LearnBookCompletePayload(String bookId) implements CustomPacketPayload {
    public static final Type<LearnBookCompletePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(SimpleMap.MODID, "learn_book_complete"));

    public static final StreamCodec<FriendlyByteBuf, LearnBookCompletePayload> STREAM_CODEC = StreamCodec.of(
            (buf, val) -> buf.writeUtf(val.bookId, 36),
            buf -> new LearnBookCompletePayload(buf.readUtf(36))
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

public record LearnBookCompletePayload(String bookId) implements SimpleMapPayload {
    public static final ResourceLocation ID = new ResourceLocation(SimpleMap.MODID, "learn_book_complete");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(bookId, 36);
    }

    public static LearnBookCompletePayload read(FriendlyByteBuf buf) {
        return new LearnBookCompletePayload(buf.readUtf(36));
    }
}
*///?}
