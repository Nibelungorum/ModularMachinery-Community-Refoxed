package cn.howxu.mmcr.test;

import cn.howxu.mmcr.api.recipe.helper.CraftingStatus;
import net.neoforged.neoforge.transfer.item.ItemResource;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.internal.runtime.FactoryRuntime;
import net.minecraft.world.item.ItemStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.HolderLookup;
import net.minecraft.util.ProblemReporter;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.TagValueInput;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.tile.MachineControllerRuntime;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.CapabilityListenerHolder;

import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilityRequest;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.TickFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickContext;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickResult;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.FactoryThreadSpec;
import cn.howxu.mmcr.api.machine.MachineAppearanceSpec;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.PortTierRequirementSpec;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.recipe.MachineComponent;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.RecipeSearchResult;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.capability.CapabilityFactories;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet;
import cn.howxu.mmcr.internal.recipe.RecipeSearchPlanner;
import cn.howxu.mmcr.internal.tile.StructureCheckSchedule;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.EnergyOutputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.FactorySchedulerBlockEntity;
import cn.howxu.mmcr.internal.tile.FluidInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.FluidOutputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.registry.ModBlockEntities;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.PlayerMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Creates real controller and capability owners for final runtime tests.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class RuntimeTestFixtures {
    private RuntimeTestFixtures() {
    }

    public static MachineControllerBlockEntity controller(Identifier machineId, IOPortBlockEntity... ports) {
        MachineControllerBlockEntity controller = controllerEntity(machineId, BlockPos.ZERO);
        BlockPos controllerPos = controller.getBlockPos();

        Map<BlockPos, Block> blocks = new HashMap<>();
        blocks.put(controllerPos, ModBlocks.controllerFor(machineId).get());
        List<BlockEntity> entities = new ArrayList<>(List.of(controller));
        for (IOPortBlockEntity port : ports) {
            blocks.put(port.getBlockPos(), ModBlocks.BLOCKS.get(port.kind().id()).get());
            entities.add(port);
        }

        var level = LevelStub.create(blocks, entities);
        controller.setLevel(level);
        for (IOPortBlockEntity port : ports) port.setLevel(level);

        List<ProcessingComponent> components = new ArrayList<>();
        for (IOPortBlockEntity port : ports) {
            components.add(new ProcessingComponent(new MachineComponent(port.kind(), port.ioType()), port,
                    port.getBlockPos(), port.getBlockPos(), (String) null));
        }
        controller.componentRuntime().replaceComponents(components);
        controller.setMachine(new DynamicMachine(machineId, "runtime test", new BlockArray(Map.of())));
        controller.refreshModuleConnectionState();
        return controller;
    }

    /** A physically bound port exposing a test storage through the normal capability/routing discovery path. */
    public static IOPortBlockEntity capabilityPort(BlockPos pos, MachineCapability capability) {
        var snapshot = new CapabilitySnapshot(List.of(capability));
        if (capability.directions().supports(IOType.INPUT)) {
            return new ItemInputBusBlockEntity(pos, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState()) {
                @Override public CapabilitySnapshot capabilitySnapshot() { return snapshot; }
            };
        }
        return new ItemOutputBusBlockEntity(pos, ModBlocks.BLOCKS.get("item_output_bus").get().defaultBlockState()) {
            @Override public CapabilitySnapshot capabilitySnapshot() { return snapshot; }
        };
    }

    /** A scoped phase callback on an actual port; other controllers in the Level are unaffected. */
    public static IOPortBlockEntity tickPort(BlockPos pos, TickFacet facet) {
        record PhasePort(TickFacet callback) implements MachineCapability, TickFacet {
            public CapabilityType type() { return new CapabilityType(MMCR.id("test_tick")); }
            public CapabilityDirections directions() { return CapabilityDirections.input(); }
            public CapabilityView view() { return CapabilityFactories.view(type(), directions(), Set.of(TickFacet.class)); }
            public CapabilityOperation prepare(CapabilityRequest request) { throw new UnsupportedOperationException(); }
            public CapabilityTickResult plan(CapabilityTickContext context) { return callback.plan(context); }
        }
        return capabilityPort(pos, new PhasePort(facet));
    }

    public static BlockArray portPattern(BlockEntity... ports) {
        Map<BlockPos, BlockPredicate> pattern = new HashMap<>();
        for (var port : ports) pattern.put(port.getBlockPos(), new BlockPredicate.OfBlock(port.getBlockState().getBlock()));
        return new BlockArray(pattern);
    }

    /** Use a separate machine ID for the supplied pattern; test_cube already has compiled casing stages. */
    public static MachineControllerBlockEntity formedController(Machine machine, BlockEntity... ports) {
        registerRecipePool(machine.registryName());
        var blockId = MMCR.id("test_cube");
        var state = ModBlocks.controllerFor(blockId).get().defaultBlockState().setValue(MachineControllerBlock.FACING, Direction.SOUTH);
        var controller = controllerEntity(blockId, BlockPos.ZERO, state);
        formStructureWithComponents(controller, machine, ports);
        return controller;
    }

    /** Forms and binds the physical scheduler above the controller, with separate lane and copy limits. */
    public static MachineControllerBlockEntity formedFactory(Identifier id, int lanes, long parallelism, IOPortBlockEntity... ports) {
        return formedFactory(id, lanes, parallelism, List.of(), ports);
    }

    public static MachineControllerBlockEntity formedFactory(Identifier id, int lanes, long parallelism,
                                                             List<FactoryThreadSpec> cores, IOPortBlockEntity... ports) {
        var components = new ArrayList<BlockEntity>(List.of(ports));
        components.add(new FactorySchedulerBlockEntity(BlockPos.ZERO.above(), ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState()));
        var blocks = components.toArray(BlockEntity[]::new);
        var machine = new DynamicMachine(id, id.getPath(), portPattern(blocks), MachineControllerSpec.defaultsFor(id),
                MachineAppearanceSpec.defaults(), PortRequirementSpec.none(), PortTierRequirementSpec.none(), List.of(),
                Map.of(), parallelism, parallelism > 1, true, lanes, cores);
        var owner = formedController(machine, blocks);
        if (parallelism > 1) {
            owner.componentRuntime().setAllowedModifierIds(Set.of(Identifier.parse("parallelism")));
            owner.componentRuntime().replaceModifiers(Map.of("parallelism", List.of(
                    MachineModifier.numeric("parallelism", "machine", parallelism - 1D, "add", false))));
            republish(owner);
        }
        if (!owner.hasFactoryController()) throw new AssertionError("Scheduler did not bind to " + id);
        return owner;
    }

    /** Places another real controller in this test world, allowing the structure scan to discover shared ports. */
    public static MachineControllerBlockEntity formNeighbor(MachineControllerBlockEntity anchor, Identifier machineId,
                                                             BlockPos pos, IOPortBlockEntity... ports) {
        Map<BlockPos, BlockPredicate> pattern = new HashMap<>();
        for (var port : ports) pattern.put(port.getBlockPos().subtract(pos), new BlockPredicate.OfBlock(port.getBlockState().getBlock()));
        return formNeighbor(anchor, new DynamicMachine(machineId, machineId.getPath(), new BlockArray(pattern)), pos, ports);
    }

    public static MachineControllerBlockEntity formNeighbor(MachineControllerBlockEntity anchor, Machine machine,
                                                             BlockPos pos, BlockEntity... ports) {
        registerRecipePool(machine.registryName());
        var level = (ServerLevel) anchor.getLevel();
        var block = MMCR.id("test_cube");
        var controller = controllerEntity(block, pos, ModBlocks.controllerFor(block).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        level.setBlock(pos, controller.getBlockState(), 3);
        replaceBlockEntity(anchor, controller);
        for (var port : ports) {
            level.setBlock(port.getBlockPos(), port.getBlockState(), 3);
            replaceBlockEntity(anchor, port);
        }
        controller.setMachine(machine);
        controller.onLoad();
        controller.requestImmediateStructureCheck();
        StructureCheckSchedule.dispatchDue(level);
        MachineAsyncCoordinator.get(level).pumpMainThreadSteps();
        if (!controller.currentStructureSnapshot().formed()) throw new AssertionError("Unformed neighbor: " + controller.currentStructureSnapshot());
        return controller;
    }

    public static RecipeSearchResult materialMatch(MachineControllerBlockEntity controller, MachineRecipe recipe) {
        var request = AsyncRequirementPlanner.captureRecipeSearch(controller.executionRuntimeSnapshot(), List.of(recipe), 1L,
                controller.componentRuntime().capabilitySnapshot(), controller.componentRuntime().modifierList(),
                RecipeRegistry.catalogForPool(controller.currentRecipePoolId()).version(), new EffectiveRecipeSet.Cache());
        var planner = request.newPlanner();
        var outcome = planner.advance(1);
        while (outcome instanceof RecipeSearchPlanner.NeedsProof proof) {
            planner.acceptProof(request.prove(proof.request()));
            outcome = planner.advance(1);
        }
        var batch = request.result(outcome);
        if (batch.matches().size() != 1) throw new AssertionError("No material match for " + recipe.id() + ": " + batch);
        return batch.matches().getFirst();
    }

    public static MachineControllerBlockEntity controllerEntity(Identifier machineId, BlockPos pos) {
        return controllerEntity(machineId, pos, ModBlocks.controllerFor(machineId).get().defaultBlockState());
    }

    public static MachineControllerBlockEntity controllerEntity(Identifier machineId, BlockPos pos, BlockState state) {
        BlockEntity entity = ModBlockEntities.controllerFor(machineId).get().create(pos, state);
        if (!(entity instanceof MachineControllerBlockEntity controller)) {
            throw new AssertionError("Expected a machine controller block entity");
        }
        return controller;
    }

    public static void attachLevel(MachineControllerBlockEntity controller, Level level) {
        controller.setLevel(level);
    }

    /** Returns the real attached base runtime, rather than creating an unattached test lane. */
    public static CraftingRuntime craftingRuntime(MachineControllerBlockEntity controller) {
        return controllerRuntime(controller).craftingRuntime();
    }

    public static MachineControllerRuntime controllerRuntime(MachineControllerBlockEntity controller) {
        try {
            Field field = MachineControllerBlockEntity.class.getDeclaredField("runtime");
            field.setAccessible(true);
            return (MachineControllerRuntime) field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to access attached controller runtime", exception);
        }
    }

    public static void replaceBlockEntity(MachineControllerBlockEntity controller, BlockEntity replacement) {
        if (!(controller.getLevel() instanceof TestServerLevel level)) {
            throw new IllegalArgumentException("Unexpected test level");
        }
        replacement.setLevel(level);
        level.blockEntities.put(replacement.getBlockPos(), replacement);
    }

    public static void registerRecipePool(Identifier recipePoolId) {
        if (MachineRegistry.containsRecipePool(recipePoolId)) return;
        if (!MachineDefinitions.isRegistryPhaseOpen()) MachineDefinitions.beginRegistryPhase();
        if (MachineDefinitions.getRegistration(recipePoolId) == null) {
            MachineDefinitions.register(MachineRegistration.builder(recipePoolId).build());
        }
    }

    public static void publishStructure(MachineControllerBlockEntity controller, Machine machine, boolean formed) {
        controller.setMachine(machine);
        controller.setFormed(formed);
    }

    public static void republish(MachineControllerBlockEntity controller) {
        controller.setFormed(controller.structureSnapshot().formed());
    }

    public static void formStructure(MachineControllerBlockEntity controller, Machine machine) {
        formStructure(controller, machine, 1);
    }

    public static void formStructure(MachineControllerBlockEntity controller, Machine machine, int stageNumber) {
        formStructureWithComponents(controller, machine, stageNumber);
    }

    public static void formStructureWithComponents(MachineControllerBlockEntity controller, Machine machine,
                                                   BlockEntity... components) {
        formStructureWithComponents(controller, machine, 1, components);
    }

    public static void formStructureWithComponents(MachineControllerBlockEntity controller, Machine machine,
                                                   int stageNumber, BlockEntity... components) {
        ServerLevel level = attachStructureLevel(controller, machine, stageNumber, components);
        controller.onLoad();
        StructureCheckSchedule.dispatchDue(level);
        MachineAsyncCoordinator.get(level).pumpMainThreadSteps();
        for (int tick = 0; tick < 32 && !controller.structureSnapshot().formed(); tick++) runLevelTick(level);
        if (!controller.structureSnapshot().formed()) {
            throw new AssertionError("Unable to form test structure: " + controller.structureSnapshot());
        }
    }

    public static ServerLevel attachStructureLevel(MachineControllerBlockEntity controller, Machine machine,
                                                   int stageNumber, BlockEntity... components) {
        controller.setMachine(machine);
        TestServerLevel level = newTestServerLevel(controller, machine, stageNumber, List.of(components));
        controller.setLevel(level);
        for (BlockEntity component : components) component.setLevel(level);
        return level;
    }

    public static List<BlockPos> recordBlockReads(ServerLevel level) {
        var fixture = (TestServerLevel) level;
        fixture.blockReads = new ArrayList<>();
        return fixture.blockReads;
    }

    @SuppressWarnings("unchecked")
    public static void installWorkers(ServerLevel level, MachineAsyncCoordinator coordinator) throws ReflectiveOperationException {
        var field = MachineAsyncCoordinator.class.getDeclaredField("COORDINATORS");
        field.setAccessible(true);
        ((Map<ServerLevel, MachineAsyncCoordinator>) field.get(null)).put(level, coordinator);
    }

    public static List<ChunkPos> recordLoadedChunkLookups(ServerLevel level) {
        var cache = (TestChunkCache) level.getChunkSource();
        cache.lookups = new ArrayList<>();
        return cache.lookups;
    }

    /** Exposes a neighboring capability in the same isolated world as the formed controller. */
    public static <T, C> void setCapability(ServerLevel level, BlockCapability<T, C> capability, BlockPos pos, T value) {
        var fixture = (TestServerLevel) level;
        fixture.capabilities.computeIfAbsent(capability, ignored -> new HashMap<>()).put(pos.immutable(), value);
    }

    public static void setLoadedChunks(Level level, Set<Long> loadedChunks) {
        if (!(level instanceof TestServerLevel testLevel)) throw new IllegalArgumentException("Unexpected test level");
        testLevel.loadedChunks = Set.copyOf(loadedChunks);
    }

    public static void setOverworldTime(Level level, long time) {
        ((TestServerLevel) level).overworldTime = time;
    }

    public static void advanceGameTime(Level level) {
        if (!(level instanceof TestServerLevel testLevel)) throw new IllegalArgumentException("Unexpected test level");
        testLevel.gameTime = Math.max(1L, testLevel.gameTime) + 1L;
    }

    /** Pre precedes tickTime. Call endLevelTick again without a new Pre to exercise duplicate Posts. */
    public static void beginLevelTick(ServerLevel level, boolean running) {
        level.tickRateManager().setFrozen(!running);
        level.tickRateManager().tick();
        LevelTickFireEvents.onLevelPreTick(new LevelTickEvent.Pre(() -> true, level));
        if (level.tickRateManager().runsNormally()) advanceGameTime(level);
    }

    public static void endLevelTick(ServerLevel level) {
        LevelTickFireEvents.onLevelTick(new LevelTickEvent.Post(() -> true, level));
    }

    /** A complete running Level tick in the isolated JUnit world, not a per-recipe advance. */
    public static void runLevelTick(ServerLevel level) {
        beginLevelTick(level, true);
        endLevelTick(level);
    }

    public static void setDirectSignal(Level level, BlockPos pos, int signal) {
        if (!(level instanceof TestServerLevel testLevel)) throw new IllegalArgumentException("Unexpected test level");
        testLevel.directSignals.put(pos, signal);
    }

    private static TestServerLevel newTestServerLevel(MachineControllerBlockEntity controller, Machine machine,
                                                       int stageNumber, List<BlockEntity> components) {
        try {
            TestServerLevel level = (TestServerLevel) unsafe().allocateInstance(TestServerLevel.class);
            Map<BlockPos, BlockEntity> blockEntities = new HashMap<>();
            blockEntities.put(controller.getBlockPos(), controller);
            for (BlockEntity component : components) blockEntities.put(component.getBlockPos(), component);
            setField(TestServerLevel.class, level, "blockEntities", blockEntities);
            level.capabilities = new HashMap<>();
            setField(Level.class, level, "random", RandomSource.create(0L));
            setField(TestServerLevel.class, level, "tickRateManager", new TickRateManager());
            Map<BlockPos, BlockState> blocks = new HashMap<>();
            setField(TestServerLevel.class, level, "directSignals", new HashMap<>());
            blocks.put(controller.getBlockPos(), controller.getBlockState());
            controller.assemblyPattern(machine, stageNumber).pattern().forEach((relative, predicate) ->
                    predicate.preferredState().ifPresent(state -> blocks.put(controller.getBlockPos().offset(relative), state)));
            setField(TestServerLevel.class, level, "blocks", blocks);
            TestChunk chunk = (TestChunk) unsafe().allocateInstance(TestChunk.class);
            chunk.owner = level;
            TestChunkCache cache = (TestChunkCache) unsafe().allocateInstance(TestChunkCache.class);
            cache.chunk = chunk;
            ChunkMap chunkMap = (ChunkMap) unsafe().allocateInstance(ChunkMap.class);
            setField(ChunkMap.class, chunkMap, "playerMap", new PlayerMap());
            setField(ServerChunkCache.class, cache, "chunkMap", chunkMap);
            setField(ServerLevel.class, level, "chunkSource", cache);
            installWorkers(level, MachineAsyncCoordinator.forTesting(Runnable::run));
            setField(ServerLevel.class, level, "players", List.of());
            setField(ServerLevel.class, level, "capListenerHolder", new CapabilityListenerHolder());
            setField(Level.class, level, "dimension", Level.OVERWORLD);
            setField(Level.class, level, "registryAccess", RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
            return level;
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to create server level fixture", exception);
        }
    }

    private static sun.misc.Unsafe unsafe() throws ReflectiveOperationException {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        return (sun.misc.Unsafe) unsafeField.get(null);
    }

    private static void setField(Class<?> declaringClass, Object target, String name, Object value)
            throws ReflectiveOperationException {
        Field field = declaringClass.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    public static ItemInputBusBlockEntity itemInput(BlockPos pos) {
        return create("item_input_bus", pos, ItemInputBusBlockEntity.class);
    }

    public static ItemOutputBusBlockEntity itemOutput(BlockPos pos) {
        return create("item_output_bus", pos, ItemOutputBusBlockEntity.class);
    }

    public static FluidInputHatchBlockEntity fluidInput(BlockPos pos) {
        return create("fluid_input_hatch", pos, FluidInputHatchBlockEntity.class);
    }

    public static FluidOutputHatchBlockEntity fluidOutput(BlockPos pos) {
        return create("fluid_output_hatch", pos, FluidOutputHatchBlockEntity.class);
    }

    public static EnergyInputHatchBlockEntity energyInput(BlockPos pos) {
        return create("energy_input_hatch", pos, EnergyInputHatchBlockEntity.class);
    }

    public static EnergyOutputHatchBlockEntity energyOutput(BlockPos pos) {
        return create("energy_output_hatch", pos, EnergyOutputHatchBlockEntity.class);
    }

    private static <T extends IOPortBlockEntity> T create(String kind, BlockPos pos, Class<T> type) {
        BlockEntity entity = ModBlockEntities.BES.get(kind).get().create(pos, ModBlocks.BLOCKS.get(kind).get().defaultBlockState());
        if (!type.isInstance(entity)) throw new AssertionError("Expected " + type.getSimpleName());
        return type.cast(entity);
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private static final class TestChunkCache extends ServerChunkCache {
        private TestChunk chunk;
        private List<ChunkPos> lookups;

        private TestChunkCache() {
            super(null, null, null, null, null, null, 0, 0, false, null, null);
        }

        @Override public LevelChunk getChunkNow(int x, int z) {
            if (lookups != null) lookups.add(new ChunkPos(x, z));
            return chunk.owner.hasChunk(x, z) ? chunk : null;
        }
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private static final class TestChunk extends LevelChunk {
        private TestServerLevel owner;

        private TestChunk() { super(null, new ChunkPos(0, 0)); }

        @Override public BlockEntity getBlockEntity(BlockPos pos) { return owner.getBlockEntity(pos); }
        @Override public void removeBlockEntity(BlockPos pos) { owner.blockEntities.remove(pos); }
        @Override public BlockState getBlockState(BlockPos pos) { return owner.getBlockState(pos); }
    }

    private static final class TestServerLevel extends ServerLevel {
        private static final RecipeManager RECIPE_MANAGER = new RecipeManager(RegistryAccess.EMPTY);
        private Map<BlockPos, BlockEntity> blockEntities;
        private Map<BlockPos, BlockState> blocks;
        private List<BlockPos> blockReads;
        private Map<BlockCapability<?, ?>, Map<BlockPos, Object>> capabilities;
        private Map<BlockPos, Integer> directSignals = new HashMap<>();
        private Set<Long> loadedChunks;
        private long gameTime;
        private long overworldTime;
        private TickRateManager tickRateManager;

        private TestServerLevel() {
            super(null, null, null, null, Level.OVERWORLD, null, false, 0L, List.of(), false);
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            if (blockReads != null) blockReads.add(pos.immutable());
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override public BlockEntity getBlockEntity(BlockPos pos) {
            return blockEntities.get(pos);
        }

        @SuppressWarnings("unchecked")
        @Override public <T, C> T getCapability(BlockCapability<T, C> capability, BlockPos pos, C context) {
            var value = capabilities.getOrDefault(capability, Map.of()).get(pos);
            return value != null ? (T) value : super.getCapability(capability, pos, context);
        }

        @Override public int getDirectSignalTo(BlockPos pos) {
            return directSignals.getOrDefault(pos, 0);
        }

        @Override public boolean setBlock(BlockPos pos, BlockState state, int flags) {
            blocks.put(pos, state);
            return true;
        }

        @Override public boolean hasChunk(int chunkX, int chunkZ) {
            return loadedChunks == null || loadedChunks.contains(LevelStub.chunkKey(chunkX, chunkZ));
        }

        @Override public long getGameTime() { return Math.max(1L, gameTime); }
        @Override public long getOverworldClockTime() { return overworldTime; }

        @Override public TickRateManager tickRateManager() { return tickRateManager; }

        @Override public RecipeManager recipeAccess() {
            return RECIPE_MANAGER;
        }

        @Override public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {
        }

        @Override public void blockEntityChanged(BlockPos pos) {
        }
    }


    public static void setItem(ResourceStorage<ItemResource> storage, int slot, ItemStack stack, long count) {
        try (var tx = Transaction.openRoot()) {
            var old = storage.resource(slot);
            if (old != null && !old.isEmpty()) storage.extract(slot, old, storage.amount(slot), tx);
            if (count > 0 && storage.insert(slot, ItemResource.of(stack), count, tx) != count)
                throw new AssertionError("Item fixture did not fit in slot " + slot);
            tx.commit();
        }
    }

    public static ItemStack stack(ResourceStorage<ItemResource> storage, int slot) {
        var item = storage.resource(slot);
        return item == null ? ItemStack.EMPTY : item.toStack((int) Math.min(Integer.MAX_VALUE, storage.amount(slot)));
    }

    public static long forceExtract(ResourceStorage<ItemResource> storage, int slot, long count, boolean simulate) {
        try (var tx = Transaction.openRoot()) {
            var item = storage.resource(slot);
            long moved = item == null ? 0 : storage.extract(slot, item, count, tx);
            if (!simulate) tx.commit();
            return moved;
        }
    }

    public static long forceInsert(ResourceStorage<ItemResource> storage, int slot, ItemStack stack, long count, boolean simulate) {
        try (var tx = Transaction.openRoot()) {
            long moved = storage.insert(slot, ItemResource.of(stack), count, tx);
            if (!simulate) tx.commit();
            return moved;
        }
    }

    public static ItemStack extractItem(ResourceStorage<ItemResource> storage, int slot, int count, boolean simulate) {
        var item = storage.resource(slot);
        return item == null ? ItemStack.EMPTY : item.toStack((int) forceExtract(storage, slot, count, simulate));
    }

    public static ItemStack insertItem(ResourceStorage<ItemResource> storage, int slot, ItemStack stack, boolean simulate) {
        int moved = (int) forceInsert(storage, slot, stack, stack.getCount(), simulate);
        return stack.copyWithCount(stack.getCount() - moved);
    }

    public static void save(CraftingRuntime lane, CompoundTag tag, HolderLookup.Provider registries) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
        lane.save(output);
        tag.merge(output.buildResult());
    }

    public static void save(FactoryRuntime factory, CompoundTag tag, HolderLookup.Provider registries) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
        factory.save(output);
        tag.merge(output.buildResult());
    }

    public static ValueInput input(CompoundTag tag, HolderLookup.Provider registries) {
        return TagValueInput.create(ProblemReporter.DISCARDING, registries, tag);
    }

    /** Submit a single candidate; an uncontested fixture receives its receipt inline. */
    public static CraftingStatus submit(CraftingRuntime lane, MachineRecipe recipe, long maximum) {
        lane.submitCandidate(recipe, maximum, null, () -> true, paid -> {});
        return lane.snapshot().status();
    }
}
