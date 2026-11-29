package com.velorise.simplemap.client.cave;

import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import java.util.OptionalDouble;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

public final class CaveAtlasTexture extends AbstractTexture {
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
        this.texture = RenderSystem.getDevice().createTexture(
                () -> "SimpleMap Atlas " + size,
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                TextureFormat.RGBA8,
                size, size, 1, 1);
        this.textureView = RenderSystem.getDevice().createTextureView(this.texture);
        this.sampler = getOrCreateSharedSampler(linearMinification);
        // Blaze3D GpuSampler handles min/mag filtering and edge clamping cleanly
        // across both direct GlTexture and wrapped ValidationGpuTexture backends.
        if (storageAllocatedCallback != null) storageAllocatedCallback.run();
    }

    private int cachedGlId = -1;

    private static int resolveGlId(GpuTexture tex) {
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
    }

    public int getId() {
        if (cachedGlId >= 0) return cachedGlId;
        int id = resolveGlId(this.texture);
        cachedGlId = id;
        return id;
    }
}
