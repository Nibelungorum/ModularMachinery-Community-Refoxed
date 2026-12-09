package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.WeightedPressurePlateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Direct power is sampled for the controllers adjacent to a changed position.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class DirectSignalWatchTest {
    private static final BlockPos ORIGIN = new BlockPos(15, 64, 16);
    private ServerLevel level;
    private SampledController owner;

    @BeforeAll static void bootstrap() throws Exception { TestBootstrap.bootstrap(); }

    @BeforeEach void load() {
        owner = new SampledController(ORIGIN);
        level = RuntimeTestFixtures.attachStructureLevel(owner,
                new DynamicMachine(MMCR.id("signal_watch"), "signal_watch", new BlockArray(Map.of())), 1);
        owner.onLoad();
    }

    @AfterEach void unload() { LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level)); }

    @Test void all_six_faces_use_the_native_strong_signal_in_the_direction_of_the_source() {
        for (var face : Direction.values()) {
            var source = ORIGIN.relative(face);
            write(source, observer(face));
            assertThat(owner.isRedstonePaused()).as("powered on %s", face).isTrue();
            write(source, observer(face.getOpposite()));
            assertThat(owner.isRedstonePaused()).as("wrong face on %s", face).isFalse();
            // A redstone block emits weak power, not a direct signal on the sampled face.
            write(source, Blocks.REDSTONE_BLOCK.defaultBlockState());
            assertThat(level.getBlockState(source).getSignal(level, source, face)).isPositive();
            assertThat(owner.isRedstonePaused()).isFalse();
            write(source, Blocks.AIR.defaultBlockState());
        }
        for (int strength : new int[]{1, 7, 15, 0}) {
            write(ORIGIN.above(), Blocks.LIGHT_WEIGHTED_PRESSURE_PLATE.defaultBlockState().setValue(WeightedPressurePlateBlock.POWER, strength));
            assertThat(owner.isRedstonePaused()).as("direct signal %d", strength).isEqualTo(strength != 0);
        }
    }

    @Test void a_shared_neighbor_notifies_both_loaded_owners_once_and_unloading_one_unsubscribes_it() {
        var other = new SampledController(ORIGIN.east(2));
        level.setBlock(other.getBlockPos(), other.getBlockState(), 3);
        RuntimeTestFixtures.replaceBlockEntity(owner, other);
        other.onLoad();
        owner.onLoad(); // registering twice must not double the callback
        int first = owner.samples, second = other.samples;
        for (int x = 0; x < 1000; x++) {
            DirectSignalWatch.stateChanged(level, ORIGIN.offset(x, 3, 0));
            owner.serverTick();
        }
        assertThat(owner.samples).isEqualTo(first);
        assertThat(other.samples).isEqualTo(second);
        write(ORIGIN.east(), observer(Direction.EAST));
        assertThat(owner.samples).isEqualTo(first + 1);
        assertThat(other.samples).isEqualTo(second + 1);
        assertThat(owner.isRedstonePaused()).isTrue();
        assertThat(other.isRedstonePaused()).isFalse();

        owner.onChunkUnloaded();
        write(ORIGIN.east(), observer(Direction.WEST));
        assertThat(owner.samples).isEqualTo(first + 1);
        assertThat(other.samples).isEqualTo(second + 2);
        assertThat(other.isRedstonePaused()).isTrue();
        other.setRemoved();
        DirectSignalWatch.stateChanged(level, ORIGIN.east());
        assertThat(other.samples).isEqualTo(second + 2);
    }

    @Test void a_source_beyond_the_loaded_chunk_is_not_sampled() {
        var source = ORIGIN.east();
        RuntimeTestFixtures.setLoadedChunks(level, Set.of(ChunkPos.containing(ORIGIN).pack()));
        write(source, observer(Direction.EAST));
        assertThat(level.hasChunkAt(source)).isFalse();
        assertThat(owner.isRedstonePaused()).isFalse();
        RuntimeTestFixtures.setLoadedChunks(level, Set.of(ChunkPos.containing(ORIGIN).pack(), ChunkPos.containing(source).pack()));
        DirectSignalWatch.stateChanged(level, source);
        assertThat(owner.isRedstonePaused()).isTrue();
    }

    private void write(BlockPos pos, BlockState state) {
        level.setBlock(pos, state, 2);
        DirectSignalWatch.stateChanged(level, pos); // the isolated world does not apply the ServerLevel mixin
    }

    private static BlockState observer(Direction face) {
        return Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, face).setValue(ObserverBlock.POWERED, true);
    }

    /** Counts sampling attempts, including ones that leave the pause state unchanged.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private static final class SampledController extends MachineControllerBlockEntity {
        private int samples;
        SampledController(BlockPos pos) { super(pos, ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState()); }
        @Override public void refreshDirectSignal() { samples++; super.refreshDirectSignal(); }
    }
}
