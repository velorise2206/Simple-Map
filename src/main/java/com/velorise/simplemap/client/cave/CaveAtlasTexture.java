package com.velorise.simplemap.client.cave;
//? if >=1.21.11 {

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import java.util.OptionalDouble;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
//? if >=26.2 {
import com.mojang.renderpearl.api.GpuFormat;
//?} else {
//import com.mojang.blaze3d.textures.TextureFormat;
//?}
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
//? if >=26.4 {
/*import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureHandle;
*///?} else {
import com.mojang.renderpearl.backend.opengl.GlTexture;
import net.minecraft.client.renderer.texture.AbstractTexture;
//?}

//? if >=26.4 {
/*public final class CaveAtlasTexture implements TextureHandle, AutoCloseable {
    private GpuTexture texture;
    private GpuTextureView textureView;
    private GpuSampler sampler;

    @Override
    public GpuTextureView textureView() {
        return this.textureView;
    }

    @Override
    public GpuSampler sampler() {
        return this.sampler;
    }

    public GpuTexture getTexture() {
        return this.texture;
    }

    @Override
    public void close() {
        if (this.textureView != null) {
            this.textureView.close();
            this.textureView = null;
        }
        if (this.texture != null) {
            this.texture.close();
            this.texture = null;
        }
    }
*///?} else {
public final class CaveAtlasTexture extends AbstractTexture {
//?}
    private static GpuSampler sharedLinearMinNearestMagSampler;
    private static GpuSampler sharedNearestSampler;

    private static GpuSampler getOrCreateSharedSampler(boolean linearMin) {
        if (linearMin) {
            if (sharedLinearMinNearestMagSampler == null) {
                sharedLinearMinNearestMagSampler = RenderSystem.getDevice().createSampler(
                        AddressMode.CLAMP_TO_EDGE,
                        AddressMode.CLAMP_TO_EDGE,
                        FilterMode.LINEAR,
                        FilterMode.NEAREST,
                        1,
                        OptionalDouble.empty());
            }
            return sharedLinearMinNearestMagSampler;
        }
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
    private final int size;
    private final boolean linearMinification;
    private final Runnable storageAllocatedCallback;

    public CaveAtlasTexture(int size, Runnable storageAllocatedCallback) {
        this(size, false, storageAllocatedCallback);
    }

    public CaveAtlasTexture(int size, boolean linearMinification,
            Runnable storageAllocatedCallback) {
        if (size <= 0) throw new IllegalArgumentException("Atlas size must be positive");
        this.size = size;
        this.linearMinification = linearMinification;
        this.storageAllocatedCallback = storageAllocatedCallback;
    }

    public void allocateStorage() {
        RenderSystem.assertOnRenderThread();
        if (this.textureView != null) {
            this.textureView.close();
            this.textureView = null;
        }
        if (this.texture != null) {
            this.texture.close();
            this.texture = null;
        }
        this.cachedGlId = -1;
        //? if >=26.2 {
        this.texture = RenderSystem.getDevice().createTexture(
                "SimpleMap Atlas " + size,
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM,
                size, size, 1, 1);
        //?} else {
        //this.texture = RenderSystem.getDevice().createTexture(
//                () -> "SimpleMap Atlas " + size,
//                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
//                TextureFormat.RGBA8,
//                size, size, 1, 1);
//?}
        this.textureView = RenderSystem.getDevice().createTextureView(this.texture);
        this.sampler = getOrCreateSharedSampler(linearMinification);
        // Blaze3D GpuSampler handles min/mag filtering and edge clamping cleanly
        // across both direct GlTexture and wrapped ValidationGpuTexture backends.
        if (storageAllocatedCallback != null) storageAllocatedCallback.run();
    }

    private int cachedGlId = -1;

    public static void register(TextureManager manager, Identifier id, CaveAtlasTexture tex) {
        //? if >=26.4 {
        /*manager.registerProvider(id, new ExternalTextureProvider(tex, (loc, path) -> {}));
        *///?} else {
        manager.register(id, tex);
        //?}
    }

    private static int resolveGlId(GpuTexture tex) {
        //? if >=26.4 {
        /*return 0;
        *///?} else {
        GpuTexture current = tex;
        for (int depth = 0; depth < 6 && current != null; depth++) {
            if (current instanceof GlTexture glTexture) {
                return glTexture.glId();
            }
            GpuTexture next = null;
            for (String methodName : new String[] { "getRealTexture", "realTexture", "delegate", "unwrap" }) {
                try {
                    java.lang.reflect.Method m = current.getClass().getMethod(methodName);
                    if (m.getParameterCount() == 0 && GpuTexture.class.isAssignableFrom(m.getReturnType())) {
                        Object val = m.invoke(current);
                        if (val instanceof GpuTexture unwrapped && unwrapped != current) {
                            next = unwrapped;
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (next == null) {
                for (Class<?> cls = current.getClass(); cls != null && cls != Object.class && next == null; cls = cls.getSuperclass()) {
                    for (java.lang.reflect.Field f : cls.getDeclaredFields()) {
                        if (GpuTexture.class.isAssignableFrom(f.getType())) {
                            try {
                                f.setAccessible(true);
                                Object val = f.get(current);
                                if (val instanceof GpuTexture unwrapped && unwrapped != current) {
                                    next = unwrapped;
                                    break;
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }
            current = next;
        }
        return 0;
        //?}
    }

    public int getId() {
        if (cachedGlId >= 0) return cachedGlId;
        int id = resolveGlId(this.texture);
        cachedGlId = id;
        return id;
    }
}

//?} else {
/*

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.ByteBuffer;

///
// * GPU-only atlas texture that owns no atlas-sized NativeImage.
// *
// * Minecraft can call {@link #load(ResourceManager)} again during resource reloads;
// * reallocating the storage there keeps the atlas valid without retaining a second
// * CPU copy of every atlas level.
public final class CaveAtlasTexture extends AbstractTexture {
    private final int size;
    private final boolean linearMinification;
    private final Runnable storageAllocatedCallback;

    public CaveAtlasTexture(int size, Runnable storageAllocatedCallback) {
        this(size, false, storageAllocatedCallback);
    }

    public CaveAtlasTexture(int size, boolean linearMinification,
            Runnable storageAllocatedCallback) {
        if (size <= 0) throw new IllegalArgumentException("Atlas size must be positive");
        this.size = size;
        this.linearMinification = linearMinification;
        this.storageAllocatedCallback = storageAllocatedCallback;
    }

    @Override
    public void load(ResourceManager resourceManager) {
        if (RenderSystem.isOnRenderThreadOrInit()) allocateStorage();
        else RenderSystem.recordRenderCall(this::allocateStorage);
    }

    public void allocateStorage() {
        RenderSystem.assertOnRenderThreadOrInit();
        GlStateManager._bindTexture(getId());
        // Cave hierarchy levels are already prefiltered/downsampled, so their
        // callers keep nearest minification. Surface exact leaves deliberately opt
        // into linear minification (matching linear minification) because
        // fractional ~1.0x zoom otherwise aliases block/chunk cadence into water
        // stripes. Magnification remains pixel-exact NEAREST for every atlas.
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
                linearMinification ? GL11.GL_LINEAR : GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER,
                GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8,
                size, size, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                (ByteBuffer) null);
        if (storageAllocatedCallback != null) storageAllocatedCallback.run();
    }

    public static void register(TextureManager manager, ResourceLocation id, CaveAtlasTexture tex) {
        manager.register(id, tex);
    }
}

*/
//?}
