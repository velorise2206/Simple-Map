package com.velorise.simplemap.compat;
//? if >=1.21.11 {

import net.minecraft.client.Minecraft;
//? if >=26.1 {
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
//?} else {
//import net.minecraft.client.renderer.block.model.BakedQuad;
//import net.minecraft.client.renderer.block.model.BlockModelPart;
//import net.minecraft.client.renderer.block.model.BlockStateModel;
//?}
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

//*
// * Minecraft 26.1 BlockStateModel implementation of {@link BlockSpriteSampler}.
public final class LegacyBakedModelSpriteSampler implements BlockSpriteSampler {
    private static final Direction[] QUAD_DIRECTIONS = {
            Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST
    };

    @Override
    public SpriteInfo samplePrimarySprite(BlockState state) {
        if (state == null) return null;
        Minecraft minecraft = Minecraft.getInstance();
        //? if >=26.1 {
        if (minecraft == null || minecraft.getModelManager() == null) return null;

        BlockStateModel model = minecraft.getModelManager().getBlockStateModelSet().get(state);
        if (model == null) return null;

        RandomSource random = RandomSource.create(42L);
        List<BlockStateModelPart> parts = new ArrayList<>();
        try {
            model.collectParts(random, parts);
        } catch (Throwable ignored) {
        }
        //?} else {
        //if (minecraft == null || minecraft.getBlockRenderer() == null) return null;
//
//        BlockStateModel model = minecraft.getBlockRenderer().getBlockModel(state);
//        if (model == null) return null;
//
//        RandomSource random = RandomSource.create(42L);
//        List<BlockModelPart> parts = new ArrayList<>();
//        try {
//            model.collectParts(random, parts);
//        } catch (Throwable ignored) {
//        }
//?}

        boolean upOrNullTinted = false;
        boolean anyQuadTinted = false;
        boolean hasUpQuads = false;
        TextureAtlasSprite upTintedSprite = null;
        TextureAtlasSprite upSprite = null;
        TextureAtlasSprite nullTintedSprite = null;
        TextureAtlasSprite nullSprite = null;
        TextureAtlasSprite sideTintedSprite = null;
        TextureAtlasSprite sideSprite = null;

        //? if >=26.1 {
        for (BlockStateModelPart part : parts) {
            if (part == null) continue;
            List<BakedQuad> upQuads = part.getQuads(Direction.UP);
            if (upQuads != null && !upQuads.isEmpty()) {
                hasUpQuads = true;
                for (BakedQuad quad : upQuads) {
                    if (quad == null) continue;
                    TextureAtlasSprite sprite = quad.materialInfo().sprite();
                    if (upSprite == null && isUsableSprite(sprite)) upSprite = sprite;
                    if (quad.materialInfo().tintIndex() != -1) {
                        upOrNullTinted = true;
                        anyQuadTinted = true;
                        if (upTintedSprite == null && isUsableSprite(sprite)) upTintedSprite = sprite;
                    }
                }
            }
            List<BakedQuad> generalQuads = part.getQuads(null);
            if (generalQuads != null) {
                for (BakedQuad quad : generalQuads) {
                    if (quad == null) continue;
                    TextureAtlasSprite sprite = quad.materialInfo().sprite();
                    if (nullSprite == null && isUsableSprite(sprite)) nullSprite = sprite;
                    if (quad.materialInfo().tintIndex() != -1) {
                        upOrNullTinted = true;
                        anyQuadTinted = true;
                        if (nullTintedSprite == null && isUsableSprite(sprite)) nullTintedSprite = sprite;
                    }
                }
            }
            for (int i = 1; i < QUAD_DIRECTIONS.length; i++) {
                List<BakedQuad> dirQuads = part.getQuads(QUAD_DIRECTIONS[i]);
                if (dirQuads == null) continue;
                for (BakedQuad quad : dirQuads) {
                    if (quad == null) continue;
                    TextureAtlasSprite sprite = quad.materialInfo().sprite();
                    if (sideSprite == null && isUsableSprite(sprite)) sideSprite = sprite;
                    if (quad.materialInfo().tintIndex() != -1) {
                        anyQuadTinted = true;
                        if (sideTintedSprite == null && isUsableSprite(sprite)) sideTintedSprite = sprite;
                    }
                }
            }
        }
        //?} else {
        //for (BlockModelPart part : parts) {
//            if (part == null) continue;
//            List<BakedQuad> upQuads = part.getQuads(Direction.UP);
//            if (upQuads != null && !upQuads.isEmpty()) {
//                hasUpQuads = true;
//                for (BakedQuad quad : upQuads) {
//                    if (quad == null) continue;
//                    TextureAtlasSprite sprite = quad.sprite();
//                    if (upSprite == null && isUsableSprite(sprite)) upSprite = sprite;
//                    if (quad.isTinted()) {
//                        upOrNullTinted = true;
//                        anyQuadTinted = true;
//                        if (upTintedSprite == null && isUsableSprite(sprite)) upTintedSprite = sprite;
//                    }
//                }
//            }
//            List<BakedQuad> generalQuads = part.getQuads(null);
//            if (generalQuads != null) {
//                for (BakedQuad quad : generalQuads) {
//                    if (quad == null) continue;
//                    TextureAtlasSprite sprite = quad.sprite();
//                    if (nullSprite == null && isUsableSprite(sprite)) nullSprite = sprite;
//                    if (quad.isTinted()) {
//                        upOrNullTinted = true;
//                        anyQuadTinted = true;
//                        if (nullTintedSprite == null && isUsableSprite(sprite)) nullTintedSprite = sprite;
//                    }
//                }
//            }
//            for (int i = 1; i < QUAD_DIRECTIONS.length; i++) {
//                List<BakedQuad> dirQuads = part.getQuads(QUAD_DIRECTIONS[i]);
//                if (dirQuads == null) continue;
//                for (BakedQuad quad : dirQuads) {
//                    if (quad == null) continue;
//                    TextureAtlasSprite sprite = quad.sprite();
//                    if (sideSprite == null && isUsableSprite(sprite)) sideSprite = sprite;
//                    if (quad.isTinted()) {
//                        anyQuadTinted = true;
//                        if (sideTintedSprite == null && isUsableSprite(sprite)) sideTintedSprite = sprite;
//                    }
//                }
//            }
//        }
//?}

        TextureAtlasSprite chosen = upTintedSprite != null ? upTintedSprite
                : (upSprite != null ? upSprite
                : (nullTintedSprite != null ? nullTintedSprite
                : (nullSprite != null ? nullSprite
                : (sideTintedSprite != null ? sideTintedSprite : sideSprite))));
        if (!isUsableSprite(chosen)) {
            try {
                //? if >=26.1 {
                TextureAtlasSprite particle = model.particleMaterial().sprite();
                //?} else {
                //TextureAtlasSprite particle = model.particleIcon();
//?}
                if (isUsableSprite(particle)) chosen = particle;
            } catch (Throwable ignored) {
            }
        }
        if (!isUsableSprite(chosen)) return null;

        Identifier spriteName = chosen.contents().name();
        boolean usesTint = hasUpQuads ? upOrNullTinted : anyQuadTinted;
        return new SpriteInfo(spriteName.getNamespace(), spriteName.getPath(), usesTint);
    }

