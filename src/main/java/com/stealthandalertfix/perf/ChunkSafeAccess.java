package com.stealthandalertfix.perf;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.rev.stealthandalert.util.ModTags;

import javax.annotation.Nullable;

/**
 * Non-blocking chunk lookup and zero-allocation spatial query helpers.
 * Guarantees Stealth and Alert never forces synchronous ServerChunkCache.getChunk()
 * main-thread stalls when players or rays touch unloaded chunk borders.
 */
public final class ChunkSafeAccess {
    @FunctionalInterface
    public interface ChunkCoordPredicate {
        boolean test(int chunkX, int chunkZ);
    }

    private ChunkSafeAccess() {
    }

    @Nullable
    public static LevelChunk getChunkIfLoaded(Level level, int chunkX, int chunkZ) {
        return level.getChunkSource().getChunkNow(chunkX, chunkZ);
    }

    public static boolean isBlockPosLoaded(Level level, BlockPos pos) {
        return getChunkIfLoaded(level, pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    @Nullable
    public static BlockState getBlockStateIfLoaded(Level level, BlockPos pos) {
        LevelChunk chunk = getChunkIfLoaded(level, pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null ? chunk.getBlockState(pos) : null;
    }

    public static boolean isTallGrassColumn(Level level, BlockPos.MutableBlockPos mutable, int x, int y, int z) {
        LevelChunk chunk = getChunkIfLoaded(level, x >> 4, z >> 4);
        if (chunk == null) {
            return false;
        }
        BlockState feet = chunk.getBlockState(mutable.set(x, y, z));
        if (!feet.is(ModTags.Blocks.CAN_COVER)) {
            return false;
        }
        BlockState head = chunk.getBlockState(mutable.set(x, y + 1, z));
        return head.is(ModTags.Blocks.CAN_COVER);
    }

    public static boolean isShortGrassColumn(Level level, BlockPos.MutableBlockPos mutable, int x, int y, int z) {
        LevelChunk chunk = getChunkIfLoaded(level, x >> 4, z >> 4);
        if (chunk == null) {
            return false;
        }
        return isShortGrassState(chunk.getBlockState(mutable.set(x, y, z)));
    }

    public static boolean isShortGrassState(BlockState state) {
        return state.is(Blocks.SHORT_GRASS) || state.is(Blocks.FERN) || state.is(BlockTags.SMALL_FLOWERS);
    }

    public static boolean isLeavesState(BlockState state) {
        return state.is(BlockTags.LEAVES);
    }

    /**
     * Checks whether (centerX, centerY, centerZ) participates in any 2x2 tall-grass cover patch
     * without allocating BlockPos arrays or loading neighbor chunks.
     * Caller must already have verified the center column itself is tall-grass cover.
     */
    public static boolean isInLargeTallGrassPatchAroundLoadedCenter(
            Level level, BlockPos.MutableBlockPos mutable, int x, int y, int z
    ) {
        boolean n = isTallGrassColumn(level, mutable, x, y, z - 1);
        boolean w = false;
        boolean e = false;
        boolean wChecked = false;
        boolean eChecked = false;

        if (n) {
            w = isTallGrassColumn(level, mutable, x - 1, y, z);
            wChecked = true;
            if (w && isTallGrassColumn(level, mutable, x - 1, y, z - 1)) {
                return true;
            }
            e = isTallGrassColumn(level, mutable, x + 1, y, z);
            eChecked = true;
            if (e && isTallGrassColumn(level, mutable, x + 1, y, z - 1)) {
                return true;
            }
        }

        boolean s = isTallGrassColumn(level, mutable, x, y, z + 1);
        if (s) {
            if (!wChecked) {
                w = isTallGrassColumn(level, mutable, x - 1, y, z);
            }
            if (w && isTallGrassColumn(level, mutable, x - 1, y, z + 1)) {
                return true;
            }
            if (!eChecked) {
                e = isTallGrassColumn(level, mutable, x + 1, y, z);
            }
            if (e && isTallGrassColumn(level, mutable, x + 1, y, z + 1)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Checks whether (centerX, centerY, centerZ) participates in any 2x2 short-grass patch
     * without allocating BlockPos arrays or loading neighbor chunks.
     * Caller must already have verified the center feet block itself is short-grass cover.
     */
    public static boolean isInLargeShortGrassPatchAroundLoadedCenter(
            Level level, BlockPos.MutableBlockPos mutable, int x, int y, int z
    ) {
        boolean n = isShortGrassColumn(level, mutable, x, y, z - 1);
        boolean w = false;
        boolean e = false;
        boolean wChecked = false;
        boolean eChecked = false;

        if (n) {
            w = isShortGrassColumn(level, mutable, x - 1, y, z);
            wChecked = true;
            if (w && isShortGrassColumn(level, mutable, x - 1, y, z - 1)) {
                return true;
            }
            e = isShortGrassColumn(level, mutable, x + 1, y, z);
            eChecked = true;
            if (e && isShortGrassColumn(level, mutable, x + 1, y, z - 1)) {
                return true;
            }
        }

        boolean s = isShortGrassColumn(level, mutable, x, y, z + 1);
        if (s) {
            if (!wChecked) {
                w = isShortGrassColumn(level, mutable, x - 1, y, z);
            }
            if (w && isShortGrassColumn(level, mutable, x - 1, y, z + 1)) {
                return true;
            }
            if (!eChecked) {
                e = isShortGrassColumn(level, mutable, x + 1, y, z);
            }
            if (e && isShortGrassColumn(level, mutable, x + 1, y, z + 1)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Checks whether (feet, head) is fully hidden by a 2x2 tall-grass patch,
     * crawling 2x2 short-grass patch, or leaves — never loading unloaded chunks.
     */
    public static boolean isFullyHiddenSafe(
            Level level,
            BlockPos.MutableBlockPos mutable,
            int x,
            int y,
            int z,
            boolean crawling,
            @Nullable BlockState centerFeet,
            @Nullable BlockState centerHead
    ) {
        if (centerFeet == null || centerHead == null) {
            return false;
        }
        if (centerFeet.is(ModTags.Blocks.CAN_COVER) && centerHead.is(ModTags.Blocks.CAN_COVER)) {
            if (isInLargeTallGrassPatchAroundLoadedCenter(level, mutable, x, y, z)) {
                return true;
            }
        }
        if (crawling && isShortGrassState(centerFeet)) {
            if (isInLargeShortGrassPatchAroundLoadedCenter(level, mutable, x, y, z)) {
                return true;
            }
        }
        return isLeavesState(centerFeet) && isLeavesState(centerHead);
    }

    /**
     * Returns true iff every chunk intersected by the horizontal projection of [start, end]
     * is currently loaded in the level's chunk cache.
     */
    public static boolean areLineChunksLoaded(Level level, double startX, double startZ, double endX, double endZ) {
        return visitChunksAlongSegment(startX, startZ, endX, endZ, (cx, cz) -> getChunkIfLoaded(level, cx, cz) != null);
    }

    /**
     * 2D Amanatides-Woo DDA over 16x16 chunk cells covering the segment (startX, startZ) -> (endX, endZ).
     * Stops immediately and returns false when predicate returns false.
     * On near-exact chunk corner crossings, probes both orthogonal neighbor chunks so Level.clip
     * rounding cannot slip into an unchecked unloaded chunk.
     */
    public static boolean visitChunksAlongSegment(
            double startX, double startZ, double endX, double endZ, ChunkCoordPredicate predicate
    ) {
        int cx = Mth.floor(startX) >> 4;
        int cz = Mth.floor(startZ) >> 4;
        int endCx = Mth.floor(endX) >> 4;
        int endCz = Mth.floor(endZ) >> 4;

        if (!predicate.test(cx, cz)) {
            return false;
        }
        if (cx == endCx && cz == endCz) {
            return true;
        }

        double dx = endX - startX;
        double dz = endZ - startZ;
        int stepX = dx > 0.0D ? 1 : (dx < 0.0D ? -1 : 0);
        int stepZ = dz > 0.0D ? 1 : (dz < 0.0D ? -1 : 0);

        double tDeltaX = stepX != 0 ? 16.0D / Math.abs(dx) : Double.POSITIVE_INFINITY;
        double tDeltaZ = stepZ != 0 ? 16.0D / Math.abs(dz) : Double.POSITIVE_INFINITY;

        double nextBoundaryX = stepX > 0 ? (cx + 1) * 16.0D : cx * 16.0D;
        double nextBoundaryZ = stepZ > 0 ? (cz + 1) * 16.0D : cz * 16.0D;

        double tMaxX = stepX != 0 ? (nextBoundaryX - startX) / dx : Double.POSITIVE_INFINITY;
        double tMaxZ = stepZ != 0 ? (nextBoundaryZ - startZ) / dz : Double.POSITIVE_INFINITY;

        int maxSteps = Math.abs(endCx - cx) + Math.abs(endCz - cz) + 4;
        for (int i = 0; i < maxSteps && (cx != endCx || cz != endCz); i++) {
            double diff = tMaxX - tMaxZ;
            if (Math.abs(diff) <= 1.0E-9D && stepX != 0 && stepZ != 0) {
                if (!predicate.test(cx + stepX, cz) || !predicate.test(cx, cz + stepZ)) {
                    return false;
                }
                cx += stepX;
                cz += stepZ;
                tMaxX += tDeltaX;
                tMaxZ += tDeltaZ;
            } else if (tMaxX < tMaxZ) {
                cx += stepX;
                tMaxX += tDeltaX;
            } else {
                cz += stepZ;
                tMaxZ += tDeltaZ;
            }
            if (!predicate.test(cx, cz)) {
                return false;
            }
        }

        if (cx != endCx || cz != endCz) {
            return predicate.test(endCx, endCz);
        }
        return true;
    }
}
