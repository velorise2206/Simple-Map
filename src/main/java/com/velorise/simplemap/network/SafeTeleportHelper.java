package com.velorise.simplemap.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;

/**
 * Shared server-side safe teleport handler used by all loaders.
 * Verifies operator permission, loads the target chunk, spirals r=0..8 for a
 * safe 2-block-tall standing spot (avoiding lava, fire, magma, cactus, void),
 * resets fall distance/velocity, and performs a single authoritative teleport.
 */
public final class SafeTeleportHelper {
    private static final int MAX_COORD = 30_000_000;
    private static final int SEARCH_RADIUS = 8;

    private SafeTeleportHelper() {
    }

    public static boolean hasTeleportPermission(ServerPlayer player) {
        if (player == null) return false;
        //? if >=1.21.11 {
        return player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
        //?} else {
        /*return player.hasPermissions(2);*/
        //?}
    }

    public static void handleSafeTeleport(ServerPlayer player, String dimensionStr, int rawX, int rawZ) {
        if (player == null) return;
        if (!hasTeleportPermission(player)) {
            sendPlayerMessage(player, Component.translatable("gui.simplemap.msg.teleport_permission"));
            return;
        }
        //? if >=1.21.11 {
        MinecraftServer server = player.level().getServer();
        //?} else {
        /*MinecraftServer server = player.getServer();*/
        //?}
        if (server == null) return;

        int x = Math.max(-MAX_COORD, Math.min(MAX_COORD, rawX));
        int z = Math.max(-MAX_COORD, Math.min(MAX_COORD, rawZ));

        ServerLevel targetLevel = resolveLevel(server, player, dimensionStr);
        if (targetLevel == null) {
            sendPlayerMessage(player, Component.translatable("gui.simplemap.msg.invalid_dimension",
                    dimensionStr == null ? "" : dimensionStr));
            return;
        }

        // Force-load target chunk before scanning blocks
        targetLevel.getChunk(x >> 4, z >> 4);

        int[] safe = findSafeLocation(targetLevel, x, z);
        if (safe == null) {
            sendPlayerMessage(player, Component.translatable("gui.simplemap.msg.safe_teleport_failed", x, z));
            return;
        }

        player.resetFallDistance();
        player.setDeltaMovement(Vec3.ZERO);
        //? if >=1.21.11 {
        player.teleportTo(targetLevel, safe[0] + 0.5, safe[1], safe[2] + 0.5,
                java.util.Set.of(), player.getYRot(), player.getXRot(), false);
        //?} else {
        /*player.teleportTo(targetLevel, safe[0] + 0.5, safe[1], safe[2] + 0.5,
                player.getYRot(), player.getXRot());*/
        //?}
    }

    private static void sendPlayerMessage(ServerPlayer player, Component message) {
        //? if >=26.1 {
        player.sendSystemMessage(message);
        //?} else {
        /*player.displayClientMessage(message, false);*/
        //?}
    }

    private static ServerLevel resolveLevel(MinecraftServer server, ServerPlayer player, String dimensionStr) {
        if (dimensionStr == null || dimensionStr.isBlank()) {
            //? if >=1.21.11 {
            return player.level();
            //?} else {
            /*return player.serverLevel();*/
            //?}
        }
        String normalized = dimensionStr.trim();
        for (ServerLevel level : server.getAllLevels()) {
            //? if >=1.21.11 {
            String id = level.dimension().identifier().toString();
            //?} else {
            /*String id = level.dimension().location().toString();*/
            //?}
            if (id.equals(normalized)) {
                return level;
            }
        }
        return null;
    }

    private static int[] findSafeLocation(ServerLevel level, int centerX, int centerZ) {
        boolean hasCeiling = level.dimensionType().hasCeiling();
        int minY = level.getMinY();
        int maxY = minY + level.getHeight() - 2;
        int startY = hasCeiling ? Math.min(124, maxY) : maxY;
        int endY = hasCeiling ? Math.max(32, minY + 1) : minY + 1;

        int[] waterFallback = null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int r = 0; r <= SEARCH_RADIUS; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = centerX + dx;
                    int z = centerZ + dz;
                    // Load neighbor chunks only when within spiral radius
                    level.getChunk(x >> 4, z >> 4);

                    int foundY = scanColumnForSafeGround(level, pos, x, z, startY, endY);
                    if (foundY != Integer.MIN_VALUE) {
                        return new int[] { x, foundY, z };
                    }
                    if (waterFallback == null) {
                        int waterY = scanColumnForWaterSurface(level, pos, x, z, startY, endY);
                        if (waterY != Integer.MIN_VALUE) {
                            waterFallback = new int[] { x, waterY + 1, z };
                        }
                    }
                }
            }
        }
        if (waterFallback != null) {
            return waterFallback;
        }
        // Last resort fallback for empty End void or solid columns
        int defaultY = hasCeiling ? 65
                : (level.dimension() == net.minecraft.world.level.Level.END ? 80 : 100);
        return new int[] { centerX, defaultY, centerZ };
    }

    private static int scanColumnForSafeGround(ServerLevel level, BlockPos.MutableBlockPos pos,
            int x, int z, int startY, int endY) {
        for (int y = startY; y >= endY; y--) {
            pos.set(x, y - 1, z);
            BlockState below = level.getBlockState(pos);
            if (!isSafeFloor(below, level, pos)) continue;

            pos.set(x, y, z);
            BlockState feet = level.getBlockState(pos);
            if (!isSafePassable(feet, level, pos)) continue;

            pos.set(x, y + 1, z);
            BlockState head = level.getBlockState(pos);
            if (!isSafePassable(head, level, pos)) continue;

            return y;
        }
        return Integer.MIN_VALUE;
    }

    private static int scanColumnForWaterSurface(ServerLevel level, BlockPos.MutableBlockPos pos,
            int x, int z, int startY, int endY) {
        for (int y = startY; y >= endY; y--) {
            pos.set(x, y, z);
            BlockState state = level.getBlockState(pos);
            if (state.getFluidState().is(Fluids.WATER)) {
                pos.set(x, y + 1, z);
                BlockState above1 = level.getBlockState(pos);
                pos.set(x, y + 2, z);
                BlockState above2 = level.getBlockState(pos);
                if (isSafePassable(above1, level, pos.set(x, y + 1, z))
                        && isSafePassable(above2, level, pos.set(x, y + 2, z))) {
                    return y;
                }
                return Integer.MIN_VALUE;
            }
            if (!state.isAir() && !state.getFluidState().isEmpty()) {
                return Integer.MIN_VALUE;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static boolean isSafeFloor(BlockState state, ServerLevel level, BlockPos pos) {
        if (state.isAir() || !state.getFluidState().isEmpty()) return false;
        if (isHazard(state)) return false;
        return !state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean isSafePassable(BlockState state, ServerLevel level, BlockPos pos) {
        if (!state.getFluidState().isEmpty()) return false;
        if (isHazard(state)) return false;
        return state.isAir() || state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean isHazard(BlockState state) {
        return state.is(Blocks.LAVA)
                || state.is(Blocks.FIRE)
                || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.POWDER_SNOW)
                || state.getFluidState().is(net.minecraft.tags.FluidTags.LAVA);
    }
}
