package com.velorise.simplemap.network.payload;
//? if >=1.21.1 {

import com.velorise.simplemap.SimpleMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record RequestRegionFilePayload(String bookId, String regionName, int currentIdx, int totalCount, boolean mainHand) implements CustomPacketPayload {
    public static final Type<RequestRegionFilePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(SimpleMap.MODID, "request_region_file"));

    public static final StreamCodec<FriendlyByteBuf, RequestRegionFilePayload> STREAM_CODEC = StreamCodec.of(
            (buf, val) -> {
                buf.writeUtf(val.bookId, 36);
                buf.writeUtf(val.regionName, 48);
                buf.writeInt(val.currentIdx);
                buf.writeInt(val.totalCount);
                buf.writeBoolean(val.mainHand);
            },
            buf -> new RequestRegionFilePayload(
                    buf.readUtf(36),
                    buf.readUtf(48),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readBoolean()
            )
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

public record RequestRegionFilePayload(String bookId, String regionName, int currentIdx, int totalCount, boolean mainHand)
        implements SimpleMapPayload {
    public static final ResourceLocation ID = new ResourceLocation(SimpleMap.MODID, "request_region_file");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(bookId, 36);
        buf.writeUtf(regionName, 48);
        buf.writeInt(currentIdx);
        buf.writeInt(totalCount);
        buf.writeBoolean(mainHand);
    }

    public static RequestRegionFilePayload read(FriendlyByteBuf buf) {
        return new RequestRegionFilePayload(
                buf.readUtf(36),
                buf.readUtf(48),
                buf.readInt(),
                buf.readInt(),
                buf.readBoolean()
        );
    }
}
*///?}
