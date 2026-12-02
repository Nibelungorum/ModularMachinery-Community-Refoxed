package cn.howxu.mmcr.internal.tile;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Immutable controller position that reuses neighbors in the standard direct-signal query.
 *
 * @author howxu <dev@howxu.cn>
 */
final class DirectSignalPosition extends BlockPos {
    private static final Direction[] FACES = {Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
    private final BlockPos[] neighbors;
    private final boolean interior;

    DirectSignalPosition(BlockPos position) {
        super(position.getX(), position.getY(), position.getZ());
        int x = position.getX() & 15, z = position.getZ() & 15;
        interior = x != 0 && x != 15 && z != 0 && z != 15;
        Direction[] directions = Direction.values();
        neighbors = new BlockPos[directions.length];
        for (Direction direction : directions) {
            neighbors[direction.ordinal()] = super.relative(direction);
        }
    }

    boolean powered(ServerLevel level) {
        // Preserve world-specific signal queries and vanilla build-height/cross-chunk handling.
        if (level.getClass() != ServerLevel.class || !interior || level.isOutsideBuildHeight(below())
                || level.isOutsideBuildHeight(above())) return level.getDirectSignalTo(this) > 0;
        // Only the chunk lookup is shared. Read the actual state and ask each block for its
        // current strong power, even when its block entity never sent a neighbor notification.
        LevelChunk chunk = level.getChunkAt(this);
        boolean powered = false;
        for (Direction face : FACES) {
            BlockPos neighbor = relative(face);
            int signal = chunk.getBlockState(neighbor).getDirectSignal(level, neighbor, face);
            if (signal >= 15) return true; // Same order and short circuit as getDirectSignalTo.
            powered |= signal > 0;
        }
        return powered;
    }

    @Override
    public BlockPos relative(Direction direction) {
        return neighbors[direction.ordinal()];
    }
}
