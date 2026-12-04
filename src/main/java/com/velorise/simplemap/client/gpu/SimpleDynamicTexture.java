package com.velorise.simplemap.client.gpu;
//? if >=26.4 {
/*
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.OptionalDouble;

// Mutable 2D dynamic texture wrapper for Minecraft 26.4+, where DynamicTexture
// and AbstractTexture were replaced by TextureHandle and ExternalTextureProvider.
public final class SimpleDynamicTexture implements TextureHandle, AutoCloseable {
    private static GpuSampler sharedNearestSampler;

    private final NativeImage pixels;
    private final int width;
    private final int height;
    private final GpuTexture texture;
    private final GpuTextureView textureView;
    private final GpuSampler sampler;
    private ByteBuffer staging;

    public SimpleDynamicTexture(String label, int width, int height, boolean useCalloc) {
        this.width = width;
        this.height = height;
        this.pixels = new NativeImage(width, height, useCalloc);
        this.texture = RenderSystem.getDevice().createTexture(
                label,
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM,
                width, height, 1, 1);
        this.textureView = RenderSystem.getDevice().createTextureView(this.texture);
        this.sampler = getOrCreateNearestSampler();
        this.staging = ByteBuffer.allocateDirect(width * height * Integer.BYTES)
                .order(ByteOrder.nativeOrder());
    }

    private static GpuSampler getOrCreateNearestSampler() {
        if (sharedNearestSampler == null) {
            sharedNearestSampler = RenderSystem.getDevice().createSampler(
                    AddressMode.CLAMP_TO_EDGE,
                    AddressMode.CLAMP_TO_EDGE,
                    FilterMode.NEAREST,
                    FilterMode.NEAREST,
                    1,
                    OptionalDouble.empty());
        }
        return sharedNearestSampler;
    }

    public NativeImage getPixels() {
        return pixels;
    }

    public void upload() {
        RenderSystem.assertOnRenderThread();
        if (pixels == null || texture == null || staging == null) return;
        staging.clear();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int argb = pixels.getPixel(x, y);
                int abgr = (argb & 0xFF00FF00) | ((argb & 0xFF) << 16) | ((argb >>> 16) & 0xFF);
                staging.putInt(abgr);
            }
        }
        staging.flip();
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(
                texture, staging, 0, 0, 0, 0, width, height);
    }

    @Override
    public GpuTextureView textureView() {
        return textureView;
    }

    @Override
    public GpuSampler sampler() {
        return sampler;
    }

    @Override
    public void close() {
        staging = null;
        if (textureView != null) textureView.close();
        if (texture != null) texture.close();
        if (pixels != null) pixels.close();
    }

    public static void register(TextureManager manager, Identifier id, TextureHandle handle) {
        manager.registerProvider(id, new ExternalTextureProvider(handle, (loc, path) -> {}));
    }

    public static void register(TextureManager manager, Identifier id, TextureResources resources) {
        manager.registerProvider(id, new ExternalTextureProvider(resources));
    }
}
*///?}

