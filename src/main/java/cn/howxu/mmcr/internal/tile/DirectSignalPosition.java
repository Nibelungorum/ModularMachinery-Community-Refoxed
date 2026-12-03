package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.internal.block.IOPortBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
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
    private LevelChunk tickingChunk;
    private final BlockState[] silentStates = new BlockState[FACES.length];
    private boolean silentNeighborhood;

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

    void forgetChunk() {
        tickingChunk = null;
        silentNeighborhood = false;
    }

    boolean powered(ServerLevel level, boolean realTicker) {
        LevelChunk chunk = realTicker ? tickingChunk : null;
        if (chunk == null) {
            if (level.getClass() != ServerLevel.class || !interior || level.isOutsideBuildHeight(below())
                    || level.isOutsideBuildHeight(above())) return level.getDirectSignalTo(this) > 0;
            chunk = level.getChunkAt(this);
            if (realTicker && chunk.getClass() == LevelChunk.class) tickingChunk = chunk;
        } else if (silentNeighborhood) {
            // Read each state live, even for replacements that did not notify neighbors.
            for (Direction face : FACES) {
                if (chunk.getBlockState(relative(face)) != silentStates[face.ordinal()]) {
                    silentNeighborhood = false;
                    break;
                }
            }
            if (silentNeighborhood) return false;
        }
        boolean allSilent = realTicker && tickingChunk != null;
        boolean powered = false;
        for (Direction face : FACES) {
            BlockPos neighbor = relative(face);
            BlockState state = chunk.getBlockState(neighbor);
            int signal = state.getDirectSignal(level, neighbor, face);
            if (allSilent) {
                Block block = state.getBlock();
                allSilent = signal == 0 && (block == Blocks.AIR || block.getClass() == Block.class
                        || block.getClass() == IOPortBlock.class);
                if (allSilent) silentStates[face.ordinal()] = state;
            }
            if (signal >= 15) return true; // Same order and short circuit as getDirectSignalTo.
            powered |= signal > 0;
        }
        silentNeighborhood = allSilent;
        return powered;
    }

    @Override
    public BlockPos relative(Direction direction) {
        return neighbors[direction.ordinal()];
    }
}
