package cn.howxu.mmcr.api.machine;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.internal.assembly.MultiblockAssemblyService;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.tile.StructureCheckSchedule;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证 MultiblockAssemblyService 与 StructureMatcher.matches 在同一 ctrlFacing 下
 * 共享 BlockArrayCache 旋转后的 position 一致。
 */
class BuildPlacementConsistencyTest {

    private static final ResourceLocation MACHINE_ID = MMCR.id("test_cube");

    @BeforeAll
    static void setup() throws Exception {
        TestBootstrap.bootstrap();
    }

    @BeforeEach
    void clearRegistry() {
        MachineRegistry.clearForTesting();
    }

    @Test
    void struct_round_trip_in_each_horizontal_facing() {
        Machine machine = fixture();
        MachineRegistry.register(machine);
        for (Direction ctrlFacing : Direction.Plane.HORIZONTAL) {
            BlockPos controller = new BlockPos(50, 4, 50);
            Map<BlockPos, BlockState> world = buildPlacement(machine, controller, ctrlFacing);
            assertThat(StructureMatcher.matches(machine.pattern(), levelFor(world), controller, ctrlFacing))
                    .as("结构 facing=%s 应该 round-trip 成 form", ctrlFacing)
                    .isTrue();
        }
    }

    @Test
    void struct_round_trip_in_each_vertical_facing_when_transform_is_used() {
        Machine machine = fixture();
        MachineRegistry.register(machine);
        for (Direction ctrlFacing : List.of(Direction.UP, Direction.DOWN)) {
            BlockPos controller = new BlockPos(50, 4, 50);
            Map<BlockPos, BlockState> world = buildPlacement(machine, controller, ctrlFacing);
            assertThat(StructureMatcher.matches(machine.pattern(), levelFor(world), controller, ctrlFacing))
                    .as("结构 facing=%s 应该 round-trip 成 form", ctrlFacing)
                    .isTrue();
        }
    }

    @Test
    void build_placement_does_not_overwrite_controller_with_pattern_controller_block() {
        Machine machine = fixture();
        BlockPos controller = new BlockPos(50, 4, 50);

        Map<BlockPos, BlockState> world = buildPlacement(machine, controller, Direction.EAST);

        assertThat(world.get(controller).getBlock()).isEqualTo(ModBlocks.controllerFor(machine.registryName()).get());
    }

    @Test
    void controller_facing_requires_matching_rotated_structure() {
        Machine machine = fixture();
        BlockPos controller = new BlockPos(50, 4, 50);
        Map<BlockPos, BlockState> world = buildPlacement(machine, controller, Direction.NORTH);

        assertThat(StructureMatcher.matches(machine.pattern(), levelFor(world), controller, Direction.NORTH)).isTrue();
        assertThat(StructureMatcher.matches(machine.pattern(), levelFor(world), controller, Direction.EAST))
                .as("未旋转的 NORTH 结构不应在 EAST controller facing 下成型")
                .isFalse();
    }

    @Test
    void unsupported_predicates_are_not_placed_as_stone_fallback() {
        Machine machine = fixture();
        BlockArray rotatedPattern = new BlockArray(Map.of(
                BlockPos.ZERO, new BlockPredicate.OfBlock(ModBlocks.controllerFor(machine.registryName()).get()),
                BlockPos.ZERO.east(), new BlockPredicate.Any()
        ));

        var placements = MultiblockAssemblyService.createTemplatePlacements(BlockPos.ZERO, rotatedPattern);

        assertThat(placements).noneMatch(placement -> placement.state().is(Blocks.STONE));
    }

