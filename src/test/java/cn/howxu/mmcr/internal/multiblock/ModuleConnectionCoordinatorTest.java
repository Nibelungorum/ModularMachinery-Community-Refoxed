package cn.howxu.mmcr.internal.multiblock;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.CompiledMachinePattern;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.MachinePatternCompiler;
import cn.howxu.mmcr.api.machine.MachineRole;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.tile.MachineControllerRuntime;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.ModuleCouplerBlockEntity;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceLocation;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import java.util.ArrayList;
import java.util.HashSet;

import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.StateDefinition;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author howxu <dev@howxu.cn>
 */
class ModuleConnectionCoordinatorTest {
    private static final ResourceLocation HOST_ID = ResourceLocation.fromNamespaceAndPath("mmcr_test", "host");
    private static final ResourceLocation MODULE_ID = ResourceLocation.fromNamespaceAndPath("mmcr_test", "module");
    private static final ResourceLocation OTHER_MODULE_ID = ResourceLocation.fromNamespaceAndPath("mmcr_test", "other_module");

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrap();
    }

    @BeforeEach
    void clearMachineRegistry() {
        MachineRegistry.clearForTesting();
    }

    @Test
    void validate_rejects_connection_decision_table_failures() throws Exception {
        FormationFixture valid = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        assertThat(ModuleConnectionCoordinator.validate(valid.coupler())).isTrue();

        assertThat(ModuleConnectionCoordinator.validate(formedFixture(HOST_ID, MODULE_ID, false, true, false, null).coupler())).isFalse();
        assertThat(ModuleConnectionCoordinator.validate(formedFixture(HOST_ID, MODULE_ID, true, false, false, null).coupler())).isFalse();
        assertThat(ModuleConnectionCoordinator.validate(formedFixture(HOST_ID, MODULE_ID, true, true, false,
                valid.couplerPos().east()).coupler())).isFalse();
        assertThat(ModuleConnectionCoordinator.validate(formedFixture(HOST_ID, OTHER_MODULE_ID, true, true, false, null).coupler())).isFalse();
        assertThat(ModuleConnectionCoordinator.validate(formedFixture(HOST_ID, MODULE_ID, true, true, true, null).coupler())).isFalse();
        assertThat(ModuleConnectionCoordinator.validate(formedFixture(HOST_ID, MODULE_ID, true, true, false, null, false).coupler())).isFalse();

        FormationFixture occupied = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        occupied.coupler().setConnection(GlobalPos.of(Level.OVERWORLD, occupied.hostPos().west()),
                GlobalPos.of(Level.OVERWORLD, occupied.modulePos().east()));

        assertThat(ModuleConnectionCoordinator.validate(occupied.coupler())).isFalse();
    }

    @Test
    void refresh_connects_valid_formed_host_and_module_with_overlapping_normal_blocks() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        assertThat(fixture.host().structureSnapshot().compiledPattern()).isNotNull();
        assertThat(fixture.module().structureSnapshot().compiledPattern()).isNotNull();

        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());

        assertThat(fixture.coupler().connectedHost()).contains(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()));
        assertThat(fixture.coupler().connectedModule()).contains(GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
    }

    @Test
    void refresh_clears_host_connections_when_interfaces_overlap_but_leaves_module_formed() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, true, null);
        fixture.coupler().setConnection(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()),
                GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));

        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());

        assertThat(fixture.coupler().connectedHost()).isEmpty();
        assertThat(fixture.coupler().connectedModule()).isEmpty();
        assertThat(fixture.host().structureSnapshot().formed()).isFalse();
        assertThat(fixture.host().structureSnapshot().machine()).isNull();
        assertThat(fixture.host().structureSnapshot().compiledPattern()).isNull();
        assertThat(fixture.host().runtimeSnapshot().componentPresentations()).isEmpty();
        assertThat(fixture.module().structureSnapshot().formed()).isTrue();
    }

    @Test
    void refresh_clears_stale_existing_connection_before_revalidating_candidates() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        fixture.coupler().setConnection(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()),
                GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
        fixture.level().blocks.put(new BlockPos(12, 64, 10), Blocks.AIR.defaultBlockState());

        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());

        assertThat(fixture.coupler().connectedHost()).isEmpty();
        assertThat(fixture.coupler().connectedModule()).isEmpty();
    }

    @Test
    void refresh_keeps_valid_existing_connection_from_being_stolen_by_extra_candidates() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        BlockPos extraHostPos = fixture.hostPos().west(8);
        Machine extraHostMachine = machine(ResourceLocation.fromNamespaceAndPath("mmcr_test", "extra_host"),
                MachineRole.HOST, Set.of(MODULE_ID), extraHostPos, fixture.couplerPos(), fixture.couplerPos().east(),
                fixture.couplerPos().east(2));
        MachineControllerBlockEntity extraHost = controller(extraHostPos, extraHostMachine, true);
         RuntimeTestFixtures.attachLevel(extraHost, fixture.level());
        fixture.level().blocks.put(extraHostPos, controllerBlock(extraHostMachine.registryName()).defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH)
                .setValue(MachineControllerBlock.ROLL_FACING, Direction.NORTH)
                .setValue(MachineControllerBlock.FORMED, true)
                .setValue(MachineControllerBlock.ACTIVE, false));
        fixture.level().blockEntities.put(extraHostPos, extraHost);
        StructureClaimRegistry.get(fixture.level()).claim(extraHostPos, List.of());
        fixture.coupler().setConnection(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()),
                GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));

        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());

        assertThat(fixture.coupler().connectedHost()).contains(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()));
        assertThat(fixture.coupler().connectedModule()).contains(GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
    }

    @Test
    void refresh_clears_stale_state_from_ambiguous_candidates_after_connection_recovery() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        BlockPos extraModulePos = new BlockPos(10, 64, 16);
        BlockPos extraNormal = new BlockPos(11, 64, 14);
        BlockPos extraInterface = new BlockPos(12, 64, 14);
        DynamicMachine extraMachine = machine(MODULE_ID, MachineRole.MODULE, Set.of(), extraModulePos,
                fixture.couplerPos(), extraNormal, extraInterface);
        MachineControllerBlockEntity extraModule = controller(extraModulePos, extraMachine, true);
        publishFormed(extraModule, extraMachine);
        RuntimeTestFixtures.attachLevel(extraModule, fixture.level());
        fixture.level().blocks.put(extraModulePos, controllerBlock(extraMachine.registryName()).defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH)
                .setValue(MachineControllerBlock.ROLL_FACING, Direction.NORTH)
                .setValue(MachineControllerBlock.FORMED, true)
                .setValue(MachineControllerBlock.ACTIVE, false));
        fixture.level().blocks.put(extraNormal, Blocks.STONE.defaultBlockState());
        fixture.level().blocks.put(extraInterface, ModBlocks.SMART_INTERFACE.get().defaultBlockState());
        fixture.level().blockEntities.put(extraModulePos, extraModule);
        StructureClaimRegistry.get(fixture.level()).claim(extraModulePos, List.of());
        assertThat(extraModule.structureSnapshot().formed()).isTrue();

        fixture.coupler().setConnection(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()),
                GlobalPos.of(Level.OVERWORLD, extraModulePos));
        extraModule.refreshModuleConnectionState();
        assertThat(extraModule.runtimeSnapshot().moduleConnectionStatus().connected()).isTrue();

        fixture.coupler().setConnection(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()),
                GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());

        assertThat(extraModule.runtimeSnapshot().moduleConnectionStatus().connected()).isFalse();
        assertThat(fixture.module().runtimeSnapshot().moduleConnectionStatus().connected()).isTrue();
    }

    @Test
    void interface_overlap_without_common_coupler_does_not_invalidate_unrelated_host() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        BlockPos unrelatedHostPos = new BlockPos(40, 64, 8);
        BlockPos unrelatedCoupler = new BlockPos(40, 64, 10);
        BlockPos unrelatedNormal = new BlockPos(41, 64, 10);
        BlockPos sharedModuleInterface = new BlockPos(12, 64, 10);
        Machine unrelatedHostMachine = machine(ResourceLocation.fromNamespaceAndPath("mmcr_test", "unrelated_host"),
                MachineRole.HOST, Set.of(MODULE_ID), unrelatedHostPos, unrelatedCoupler, unrelatedNormal, sharedModuleInterface);
        MachineControllerBlockEntity unrelatedHost = controller(unrelatedHostPos, unrelatedHostMachine, true);
         RuntimeTestFixtures.attachLevel(unrelatedHost, fixture.level());
        fixture.level().blocks.put(unrelatedHostPos, controllerBlock(unrelatedHostMachine.registryName()).defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH)
                .setValue(MachineControllerBlock.ROLL_FACING, Direction.NORTH)
                .setValue(MachineControllerBlock.FORMED, true)
                .setValue(MachineControllerBlock.ACTIVE, false));
        fixture.level().blocks.put(unrelatedCoupler, ModBlocks.MODULE_BRIDGE.get().defaultBlockState());
        fixture.level().blocks.put(unrelatedNormal, Blocks.STONE.defaultBlockState());
        fixture.level().blockEntities.put(unrelatedHostPos, unrelatedHost);
        StructureClaimRegistry.get(fixture.level()).claim(unrelatedHostPos, List.of());
        unrelatedHost.tickStructure(fixture.level(), unrelatedHostPos);
        MachineAsyncCoordinator.get(fixture.level()).pumpMainThreadSteps();

        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());

        assertThat(unrelatedHost.structureSnapshot().formed()).isTrue();
        assertThat(unrelatedHost.structureSnapshot().machine()).isSameAs(unrelatedHostMachine);
        assertThat(fixture.coupler().connectedHost()).contains(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()));
        assertThat(fixture.coupler().connectedModule()).contains(GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
    }

    @Test
    void stale_occupied_coupler_does_not_block_valid_local_connection() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        fixture.coupler().setConnection(GlobalPos.of(Level.OVERWORLD, fixture.hostPos().west()),
                GlobalPos.of(Level.OVERWORLD, fixture.modulePos().east()));

        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());

        assertThat(fixture.coupler().connectedHost()).contains(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()));
        assertThat(fixture.coupler().connectedModule()).contains(GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
    }

    @Test
    void refresh_queue_deduplicates_by_level_and_coupler_coordinate_and_ticks_pending_entries() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);

        ModuleConnectionRefreshQueue.enqueue(fixture.level(), fixture.couplerPos());
        ModuleConnectionRefreshQueue.enqueue(fixture.level(), fixture.couplerPos());
        ModuleConnectionCoordinator.tick(fixture.level());

        assertThat(fixture.coupler().connectedHost()).contains(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()));
        assertThat(fixture.coupler().connectedModule()).contains(GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
    }

    @Test
    void chunk_refresh_requests_do_not_query_the_world_and_are_deduplicated_and_discarded() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        ModuleConnectionRefreshQueue.discard(fixture.level());
        ChunkPos chunkPos = new ChunkPos(fixture.couplerPos());
        TestServerLevel otherLevel = serverLevel(Map.of(), List.of(), true);
        ChunkPos otherChunk = new ChunkPos(-1, -2);
        fixture.level().rejectWorldQueries = true;
        otherLevel.rejectWorldQueries = true;

        ModuleConnectionCoordinator.enqueueCouplersInChunk(fixture.level(), chunkPos);
        ModuleConnectionCoordinator.enqueueCouplersInChunk(fixture.level(), chunkPos);

        assertThat(ModuleConnectionRefreshQueue.drainChunks(fixture.level())).containsExactly(chunkPos);
        assertThat(ModuleConnectionRefreshQueue.drainChunks(fixture.level())).isEmpty();
        assertThat(ModuleConnectionRefreshQueue.drain(fixture.level())).isEmpty();

        ModuleConnectionCoordinator.enqueueCouplersInChunk(fixture.level(), chunkPos);
        ModuleConnectionCoordinator.enqueueCouplersInChunk(otherLevel, otherChunk);
        ModuleConnectionRefreshQueue.enqueue(fixture.level(), fixture.couplerPos());
        ModuleConnectionRefreshQueue.enqueue(otherLevel, fixture.couplerPos());
        ModuleConnectionRefreshQueue.discard(fixture.level());
        assertThat(ModuleConnectionRefreshQueue.drainChunks(fixture.level())).isEmpty();
        assertThat(ModuleConnectionRefreshQueue.drain(fixture.level())).isEmpty();
        assertThat(ModuleConnectionRefreshQueue.drainChunks(otherLevel)).containsExactly(otherChunk);
        assertThat(ModuleConnectionRefreshQueue.drain(otherLevel)).containsExactly(fixture.couplerPos());
    }

    @Test
    void chunk_refresh_connects_only_when_the_level_tick_processes_the_request() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);
        ModuleConnectionRefreshQueue.discard(fixture.level());

        ModuleConnectionCoordinator.enqueueCouplersInChunk(fixture.level(), new ChunkPos(fixture.couplerPos()));

        assertThat(fixture.coupler().connectedHost()).isEmpty();
        ModuleConnectionCoordinator.tick(fixture.level());
        assertThat(fixture.coupler().connectedHost()).contains(GlobalPos.of(Level.OVERWORLD, fixture.hostPos()));
        assertThat(fixture.coupler().connectedModule()).contains(GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
    }

    @Test
    void refresh_skips_unavailable_controller_chunks_and_recovers_cross_chunk_connections() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null,
                true, new BlockPos(10, 64, 18));
        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());
        assertThat(fixture.coupler().connectedModule()).isPresent();
        ChunkPos moduleChunk = new ChunkPos(fixture.modulePos());
        fixture.level().unavailableChunks.add(moduleChunk);

        ModuleConnectionCoordinator.enqueueCouplersInChunk(fixture.level(), new ChunkPos(fixture.couplerPos()));
        ModuleConnectionCoordinator.tick(fixture.level());

        assertThat(fixture.coupler().connectedHost()).isEmpty();
        assertThat(fixture.coupler().connectedModule()).isEmpty();
        assertThat(ModuleConnectionCoordinator.installedModuleCount(fixture.host())).isZero();
        assertThat(ModuleConnectionCoordinator.connectionStatus(fixture.module()).connected()).isFalse();
        assertThat(ModuleConnectionCoordinator.validate(fixture.coupler())).isFalse();

        fixture.level().unavailableChunks.remove(moduleChunk);
        ModuleConnectionCoordinator.enqueueCouplersInChunk(fixture.level(), new ChunkPos(fixture.couplerPos()));
        ModuleConnectionCoordinator.tick(fixture.level());
        assertThat(fixture.coupler().connectedModule()).contains(GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
    }

    @Test
    void fallback_scan_skips_unavailable_chunks_without_an_explicit_refresh_request() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null,
                true, new BlockPos(10, 64, 18));
        ModuleConnectionRefreshQueue.discard(fixture.level());
        fixture.level().gameTime = ServerConfig.moduleFallbackScanIntervalTicks();
        ChunkPos moduleChunk = new ChunkPos(fixture.modulePos());
        fixture.level().unavailableChunks.add(moduleChunk);

        ModuleConnectionCoordinator.tick(fixture.level());
        assertThat(fixture.coupler().connectedModule()).isEmpty();

        fixture.level().unavailableChunks.remove(moduleChunk);
        ModuleConnectionCoordinator.tick(fixture.level());
        assertThat(fixture.coupler().connectedModule()).contains(GlobalPos.of(Level.OVERWORLD, fixture.modulePos()));
    }

    @Test
    void refresh_does_not_read_pattern_blocks_in_unavailable_chunks() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null,
                true, new BlockPos(10, 64, 34), new BlockPos(11, 64, 24));
        // Both controllers remain available; only a chunk between the module and its coupler is missing.
        fixture.level().unavailableChunks.add(new ChunkPos(0, 1));

        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());

        assertThat(fixture.coupler().connectedHost()).isEmpty();
        assertThat(fixture.coupler().connectedModule()).isEmpty();
    }

    @Test
    void controller_caches_coupler_world_positions() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);

        Set<BlockPos> cached = fixture.host().couplerWorldPositions();
        assertThat(cached).isSameAs(fixture.host().couplerWorldPositions());

        fixture.host().handleStructureBlockChanged(fixture.couplerPos());

        assertThat(fixture.host().couplerWorldPositions()).isNotSameAs(cached);
    }

    @Test
    void installed_module_count_drops_when_the_module_chunk_is_unloaded() throws Exception {
        FormationFixture fixture = formedFixture(HOST_ID, MODULE_ID, true, true, false, null);

        ModuleConnectionCoordinator.refresh(fixture.level(), fixture.couplerPos());
        assertThat(ModuleConnectionCoordinator.installedModuleCount(fixture.host())).isEqualTo(1);

        fixture.level().chunksLoaded = false;

        assertThat(ModuleConnectionCoordinator.installedModuleCount(fixture.host())).isZero();
    }

    private static FormationFixture formedFixture(ResourceLocation hostId, ResourceLocation moduleId, boolean hostFormed,
                                                  boolean moduleFormed, boolean sharedInterface,
                                                  BlockPos moduleCouplerOverride) throws Exception {
        return formedFixture(hostId, moduleId, hostFormed, moduleFormed, sharedInterface, moduleCouplerOverride, true);
    }

    private static FormationFixture formedFixture(ResourceLocation hostId, ResourceLocation moduleId, boolean hostFormed,
                                                  boolean moduleFormed, boolean sharedInterface,
                                                  BlockPos moduleCouplerOverride, boolean chunksLoaded) throws Exception {
        return formedFixture(hostId, moduleId, hostFormed, moduleFormed, sharedInterface,
                moduleCouplerOverride, chunksLoaded, new BlockPos(10, 64, 12));
    }

    private static FormationFixture formedFixture(ResourceLocation hostId, ResourceLocation moduleId, boolean hostFormed,
                                                  boolean moduleFormed, boolean sharedInterface,
                                                  BlockPos moduleCouplerOverride, boolean chunksLoaded,
                                                  BlockPos modulePos) throws Exception {
        return formedFixture(hostId, moduleId, hostFormed, moduleFormed, sharedInterface,
                moduleCouplerOverride, chunksLoaded, modulePos, new BlockPos(11, 64, 10));
    }

    private static FormationFixture formedFixture(ResourceLocation hostId, ResourceLocation moduleId, boolean hostFormed,
                                                  boolean moduleFormed, boolean sharedInterface,
                                                  BlockPos moduleCouplerOverride, boolean chunksLoaded,
                                                  BlockPos modulePos, BlockPos moduleNormal) throws Exception {
        MachineRegistry.clearForTesting();
        BlockPos couplerPos = new BlockPos(10, 64, 10);
        BlockPos hostPos = new BlockPos(10, 64, 8);
        BlockPos sharedNormal = new BlockPos(11, 64, 10);
        BlockPos hostInterface = sharedInterface ? new BlockPos(12, 64, 10) : new BlockPos(12, 64, 9);
        BlockPos moduleInterface = new BlockPos(12, 64, 10);
        BlockPos moduleCoupler = moduleCouplerOverride == null ? couplerPos : moduleCouplerOverride;

        DynamicMachine hostMachine = machine(hostId, MachineRole.HOST, Set.of(MODULE_ID), hostPos, couplerPos, sharedNormal, hostInterface);
        DynamicMachine moduleMachine = machine(moduleId, MachineRole.MODULE, Set.of(), modulePos, moduleCoupler, moduleNormal, moduleInterface);
        MachineControllerBlockEntity host = controller(hostPos, hostMachine, hostFormed);
        MachineControllerBlockEntity module = controller(modulePos, moduleMachine, moduleFormed);
        ModuleCouplerBlockEntity coupler = new ModuleCouplerBlockEntity(couplerPos, ModBlocks.MODULE_BRIDGE.get().defaultBlockState());
        Map<BlockPos, Block> blocks = new LinkedHashMap<>();
        blocks.put(hostPos, controllerBlock(hostId));
        blocks.put(modulePos, controllerBlock(moduleId));
        blocks.put(couplerPos, ModBlocks.MODULE_BRIDGE.get());
        blocks.put(moduleCoupler, ModBlocks.MODULE_BRIDGE.get());
        blocks.put(sharedNormal, Blocks.STONE);
        blocks.put(moduleNormal, Blocks.STONE);
        blocks.put(hostInterface, ModBlocks.SMART_INTERFACE.get());
        blocks.put(moduleInterface, ModBlocks.SMART_INTERFACE.get());
        TestServerLevel level = serverLevel(blocks, List.of(host, module, coupler), true);
        RuntimeTestFixtures.installWorkers(level, MachineAsyncCoordinator.forTesting(Runnable::run));
        RuntimeTestFixtures.attachLevel(host, level);
        RuntimeTestFixtures.attachLevel(module, level);
        coupler.setLevel(level);
        if (hostFormed) host.assemblyPattern(hostMachine, 1).pattern().forEach((relative, predicate) ->
                assertThat(predicate.matches(level.getBlockState(hostPos.offset(relative))))
                        .as("host pattern at " + relative).isTrue());
        if (hostFormed) StructureClaimRegistry.get(level).claim(hostPos, List.of());
        if (moduleFormed) StructureClaimRegistry.get(level).claim(modulePos, List.of());
        if (hostFormed) {
            host.tickStructure(level, hostPos);
            MachineAsyncCoordinator.get(level).pumpMainThreadSteps();
            assertThat(host.structureSnapshot().formed()).as("host " + host.structureSnapshot()).isTrue();
        }
        if (moduleFormed) {
            module.tickStructure(level, modulePos);
            MachineAsyncCoordinator.get(level).pumpMainThreadSteps();
            assertThat(module.structureSnapshot().formed()).as("module " + module.structureSnapshot()).isTrue();
        }
        // The unavailable-chunk case validates an already formed machine after unload.
        level.chunksLoaded = chunksLoaded;
        return new FormationFixture(level, host, module, coupler, hostPos, modulePos, couplerPos);
    }

    private static DynamicMachine machine(ResourceLocation id, MachineRole role, Set<ResourceLocation> acceptedModules,
                                          BlockPos controllerPos, BlockPos couplerWorldPos,
                                          BlockPos normalWorldPos, BlockPos interfaceWorldPos) {
        Map<BlockPos, BlockPredicate> pattern = new LinkedHashMap<>();
        pattern.put(couplerWorldPos.subtract(controllerPos), BlockPredicate.machineCoupler());
        pattern.put(normalWorldPos.subtract(controllerPos), new BlockPredicate.OfBlock(Blocks.STONE));
        pattern.put(interfaceWorldPos.subtract(controllerPos), new BlockPredicate.OfBlock(ModBlocks.SMART_INTERFACE.get()));
        return new DynamicMachine(id, id.toString(), new BlockArray(pattern)).withRole(role, acceptedModules);
    }

    private static MachineControllerBlockEntity controller(BlockPos pos, Machine machine, boolean formed) throws Exception {
        if (MachineRegistry.getMachine(machine.registryName()) == null) MachineRegistry.register(machine);
        BlockState state = ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH)
                .setValue(MachineControllerBlock.ROLL_FACING, Direction.NORTH);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controllerEntity(
                MMCR.id("test_cube"), pos, state);
        RuntimeTestFixtures.publishStructure(controller, machine, false);
        return controller;
    }

    private static void publishFormed(MachineControllerBlockEntity controller, Machine machine) throws Exception {
        Field runtimeField = MachineControllerBlockEntity.class.getDeclaredField("runtime");
        runtimeField.setAccessible(true);
        MachineControllerRuntime runtime = (MachineControllerRuntime) runtimeField.get(controller);
        Method publishFormationState = MachineControllerRuntime.class.getDeclaredMethod("publishFormationState",
                Machine.class, BlockArray.class, CompiledMachinePattern.class,
                Direction.class, Direction.class, int.class, Map.class);
        publishFormationState.setAccessible(true);
        publishFormationState.invoke(runtime, machine, machine.pattern(), MachinePatternCompiler.compile(machine),
                Direction.SOUTH, Direction.NORTH, 1, Map.of());
    }

    private static MachineControllerBlock controllerBlock(ResourceLocation machineId) throws Exception {
        MachineControllerBlock block = (MachineControllerBlock) unsafe().allocateInstance(MachineControllerBlock.class);
        setField(MachineControllerBlock.class, block, "machineId", machineId);
        setField(BlockBehaviour.class, block, "properties", Blocks.IRON_BLOCK.properties());
        var builder = new StateDefinition.Builder<Block, BlockState>(block);
        builder.add(MachineControllerBlock.FACING, MachineControllerBlock.ROLL_FACING,
                MachineControllerBlock.FORMED, MachineControllerBlock.ACTIVE);
        var stateDefinition = builder.create(Block::defaultBlockState, BlockState::new);
        setField(Block.class, block, "stateDefinition", stateDefinition);
        setField(Block.class, block, "defaultBlockState", stateDefinition.any()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH)
                .setValue(MachineControllerBlock.ROLL_FACING, Direction.NORTH)
                .setValue(MachineControllerBlock.FORMED, false)
                .setValue(MachineControllerBlock.ACTIVE, false));
        return block;
    }

    private static TestServerLevel serverLevel(Map<BlockPos, Block> blocks, List<BlockEntity> blockEntities,
                                               boolean chunksLoaded) throws Exception {
        TestServerLevel level = (TestServerLevel) unsafe().allocateInstance(TestServerLevel.class);
        setField(TestServerLevel.class, level, "blocks", new HashMap<>(blocks.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().defaultBlockState()))));
        setField(TestServerLevel.class, level, "blockEntities", blockEntities.stream()
                .collect(Collectors.toMap(BlockEntity::getBlockPos, entity -> entity)));
        setField(TestServerLevel.class, level, "chunksLoaded", chunksLoaded);
        setField(TestServerLevel.class, level, "gameTime", 1L);
        setField(TestServerLevel.class, level, "unavailableChunks", new HashSet<ChunkPos>());
        TestChunkCache chunkSource = (TestChunkCache) unsafe().allocateInstance(TestChunkCache.class);
        chunkSource.level = level;
        setField(ServerLevel.class, level, "chunkSource", chunkSource);
        setField(ServerLevel.class, level, "players", List.of());
        setField(Level.class, level, "dimension", Level.OVERWORLD);
        return level;
    }

    private static sun.misc.Unsafe unsafe() throws ReflectiveOperationException {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        return (sun.misc.Unsafe) unsafeField.get(null);
    }

    private static void setField(Class<?> declaringClass, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = declaringClass.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /** @author howxu <dev@howxu.cn> */
    private static class TestChunkCache extends ServerChunkCache {
        private TestServerLevel level;

        private TestChunkCache() {
            super(null, null, null, null, null, null, 0, 0, false, null, null, null);
        }

        @Override public LevelChunk getChunkNow(int x, int z) {
            if (level.rejectWorldQueries) throw new AssertionError("Unexpected chunk query");
            if (!level.chunksLoaded || level.unavailableChunks.contains(new ChunkPos(x, z))) return null;
            try {
                TestChunk chunk = (TestChunk) unsafe().allocateInstance(TestChunk.class);
                chunk.level = level;
                return chunk;
            } catch (ReflectiveOperationException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    /** @author howxu <dev@howxu.cn> */
    private static class TestChunk extends LevelChunk {
        private TestServerLevel level;

        private TestChunk() {
            super(null, new ChunkPos(0, 0));
        }

        @Override public BlockEntity getBlockEntity(BlockPos pos) {
            return level.getBlockEntity(pos);
        }
    }

    private record FormationFixture(TestServerLevel level, MachineControllerBlockEntity host,
                                    MachineControllerBlockEntity module, ModuleCouplerBlockEntity coupler,
                                    BlockPos hostPos, BlockPos modulePos, BlockPos couplerPos) {
    }

    private static class TestServerLevel extends ServerLevel {
        private Map<BlockPos, BlockState> blocks;
        private Map<BlockPos, BlockEntity> blockEntities;
        private boolean chunksLoaded;
        private long gameTime;
        private boolean rejectWorldQueries;
        private Set<ChunkPos> unavailableChunks;

        private TestServerLevel() {
            super(null, null, null, null, null, null, null, false, 0L, List.of(), false, null);
        }

        private void checkWorldQuery(BlockPos pos) {
            if (rejectWorldQueries || unavailableChunks.contains(new ChunkPos(pos))) {
                throw new AssertionError("Unexpected world query at " + pos);
            }
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            checkWorldQuery(pos);
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override public BlockEntity getBlockEntity(BlockPos pos) {
            checkWorldQuery(pos);
            return blockEntities.get(pos);
        }

        @Override public boolean setBlock(BlockPos pos, BlockState state, int flags) {
            blocks.put(pos, state);
            BlockEntity blockEntity = blockEntities.get(pos);
            if (blockEntity != null) {
                try {
                    setField(BlockEntity.class, blockEntity, "blockState", state);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError("Unable to update block entity state", e);
                }
            }
            return true;
        }

        @Override public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {
        }

        @Override public boolean hasChunk(int chunkX, int chunkZ) {
            return chunksLoaded;
        }

        @Override public void blockEntityChanged(BlockPos pos) {
        }

        @Override public long getGameTime() {
            return gameTime;
        }
    }
}
