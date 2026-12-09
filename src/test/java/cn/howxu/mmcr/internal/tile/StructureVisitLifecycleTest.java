package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static cn.howxu.mmcr.test.RuntimeTestFixtures.beginLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** @author HowXu {@literal <dev@howxu.cn>} */
class StructureVisitLifecycleTest {
    private final VisitController controller = new VisitController();
    private final ArrayDeque<Runnable> workers = new ArrayDeque<>();
    private ServerLevel level;
    private int formationBatches;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @AfterEach void unload() {
        if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
    }

    @Test void only_a_running_level_visits_a_loaded_controller_and_unloading_cancels_the_visit() {
        level = RuntimeTestFixtures.attachStructureLevel(controller, machine(1), 1);
        controller.onLoad();
        controller.serverTick();
        controller.serverTick();
        beginLevelTick(level, false);
        endLevelTick(level);
        assertThat(controller.visits).isZero();
        RuntimeTestFixtures.setLoadedChunks(level, Set.of());
        var lookups = RuntimeTestFixtures.recordLoadedChunkLookups(level);
        runLevelTick(level);
        endLevelTick(level);
        assertThat(lookups).containsExactly(ChunkPos.containing(controller.getBlockPos()));
        assertThat(controller.visits).isZero();

        RuntimeTestFixtures.setLoadedChunks(level, Set.of(0L));
        controller.onLoad();
        controller.onChunkUnloaded();
        runLevelTick(level);
        assertThat(controller.visits).isZero();
        beginLevelTick(level, true);
        controller.onLoad();
        endLevelTick(level); // No BE ticker this turn: Post must still form the structure.
        endLevelTick(level);
        assertThat(controller.visits).isOne();
        assertThat(controller.currentStructureSnapshot().formed()).isTrue();
        controller.requestImmediateStructureCheck();
        controller.setRemoved();
        runLevelTick(level);
        assertThat(controller.visits).isOne();
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void a_fault_during_structure_dispatch_obeys_the_level_block_entity_policy(boolean remove) throws Exception {
        RuntimeTestFixtures.formStructure(controller, machine(1));
        level = (ServerLevel) controller.getLevel();
        var pos = controller.getBlockPos().east(4);
        var neighbor = RuntimeTestFixtures.formNeighbor(controller, MMCR.id("structure_neighbor"), pos,
                RuntimeTestFixtures.itemInput(pos.east()));
        var checks = new AtomicInteger();
        var fault = new IllegalStateException("structure check");
        controller.setStructureCheckCallbackForTesting(() -> { throw fault; });
        neighbor.setStructureCheckCallbackForTesting(checks::incrementAndGet);
        controller.requestImmediateStructureCheck();
        neighbor.requestImmediateStructureCheck();
        try (var policy = ConfigTestSupport.removeErroringBlockEntities(remove)) {
            int before = controller.visits;
            if (remove) {
                StructureCheckSchedule.dispatchDue(level);
                assertThat(controller.isRemoved()).isTrue();
                assertThat(level.getBlockEntity(controller.getBlockPos())).isNull();
                assertThat(checks).hasValue(1);
                runLevelTick(level);
                assertThat(controller.visits).isEqualTo(before + 1);
            } else {
                var crash = catchThrowableOfType(() -> StructureCheckSchedule.dispatchDue(level), ReportedException.class);
                assertThat(crash).isNotNull();
                assertThat(crash.getReport().getException()).isSameAs(fault);
                assertThat(crash.getReport().getDetails()).contains("Block entity being ticked", "World: (8,0,8)");
                assertThat(level.getBlockEntity(controller.getBlockPos())).isSameAs(controller);
            }
        }
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void a_fault_binding_the_first_matched_structure_obeys_the_same_owner_policy(boolean remove) throws Exception {
        var fault = new IllegalStateException("first formation");
        var owner = new MachineControllerBlockEntity(controller.getBlockPos(), controller.getBlockState()) {
            @Override public void refreshDirectSignal() {
                if (currentStructureSnapshot().formed()) throw fault;
                super.refreshDirectSignal();
            }
        };
        level = RuntimeTestFixtures.attachStructureLevel(owner, machine(1), 1);
        owner.onLoad();
        try (var policy = ConfigTestSupport.removeErroringBlockEntities(remove)) {
            if (remove) {
                runLevelTick(level);
                assertThat(level.getBlockEntity(owner.getBlockPos())).isNull();
            } else {
                var crash = catchThrowableOfType(() -> runLevelTick(level), ReportedException.class);
                assertThat(crash).isNotNull();
                assertThat(crash.getReport().getException()).isSameAs(fault);
                assertThat(level.getBlockEntity(owner.getBlockPos())).isSameAs(owner);
            }
        }
    }

    @Test void rotation_wakes_the_controller_before_its_next_safety_check() {
        RuntimeTestFixtures.formStructure(controller, machine(1));
        level = (ServerLevel) controller.getLevel();
        runLevelTick(level);
        int visits = controller.visits;
        assertThat(controller.structureWorkSnapshotForTesting().nextCheckTick()).isGreaterThan(level.getGameTime() + 1);
        var state = controller.getBlockState();
        controller.setBlockState(state.setValue(MachineControllerBlock.FACING, state.getValue(MachineControllerBlock.FACING).getOpposite()));
        runLevelTick(level);
        assertThat(controller.visits).isEqualTo(visits + 1);
    }

    @Test void repeated_shell_changes_are_published_once_at_level_dispatch_not_by_the_be_ticker() {
        var shell = machine(1);
        RuntimeTestFixtures.formStructure(controller, shell);
        level = (ServerLevel) controller.getLevel();
        var relative = controller.assemblyPattern(shell, 1).pattern().keySet().iterator().next();
        var pos = controller.getBlockPos().offset(relative);
        long version = controller.currentStructureSnapshot().version();
        MachineControllerBlockEntity.markStructureDirty(level, pos);
        MachineControllerBlockEntity.markStructureDirty(level, pos);
        controller.serverTick();
        assertThat(controller.currentStructureSnapshot().version()).isEqualTo(version);
        runLevelTick(level);
        endLevelTick(level);
        assertThat(controller.currentStructureSnapshot().version()).isEqualTo(version + 1);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void a_late_worker_cannot_commit_either_side_of_the_timeout_visit(boolean drainReceiptFirst) throws Exception {
        var worker = holdFirstBatch();
        int visits = controller.visits;
        long deadline = controller.structureWorkSnapshotForTesting().nextCheckTick();
        while (level.getGameTime() + 1 < deadline) runLevelTick(level);
        assertThat(controller.visits).isEqualTo(visits);
        beginLevelTick(level, true);
        assertThat(level.getGameTime()).isEqualTo(deadline);
        worker.run();
        if (drainReceiptFirst) {
            MachineAsyncCoordinator.get(level).pumpMainThreadSteps();
            assertThat(controller.visits).isEqualTo(visits);
            assertThat(controller.structureWorkSnapshotForTesting().dirty()).isTrue();
        } else {
            endLevelTick(level); // Dispatch the timeout before draining the queued receipt.
            endLevelTick(level);
            assertThat(controller.visits).isEqualTo(visits + 1);
        }
        assertThat(controller.structureScanCursorForTesting()).isEqualTo(-1);
        assertThat(controller.scanBatchCountForTesting() - formationBatches).isOne();
        assertThat(controller.currentStructureSnapshot().formed()).isTrue();
    }

    @Test void a_timely_receipt_can_arrive_frozen_but_only_a_running_turn_captures_the_next_batch() throws Exception {
        var worker = holdFirstBatch();
        int visits = controller.visits;
        runLevelTick(level);
        assertThat(controller.visits).isEqualTo(visits);
        assertThat(controller.structureScanCursorForTesting()).isZero();
        beginLevelTick(level, false);
        worker.run();
        endLevelTick(level);
        endLevelTick(level);
        assertThat(controller.structureScanCursorForTesting()).isPositive();
        assertThat(controller.visits).isEqualTo(visits);
        beginLevelTick(level, true);
        StructureCheckSchedule.dispatchLevelTick(level);
        while (!workers.isEmpty()) workers.removeFirst().run();
        endLevelTick(level);
        endLevelTick(level);
        assertThat(controller.visits).isEqualTo(visits + 1);
        assertThat(controller.scanBatchCountForTesting() - formationBatches).isEqualTo(2);
        assertThat(controller.structureScanCursorForTesting()).isEqualTo(-1);
        assertThat(controller.currentStructureSnapshot().formed()).isTrue();
    }

    private Runnable holdFirstBatch() throws ReflectiveOperationException {
        RuntimeTestFixtures.formStructure(controller, machine(80));
        level = (ServerLevel) controller.getLevel();
        controller.setStructureCheckIntervalForTesting(1);
        controller.setStructureScanBatchesForTesting(2);
        formationBatches = controller.scanBatchCountForTesting();
        RuntimeTestFixtures.installWorkers(level, MachineAsyncCoordinator.forTesting(workers::addLast));
        long due = controller.structureWorkSnapshotForTesting().nextCheckTick();
        while (level.getGameTime() + 1 < due) RuntimeTestFixtures.advanceGameTime(level);
        beginLevelTick(level, true);
        StructureCheckSchedule.dispatchLevelTick(level);
        assertThat(controller.scanBatchCountForTesting() - formationBatches).isOne();
        assertThat(workers).hasSize(1);
        var batch = workers.removeFirst(); // Isolate the structure worker before Post may also submit recipe discovery.
        endLevelTick(level);
        return batch;
    }

    private static DynamicMachine machine(int size) {
        var pattern = new LinkedHashMap<BlockPos, BlockPredicate>();
        for (int x = 1; x <= size; x++) pattern.put(new BlockPos(x, 0, 0), new BlockPredicate.OfBlock(Blocks.STONE));
        return new DynamicMachine(MMCR.id("visit_" + size), "structure visit", new BlockArray(pattern));
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private static final class VisitController extends MachineControllerBlockEntity {
        private int visits;
        VisitController() { super(new BlockPos(8, 0, 8), ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState()); }
        @Override public void tickStructure(ServerLevel level, BlockPos pos) {
            visits++;
            super.tickStructure(level, pos);
        }
    }
}