    @Test
    void assembly_pattern_selects_explicit_stage_and_uses_active_stage_when_formed() throws Exception {
        ResourceLocation id = MACHINE_ID;
        BlockArray stage1 = new BlockArray(Map.of(
                BlockPos.ZERO, new BlockPredicate.OfBlock(ModBlocks.controllerFor(id).get()),
                new BlockPos(1, 0, 0), new BlockPredicate.OfBlock(Blocks.IRON_BLOCK)));
        BlockArray stage2 = new BlockArray(Map.of(
                BlockPos.ZERO, new BlockPredicate.OfBlock(ModBlocks.controllerFor(id).get()),
                new BlockPos(1, 0, 0), new BlockPredicate.OfBlock(Blocks.IRON_BLOCK),
                new BlockPos(2, 0, 0), new BlockPredicate.OfBlock(Blocks.GOLD_BLOCK)));
        Machine machine = stagedFixture(id, stage1, stage2);
        MachineRegistry.register(machine);
        MachineControllerBlockEntity controller = controllerFor(machine);

        assertThat(controller.assemblyPattern(machine).pattern().keySet())
                .containsExactlyInAnyOrderElementsOf(stage1.pattern().keySet());
        assertThat(controller.assemblyPattern(machine, 2).pattern().keySet())
                .containsExactlyInAnyOrderElementsOf(stage2.pattern().keySet());
        assertThatThrownBy(() -> controller.assemblyPattern(machine, 0))
                .isInstanceOf(IllegalArgumentException.class);

        RuntimeTestFixtures.formStructure(controller, machine, 2);

        assertThat(controller.assemblyPattern(machine).pattern().keySet())
                .containsExactlyInAnyOrderElementsOf(stage2.pattern().keySet());
    }

    @ParameterizedTest @CsvSource({"true,false", "false,false", "true,true"})
    void first_formation_batches_reads_and_reconsiders_stages_when_the_shell_changes(boolean configured, boolean repairExtension) throws Exception {
        var iron = new BlockPredicate.OfBlock(Blocks.IRON_BLOCK);
        var base = new LinkedHashMap<BlockPos, BlockPredicate>();
        for (int x = 10; x < 130; x++) base.put(BlockPos.ZERO.east(x), iron);
        var coil = BlockPos.ZERO.east(10);
        base.put(coil, new BlockPredicate.AnyOf(List.of(iron, new BlockPredicate.OfBlock(Blocks.COPPER_BLOCK))));
        var extension = new LinkedHashMap<>(base);
        var far = BlockPos.ZERO.east(130);
        extension.put(far, new BlockPredicate.OfBlock(Blocks.GOLD_BLOCK));
        var machine = stagedFixture(configured ? MACHINE_ID : MMCR.id("fallback_candidate"), new BlockArray(base), new BlockArray(extension));
        MachineRegistry.register(machine);
        var owner = controllerFor(machine);
        var level = RuntimeTestFixtures.attachStructureLevel(owner, machine, 1);
        try {
            if (!configured) owner.setMachine(null); // No machine is bound to the controller block's ID.
            level.setBlock(owner.getBlockPos().offset(coil), Blocks.COPPER_BLOCK.defaultBlockState(), 3);
            var reads = RuntimeTestFixtures.recordBlockReads(level);
            owner.setStructureScanBatchesForTesting(4);
            owner.onLoad();
            boolean repaired = false;
            for (int tick = 0; tick < 20 && !owner.currentStructureSnapshot().formed(); tick++) {
                reads.clear();
                RuntimeTestFixtures.runLevelTick(level);
                assertThat(reads.stream().filter(p -> extension.containsKey(p.subtract(owner.getBlockPos()))).count())
                        .as("shell reads on turn %s", tick).isLessThanOrEqualTo(31L);
                if (repairExtension && !repaired && owner.matcherInvocationCountForTesting() == 2) {
                    var pos = owner.getBlockPos().offset(far); // Stage two failed; stage one is now sampling.
                    level.setBlock(pos, Blocks.GOLD_BLOCK.defaultBlockState(), 3);
                    MachineControllerBlockEntity.markStructureDirty(level, pos);
                    repaired = true;
                }
            }
            assertThat(owner.currentStructureSnapshot().matchedStage()).isEqualTo(repairExtension ? 2 : 1);
            assertThat(owner.countStructureBlocks(Blocks.IRON_BLOCK)).isEqualTo(119);
            assertThat(owner.countStructureBlocks(Blocks.COPPER_BLOCK)).isOne();
            assertThat(owner.countStructureBlocks(Blocks.GOLD_BLOCK)).isEqualTo(repairExtension ? 1 : 0);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            MachineRegistry.clearForTesting();
            MachineRegistry.restoreStartupForTesting();
        }
    }