    private static boolean isUsableSprite(TextureAtlasSprite sprite) {
        if (sprite == null || sprite.contents() == null || sprite.contents().name() == null) return false;
        String path = sprite.contents().name().getPath();
        return path != null && !path.isEmpty() && !path.contains("missingno");
    }
}

//?} else {
/*

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

///
// * Minecraft 1.21.1 BakedModel implementation of {@link BlockSpriteSampler}.
public final class LegacyBakedModelSpriteSampler implements BlockSpriteSampler {
    private static final Direction[] QUAD_DIRECTIONS = {
            Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST
    };

    @Override
    public SpriteInfo samplePrimarySprite(BlockState state) {
        if (state == null) return null;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getBlockRenderer() == null) return null;

        BakedModel bakedModel = minecraft.getBlockRenderer().getBlockModel(state);
        if (bakedModel == null) return null;

        RandomSource random = RandomSource.create(42L);
        boolean upOrNullTinted = false;
        boolean anyQuadTinted = false;
        boolean hasUpQuads = false;
        TextureAtlasSprite upTintedSprite = null;
        TextureAtlasSprite upSprite = null;
        TextureAtlasSprite nullTintedSprite = null;
        TextureAtlasSprite nullSprite = null;
        TextureAtlasSprite sideTintedSprite = null;
        TextureAtlasSprite sideSprite = null;

        try {
            List<BakedQuad> upQuads = bakedModel.getQuads(state, Direction.UP, random);
            if (upQuads != null && !upQuads.isEmpty()) {
                hasUpQuads = true;
                for (BakedQuad quad : upQuads) {
                    if (quad == null) continue;
                    TextureAtlasSprite sprite = quad.getSprite();
                    if (upSprite == null && isUsableSprite(sprite)) {
                        upSprite = sprite;
                    }
                    if (quad.isTinted()) {
                        upOrNullTinted = true;
                        anyQuadTinted = true;
                        if (upTintedSprite == null && isUsableSprite(sprite)) {
                            upTintedSprite = sprite;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        try {
            random.setSeed(42L);
            List<BakedQuad> generalQuads = bakedModel.getQuads(state, null, random);
            if (generalQuads != null && !generalQuads.isEmpty()) {
                for (BakedQuad quad : generalQuads) {
                    if (quad == null) continue;
                    TextureAtlasSprite sprite = quad.getSprite();
                    if (nullSprite == null && isUsableSprite(sprite)) {
                        nullSprite = sprite;
                    }
                    if (quad.isTinted()) {
                        upOrNullTinted = true;
                        anyQuadTinted = true;
                        if (nullTintedSprite == null && isUsableSprite(sprite)) {
                            nullTintedSprite = sprite;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        for (int i = 1; i < QUAD_DIRECTIONS.length; i++) {
            Direction dir = QUAD_DIRECTIONS[i];
            try {
                random.setSeed(42L);
                List<BakedQuad> dirQuads = bakedModel.getQuads(state, dir, random);
                if (dirQuads == null) continue;
                for (BakedQuad quad : dirQuads) {
                    if (quad == null) continue;
                    TextureAtlasSprite sprite = quad.getSprite();
                    if (sideSprite == null && isUsableSprite(sprite)) {
                        sideSprite = sprite;
                    }
                    if (quad.isTinted()) {
                        anyQuadTinted = true;
                        if (sideTintedSprite == null && isUsableSprite(sprite)) {
                            sideTintedSprite = sprite;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        TextureAtlasSprite chosen = upTintedSprite != null ? upTintedSprite
                : (upSprite != null ? upSprite
                : (nullTintedSprite != null ? nullTintedSprite
                : (nullSprite != null ? nullSprite
                : (sideTintedSprite != null ? sideTintedSprite : sideSprite))));
        if (!isUsableSprite(chosen)) {
            try {
                TextureAtlasSprite particle = bakedModel.getParticleIcon();
                if (isUsableSprite(particle)) {
                    chosen = particle;
                }
            } catch (Throwable ignored) {
            }
        }
        if (!isUsableSprite(chosen)) return null;

        ResourceLocation spriteName = chosen.contents().name();
        boolean usesTint = hasUpQuads ? upOrNullTinted : anyQuadTinted;
        return new SpriteInfo(spriteName.getNamespace(), spriteName.getPath(), usesTint);
    }

    private static boolean isUsableSprite(TextureAtlasSprite sprite) {
        if (sprite == null || sprite.contents() == null || sprite.contents().name() == null) {
            return false;
        }
        String path = sprite.contents().name().getPath();
        return path != null && !path.isEmpty() && !path.contains("missingno");
    }
}

*/
//?}