    @Test void a_registry_fallback_removed_after_capture_cannot_form_from_its_old_receipt() throws Exception {
        var machine = stagedFixture(MMCR.id("removed_fallback"), new BlockArray(Map.of(BlockPos.ZERO.east(), new BlockPredicate.OfBlock(Blocks.STONE))));
        MachineRegistry.register(machine);
        var owner = controllerFor(machine);
        var level = RuntimeTestFixtures.attachStructureLevel(owner, machine, 1);
        try {
            owner.setMachine(null);
            owner.onLoad();
            RuntimeTestFixtures.beginLevelTick(level, true);
            StructureCheckSchedule.dispatchLevelTick(level);
            assertThat(owner.structureScanCursorForTesting()).isZero();
            MachineRegistry.clearForTesting();
            RuntimeTestFixtures.endLevelTick(level);
            RuntimeTestFixtures.runLevelTick(level);
            assertThat(owner.currentStructureSnapshot().formed()).isFalse();
            assertThat(owner.resourceDomain()).isNull();
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            MachineRegistry.clearForTesting();
            MachineRegistry.restoreStartupForTesting();
        }
    }

    @Test void a_change_to_an_already_sampled_cell_invalidates_first_formation_and_retries_that_mismatch_first() throws Exception {
        var iron = new BlockPredicate.OfBlock(Blocks.IRON_BLOCK);
        var cells = new LinkedHashMap<BlockPos, BlockPredicate>();
        for (int x = 1; x <= 120; x++) cells.put(BlockPos.ZERO.east(x), iron);
        var machine = stagedFixture(MACHINE_ID, new BlockArray(cells));
        MachineRegistry.register(machine);
        var owner = controllerFor(machine);
        var level = RuntimeTestFixtures.attachStructureLevel(owner, machine, 1);
        try {
            var reads = RuntimeTestFixtures.recordBlockReads(level);
            owner.setStructureScanBatchesForTesting(4);
            owner.setStructureCheckIntervalForTesting(12);
            owner.onLoad();
            RuntimeTestFixtures.runLevelTick(level);
            assertThat(owner.currentStructureSnapshot().formed()).isFalse();
            var broken = reads.stream().filter(p -> cells.containsKey(p.subtract(owner.getBlockPos()))).skip(6).findFirst().orElseThrow();
            level.setBlock(broken, Blocks.AIR.defaultBlockState(), 3);
            MachineControllerBlockEntity.markStructureDirty(level, broken);
            for (int tick = 0; tick < 12; tick++) {
                RuntimeTestFixtures.runLevelTick(level);
                assertThat(owner.currentStructureSnapshot().formed()).isFalse();
            }
            reads.clear();
            for (int tick = 0; tick < 12 && !reads.contains(broken); tick++) RuntimeTestFixtures.runLevelTick(level);
            assertThat(reads.stream().filter(p -> cells.containsKey(p.subtract(owner.getBlockPos()))).findFirst()).contains(broken);
            level.setBlock(broken, Blocks.IRON_BLOCK.defaultBlockState(), 3);
            for (int tick = 0; tick < 24 && !owner.currentStructureSnapshot().formed(); tick++) RuntimeTestFixtures.runLevelTick(level);
            assertThat(owner.countStructureBlocks(Blocks.IRON_BLOCK)).isEqualTo(120); // The mismatch probe does not count twice.
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            MachineRegistry.clearForTesting();
            MachineRegistry.restoreStartupForTesting();
        }
    }

    @ParameterizedTest @ValueSource(ints = {1, 2})
    void cold_restore_waits_for_the_saved_stage_not_an_unbuilt_extension(int savedStage) throws Exception {
        var near = BlockPos.ZERO.east();
        var far = BlockPos.ZERO.east(16);
        var iron = new BlockPredicate.OfBlock(Blocks.IRON_BLOCK);
        var machine = stagedFixture(MACHINE_ID, new BlockArray(Map.of(near, iron)),
                new BlockArray(Map.of(near, iron, far, new BlockPredicate.OfBlock(Blocks.GOLD_BLOCK))));
        MachineRegistry.register(machine);
        var original = controllerFor(machine);
        RuntimeTestFixtures.formStructure(original, machine, savedStage);
        var level = (ServerLevel) original.getLevel();
        try {
            assertThat(original.currentStructureSnapshot().matchedStage()).isEqualTo(savedStage);
            var saved = original.saveWithFullMetadata(level.registryAccess());
            var pos = original.getBlockPos();
            original.onChunkUnloaded();
            original.setRemoved();
            var cold = RuntimeTestFixtures.controllerEntity(MACHINE_ID, pos, original.getBlockState());
            RuntimeTestFixtures.replaceBlockEntity(original, cold);
            var home = new ChunkPos(pos);
            long localChunk = LevelStub.chunkKey(home.x, home.z);
            RuntimeTestFixtures.setLoadedChunks(level, Set.of(localChunk));
            cold.loadWithComponents(saved, level.registryAccess());
            cold.onLoad();
            RuntimeTestFixtures.runLevelTick(level);
            if (savedStage == 2) {
                assertThat(cold.runtimeRestorationComplete()).isFalse(); // Do not downgrade a partially loaded machine.
                var extension = new ChunkPos(pos.offset(far));
                RuntimeTestFixtures.setLoadedChunks(level, Set.of(localChunk, LevelStub.chunkKey(extension.x, extension.z)));
                cold.requestImmediateStructureCheck();
                RuntimeTestFixtures.runLevelTick(level);
            }
            assertThat(cold.runtimeRestorationComplete()).isTrue();
            assertThat(cold.currentStructureSnapshot().matchedStage()).isEqualTo(savedStage);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            MachineRegistry.clearForTesting();
            MachineRegistry.restoreStartupForTesting();
        }
    }

    /**
     * 模拟 assembly service 写盘:先放 controller,再按已旋转 pattern 生成待放置方块。
     */
    private static Map<BlockPos, BlockState> buildPlacement(Machine machine, BlockPos controller, Direction ctrlFacing) {
        Map<BlockPos, BlockState> written = new LinkedHashMap<>();
        BlockState ctrlBase = ModBlocks.controllerFor(machine.registryName()).get().defaultBlockState();
        BlockState ctrlFinal = ctrlBase.hasProperty(BlockStateProperties.FACING)
                ? ctrlBase.setValue(BlockStateProperties.FACING, ctrlFacing)
                : ctrlBase;
        written.put(controller, ctrlFinal);
        BlockArray rotatedPattern = BlockArrayCache.get(machine.pattern(), ctrlFacing);
        for (var placement : MultiblockAssemblyService.createTemplatePlacements(controller, rotatedPattern)) {
            written.put(placement.pos(), placement.state());
        }
        return written;
    }

    /**
     * 简单的 mock Level:每个 world pos 直接放它对应的 block。predicates 用 BlockState 而非 Block,
     * 把 BlockState 的 getBlock 传给 LevelStub。
     */
    private static Level levelFor(Map<BlockPos, BlockState> states) {
        Map<BlockPos, Block> blocks = new HashMap<>();
        for (var entry : states.entrySet()) {
            if (entry.getValue() != null) blocks.put(entry.getKey(), entry.getValue().getBlock());
        }
        return LevelStub.create(blocks);
    }

    private static Machine fixture() {
        BlockArray pattern = BlockArray.builder()
                .pattern("AAA", "ACA", "AAA")
                .pattern("ABA", "A A", "ABA")
                .pattern("AAA", "ACA", "AAA")
                .set('A', new BlockPredicate.OfBlock(Blocks.STONE))
                .set('B', new BlockPredicate.OfBlock(Blocks.OAK_PLANKS))
                .set('C', new BlockPredicate.OfBlock(ModBlocks.controllerFor(MACHINE_ID).get()))
                .build();
        return new DynamicMachine(
                MACHINE_ID,
                "machine.mmcr.test_cube",
                pattern,
                MachineControllerSpec.defaultsFor(MACHINE_ID),
                PortRequirementSpec.none(),
                PortTierRequirementSpec.none(),
                List.of(),
                Map.of());
    }

    private static Machine stagedFixture(ResourceLocation id, BlockArray... stages) {
        List<MachineStructureStage> structureStages = IntStream.range(0, stages.length)
                .mapToObj(index -> new MachineStructureStage(index + 1, stages[index], PortRequirementSpec.none(),
                        PortTierRequirementSpec.none(), List.of(), MachineStructureRequirements.EMPTY))
                .toList();
        return new DynamicMachine(
                id,
                "machine.mmcr.assembly_stage_selection",
                stages[0],
                MachineControllerSpec.defaultsFor(id),
                MachineAppearanceSpec.defaults(),
                PortRequirementSpec.none(),
                PortTierRequirementSpec.none(),
                List.of(),
                Map.of(),
                1,
                false,
                false,
                1,
                List.of(),
                structureStages);
    }

    private static MachineControllerBlockEntity controllerFor(Machine machine) throws Exception {
        BlockPos controllerPos = new BlockPos(10, 4, 10);
        BlockState state = ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH)
                .setValue(MachineControllerBlock.ROLL_FACING, Direction.NORTH);
        var controller = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), controllerPos, state);
        RuntimeTestFixtures.publishStructure(controller, machine, false);
        return controller;
    }
}
