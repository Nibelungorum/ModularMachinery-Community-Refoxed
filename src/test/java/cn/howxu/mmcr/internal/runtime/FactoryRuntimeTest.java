package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.controller.ControllerScreenTextScope;
import cn.howxu.mmcr.api.controller.ui.ControllerUiSnapshot;
import cn.howxu.mmcr.api.controller.ui.UiProtocolRegistration;
import cn.howxu.mmcr.client.controller.ui.ControllerUiClientSession;
import cn.howxu.mmcr.internal.menu.ControllerMenuOpenData;
import cn.howxu.mmcr.internal.menu.FactoryControllerMenu;
import cn.howxu.mmcr.internal.network.ui.ControllerUiPayloadCodec;
import cn.howxu.mmcr.internal.network.ui.PktControllerUiSnapshotPayload;
import cn.howxu.mmcr.internal.runtime.ui.ControllerUiSnapshotData;
import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.api.machine.PortTierRequirementSpec;
import cn.howxu.mmcr.api.recipe.MachineComponent;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.capability.plan.CapabilityRequests;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilityRequest;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.TickFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickContext;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickPhase;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickResult;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.FactoryThreadSpec;
import cn.howxu.mmcr.api.machine.MachineAppearanceSpec;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.definition.RecipeStartContext;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.internal.api.facade.machine.MachineAdapters;
import cn.howxu.mmcr.publicapi.behavior.RecipeTickContext;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.machine.MachineRole;
import cn.howxu.mmcr.api.machine.RecipeFailureActions;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.modifier.ModifierRegistry;
import cn.howxu.mmcr.api.recipe.ParallelTier;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirement;
import cn.howxu.mmcr.internal.capability.ItemBusCapability;
import cn.howxu.mmcr.internal.capability.CapabilityFactories;
import cn.howxu.mmcr.internal.capability.EnergyHatchCapability;
import cn.howxu.mmcr.internal.multiblock.ComponentClaimPolicy;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.ParallelControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.UpgradeBusBlockEntity;
import cn.howxu.mmcr.internal.port.UpgradeBusSize;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.ExtendedItemBusBlockEntity;
import cn.howxu.mmcr.internal.tile.FactorySchedulerBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.internal.tile.MachineControllerRuntime;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.registry.ModItems;
import cn.howxu.mmcr.registry.ModUIs;
import cn.howxu.mmcr.internal.recipe.FactoryRecipeThread;
import cn.howxu.mmcr.internal.recipe.FactorySearchContext;
import cn.howxu.mmcr.internal.recipe.RecipeSearchContextKey;
import cn.howxu.mmcr.internal.recipe.RecipeThread;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.Level;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.fml.config.IConfigSpec;
import com.electronwill.nightconfig.core.CommentedConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.AbstractList;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Final factory runtime behavior tests.
 *
 * @author howxu <dev@howxu.cn>
 */
class FactoryRuntimeTest {
    private static final HolderLookup.Provider EMPTY_LOOKUP = HolderLookup.Provider.create(Stream.empty());
    private ServerThreadTestScope serverThreadScope;

    @Test
    void preparingAndReservedExactStartsShareTheRecipeThreadQuotaWithoutReducingStaticSupport() {
        AtomicReference<FactoryRuntime> owner = new AtomicReference<>();
        AtomicInteger hooks = new AtomicInteger();
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        var original = controller.currentStructureSnapshot().configuredMachine();
        var recipe = MachineRecipe.fromCanonical(MMCR.id("exact_preparing_quota"), MMCR.id("test_cube"), 1,
                List.of(), List.of(), List.of(), 0, 1, false, false, false, Set.of());
        RecipeRegistry.registerStatic(recipe);
        controller.setMachine(new Machine() {
            @Override public Identifier registryName() { return original.registryName(); }
            @Override public BlockArray pattern() { return original.pattern(); }
            @Override public MachineControllerSpec controller() { return original.controller(); }
            @Override public RecipeBehavior behavior() {
                return RecipeBehavior.builder().beforeStart(context -> {
                    hooks.incrementAndGet();
                    assertThat(owner.get().reserveExactPatternStart(recipe, 1L, List.of(), null)).isNull();
                }).build();
            }
        });
        var factory = new FactoryRuntime();
        factory.ensureBaseLane(controller);
        factory.setLaneLimit(4);
        owner.set(factory);
        assertThat(factory.supportsPatternRecipe(recipe)).isTrue();
        var first = factory.reserveExactPatternStart(recipe, 1L, List.of(), null);
        assertThat(first).isNotNull();
        assertThat(hooks).hasValue(1);
        assertThat(factory.supportsPatternRecipe(recipe)).isTrue();
        assertThat(factory.reserveExactPatternStart(recipe, 1L, List.of(), null)).isNull();
        factory.releasePatternStart(first);
        assertThat(factory.reserveExactPatternStart(recipe, 1L, List.of(), null)).isNotNull();
        assertThat(hooks).hasValue(2);
    }

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrap();
        CommentedConfig config = CommentedConfig.inMemory();
        ServerConfig.SPEC.correct(config);
        var constructor = Class.forName("net.neoforged.fml.config.LoadedConfig").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        ServerConfig.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) constructor.newInstance(config, null, null));
    }

    @BeforeEach
    void bootstrapCapabilities() throws Exception {
        // Synthetic gameTime tests use synchronous execution; async lifecycle tests opt in explicitly.
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        serverThreadScope = ServerThreadTestScope.open();
        TestBootstrap.bootstrapCapabilities();
    }

    @AfterEach
    void cleanup() throws Exception {
        try {
            ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
            RecipeRegistry.clearForTesting();
        } finally {
            if (serverThreadScope != null) serverThreadScope.close();
        }
    }

    @Test
    void baseLaneCreationAndLaneLimitProduceImmutablePresentationSlots() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();

        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(3);

        FactorySnapshot snapshot = runtime.snapshot();
        assertThat(runtime.laneCount()).isEqualTo(1);
        assertThat(snapshot.laneLimit()).isEqualTo(3);
        assertThat(snapshot.presentationLanes()).hasSize(3).isUnmodifiable();
        assertThat(snapshot.lanes()).isUnmodifiable();
    }

    @ParameterizedTest
    @EnumSource(MachineWorkMode.class)
    void ratio_upgrades_change_lane_admission_and_batch_size_only_for_new_jobs(MachineWorkMode mode) throws Exception {
        ConfigTestSupport.setMachineWorkMode(mode);
        var id = MMCR.id("scheduling_upgrade_factory");
        var upgrade = MMCR.id("scheduling_upgrade");
        var veto = MMCR.id("scheduling_veto");
        if (MachineDefinitions.getRegistration(id) == null) {
            MachineDefinitions.beginRegistryPhase();
            MachineDefinitions.register(MachineRegistration.builder(id).allowModifier(upgrade).allowModifier(veto).build());
        }
        var controller = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO);
        var scheduler = new FactorySchedulerBlockEntity(BlockPos.ZERO.west(),
                ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
        var bus = new UpgradeBusBlockEntity(UpgradeBusSize.NORMAL, BlockPos.ZERO.east(),
                ModBlocks.BLOCKS.get("upgrade_bus_normal").get().defaultBlockState());
        var parallel = new ParallelControllerBlockEntity(ParallelTier.NORMAL, BlockPos.ZERO.above(),
                ModBlocks.BLOCKS.get("parallel_controller_normal").get().defaultBlockState());
        parallel.setCurrentParallelism(4);
        var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.below());
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 32));
        var pattern = new BlockArray(Map.of(
                BlockPos.ZERO.east(), new BlockPredicate.OfBlock(scheduler.getBlockState().getBlock()),
                BlockPos.ZERO.west(), new BlockPredicate.OfBlock(bus.getBlockState().getBlock()),
                BlockPos.ZERO.above(), new BlockPredicate.OfBlock(parallel.getBlockState().getBlock()),
                BlockPos.ZERO.below(), new BlockPredicate.OfBlock(input.getBlockState().getBlock())));
        var machine = new DynamicMachine(id, id.toString(), pattern, MachineControllerSpec.defaultsFor(id),
                PortRequirementSpec.none(), List.of(), Map.of(), 5, true, true, 1);
        RuntimeTestFixtures.formStructureWithComponents(controller, machine, scheduler, bus, parallel, input);
        var level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        var item = new ItemStack(Items.DIAMOND);
        var effects = new ModifierDefinition(List.of(
                MachineModifier.numeric("parallelism", "machine", 0.5, "add_ratio", false),
                MachineModifier.numeric("factory_threads", "machine", 2, "add_ratio", false),
                MachineModifier.numeric("recipe_threads", "recipe", -0.75, "add_ratio", false),
                MachineModifier.numeric("duration", "input", -0.25, "add_ratio", false)));
        var vetoItem = new ItemStack(Items.REDSTONE);
        var singleBatch = new ModifierDefinition(List.of(MachineModifier.parallelized(false),
                MachineModifier.numeric("factory_threads", "machine", 3, "add_ratio", false)));
        ModifierRegistry.installSnapshot(Map.of(upgrade, effects, veto, singleBatch),
                Map.of(upgrade, List.of(item), veto, List.of(vetoItem)));
        try {
            var recipe = MachineRecipe.fromCanonical(MMCR.id("ratio_lane_admission"), id, 100,
                    List.of(new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY)),
                    List.of(), List.of(), 0, 4, false, true, false, Set.of());
            RecipeRegistry.registerStatic(recipe);
            var factory = controllerFactoryRuntime(controller);
            assertThat(controller.getFactoryController()).isSameAs(scheduler);
            assertThat(controller.getMaxParallelism()).isEqualTo(4);
            assertThat(controller.recipesForMachine()).contains(recipe);
            tickAttachedFactory(controller);
            assertThat(factory.activeRuntimes()).as("%s", factory.snapshot()).hasSize(1);
            var original = factory.activeRuntimes().getFirst();
            assertThat(original.parallelism()).isEqualTo(4);

            setItem(bus.itemStorage(), 0, item);
            tickAttachedFactory(controller);
            assertThat(factory.laneLimit()).isEqualTo(3);
            assertThat(factory.activeRuntimes()).hasSize(3).contains(original).filteredOn(job -> job != original)
                    .allSatisfy(job -> {
                        assertThat(job.totalTick()).isEqualTo(75);
                        assertThat(job.parallelism()).isEqualTo(5);
                    });
            assertThat(original.totalTick()).isEqualTo(100);
            assertThat(original.parallelism()).isEqualTo(4);
            assertThat(input.itemStorage().amount(0)).isEqualTo(32 - 4 - 2 * 5);

            setItem(bus.itemStorage(), 0, ItemStack.EMPTY);
            tickAttachedFactory(controller);
            assertThat(factory.laneLimit()).isOne();
            var running = List.copyOf(factory.activeRuntimes());
            assertThat(running).hasSize(3);
            setItem(bus.itemStorage(), 0, vetoItem);
            tickAttachedFactory(controller);
            assertThat(factory.activeRuntimes()).hasSize(4).containsAll(running).filteredOn(job -> !running.contains(job))
                    .singleElement().satisfies(job -> assertThat(job.parallelism()).isOne());
            assertThat(input.itemStorage().amount(0)).isEqualTo(32 - 4 - 2 * 5 - 1);
        } finally {
            ModifierRegistry.installSnapshot(Map.of());
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void factory_lanes_call_the_same_java_instance_across_recipe_phases() {
        List<String> trace = new ArrayList<>();
        /** @author howxu <dev@howxu.cn> */
        class Heater {
            int heat;
            void heat(RecipeTickContext tick) { trace.add("tick:" + ++heat); }
        }
        var draft = MachineAdapters.machine(MMCR.id("factory_attached_fixture")).recipeBehavior(Heater::new, hooks -> hooks
                .beforeStart((heater, start) -> trace.add("start:" + ++heater.heat))
                .recipeTick(Heater::heat));
        var behavior = (RecipeBehavior) MachineAdapters.unwrap(draft.build()).behavior();
        assertThat(behavior.hasBeforeFinish()).isFalse();
        var controller = attachedFactoryController(RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)), behavior);
        var factory = new FactoryRuntime();
        factory.ensureBaseLane(controller);
        factory.setLaneLimit(2);
        var recipe = RecipeTestSupport.create(MMCR.id("shared_heater"), controller.currentRecipePoolId(),
                20, List.of(), List.of(), List.of(), 0, 2);
        factory.tick(List.of(recipe), 1, 0L);
        assertThat(factory.activeRuntimes()).hasSize(2);
        factory.tick(List.of(recipe), 1, 1L);
        assertThat(trace).containsExactly("start:1", "start:2", "tick:3", "tick:4");
    }

    @Test
    void advancing_an_active_lane_reuses_its_recipe_presentation() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe recipe = recipe("factory_presentation_cache", 20);

        runtime.tick(List.of(recipe), 1);
        runtime.snapshot();
        int presentationBuilds = runtime.presentationBuildCountForTesting();

        runtime.tick(List.of(recipe), 1);
        runtime.snapshot();

        assertThat(runtime.presentationBuildCountForTesting()).isEqualTo(presentationBuilds);
    }

    @Test
    void attached_factory_reuses_tick_observation_while_real_progress_advances() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_observation_reuse"),
                    controller.currentRecipePoolId(), 100, List.of(), List.of());
            RecipeRegistry.registerStatic(recipe);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            tickAttachedFactory(controller);
            tickAttachedFactory(controller);
            CraftingRuntime lane = factoryBaseRuntime(factory);
            int builds = factory.tickObservationBuildCountForTesting();
            tickAttachedFactory(controller); // Consume the transition into the ticking set.
            long checks = factory.schedulingChecksForTesting();
            int tick = lane.tickCount();
            FactorySnapshot before = factory.snapshot();
            assertThat(builds).isPositive();
            for (int step = 0; step < 4; step++) tickAttachedFactory(controller);
            assertThat(factory.tickObservationBuildCountForTesting()).isEqualTo(builds);
            assertThat(factory.schedulingChecksForTesting()).isEqualTo(checks);
            assertThat(lane.tickCount()).isGreaterThan(tick);
            assertThat(factory.snapshot().lanes().getFirst().tick()).isEqualTo(lane.tickCount());
            assertThat(before.lanes().getFirst().tick()).isEqualTo(tick);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void committed_one_tick_factory_restarts_progress_without_reentering_full_search() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        var controller = attachedFactoryController(RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        var level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            var recipe = RecipeTestSupport.create(MMCR.id("factory_one_tick_warm_restart"),
                    controller.currentRecipePoolId(), 1, List.of(), List.of(), List.of(), 0, 1);
            RecipeRegistry.registerStatic(recipe);
            var factory = controllerFactoryRuntime(controller);
            tickAttachedFactory(controller);
            tickAttachedFactory(controller);
            var lane = factoryBaseRuntime(factory);
            var previous = lane.installedProgram();
            assertThat(previous).isNotNull();
            long contexts = factory.fullSearchContextsForTesting();
            long scheduleChecks = factory.schedulingChecksForTesting();
            for (int tick = 0; tick < 4; tick++) {
                tickAttachedFactory(controller);
                var next = lane.installedProgram();
                assertThat(next).isNotNull().isNotSameAs(previous);
                assertThat(next.program()).isSameAs(previous.program());
                assertThat(previous.ledger().state().outputPaid()).isTrue();
                previous = next;
            }
            assertThat(factory.fullSearchContextsForTesting()).isEqualTo(contexts);
            assertThat(factory.schedulingChecksForTesting()).isEqualTo(scheduleChecks);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"cancel", "catalog", "domain"})
    void quiet_factory_lanes_advance_without_be_observations_but_never_pay_stale_bindings(String change) throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        var controller = attachedFactoryController(RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        var level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            RecipeRegistry.registerStatic(RecipeTestSupport.create(MMCR.id("quiet_factory_lanes"),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, 2));
            tickAttachedFactory(controller);
            setItem(controller.getFactoryController().itemStorage(), 0, new ItemStack(ModItems.THREAD_DISPERSER.get()));
            tickAttachedFactory(controller);
            tickAttachedFactory(controller);
            var factory = controllerFactoryRuntime(controller);
            var lanes = factory.activeRuntimes();
            assertThat(lanes).hasSize(2);
            long visits = factory.laneTicksForTesting();
            var before = lanes.stream().mapToLong(lane -> lane.ledger().state().paidAttempts()).toArray();
            tickAttachedFactory(controller);
            assertThat(factory.laneTicksForTesting()).isEqualTo(visits);
            for (int i = 0; i < lanes.size(); i++)
                assertThat(lanes.get(i).ledger().state().paidAttempts()).isEqualTo(before[i] + 1);

            if (!change.equals("cancel")) {
                var programs = lanes.stream().map(CraftingRuntime::installedProgram).toList();
                RuntimeTestFixtures.advanceGameTime(level);
                RuntimeTestFixtures.beginLevelTick(level, true);
                controller.serverTick();
                assertThat(factory.laneTicksForTesting()).isEqualTo(visits);
                if (change.equals("domain")) {
                    assertThat(controller.resourceDomain()).isNotNull();
                    StructureClaimRegistry.get(level).release(controller.getBlockPos());
                    assertThat(controller.resourceDomain()).isNull();
                } else {
                    var pool = controller.quietFactoryPoolRead();
                    assertThat(pool).isNotNull();
                    long catalog = programs.getFirst().program().versions().catalog();
                    assertThat(pool.accepts(catalog)).isTrue();
                    RecipeRegistry.registerStatic(RecipeTestSupport.create(MMCR.id("quiet_factory_catalog_change"),
                            pool.poolId(), 100, List.of(), List.of()));
                    assertThat(pool.accepts(catalog)).isFalse();
                }
                LevelTickFireEvents.completeLevelTick(level);
                for (int i = 0; i < programs.size(); i++) {
                    assertThat(programs.get(i).current()).isFalse();
                    assertThat(programs.get(i).ledger().state().paidAttempts()).isEqualTo(before[i] + 1);
                }
                return;
            }
            var lane = lanes.getFirst();
            var cancelled = lane.installedProgram();
            lane.cancelInstalledProgram();
            tickAttachedFactory(controller);
            assertThat(factory.laneTicksForTesting()).isGreaterThan(visits);
            assertThat(cancelled.current()).isFalse();
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void warm_installed_lanes_recheck_the_binding_after_an_earlier_lane_callback() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<Runnable> invalidate = new AtomicReference<>();
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)), RecipeBehavior.builder().recipeTick(context -> {
                    calls.incrementAndGet();
                    Runnable change = invalidate.getAndSet(null);
                    if (change != null) change.run();
                }).build());
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_callback_preflight"),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, 2);
            RecipeRegistry.registerStatic(recipe);
            tickAttachedFactory(controller);
            setItem(controller.getFactoryController().itemStorage(), 0, new ItemStack(ModItems.THREAD_DISPERSER.get()));
            tickAttachedFactory(controller);
            assertThat(controllerFactoryRuntime(controller).activeRuntimes()).hasSize(2);
            tickAttachedFactory(controller);
            InstalledRecipeProgram warm = controllerFactoryRuntime(controller).activeRuntimes().getFirst().installedProgram();
            long warmPaid = warm.ledger().state().paidAttempts();
            calls.set(0);
            tickAttachedFactory(controller);
            assertThat(calls).hasValue(2);
            assertThat(warm.ledger().state().paidAttempts()).isEqualTo(warmPaid + 1);
            List<CraftingRuntime> lanes = controllerFactoryRuntime(controller).activeRuntimes();
            assertThat(lanes).hasSize(2);
            InstalledRecipeProgram first = lanes.getFirst().installedProgram();
            InstalledRecipeProgram later = lanes.getLast().installedProgram();
            assertThat(first.current()).isTrue();
            assertThat(later.current()).isTrue();
            long firstPaid = first.ledger().state().paidAttempts();
            long paid = later.ledger().state().paidAttempts();

            calls.set(0);
            invalidate.set(() -> controller.componentRuntime().replaceComponents(List.of()));
            tickAttachedFactory(controller);

            assertThat(calls).hasValue(1);
            // Refresh admitted the first callback, not its subsequent payment or the second lane.
            assertThat(first.current()).isFalse();
            assertThat(first.ledger().state().paidAttempts()).isEqualTo(firstPaid);
            assertThat(later.current()).isFalse();
            assertThat(later.ledger().state().paidAttempts()).isEqualTo(paid);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void nested_tick_observation_leases_do_not_share_an_in_use_baseline() throws Exception {
        FactoryRuntime factory = new FactoryRuntime();
        var acquire = FactoryRuntime.class.getDeclaredMethod("acquireLaneTickObservation");
        var release = FactoryRuntime.class.getDeclaredMethod("releaseLaneTickObservation", acquire.getReturnType());
        acquire.setAccessible(true);
        release.setAccessible(true);
        Object outer = acquire.invoke(factory);
        Object inner = acquire.invoke(factory);
        assertThat(inner).isNotSameAs(outer);
        release.invoke(factory, inner);
        Object nextInner = acquire.invoke(factory);
        assertThat(nextInner).isSameAs(inner).isNotSameAs(outer);
        release.invoke(factory, nextInner);
        release.invoke(factory, outer);
        int builds = factory.tickObservationBuildCountForTesting();
        Object reused = acquire.invoke(factory);
        assertThat(reused).isSameAs(outer);
        release.invoke(factory, reused);
        assertThat(factory.tickObservationBuildCountForTesting()).isEqualTo(builds);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @SuppressWarnings("unchecked")
    void queued_start_validation_reads_live_versions_without_projecting_factory_state(boolean changeStructure)
            throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = asyncFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe recipe = recipe("factory_lightweight_validation", 100);
            RecipeRegistry.registerStatic(recipe);
            FactoryRecipeThread lane = FactoryRecipeThread.simple(controller);
            assertThat(lane.searchAndStartRecipe(List.of(recipe), 1L,
                    controller.currentStructureSnapshot().version())).isEqualTo(RecipeThread.StartResult.PENDING);
            MachineAsyncCoordinator.get(level).pumpMainThreadSteps();
            var requestsField = SharedIoCoordinator.class.getDeclaredField("requestsByController");
            requestsField.setAccessible(true);
            Map<BlockPos, Set<SharedIoCoordinator.Request>> requests =
                    (Map<BlockPos, Set<SharedIoCoordinator.Request>>) requestsField.get(SharedIoCoordinator.get(level));
            var request = requests.get(controller.getBlockPos()).iterator().next();
            var projections = MachineControllerRuntime.class.getDeclaredMethod("projectionBuildCountForTesting");
            projections.setAccessible(true);
            MachineControllerRuntime runtime = controllerRuntime(controller);
            int before = (int) projections.invoke(runtime);
            controllerFactoryRuntime(controller).setLaneLimit(64);

            for (int check = 0; check < 64; check++) assertThat(request.isStillValid()).isTrue();

            assertThat(projections.invoke(runtime)).isEqualTo(before);
            assertThat(controller.recipeExecutionSnapshot().factory().laneLimit()).isEqualTo(64);
            assertThat(request.controllerStructureVersionSupplier().getAsLong())
                    .isEqualTo(controller.currentStructureSnapshot().version());
            assertThat(request.controllerStateVersionSupplier().getAsLong())
                    .isEqualTo(controller.componentRuntime().stateVersion());
            if (changeStructure) controller.setFormed(false);
            else controller.componentRuntime().replaceComponents(List.of());
            assertThat(request.isStillValid()).isFalse();
            assertThat(lane.runtime().active()).isFalse();
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @ParameterizedTest
    @CsvSource({"2,true,false", "64,true,false", "64,false,false", "2,false,true"})
    void installed_factory_skips_search_scans_while_energy_starved_lanes_wait(
            int laneLimit, boolean wakeEarly, boolean expireIdle) throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        EnergyInputHatchBlockEntity energy = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = attachedFactoryController(energy);
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        int idleTimeout = ServerConfig.factoryIdleTimeoutTicks();
        try {
            int activeLimit = Math.min(3, laneLimit - 1);
            MachineRecipe active = RecipeTestSupport.create(MMCR.id("factory_mixed_active_" + laneLimit),
                    controller.currentRecipePoolId(), 1000, List.of(), List.of(), List.of(), 0, activeLimit);
            MachineRecipe blocked = RecipeTestSupport.create(MMCR.id("factory_mixed_blocked_" + laneLimit),
                    controller.currentRecipePoolId(), 1000, List.of(), List.of(), List.of(), 1, laneLimit,
                    false, List.of(), List.of(new EnergyRequirement(RecipeModifier.IOType.INPUT, 4L)));
            RecipeRegistry.registerStaticBatch(List.of(active, blocked));
            tickAttachedFactory(controller);
            setItem(controller.getFactoryController().itemStorage(), 0,
                    new ItemStack(ModItems.THREAD_DISPERSER.get(), laneLimit - 1));
            tickAttachedFactory(controller);
            tickAttachedFactory(controller);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            // One real lane waits for energy; the other unused slots are only UI placeholders.
            assertThat(factory.laneCount()).isEqualTo(activeLimit + 1);
            assertThat(factory.activeRuntimes()).hasSize(activeLimit)
                    .allSatisfy(lane -> assertThat(lane.installedProgram()).isNotNull());
            assertThat(factory.threadSnapshots().subList(0, factory.laneCount())).filteredOn(lane -> !lane.active())
                    .singleElement().satisfies(lane -> assertThat(lane.lastFailureUnloc())
                            .isEqualTo("gui.mmcr.controller.failure.missing_energy"));
            long searches = factory.searchAttemptsForTesting();
            long scans = factory.asyncSearchScansForTesting();
            CraftingRuntime running = factory.activeRuntimes().getFirst();
            int tick = running.tickCount();
            tickAttachedFactory(controller);
            assertThat(running.tickCount()).isGreaterThan(tick);
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(searches);
            assertThat(factory.asyncSearchScansForTesting()).isEqualTo(scans);

            if (expireIdle) {
                FactoryRecipeThread waiting = laneThreadSnapshots(factory).keySet().stream()
                        .filter(lane -> lane.isIdle() && !lane.isCoreThread() && !lane.isBaseThread())
                        .findFirst().orElseThrow();
                ServerConfig.FACTORY_IDLE_TIMEOUT_TICKS.set(1);
                tickAttachedFactory(controller);
                factory.snapshot();
                assertThat(laneThreadSnapshots(factory)).doesNotContainKey(waiting);
                assertThat(running.active()).isTrue();
                return;
            }
            // Materialize one-time schedule changes, then check stable execution work.
            factory.snapshot();
            long checks = factory.schedulingChecksForTesting();
            long ticks = factory.laneTicksForTesting();
            long projections = factory.laneProjectionsForTesting();
            FactorySnapshot previous = factory.snapshot();
            factory.wakeSearches(Reason.INPUT_AVAILABLE, new ItemStack(Items.IRON_INGOT));
            tickAttachedFactory(controller);
            FactorySnapshot current = factory.snapshot();
            assertThat(factory.asyncSearchScansForTesting()).isEqualTo(scans);
            assertThat(factory.schedulingChecksForTesting()).isEqualTo(checks);
            assertThat(factory.laneTicksForTesting() - ticks).isEqualTo(activeLimit);
            assertThat(factory.laneProjectionsForTesting() - projections).isEqualTo(activeLimit);
            assertThat(previous.presentationLanes()).filteredOn(lane -> !lane.active())
                    .allSatisfy(lane -> assertThat(current.presentationLanes().get(lane.index())).isSameAs(lane));
            if (wakeEarly) {
                long matches = factory.wakeMatcherChecksForTesting();
                for (int event = 0; event < 64; event++) {
                    factory.wakeSearches(Reason.ENERGY_AVAILABLE, new CapabilityType(EnergyRequirement.TYPE.id()));
                }
                assertThat(factory.wakeMatcherChecksForTesting() - matches).isEqualTo(1L);
                tickAttachedFactory(controller);
            } else {
                for (int step = 0; step < 5; step++) tickAttachedFactory(controller);
            }
            assertThat(factory.asyncSearchScansForTesting()).isGreaterThan(scans);
            assertThat(factory.searchAttemptsForTesting()).isGreaterThan(searches);

            energy.energyStorage().forceInsert(500L, false);
            energy.flushStorageChanges();
            tickAttachedFactory(controller);
            assertThat(factory.activeRuntimes()).anySatisfy(lane -> assertThat(lane.recipe()).isSameAs(blocked));
            assertThat(running.active()).isTrue();
        } finally {
            ServerConfig.FACTORY_IDLE_TIMEOUT_TICKS.set(idleTimeout);
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void a_single_discovery_lane_still_finds_different_one_lane_recipes() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            var recipes = List.of("one", "two", "three").stream().map(name -> RecipeTestSupport.create(
                    MMCR.id("factory_distinct_" + name), controller.currentRecipePoolId(), 8,
                    List.of(), List.of(), List.of(), 0, 1)).toList();
            RecipeRegistry.registerStaticBatch(recipes);
            setItem(controller.getFactoryController().itemStorage(), 0,
                    new ItemStack(ModItems.THREAD_DISPERSER.get(), 63));
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            for (int i = 0; i < 10 && factory.activeLaneCount() < recipes.size(); i++) {
                tickAttachedFactory(controller);
            }
            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe)
                    .containsExactlyInAnyOrderElementsOf(recipes);
            assertThat(factory.laneCount()).isEqualTo(recipes.size());

            tickAttachedFactory(controller);
            var before = factory.activeRuntimes().stream().map(CraftingRuntime::activeRecipe).toList();
            long contexts = factory.fullSearchContextsForTesting();
            long scans = factory.asyncSearchScansForTesting();
            for (int i = 0; i < 16; i++) tickAttachedFactory(controller);
            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe)
                    .containsExactlyInAnyOrderElementsOf(recipes);
            for (CraftingRuntime lane : factory.activeRuntimes()) {
                assertThat(before.stream().noneMatch(old -> old == lane.activeRecipe())).isTrue();
            }
            assertThat(factory.fullSearchContextsForTesting()).isEqualTo(contexts);
            assertThat(factory.asyncSearchScansForTesting()).isEqualTo(scans);

            // A new catalog invalidates the exhausted-quota proof even though the old lanes still run.
            var additional = RecipeTestSupport.create(MMCR.id("factory_distinct_extra"),
                    controller.currentRecipePoolId(), 8, List.of(), List.of(), List.of(), 0, 1);
            RecipeRegistry.registerStatic(additional);
            for (int i = 0; i < 16 && factory.activeRuntimes().stream().noneMatch(lane -> lane.recipe() == additional); i++) {
                tickAttachedFactory(controller);
            }
            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe).contains(additional);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void cancelled_async_search_is_rescheduled_without_a_new_resource_event() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        ArrayDeque<Runnable> workers = new ArrayDeque<>();
        MachineAsyncCoordinator coordinator = MachineAsyncCoordinator.forTesting(workers::addLast);
        installFactoryCoordinator(level, coordinator);
        try {
            MachineRecipe recipe = itemInputRecipe("factory_cancelled_search_retry", Items.IRON_INGOT);
            RecipeRegistry.registerStatic(recipe);
            setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            factory.ensureBaseLane(controller);
            factory.tick(List.of(recipe), 1L, level.getGameTime());
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(1L);
            assertThat(workers).isNotEmpty();
            coordinator.cancel(controller.getBlockPos());
            coordinator.completeTick();
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);

            RuntimeTestFixtures.advanceGameTime(level);
            factory.tick(List.of(recipe), 1L, level.getGameTime());
            pumpFactoryWorkers(controller, workers);

            assertThat(factory.searchAttemptsForTesting()).isEqualTo(2L);
            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(recipe);
            assertThat(input.itemStorage().amount(0)).isZero();
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @ParameterizedTest
    @EnumSource(MachineWorkMode.class)
    void idle_base_keeps_its_deadline_until_retry_or_matching_input_arrives(MachineWorkMode mode) throws Exception {
        ConfigTestSupport.setMachineWorkMode(mode);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = attachedFactoryController(input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_sleeping_base"), controller.currentRecipePoolId(),
                    20, List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                            new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY)));
            RecipeRegistry.registerStatic(recipe);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            tickAttachedFactory(controller); // Missing input arms the first retry.
            tickAttachedFactory(controller); // Install its deadline.
            factory.snapshot();
            FactoryRecipeThread base = laneThreadSnapshots(factory).keySet().iterator().next();
            long retry = base.nextSearchTick();
            long checks = factory.schedulingChecksForTesting();
            long searches = factory.searchAttemptsForTesting();
            assertThat(retry).isGreaterThan(level.getGameTime() + 1);
            assertThat(factory.tryWaitForBaseRetry(level.getGameTime() + 1)).isNotNull();
            assertThat(factory.tryWaitForBaseRetry(retry)).isNull();
            while (level.getGameTime() + 1 < retry) tickAttachedFactory(controller);
            assertThat(factory.schedulingChecksForTesting()).isEqualTo(checks);
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(searches);

            tickAttachedFactory(controller);
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(searches + 1);
            long nextRetry = base.nextSearchTick();
            tickAttachedFactory(controller);
            assertThat(factory.tryWaitForBaseRetry(level.getGameTime() + 1)).isNotNull();
            setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
            input.flushStorageChanges();
            assertThat(factory.tryWaitForBaseRetry(level.getGameTime() + 1)).isNull();
            tickAttachedFactory(controller);
            assertThat(level.getGameTime()).isLessThan(nextRetry);
            assertThat(factory.activeRuntimes()).singleElement().satisfies(lane -> assertThat(lane.recipe()).isSameAs(recipe));
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void installed_retry_rechecks_live_parallel_port_settings_without_a_component_rebind() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        var id = MMCR.id("waiting_parallel_edit");
        RuntimeTestFixtures.registerRecipePool(id);
        var controller = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO);
        var scheduler = new FactorySchedulerBlockEntity(BlockPos.ZERO.west(),
                ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
        var parallel = new ParallelControllerBlockEntity(ParallelTier.NORMAL, BlockPos.ZERO.above(),
                ModBlocks.BLOCKS.get("parallel_controller_normal").get().defaultBlockState());
        var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.below());
        var pattern = new BlockArray(Map.of(
                BlockPos.ZERO.east(), new BlockPredicate.OfBlock(scheduler.getBlockState().getBlock()),
                BlockPos.ZERO.above(), new BlockPredicate.OfBlock(parallel.getBlockState().getBlock()),
                BlockPos.ZERO.below(), new BlockPredicate.OfBlock(input.getBlockState().getBlock())));
        parallel.setCurrentParallelism(2);
        var machine = new DynamicMachine(id, id.toString(), pattern, MachineControllerSpec.defaultsFor(id),
                PortRequirementSpec.none(), List.of(), Map.of(), 4, true, true, 1);
        RuntimeTestFixtures.formStructureWithComponents(controller, machine, scheduler, parallel, input);
        var level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            RecipeRegistry.registerStatic(RecipeTestSupport.create(MMCR.id("waiting_parallel_recipe"), id,
                    20, List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                            new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY))));
            tickAttachedFactory(controller);
            tickAttachedFactory(controller);
            var factory = controllerFactoryRuntime(controller);
            long next = level.getGameTime() + 1;
            assertThat(factory.tryWaitForBaseRetry(next)).isNotNull();
            assertThat(factory.reuseVerifiedBaseWait(next, id)).isTrue();
            long version = controller.componentRuntime().stateVersion();
            parallel.setCurrentParallelism(3);
            assertThat(controller.componentRuntime().stateVersion()).isEqualTo(version);
            assertThat(factory.reuseVerifiedBaseWait(next, id)).isFalse();
            assertThat(factory.tryWaitForBaseRetry(next)).isNull();
            parallel.setCurrentParallelism(2);
            assertThat(factory.tryWaitForBaseRetry(next)).isNotNull();
            setItem(scheduler.itemStorage(), 0, new ItemStack(ModItems.THREAD_DISPERSER.get()));
            assertThat(factory.tryWaitForBaseRetry(next)).isNull();
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void new_catalog_candidate_can_start_while_the_failed_base_is_waiting() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = attachedFactoryController(RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            Identifier pool = controller.currentRecipePoolId();
            MachineRecipe blocked = RecipeTestSupport.create(MMCR.id("waiting_missing_input"), pool,
                    20, List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                            new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY)));
            RecipeRegistry.registerStatic(blocked);
            tickAttachedFactory(controller);
            tickAttachedFactory(controller);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            assertThat(factory.tryWaitForBaseRetry(level.getGameTime() + 1)).isNotNull();

            MachineRecipe runnable = RecipeTestSupport.create(MMCR.id("waiting_new_candidate"), pool, 20, List.of(), List.of());
            RecipeRegistry.registerStatic(runnable);
            assertThat(factory.tryWaitForBaseRetry(level.getGameTime() + 1)).isNull();
            tickAttachedFactory(controller);
            assertThat(factory.activeRuntimes()).singleElement().satisfies(lane -> assertThat(lane.recipe()).isSameAs(runnable));
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void repeated_failed_wakeups_replace_deadlines_and_clear_releases_all_lane_references() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime factory = new FactoryRuntime();
        factory.ensureBaseLane(controller);
        MachineRecipe recipe = inputRecipe("factory_deadline_replacement");
        var queueField = FactoryRuntime.class.getDeclaredField("laneDeadlines");
        var indexField = FactoryRuntime.class.getDeclaredField("scheduledDeadlines");
        queueField.setAccessible(true);
        indexField.setAccessible(true);
        for (long gameTime = 0; gameTime < 30; gameTime++) {
            factory.wakeSearches(Reason.INPUT_AVAILABLE, new ItemStack(Items.IRON_INGOT));
            factory.tick(List.of(recipe), 1L, gameTime);
            assertThat((Collection<?>) queueField.get(factory)).hasSizeLessThanOrEqualTo(factory.laneCount());
            assertThat((Map<?, ?>) indexField.get(factory)).hasSizeLessThanOrEqualTo(factory.laneCount());
        }
        FactorySnapshot before = factory.snapshot();
        assertThat(before.lanes()).isNotEmpty();
        factory.clear();
        assertThat((Collection<?>) queueField.get(factory)).isEmpty();
        assertThat((Map<?, ?>) indexField.get(factory)).isEmpty();
        assertThat(factory.activeRuntimes()).isEmpty();
        assertThat(factory.snapshot().lanes()).isEmpty();
        assertThat(before.lanes()).isNotEmpty();
    }

    @Test
    void full_active_factory_skips_async_recipe_search_scan() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe recipe = recipe("factory_full_active_search_skip", 20);

        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        runtime.tick(List.of(recipe), 0, level.getGameTime());
        assertThat(runtime.asyncSearchScansForTesting()).isEqualTo(1L);

        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        runtime.tick(List.of(recipe), 1, 0L);
        assertThat(runtime.activeLaneCount()).isEqualTo(1);

        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        long searchScans = runtime.asyncSearchScansForTesting();
        runtime.tick(List.of(recipe), 1, level.getGameTime());

        assertThat(runtime.asyncSearchScansForTesting()).isEqualTo(searchScans);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4})
    void expanding_an_attached_installed_factory_admits_once_then_resumes_the_fast_path(int recipeThreadLimit)
            throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_expansion_" + recipeThreadLimit),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, recipeThreadLimit);
            RecipeRegistry.registerStatic(recipe);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            assertThat(controller.recipesForMachine()).containsExactly(recipe);
            tickAttachedFactory(controller);
            assertThat(factory.activeRuntimes()).singleElement().satisfies(lane ->
                    assertThat(lane.installedProgram()).isNotNull());
            long scans = factory.asyncSearchScansForTesting();

            setItem(controller.getFactoryController().itemStorage(), 0,
                    new ItemStack(ModItems.THREAD_DISPERSER.get(), 3));
            tickAttachedFactory(controller);

            assertThat(factory.laneLimit()).isEqualTo(4);
            assertThat(factory.activeLaneCount()).isEqualTo(recipeThreadLimit);
            assertThat(factory.laneCount()).isEqualTo(recipeThreadLimit);
            assertThat(factory.asyncSearchScansForTesting()).isEqualTo(scans + 1);
            FactorySnapshot before = factory.snapshot();
            tickAttachedFactory(controller);
            tickAttachedFactory(controller);
            FactorySnapshot after = factory.snapshot();
            assertThat(before.presentationLanes()).filteredOn(lane -> !lane.active())
                    .allSatisfy(lane -> assertThat(after.presentationLanes().get(lane.index())).isSameAs(lane));
            assertThat(factory.asyncSearchScansForTesting()).isEqualTo(scans + 1);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void saturated_factory_rebinds_a_cancelled_program_and_readmits_a_released_quota() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_quota_crossing"),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, 2);
            RecipeRegistry.registerStatic(recipe);
            setItem(controller.getFactoryController().itemStorage(), 0, new ItemStack(ModItems.THREAD_DISPERSER.get(), 3));
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            for (int i = 0; i < 8 && factory.activeLaneCount() < 2; i++) tickAttachedFactory(controller);
            tickAttachedFactory(controller);
            var active = factory.activeRuntimes();
            assertThat(active).hasSize(2);
            assertThat(factory.laneCount()).isLessThan(factory.laneLimit());

            CraftingRuntime base = active.getFirst();
            var oldProgram = base.installedProgram();
            assertThat(oldProgram).isNotNull();
            base.cancelInstalledProgram();
            long contexts = factory.fullSearchContextsForTesting();
            for (int i = 0; i < 8 && base.installedProgram() == null; i++) tickAttachedFactory(controller);
            assertThat(oldProgram.current()).isFalse();
            assertThat(base.installedProgram()).isNotNull().isNotSameAs(oldProgram);
            assertThat(base.installedProgram().current()).isTrue();
            assertThat(factory.fullSearchContextsForTesting()).isEqualTo(contexts);

            // 2 -> 1 keeps the recipe ID in the count map, but it is no longer saturated.
            factory.snapshot();
            FactoryRecipeThread sibling = laneThreadSnapshots(factory).keySet().stream()
                    .filter(lane -> lane.runtime() == active.getLast()).findFirst().orElseThrow();
            var remove = FactoryRuntime.class.getDeclaredMethod("removeLane", FactoryRecipeThread.class);
            remove.setAccessible(true);
            remove.invoke(factory, sibling);
            assertThat(factory.activeRecipeCountFor(recipe.id())).isOne();
            for (int i = 0; i < 8 && factory.activeLaneCount() < 2; i++) tickAttachedFactory(controller);
            assertThat(factory.activeRuntimes()).hasSize(2).contains(base).doesNotContain(sibling.runtime());
            assertThat(factory.activeRecipeCountFor(recipe.id())).isEqualTo(2);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @ParameterizedTest
    @EnumSource(MachineWorkMode.class)
    void quota_exhausted_idle_lanes_sleep_until_quota_is_released(MachineWorkMode mode) throws Exception {
        ConfigTestSupport.setMachineWorkMode(mode);
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_quota_sleep_" + mode.name().toLowerCase()),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, 1);
            RecipeRegistry.registerStatic(recipe);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            setItem(controller.getFactoryController().itemStorage(), 0,
                    new ItemStack(ModItems.THREAD_DISPERSER.get(), 3));
            tickAttachedFactory(controller);
            assertThat(factory.activeRecipeCountFor(recipe.id())).isEqualTo(1);
            addIdleLanes(factory, controller, 3, "factory-quota-idle-");
            tickAttachedFactory(controller);

            long searches = factory.searchAttemptsForTesting();
            long scans = factory.asyncSearchScansForTesting();
            long checks = factory.schedulingChecksForTesting();
            var scheduled = FactoryRuntime.class.getDeclaredMethod("scheduledLaneSnapshot", Set.class);
            scheduled.setAccessible(true);
            List<?> ticking = (List<?>) scheduled.invoke(factory, Set.of());
            CraftingRuntime active = factory.activeRuntimes().getFirst();
            int progress = active.tickCount();
            for (int tick = 0; tick < 4; tick++) tickAttachedFactory(controller);

            assertThat(factory.searchAttemptsForTesting()).isEqualTo(searches);
            assertThat(factory.asyncSearchScansForTesting()).isEqualTo(scans);
            assertThat(factory.schedulingChecksForTesting()).isEqualTo(checks);
            assertThat(active.tickCount()).isGreaterThan(progress);
            assertThat(scheduled.invoke(factory, Set.of())).isSameAs(ticking);

            factory.snapshot();
            FactoryRecipeThread owner = laneThreadSnapshots(factory).keySet().stream()
                    .filter(lane -> lane.runtime() == active).findFirst().orElseThrow();
            var removeLane = FactoryRuntime.class.getDeclaredMethod("removeLane", FactoryRecipeThread.class);
            removeLane.setAccessible(true);
            removeLane.invoke(factory, owner);
            assertThat(ticking).singleElement().isSameAs(owner);
            assertThat((List<?>) scheduled.invoke(factory, Set.of())).isEmpty();
            tickAttachedFactory(controller);
            assertThat(factory.activeRuntimes()).singleElement()
                    .satisfies(replacement -> assertThat(replacement).isNotSameAs(active));
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void partially_exhausted_quota_still_admits_available_recipe() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe first = RecipeTestSupport.create(MMCR.id("factory_partial_quota_first"),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, 1);
            MachineRecipe second = RecipeTestSupport.create(MMCR.id("factory_partial_quota_second"),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, 1);
            RecipeRegistry.registerStatic(first);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            setItem(controller.getFactoryController().itemStorage(), 0,
                    new ItemStack(ModItems.THREAD_DISPERSER.get(), 3));
            tickAttachedFactory(controller);
            assertThat(factory.activeRecipeCountFor(first.id())).isEqualTo(1);
            RecipeRegistry.registerStatic(second);
            addIdleLanes(factory, controller, 3, "factory-partial-quota-idle-");

            tickAttachedFactory(controller);

            assertThat(factory.activeRecipeCountFor(first.id())).isEqualTo(1);
            assertThat(factory.activeRuntimes()).anySatisfy(runtime ->
                    assertThat(runtime.recipe()).isSameAs(second));
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void same_context_idle_lanes_share_search_and_backoff() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        EnergyInputHatchBlockEntity energy = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = attachedFactoryController(energy);
        ServerLevel level = (ServerLevel) controller.getLevel();
        ArrayDeque<Runnable> workers = new ArrayDeque<>();
        installFactoryCoordinator(level, MachineAsyncCoordinator.forTesting(workers::addLast));
        try {
            MachineRecipe blocked = RecipeTestSupport.create(MMCR.id("factory_shared_search_backoff"),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, 4,
                    false, List.of(), List.of(new EnergyRequirement(RecipeModifier.IOType.INPUT, 4L)));
            RecipeRegistry.registerStatic(blocked);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            factory.ensureBaseLane(controller);
            factory.setLaneLimit(4);
            addIdleLanes(factory, controller, 3, "factory-shared-idle-");

            factory.tick(List.of(blocked), 1L, level.getGameTime());

            assertThat(factory.searchAttemptsForTesting()).isEqualTo(1L);
            pumpFactoryWorkers(controller, workers);
            factory.snapshot();
            FactoryRecipeThread representative = laneThreadSnapshots(factory).keySet().stream()
                    .filter(lane -> lane.searchFailureKey() != null).findFirst().orElseThrow();
            long attempts = factory.searchAttemptsForTesting();
            RuntimeTestFixtures.advanceGameTime(level);
            factory.tick(List.of(blocked), 1L, level.getGameTime());
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(attempts);

            while (level.getGameTime() < representative.nextSearchTick()) RuntimeTestFixtures.advanceGameTime(level);
            factory.tick(List.of(blocked), 1L, level.getGameTime());
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(attempts + 1L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @ParameterizedTest
    @EnumSource(value = MachineWorkMode.class, names = {"SEMI_SYNC", "SYNC"})
    void same_context_sync_lanes_share_failure_without_repeat_search(MachineWorkMode mode) throws Exception {
        ConfigTestSupport.setMachineWorkMode(mode);
        EnergyInputHatchBlockEntity energy = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = attachedFactoryController(energy);
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe blocked = RecipeTestSupport.create(MMCR.id("factory_shared_sync_" + mode.name().toLowerCase()),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, 4,
                    false, List.of(), List.of(new EnergyRequirement(RecipeModifier.IOType.INPUT, 4L)));
            RecipeRegistry.registerStatic(blocked);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            factory.ensureBaseLane(controller);
            factory.setLaneLimit(4);
            addIdleLanes(factory, controller, 3, "factory-shared-sync-idle-");

            factory.tick(List.of(blocked), 1L, level.getGameTime());

            assertThat(factory.searchAttemptsForTesting()).isEqualTo(1L);
            assertThat(factory.threadSnapshots()).filteredOn(lane -> !lane.active())
                    .allSatisfy(lane -> assertThat(lane.lastFailureUnloc())
                            .isEqualTo("gui.mmcr.controller.failure.missing_energy"));
            RuntimeTestFixtures.advanceGameTime(level);
            factory.tick(List.of(blocked), 1L, level.getGameTime());
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(1L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void successful_shared_search_admits_next_lane_without_backoff() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        ArrayDeque<Runnable> workers = new ArrayDeque<>();
        installFactoryCoordinator(level, MachineAsyncCoordinator.forTesting(workers::addLast));
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_shared_search_success"),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(), 0, 4);
            RecipeRegistry.registerStatic(recipe);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            factory.ensureBaseLane(controller);
            factory.setLaneLimit(4);
            addIdleLanes(factory, controller, 3, "factory-shared-success-idle-");

            factory.tick(List.of(recipe), 1L, level.getGameTime());
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(1L);
            pumpFactoryWorkers(controller, workers);
            assertThat(factory.activeRuntimes()).hasSize(4);
            RuntimeTestFixtures.advanceGameTime(level);
            factory.tick(List.of(recipe), 1L, level.getGameTime());
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(1L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void different_core_search_contexts_do_not_block_each_other() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineRecipe iron = itemInputRecipe("factory_shared_context_iron", Items.IRON_INGOT);
        MachineRecipe gold = itemInputRecipe("factory_shared_context_gold", Items.GOLD_INGOT);
        RecipeRegistry.registerStaticBatch(List.of(iron, gold));
        MachineControllerBlockEntity controller = sharedFactoryController(MMCR.id("test_cube"), iron.id(), input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        ArrayDeque<Runnable> workers = new ArrayDeque<>();
        installFactoryCoordinator(level, MachineAsyncCoordinator.forTesting(workers::addLast));
        try {
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            factory.setLaneLimit(2);
            factory.syncCoreLanes(controller, controller.currentStructureSnapshot().machine(), List.of(iron, gold));

            factory.tick(List.of(iron, gold), 1L, level.getGameTime());

            assertThat(factory.searchAttemptsForTesting()).isEqualTo(2L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @ParameterizedTest
    @EnumSource(value = MachineWorkMode.class, names = {"SEMI_SYNC", "ASYNC"})
    void attached_base_post_start_and_progress_update_factory_snapshots_without_manual_notification(MachineWorkMode mode)
            throws Exception {
        ConfigTestSupport.setMachineWorkMode(mode);
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_base_post_progress_" + mode.name().toLowerCase()),
                    controller.currentRecipePoolId(), 100, List.of(), List.of());
            RecipeRegistry.registerStatic(recipe);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            tickAttachedFactory(controller);
            CraftingRuntime base = factoryBaseRuntime(factory);
            assertThat(base).isNotSameAs(controllerRuntime(controller).craftingRuntime());
            assertThat(factory.activeRuntimes()).containsExactly(base);
            assertThat(factory.activeLaneCount()).isEqualTo(1);
            assertThat(factory.activeRecipeCountFor(recipe.id())).isEqualTo(1);
            FactorySnapshot before = factory.snapshot();
            int initialTick = base.tickCount();

            for (int step = 0; step < 3; step++) {
                tickAttachedFactory(controller);
                FactorySnapshot after = factory.snapshot();
                assertThat(after.lanes().getFirst().tick()).isEqualTo(base.tickCount());
                assertThat(after.presentationLanes().getFirst().tick()).isEqualTo(base.tickCount());
                assertThat(after).isSameAs(factory.snapshot());
            }
            assertThat(base.tickCount()).isGreaterThan(initialTick);
            assertThat(before.lanes().getFirst().tick()).isEqualTo(initialTick);
            assertThat(before.presentationLanes().getFirst().tick()).isEqualTo(initialTick);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @ParameterizedTest
    @EnumSource(value = MachineWorkMode.class, names = {"SEMI_SYNC", "ASYNC"})
    void attached_base_post_cancellation_removes_factory_counts_and_publishes_failure(MachineWorkMode mode)
            throws Exception {
        ConfigTestSupport.setMachineWorkMode(mode);
        CancellingInputBus input = new CancellingInputBus(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = attachedFactoryController(input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_base_post_cancel_" + mode.name().toLowerCase()),
                    controller.currentRecipePoolId(), 100, List.of(), List.of(), List.of(),
                    0, 1, true, List.of(), List.of());
            RecipeRegistry.registerStatic(recipe);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            tickAttachedFactory(controller);
            CraftingRuntime base = factoryBaseRuntime(factory);
            assertThat(base).isNotSameAs(controllerRuntime(controller).craftingRuntime());
            assertThat(factory.activeRuntimes()).containsExactly(base);
            assertThat(factory.activeLaneCount()).isEqualTo(1);
            assertThat(factory.activeRecipeCountFor(recipe.id())).isEqualTo(1);
            FactorySnapshot before = factory.snapshot();
            assertThat(before.activeLaneCount()).isEqualTo(1);

            input.cancelAfterInputs = true;
            tickAttachedFactory(controller);

            assertThat(base.active()).isFalse();
            assertThat(base.failure()).isNotNull();
            assertThat(factory.activeLaneCount()).isZero();
            assertThat(factory.activeRecipeCountFor(recipe.id())).isZero();
            FactorySnapshot after = factory.snapshot();
            assertThat(after.active()).isFalse();
            assertThat(after.failure()).isEqualTo(base.failure());
            assertThat(after.presentationLanes().getFirst().failure()).isEqualTo(base.failure());
            assertThat(before.activeLaneCount()).isEqualTo(1);
            assertThat(before.failure()).isNull();
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void validating_an_attached_lane_does_not_rebuild_four_lane_factory_state() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        MachineControllerBlockEntity controller = asyncFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        FactoryRuntime runtime = controllerFactoryRuntime(controller);
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(4);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_light_validation"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 4);
        runtime.tick(List.of(recipe), 1, 0L);
        assertThat(runtime.activeRuntimes()).hasSize(4);
        FactorySnapshot before = runtime.snapshot();
        CraftingRuntime lane = runtime.activeRuntimes().getFirst();
        lane.activeRecipe().setTick(lane.tickCount() + 1);
        runtime.markLaneRuntimeChanged(lane);
        int builds = runtime.laneSnapshotBuildCountForTesting();

        assertThat(lane.versionsCurrent()).isTrue();

        assertThat(runtime.laneSnapshotBuildCountForTesting()).isEqualTo(builds);
        assertThat(before.lanes()).allSatisfy(state -> assertThat(state.tick()).isZero());
    }

    @Test
    void progress_notification_refreshes_projection_without_dirtying_failure_or_accounting() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        MachineControllerBlockEntity controller = asyncFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        FactoryRuntime runtime = controllerFactoryRuntime(controller);
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(4);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_progress_notification"), MMCR.id("test_cube"),
                40, List.of(), List.of(), List.of(), 0, 4);
        runtime.tick(List.of(recipe), 1L, 0L);
        FactorySnapshot before = runtime.snapshot();
        int accounting = runtime.accountingUpdatesForTesting();
        int aggregations = runtime.failureAggregationsForTesting();
        CraftingRuntime lane = runtime.activeRuntimes().getFirst();
        lane.activeRecipe().setTick(lane.tickCount() + 1);

        assertThat(runtime.markLaneProgressChanged(lane)).isTrue();
        controller.syncRecipeRuntimeProgress(lane);

        assertThat(runtime.failureAggregationsForTesting()).isEqualTo(aggregations);
        var dirtyField = FactoryRuntime.class.getDeclaredField("failureDirty");
        dirtyField.setAccessible(true);
        assertThat(dirtyField.getBoolean(runtime)).isFalse();
        assertThat(runtime.accountingUpdatesForTesting()).isEqualTo(accounting);
        assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(4);
        FactorySnapshot after = runtime.snapshot();
        assertThat(after.lanes().getFirst().tick()).isEqualTo(before.lanes().getFirst().tick() + 1);
        for (int index = 1; index < 4; index++) {
            assertThat(after.lanes().get(index)).isSameAs(before.lanes().get(index));
        }

        ExecutionStatus blocked = ExecutionStatus.blocked(MMCR.id("progress_recovery"), MMCR.id("test"),
                FailureOccurrence.at(BuiltinFailureReasons.PER_TICK, MMCR.id("test"), FailurePhase.PER_TICK,
                        recipe.id(), null, Map.of()));
        lane.handleCapabilityTickResult(new CapabilityTickResult(List.of(), blocked, false));
        assertThat(runtime.failure()).isEqualTo(blocked);
        // Recovery may happen during BE preparation, before Post observes previousFailure.
        lane.handleCapabilityTickResult(CapabilityTickResult.empty());
        controller.syncRecipeRuntimeProgress(lane);
        assertThat(runtime.failure()).isNull();
        assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(4);
    }

    @Test
    void cancelling_one_attached_lane_updates_recipe_limits_once_without_recounting_other_lanes() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        MachineControllerBlockEntity controller = asyncFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        FactoryRuntime runtime = controllerFactoryRuntime(controller);
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(4);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("incremental_factory_accounting"), MMCR.id("test_cube"),
                40, List.of(), List.of(), List.of(), 0, 4);
        runtime.tick(List.of(recipe), 1L, 0L);
        assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(4);
        CraftingRuntime changed = runtime.activeRuntimes().getFirst();
        int updates = runtime.accountingUpdatesForTesting();
        changed.invalidate();
        runtime.markLaneRuntimeChanged(changed);
        assertThat(runtime.activeLaneCount()).isEqualTo(3);
        assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(3);
        assertThat(runtime.accountingUpdatesForTesting()).isEqualTo(updates + 1);
        runtime.markLaneRuntimeChanged(changed);
        assertThat(runtime.accountingUpdatesForTesting()).isEqualTo(updates + 1);
        runtime.clear();
        assertThat(runtime.activeLaneCount()).isZero();
        assertThat(runtime.activeRecipeCountFor(recipe.id())).isZero();
    }

    @Test
    void factory_metadata_observes_new_structure_without_recursing_through_a_lazy_controller_projection()
            throws ReflectiveOperationException {
        MachineControllerBlockEntity controller = stagedController(2);
        FactoryRuntime factory = new FactoryRuntime();
        factory.ensureBaseLane(controller);
        FactorySnapshot before = factory.snapshot();
        assertThat(before.matchedStage()).isEqualTo(2);
        var reset = MachineControllerRuntime.class.getDeclaredMethod("resetStructure", Machine.class, boolean.class);
        reset.setAccessible(true);
        reset.invoke(controllerRuntime(controller), controller.currentStructureSnapshot().configuredMachine(), false);
        assertThat(controller.currentStructureSnapshot().formed()).isFalse();
        assertThat(controller.currentStructureSnapshot().matchedStage()).isZero();
        FactorySnapshot after = factory.snapshot();
        assertThat(after).isNotSameAs(before);
        assertThat(after.matchedStage()).isZero();
        assertThat(before.matchedStage()).isEqualTo(2);
    }

    @Test
    void advancing_one_attached_lane_reuses_the_other_three_crafting_and_thread_snapshots() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        MachineControllerBlockEntity controller = asyncFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        FactoryRuntime runtime = controllerFactoryRuntime(controller);
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(4);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_one_lane_snapshot"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 4);
        runtime.tick(List.of(recipe), 1, 0L);
        assertThat(runtime.activeRuntimes()).hasSize(4);
        FactorySnapshot before = runtime.snapshot();
        int builds = runtime.laneSnapshotBuildCountForTesting();
        long epoch = runtime.stateEpoch();
        CraftingRuntime lane = runtime.activeRuntimes().getFirst();
        lane.activeRecipe().setTick(lane.tickCount() + 1);
        runtime.markLaneRuntimeChanged(lane);
        int accountingUpdates = runtime.accountingUpdatesForTesting();
        assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(4);
        runtime.markLaneRuntimeChanged(lane);
        assertThat(runtime.accountingUpdatesForTesting()).isEqualTo(accountingUpdates);

        assertThat(runtime.stateEpoch()).isGreaterThan(epoch);
        FactorySnapshot after = runtime.snapshot();

        assertThat(after).isNotSameAs(before).isSameAs(runtime.snapshot());
        assertThat(after.lanes()).hasSize(4).isUnmodifiable();
        assertThat(after.presentationLanes()).hasSize(4).isUnmodifiable();
        assertThat(after.lanes().getFirst()).isNotSameAs(before.lanes().getFirst());
        assertThat(after.presentationLanes().getFirst()).isNotSameAs(before.presentationLanes().getFirst());
        assertThat(after.lanes().getFirst().tick()).isEqualTo(1);
        assertThat(after.presentationLanes().getFirst().tick()).isEqualTo(1);
        for (int index = 1; index < 4; index++) {
            assertThat(after.lanes().get(index)).isSameAs(before.lanes().get(index));
            assertThat(after.presentationLanes().get(index)).isSameAs(before.presentationLanes().get(index));
        }
        List<FactoryRuntime.ThreadSnapshot> threads = runtime.threadSnapshots();
        for (int index = 0; index < 4; index++) {
            assertThat(threads.get(index)).isSameAs(after.presentationLanes().get(index));
        }
        assertThat(runtime.laneSnapshotBuildCountForTesting() - builds).isEqualTo(1);
        assertThat(before.lanes()).allSatisfy(state -> assertThat(state.tick()).isZero());
        assertThat(before.presentationLanes()).allSatisfy(thread -> assertThat(thread.tick()).isZero());
    }

    @Test
    void many_lane_snapshots_collect_state_once_and_keep_previous_progress_on_pause_and_finish() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(16);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("many_lane_snapshot"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 16);
        runtime.tick(List.of(recipe), 1, 0L);
        int builds = runtime.laneSnapshotBuildCountForTesting();
        FactorySnapshot started = runtime.snapshot();
        assertThat(started.lanes()).hasSize(16);
        assertThat(runtime.laneSnapshotBuildCountForTesting() - builds).isEqualTo(runtime.laneCount());
        assertThat(runtime.snapshot()).isSameAs(started);
        runtime.threadSnapshots();
        assertThat(runtime.laneSnapshotBuildCountForTesting() - builds).isEqualTo(runtime.laneCount());

        runtime.tick(List.of(recipe), 1, 1L);
        FactorySnapshot progressed = runtime.snapshot();
        assertThat(progressed.lanes()).allSatisfy(lane -> assertThat(lane.tick()).isGreaterThan(0));
        assertThat(started.lanes()).allSatisfy(lane -> assertThat(lane.tick()).isZero());
        for (int index = 0; index < progressed.lanes().size(); index++) {
            assertThat(progressed.presentationLanes().get(index).tick()).isEqualTo(progressed.lanes().get(index).tick());
            assertThat(progressed.presentationLanes().get(index).recipeId()).isEqualTo(recipe.id().toString());
        }

        runtime.pause();
        FactorySnapshot paused = runtime.snapshot();
        assertThat(paused.paused()).isTrue();
        assertThat(paused.lanes()).allSatisfy(lane -> assertThat(lane.status().isPaused()).isTrue());
        assertThat(progressed.lanes()).allSatisfy(lane -> assertThat(lane.status().isPaused()).isFalse());
        for (int index = 0; index < paused.lanes().size(); index++) {
            assertThat(paused.lanes().get(index)).isNotSameAs(progressed.lanes().get(index));
            assertThat(paused.presentationLanes().get(index)).isSameAs(progressed.presentationLanes().get(index));
        }
        String pausedMessage = paused.lanes().getFirst().status().getUnlocMessage();
        paused.lanes().getFirst().status().overrideStatusMessage("mmcr.test.consumer_mutation");
        assertThat(runtime.snapshot()).isSameAs(paused);
        assertThat(paused.lanes().getFirst().status().getUnlocMessage()).isEqualTo(pausedMessage);
        runtime.resume();
        FactorySnapshot resumed = runtime.snapshot();
        assertThat(resumed.paused()).isFalse();
        assertThat(resumed.lanes()).allSatisfy(lane -> assertThat(lane.status().isPaused()).isFalse());
        assertThat(paused.lanes()).allSatisfy(lane -> assertThat(lane.status().isPaused()).isTrue());
        for (int index = 0; index < resumed.lanes().size(); index++) {
            assertThat(resumed.lanes().get(index)).isNotSameAs(paused.lanes().get(index));
            assertThat(resumed.presentationLanes().get(index)).isSameAs(paused.presentationLanes().get(index));
        }
        List<CraftingRuntime> active = runtime.activeRuntimes();
        for (CraftingRuntime lane : active) {
            for (int step = 0; step < 20; step++) lane.tick();
            assertThat(lane.finish().isFailure()).isFalse();
            runtime.markLaneRuntimeChanged(lane);
        }
        FactorySnapshot finished = runtime.snapshot();
        assertThat(finished.active()).isFalse();
        assertThat(finished.presentationLanes()).allSatisfy(lane -> assertThat(lane.active()).isFalse());
        assertThat(paused.active()).isTrue();
        runtime.tick(List.of(recipe), 1, 2L);
        FactorySnapshot restarted = runtime.snapshot();
        assertThat(restarted.lanes()).hasSize(16).allSatisfy(lane -> assertThat(lane.tick()).isZero());
        assertThat(restarted.presentationLanes()).allSatisfy(lane -> assertThat(lane.active()).isTrue());
        for (int index = 0; index < restarted.presentationLanes().size(); index++) {
            assertThat(restarted.presentationLanes().get(index)).isNotSameAs(finished.presentationLanes().get(index));
        }
        assertThat(finished.presentationLanes()).allSatisfy(lane -> assertThat(lane.active()).isFalse());
    }

    @Test
    void lane_failure_and_effective_output_revision_refresh_presentation_without_mutating_old_snapshot() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.tick(List.of(recipe("factory_revision_snapshot", 20)), 1, 0L);
        FactorySnapshot before = runtime.snapshot();
        CraftingRuntime lane = runtime.activeRuntimes().getFirst();
        lane.activeRecipe().setEffectiveExecutionSnapshot(new RecipeStartContext.ExecutionSnapshot(
                20, List.of(), List.of(new MachineOutput.ItemOutput(new ItemStack(Items.IRON_NUGGET), 1F,
                DataComponentPredicateSet.EMPTY))));
        runtime.markLaneRuntimeChanged(lane);

        int builds = runtime.laneSnapshotBuildCountForTesting();
        FactorySnapshot outputs = runtime.snapshot();
        assertThat(outputs.lanes().getFirst()).isSameAs(before.lanes().getFirst());
        assertThat(runtime.laneSnapshotBuildCountForTesting()).isEqualTo(builds);
        assertThat(outputs.presentationLanes().getFirst()).isNotSameAs(before.presentationLanes().getFirst());
        assertThat(outputs.presentationLanes().getFirst().presentation().outputs()).hasSize(1);
        assertThat(before.presentationLanes().getFirst().presentation().outputs()).isEmpty();

        lane.recordSearchFailure(null);
        runtime.markLaneRuntimeChanged(lane);
        FactorySnapshot revised = runtime.snapshot();
        assertThat(revised.failure()).isNotNull();
        assertThat(revised.lanes().getFirst().failure()).isEqualTo(revised.failure());
        assertThat(revised.presentationLanes().getFirst().failure()).isEqualTo(revised.failure());
        assertThat(revised.presentationLanes().getFirst().presentation().outputs()).hasSize(1);
        assertThat(revised.lanes().getFirst()).isNotSameAs(outputs.lanes().getFirst());
        assertThat(revised.presentationLanes().getFirst()).isNotSameAs(outputs.presentationLanes().getFirst());
        assertThat(outputs.failure()).isNull();
        assertThat(before.failure()).isNull();
        assertThat(before.presentationLanes().getFirst().presentation().outputs()).isEmpty();
        assertThat(before.lanes().getFirst().failure()).isNull();
    }

    @Test
    void searchContextUsesTheConfiguredMachineRecipePoolCatalog() {
        Identifier machineId = MMCR.id("factory_shared_pool_machine");
        Identifier recipePoolId = MMCR.id("factory_shared_pool");
        MachineDefinitions.clearForTesting();
        MachineDefinitions.register(MachineRegistration.builder(machineId).recipePoolId(recipePoolId).build());
        MachineControllerBlockEntity controller = factoryController(machineId.getPath());
        MachineRecipe candidate = RecipeTestSupport.create(MMCR.id("factory_shared_pool_recipe"), recipePoolId,
                20, List.of(), List.of());
        RecipeRegistry.registerStatic(candidate);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);

        FactorySearchContext context = runtime.createSearchContext(controller.runtimeSnapshot(), List.of(candidate), 1, 0L);

        assertThat(context.catalogVersion()).isEqualTo(RecipeRegistry.catalogForPool(recipePoolId).version());
        assertThat(context.orderedCandidates()).containsExactly(candidate);
    }

    @Test
    void search_context_does_not_expose_a_recipe_from_a_different_pool() {
        MachineControllerBlockEntity controller = factoryController("test_cube");
        MachineRecipe foreign = RecipeTestSupport.create(MMCR.id("factory_foreign_pool_recipe"),
                MMCR.id("factory_foreign_pool"), 20, List.of(), List.of());
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);

        FactorySearchContext context = runtime.createSearchContext(controller.runtimeSnapshot(), List.of(foreign), 1, 0L);

        assertThat(context.orderedCandidates()).isEmpty();
    }

    @Test
    void indexed_candidate_without_current_input_still_publishes_failure_diagnostics() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe candidate = itemInputRecipe("factory_index_missing_input", Items.IRON_INGOT);
        RecipeRegistry.registerStatic(candidate);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);

        runtime.tick(List.of(candidate), 1, 0L);

        assertThat(runtime.threadSnapshots().getFirst().lastFailureUnloc())
                .isEqualTo("gui.mmcr.controller.failure.missing_input");
    }

    @Test
    void indexed_candidates_keep_fallback_recipes_when_exact_inputs_are_unavailable() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe exact = itemInputRecipe("factory_index_exact", Items.IRON_INGOT);
        MachineRecipe fallback = recipe("factory_index_fallback", 20);
        RecipeRegistry.registerStatic(exact);
        RecipeRegistry.registerStatic(fallback);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);

        runtime.tick(List.of(exact, fallback), 1, 0L);

        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(fallback);
    }

    @Test
    void stage_one_controller_rejects_a_stage_two_recipe_before_starting() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        Identifier machineId = MMCR.id("test_cube");
        MachineControllerBlockEntity controller = stagedController(1);
        FactoryRuntime runtime = new FactoryRuntime();
        MachineRecipe recipe = stageRecipe("factory_stage_one_rejected", machineId);
        runtime.ensureBaseLane(controller);

        assertThat(controller.runtimeSnapshot().structure().matchedStage()).isEqualTo(1);
        runtime.tick(List.of(recipe), 1, 0L);

        assertThat(runtime.activeRuntimes()).isEmpty();
        assertThat(runtime.threadSnapshots().getFirst().failure().reason().id())
                .isEqualTo(BuiltinFailureReasons.STAGE_INSUFFICIENT.id());
    }

    @Test
    void stage_two_controller_starts_a_stage_two_recipe() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        Identifier machineId = MMCR.id("test_cube");
        MachineControllerBlockEntity controller = stagedController(2);
        FactoryRuntime runtime = new FactoryRuntime();
        MachineRecipe recipe = stageRecipe("factory_stage_two_started", machineId);
        runtime.ensureBaseLane(controller);

        assertThat(controller.runtimeSnapshot().structure().matchedStage()).isEqualTo(2);
        runtime.tick(List.of(recipe), 1, 0L);

        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(recipe);
    }

    @Test
    void unstaged_controller_treats_stage_zero_as_stage_one() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        MachineRecipe recipe = stageRecipe("factory_stage_zero_rejected", MMCR.id("test_cube"));
        runtime.ensureBaseLane(controller);

        assertThat(controller.runtimeSnapshot().structure().matchedStage()).isZero();
        runtime.tick(List.of(recipe), 1, 0L);

        assertThat(runtime.activeRuntimes()).isEmpty();
        assertThat(runtime.threadSnapshots().getFirst().failure().reason().id())
                .isEqualTo(BuiltinFailureReasons.STAGE_INSUFFICIENT.id());
    }

    @Test
    void ticking_caps_each_active_lane_to_the_controller_parallelism() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_parallel"), MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 2, false,
                true, List.of(), false, Set.of());

        runtime.tick(List.of(recipe), 4);

        FactorySnapshot snapshot = runtime.snapshot();
        assertThat(snapshot.activeLaneCount()).isEqualTo(2);
        assertThat(snapshot.maxParallelism()).isEqualTo(4);
        assertThat(snapshot.presentationLanes()).allSatisfy(lane -> {
            assertThat(lane.active()).isTrue();
            assertThat(lane.parallelism()).isEqualTo(1L);
        });
    }

    @Test
    void tick_returns_the_aggregate_factory_result_and_caches_its_snapshot() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);

        FactoryTickResult result = runtime.tick(List.of(recipe("factory_tick_result", 20)), 1, 0L);

        assertThat(result.activeLaneCount()).isEqualTo(2);
        assertThat(result.factoryFailure()).isNull();
        assertThat(result.laneStateChanged()).isTrue();
        assertThat(result.snapshotChanged()).isTrue();
        FactorySnapshot snapshot = runtime.snapshot();
        assertThat(runtime.snapshot()).isSameAs(snapshot);
    }

    @Test
    void idle_capability_failure_is_published_and_cleared_on_the_idle_fast_path() {
        CancellingInputBus input = new CancellingInputBus(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        input.blockIdle = true;

        FactoryTickResult blocked = runtime.tick(List.of(), 1, 0L);
        assertThat(blocked.factoryFailure()).isNotNull();
        FactorySnapshot before = runtime.snapshot();
        assertThat(before.failure()).isEqualTo(blocked.factoryFailure());
        assertThat(before.presentationLanes().getFirst().failure()).isEqualTo(blocked.factoryFailure());

        input.blockIdle = false;
        FactoryTickResult recovered = runtime.tick(List.of(), 1, 1L);
        assertThat(recovered.factoryFailure()).isNull();
        assertThat(recovered.snapshotChanged()).isTrue();
        assertThat(runtime.snapshot().failure()).isNull();
        assertThat(runtime.snapshot().presentationLanes().getFirst().failure()).isNull();
        assertThat(before.failure()).isEqualTo(blocked.factoryFailure());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void async_search_without_a_current_tick_or_resource_domain_does_not_search_synchronously(boolean missingDomain)
            throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        StructureClaimRegistry claims = StructureClaimRegistry.get(level);
        assertThat(claims.claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        installInlineFactoryCoordinator(level);
        try {
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            factory.ensureBaseLane(controller);
            MachineRecipe recipe = inputRecipe("factory_ineligible_async_search");
            RecipeRegistry.registerStatic(recipe);
            setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
            if (missingDomain) claims.release(controller.getBlockPos());
            factory.tick(List.of(recipe), 1L, level.getGameTime() + (missingDomain ? 0L : 1L));

            assertThat(factory.searchAttemptsForTesting()).isZero();
            assertThat(factory.activeRecipeCountFor(recipe.id())).isZero();
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);

            if (missingDomain) assertThat(claims.claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
            RuntimeTestFixtures.advanceGameTime(level);
            factory.tick(List.of(recipe), 1L, level.getGameTime());
            resolveSharedRequests(controller);
            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(recipe);
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(1L);
            assertThat(input.itemStorage().amount(0)).isZero();
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void async_pending_start_is_not_active_before_shared_io_grants_it() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = factoryController("test_cube");
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        FactoryRuntime runtime = controllerFactoryRuntime(controller);
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_async_pending_limit"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of());

        installInlineFactoryCoordinator(level);
        runtime.tick(List.of(recipe), 1, level.getGameTime());
        applyAsyncSearchWithoutGrant(controller);

        assertThat(runtime.activeLaneCount()).isZero();
        resolveSharedRequests(controller);
        assertThat(runtime.activeLaneCount()).isEqualTo(1);
    }

    @Test
    void recipe_pool_change_discards_pending_factory_starts() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = factoryController("test_cube");
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        installInlineFactoryCoordinator(level);
        runtime.tick(List.of(recipe("factory_recipe_pool_pending_discard", 20)), 1, level.getGameTime());
        applyAsyncSearchWithoutGrant(controller);
        assertThat(runtime.activeLaneCount()).isZero();

        runtime.discardForRecipePoolChange();
        resolveSharedRequests(controller);

        assertThat(runtime.activeLaneCount()).isZero();
    }

    @Test
    void recipe_pool_change_discards_factory_work_without_removing_lane_configuration() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        runtime.tick(List.of(recipe("factory_recipe_pool_active_discard", 20)), 1, 0L);
        assertThat(runtime.activeRuntimes()).isNotEmpty();
        runtime.pause();
        int laneCount = runtime.laneCount();

        runtime.discardForRecipePoolChange();

        assertThat(runtime.activeRuntimes()).isEmpty();
        assertThat(runtime.laneCount()).isEqualTo(laneCount);
        assertThat(runtime.laneLimit()).isEqualTo(2);
        assertThat(runtime.isPaused()).isTrue();
    }

    @Test
    void unchanged_lane_limit_does_not_rebuild_the_factory_snapshot() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        FactorySnapshot snapshot = runtime.snapshot();
        int laneCount = runtime.laneCount();

        runtime.setLaneLimit(2);

        assertThat(runtime.laneCount()).isEqualTo(laneCount);
        assertThat(runtime.snapshot()).isSameAs(snapshot);
    }

    @Test
    void clearing_and_rebuilding_lanes_drops_cached_thread_snapshots() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        MachineRecipe recipe = recipe("factory_snapshot_clear", 20);
        runtime.tick(List.of(recipe), 1, 0L);
        FactorySnapshot before = runtime.snapshot();
        Map<FactoryRecipeThread, FactoryRuntime.ThreadSnapshot> cache = laneThreadSnapshots(runtime);
        List<FactoryRecipeThread> previousLanes = List.copyOf(cache.keySet());
        assertThat(cache).hasSize(2);

        runtime.clear();

        assertThat(cache).isEmpty();
        assertThat(runtime.snapshot().lanes()).isEmpty();
        runtime.ensureBaseLane(controller);
        runtime.tick(List.of(recipe), 1, 1L);
        FactorySnapshot rebuilt = runtime.snapshot();
        assertThat(cache).hasSize(2);
        assertThat(cache.keySet()).doesNotContainAnyElementsOf(previousLanes);
        assertThat(rebuilt.presentationLanes().getFirst().laneId()).isEqualTo(before.presentationLanes().getFirst().laneId());
        assertThat(rebuilt.presentationLanes().getFirst()).isNotSameAs(before.presentationLanes().getFirst());
        assertThat(before.presentationLanes()).allSatisfy(lane -> assertThat(lane.active()).isTrue());
    }

    @Test
    void recreated_lane_owns_fresh_text_newer_than_the_retirement_and_isolated_from_the_old_lane() {
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime factory = new FactoryRuntime();
        factory.ensureBaseLane(controller);
        factory.snapshot();
        var oldLane = laneThreadSnapshots(factory).keySet().iterator().next();
        var old = controller.recipeScreenText("base");
        old.append(ControllerScreenTextScope.OPERATION, MMCR.id("progress"), Component.literal("old"));
        factory.clear();
        assertThat(old.snapshot().lines()).isEmpty();
        long deletion = old.revision() + 1;
        factory.ensureBaseLane(controller);
        var fresh = controller.recipeScreenText("base");
        assertThat(fresh).isNotSameAs(old);
        assertThat(fresh.revision()).isGreaterThan(deletion);
        fresh.append(ControllerScreenTextScope.OPERATION, MMCR.id("progress"), Component.literal("new"));
        oldLane.invalidate();
        assertThat(factory.screenTextSnapshots().get("base").lines()).singleElement()
                .satisfies(line -> assertThat(line.text().getString()).isEqualTo("new"));
    }

    @Test
    void reordering_and_removing_core_lanes_updates_indexes_and_drops_removed_cache_entries() {
        Identifier machineId = MMCR.id("test_cube");
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(machineId);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.setLaneLimit(3);
        FactoryThreadSpec first = new FactoryThreadSpec("first", List.of());
        FactoryThreadSpec second = new FactoryThreadSpec("second", List.of());
        DynamicMachine machine = new DynamicMachine(machineId, "factory snapshot order", new BlockArray(Map.of()),
                MachineControllerSpec.defaultsFor(machineId), MachineAppearanceSpec.defaults(),
                PortRequirementSpec.none(), PortTierRequirementSpec.none(), List.of(), Map.of(), 1, false, true, 3,
                List.of(first, second), List.of());
        runtime.syncCoreLanes(controller, machine, List.of());
        FactorySnapshot before = runtime.snapshot();
        Map<FactoryRecipeThread, FactoryRuntime.ThreadSnapshot> cache = laneThreadSnapshots(runtime);
        FactoryRecipeThread firstLane = cache.keySet().stream()
                .filter(lane -> lane.laneId().equals("core-first")).findFirst().orElseThrow();
        FactoryRecipeThread secondLane = cache.keySet().stream()
                .filter(lane -> lane.laneId().equals("core-second")).findFirst().orElseThrow();
        DynamicMachine reordered = new DynamicMachine(machineId, "factory snapshot order", new BlockArray(Map.of()),
                MachineControllerSpec.defaultsFor(machineId), MachineAppearanceSpec.defaults(),
                PortRequirementSpec.none(), PortTierRequirementSpec.none(), List.of(), Map.of(), 1, false, true, 3,
                List.of(second, first), List.of());

        runtime.syncCoreLanes(controller, reordered, List.of());
        FactorySnapshot after = runtime.snapshot();

        assertThat(cache).hasSize(3).containsKeys(firstLane, secondLane);
        assertThat(after.presentationLanes().getFirst()).isSameAs(before.presentationLanes().getFirst());
        assertThat(after.presentationLanes().get(1).laneId()).isEqualTo("core-second");
        assertThat(after.presentationLanes().get(1).index()).isEqualTo(1);
        assertThat(after.presentationLanes().get(1)).isNotSameAs(before.presentationLanes().get(2));
        assertThat(after.presentationLanes().get(1).presentation()).isSameAs(before.presentationLanes().get(2).presentation());
        assertThat(after.presentationLanes().get(2).laneId()).isEqualTo("core-first");
        assertThat(after.presentationLanes().get(2).index()).isEqualTo(2);
        assertThat(after.presentationLanes().get(2)).isNotSameAs(before.presentationLanes().get(1));
        assertThat(before.presentationLanes().get(1).index()).isEqualTo(1);
        assertThat(before.presentationLanes().get(2).index()).isEqualTo(2);

        runtime.syncCoreLanes(controller, null, List.of());

        assertThat(cache).hasSize(1).doesNotContainKeys(firstLane, secondLane);
        assertThat(runtime.snapshot().presentationLanes().getFirst()).isSameAs(before.presentationLanes().getFirst());
    }

    @Test
    void lowering_lane_limit_keeps_active_lanes_until_they_finish() throws ReflectiveOperationException {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        MachineRecipe recipe = recipe("factory_remove", 2);
        runtime.tick(List.of(recipe), 1);
        CraftingRuntime removed = runtime.activeRuntimes().getLast();
        assertThat(runtime.activeLaneCount()).isEqualTo(runtime.activeRuntimes().size());
        assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(runtime.activeLaneCount());
        int accountingUpdates = runtime.accountingUpdatesForTesting();
        runtime.snapshot();
        Map<FactoryRecipeThread, FactoryRuntime.ThreadSnapshot> cache = laneThreadSnapshots(runtime);
        FactoryRecipeThread removedLane = cache.keySet().stream()
                .filter(lane -> lane.runtime() == removed).findFirst().orElseThrow();
        var opening = new ControllerMenuOpenData(UUID.randomUUID(), Level.OVERWORLD, controller.getBlockPos(),
                MMCR.id("test_cube"), ControllerUiSnapshot.Kind.FACTORY, ControllerUiSnapshot.Role.NORMAL,
                false, 0, Optional.empty(), List.of());
        if (!ModUIs.FACTORY_CONTROLLER.isBound()) {
            var holder = DeferredHolder.class.getDeclaredField("holder");
            holder.setAccessible(true);
            holder.set(ModUIs.FACTORY_CONTROLLER, Holder.direct(
                    new MenuType<>(FactoryControllerMenu::clientOpen, FeatureFlags.VANILLA_SET)));
        }
        var menu = new FactoryControllerMenu(3, new Inventory(null, null), opening);
        var protocols = new UiProtocolRegistration(List.of(opening.machineId()));
        protocols.freeze();
        var client = new ControllerUiClientSession(menu, opening, Component.translatable("machine.mmcr.test_cube"),
                RegistryAccess.EMPTY, protocols, Runnable::run, System::nanoTime,
                packet -> { throw new AssertionError("Unexpected client request"); }, () -> true, () -> menu,
                () -> { throw new AssertionError("Valid factory data must not close the menu"); });
        var capture = new ControllerUiSnapshotData.CaptureCache();
        var before = publishFactoryUi(controller, runtime, capture, menu, client, 1);
        assertThat(runtime.accountingUpdatesForTesting()).isEqualTo(accountingUpdates);

        runtime.setLaneLimit(1);

        assertThat(runtime.activeLaneCount()).isEqualTo(2);
        assertThat(runtime.contains(removed)).isTrue();
        assertThat(removed.active()).isTrue();
        assertThat(cache).containsKey(removedLane);
        var lowered = publishFactoryUi(controller, runtime, capture, menu, client, 2);
        assertThat(lowered.sameShape(before)).isFalse();
        assertThat(client.snapshot().threadLimit()).isEqualTo(runtime.laneLimit()).isEqualTo(1);
        assertThat(client.snapshot().activeThreadCount()).isEqualTo(runtime.activeLaneCount()).isEqualTo(2);
        assertThat(client.snapshot().lanes()).extracting(ControllerUiSnapshot.Lane::id)
                .containsExactlyElementsOf(before.lanes().stream().map(ControllerUiSnapshot.Lane::id).toList());
        assertThat(client.snapshot().lanes()).allSatisfy(lane -> {
            var actual = runtime.snapshot().presentationLanes().stream()
                    .filter(value -> value.laneId().equals(lane.id())).findFirst().orElseThrow();
            assertThat(lane.active()).isTrue();
            assertThat(lane.recipeId()).contains(recipe.id());
            assertThat(lane.tick()).isEqualTo(actual.tick());
            assertThat(lane.totalTick()).isEqualTo(actual.totalTick());
            assertThat(lane.recipe().durationTicks()).isEqualTo(actual.presentation().durationTicks());
            assertThat(lane.parallelism()).isEqualTo(actual.parallelism());
        });

        runtime.tick(List.of(recipe), 1, 1L);
        var progressed = publishFactoryUi(controller, runtime, capture, menu, client, 3);
        assertThat(progressed.sameShape(lowered)).isTrue();
        assertThat(client.snapshot().lanes()).allSatisfy(lane -> assertThat(lane.tick()).isEqualTo(1));
        runtime.tick(List.of(recipe), 1, 2L);

        assertThat(runtime.laneCount()).isEqualTo(1);
        assertThat(runtime.contains(removed)).isFalse();
        assertThat(cache).doesNotContainKey(removedLane);
        var completed = publishFactoryUi(controller, runtime, capture, menu, client, 4);
        assertThat(completed.sameShape(progressed)).isFalse();
        assertThat(client.snapshot().lanes()).extracting(ControllerUiSnapshot.Lane::id)
                .containsExactly("base").doesNotContain(removedLane.laneId());
        assertThat(client.snapshot().activeThreadCount()).isEqualTo(runtime.activeLaneCount());
        assertThat(client.isOpen()).isTrue();
    }

    private static ControllerUiSnapshotData publishFactoryUi(MachineControllerBlockEntity controller, FactoryRuntime runtime,
                                                             ControllerUiSnapshotData.CaptureCache cache,
                                                             FactoryControllerMenu menu, ControllerUiClientSession client,
                                                             long revision) {
        var source = controller.runtimeSnapshot();
        var aggregate = new ControllerRuntimeSnapshot(source.structure(), source.capabilityVersion(), source.modifierVersion(),
                source.stateVersion(), source.foundModifiers(), source.foundLevels(), source.linkedPortPositions(),
                source.moduleConnectionStatus(), source.installedModuleCount(), source.crafting(), runtime.snapshot(),
                source.componentPresentations(), source.capabilityPresentations(), source.foundLevelIds(), source.machineId(),
                source.machineName(), source.controllerRole(), true, true, source.parallelControllerCount(),
                source.maxParallelControllerCount(), source.maxParallelism());
        var opening = menu.uiOpenData();
        var snapshot = cache.capture(opening.sessionId(), revision, opening.dimension(), opening.pos(), aggregate,
                null, false, List.of(), Map.of());
        var packet = new PktControllerUiSnapshotPayload(menu.containerId, opening.sessionId(), revision, snapshot);
        var wire = ControllerUiPayloadCodec.encodeBounded(PktControllerUiSnapshotPayload.STREAM_CODEC, packet,
                RegistryAccess.EMPTY, ControllerUiPayloadCodec.SNAPSHOT_LIMIT);
        var decoded = ControllerUiPayloadCodec.decodeExact(PktControllerUiSnapshotPayload.STREAM_CODEC, wire,
                RegistryAccess.EMPTY, ControllerUiPayloadCodec.SNAPSHOT_LIMIT);
        assertThat(decoded.snapshotData()).isEqualTo(snapshot);
        client.handle(decoded);
        assertThat(client.snapshot().revision()).isEqualTo(revision);
        return decoded.snapshotData();
    }

    @Test
    void pattern_reservations_count_only_the_same_recipe_for_thread_admission() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        MachineRecipe first = RecipeTestSupport.create(MMCR.id("factory_reserved_first"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 1);
        MachineRecipe second = RecipeTestSupport.create(MMCR.id("factory_reserved_second"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 1);

        assertThat(runtime.reservePatternStart(first, 1L, List.of())).isNotNull();
        assertThat(runtime.reservePatternStart(second, 1L, List.of())).isNotNull();
    }

    @Test
    void idle_dynamic_lanes_are_cleaned_up_after_their_timeout() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);

        runtime.tick(List.of(recipe("factory_idle_cleanup", 1)), 1);
        assertThat(runtime.laneCount()).isEqualTo(2);
        runtime.snapshot();
        Map<FactoryRecipeThread, FactoryRuntime.ThreadSnapshot> cache = laneThreadSnapshots(runtime);
        FactoryRecipeThread removedLane = cache.keySet().stream()
                .filter(lane -> !lane.isBaseThread()).findFirst().orElseThrow();
        for (int tick = 1; tick <= 201; tick++) runtime.tick(List.of(), 1, tick);

        assertThat(runtime.laneCount()).isEqualTo(1);
        assertThat(runtime.activeLaneCount()).isZero();
        assertThat(cache).hasSize(1).doesNotContainKey(removedLane);
    }

    @Test
    void shared_input_is_reserved_by_only_one_active_lane() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        ItemStack stack = new ItemStack(Items.IRON_INGOT, 1);
        stack.set(DataComponents.MAX_STACK_SIZE, 64);
        setItem(input.itemStorage(), 0, stack);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);

        runtime.tick(List.of(RecipeTestSupport.create(MMCR.id("factory_shared_input"), MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 2, false, List.of(), List.of(
                new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1,
                        ItemStack.EMPTY)))), 1);

        assertThat(runtime.activeLaneCount()).isEqualTo(1);
        assertThat(input.itemStorage().amount(0)).isZero();
    }

    @Test
    void async_worker_fallback_replans_and_commits_at_available_parallelism() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 1));
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);

        runtime.tick(List.of(inputRecipe("async_worker_fallback")), 2, level.getGameTime());
        resolveSharedRequests(controller);

        assertThat(runtime.activeRuntimes()).singleElement().satisfies(active -> {
            assertThat(active.parallelism()).isEqualTo(1L);
            assertThat(active.recipe().id()).isEqualTo(MMCR.id("async_worker_fallback"));
        });
        assertThat(input.itemStorage().amount(0)).isZero();
    }

    @Test
    void async_planning_values_delay_a_less_specific_candidate_when_a_competing_input_is_missing() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 1));
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe specific = RecipeTestSupport.create(MMCR.id("async_specific_candidate"), MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY),
                new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.GOLD_INGOT), 1, ItemStack.EMPTY)));
        MachineRecipe fallback = inputRecipe("async_fallback_candidate");

        runtime.tick(List.of(specific, fallback), 1, level.getGameTime());
        resolveSharedRequests(controller);

        assertThat(runtime.activeRuntimes()).isEmpty();
    }

    @Test
    void finished_lane_restarts_from_the_queued_candidate() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe recipe = recipe("factory_restart", 1);

        runtime.tick(List.of(recipe), 1);
        long contexts = runtime.fullSearchContextsForTesting();
        var beforeRestart = new AtomicReference<ControllerRuntimeSnapshot>();
        runtime.tick(List.of(recipe), 1, () -> {
            beforeRestart.set(controller.currentRuntimeSnapshot());
            controller.componentRuntime().markCapabilityPresentationChanged();
        });
        assertThat(beforeRestart.get()).isNotNull();
        assertThat(controller.executionRuntimeSnapshot()).isSameAs(beforeRestart.get());
        assertThat(controller.currentRuntimeSnapshot()).isNotSameAs(beforeRestart.get());
        assertThat(runtime.fullSearchContextsForTesting() - contexts).isLessThanOrEqualTo(1L);

        assertThat(runtime.activeLaneCount()).isEqualTo(1);
        assertThat(runtime.activeRuntimes().getFirst().recipe()).isEqualTo(recipe);
        assertThat(runtime.activeRuntimes().getFirst().tickCount()).isZero();
    }

    @Test
    void finished_lane_restarts_its_last_recipe_before_candidate_ordering() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        RuntimeTestFixtures.formStructure(controller, controller.structureSnapshot().configuredMachine());
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe cached = recipe("z_factory_cached", 1);
        MachineRecipe fallback = recipe("a_factory_fallback", 1);

        runtime.tick(List.of(cached), 1);
        runtime.tick(List.of(fallback, cached), 1);

        assertThat(runtime.activeRuntimes()).hasSize(1);
        assertThat(runtime.activeRuntimes().getFirst().recipe()).isEqualTo(cached);
    }

    @Test
    void last_recipe_commit_failure_searches_an_available_alternative() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        EnergyInputHatchBlockEntity energy = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), energy);
        energy.energyStorage().setAmount(4L);
        MachineRecipe cached = RecipeTestSupport.create(MMCR.id("factory_cached_energy"), MMCR.id("test_cube"),
                1, List.of(new EnergyRequirement(4L)), List.of());
        MachineRecipe alternative = recipe("factory_available_alternative", 20);
        RecipeRegistry.registerStaticBatch(List.of(cached, alternative));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);

        runtime.tick(List.of(cached), 1L, 0L);
        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(cached);
        long searches = runtime.searchAttemptsForTesting();
        runtime.tick(List.of(cached, alternative), 1L, 1L);
        resolveSharedRequests(controller);

        assertThat(energy.getEnergyStorage().amount()).isZero();
        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(alternative);
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(searches + 1L);
    }

    @Test
    void failed_full_search_wakes_for_another_candidates_input() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe iron = RecipeTestSupport.create(MMCR.id("factory_last_iron"), MMCR.id("test_cube"),
                1, List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                        new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY)));
        MachineRecipe gold = itemInputRecipe("factory_other_gold", Items.GOLD_INGOT);
        RecipeRegistry.registerStaticBatch(List.of(iron, gold));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
        runtime.tick(List.of(iron, gold), 1L, 0L);
        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(iron);
        runtime.tick(List.of(iron, gold), 1L, 1L);
        assertThat(runtime.activeRuntimes()).isEmpty();
        long searches = runtime.searchAttemptsForTesting();
        assertThat(searches).isEqualTo(2L);

        setItem(input.itemStorage(), 0, new ItemStack(Items.GOLD_INGOT));
        runtime.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT));
        runtime.tick(List.of(iron, gold), 1L, 2L);
        resolveSharedRequests(controller);

        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(gold);
        assertThat(input.itemStorage().amount(0)).isZero();
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(searches + 1L);
    }

    @Test
    void full_search_wakeup_preserves_non_primary_failure_reasons() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        EnergyInputHatchBlockEntity energy = RuntimeTestFixtures.energyInput(new BlockPos(2, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input, energy);
        MachineRecipe needsEnergy = RecipeTestSupport.create(MMCR.id("factory_non_primary_energy"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                        new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY),
                        new EnergyRequirement(4L)));
        setItem(input.itemStorage(), 1, new ItemStack(Items.IRON_INGOT));
        MachineRecipe needsGold = itemInputRecipe("factory_non_primary_gold", Items.GOLD_INGOT);
        RecipeRegistry.registerStaticBatch(List.of(needsEnergy, needsGold));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.tick(List.of(needsEnergy, needsGold), 1L, 0L);
        assertThat(runtime.snapshot().failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);

        runtime.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.COPPER_INGOT));
        runtime.tick(List.of(needsEnergy, needsGold), 1L, 1L);
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(1L);
        setItem(input.itemStorage(), 0, new ItemStack(Items.GOLD_INGOT));
        runtime.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT));
        runtime.tick(List.of(needsEnergy, needsGold), 1L, 2L);
        resolveSharedRequests(controller);

        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(needsGold);
        assertThat(input.itemStorage().amount(0)).isZero();
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(2L);
    }

    @Test
    void finish_restart_respects_current_recipe_thread_limit() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        RuntimeTestFixtures.formStructure(controller, controller.structureSnapshot().configuredMachine());
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_finish_limit_one"), MMCR.id("test_cube"),
                1, List.of(), List.of(), List.of(), 0, 1);
        RecipeRegistry.registerStatic(recipe);
        runtime.tick(List.of(recipe), 1L, 0L);
        CraftingRuntime owner = runtime.activeRuntimes().getFirst();
        long searches = runtime.searchAttemptsForTesting();

        runtime.tick(List.of(recipe), 1L, 1L);

        assertThat(runtime.activeRuntimes()).containsExactly(owner);
        assertThat(owner.recipe()).isSameAs(recipe);
        assertThat(owner.tickCount()).isZero();
        assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(1);
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(searches);
    }

    @ParameterizedTest
    @EnumSource(MachineWorkMode.class)
    void deferred_last_recipe_does_not_arm_factory_backoff(MachineWorkMode mode) throws Exception {
        ConfigTestSupport.setMachineWorkMode(mode);
        MachineControllerBlockEntity controller = attachedFactoryController(
                RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0)));
        ServerLevel level = (ServerLevel) controller.getLevel();
        ArrayDeque<Runnable> workers = new ArrayDeque<>();
        AtomicBoolean holdWorkers = new AtomicBoolean();
        MachineAsyncCoordinator coordinator = MachineAsyncCoordinator.forTesting(task -> {
            if (holdWorkers.get()) workers.addLast(task);
            else task.run();
        });
        installFactoryCoordinator(level, coordinator);
        try {
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_deferred_receipt_" + mode.name().toLowerCase()),
                    controller.currentRecipePoolId(), 2, List.of(), List.of());
            RecipeRegistry.registerStatic(recipe);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            tickAttachedFactory(controller);
            CraftingRuntime base = factoryBaseRuntime(factory);
            assertThat(base.active()).isTrue();
            assertThat(base.installedProgram()).isNotNull();
            holdWorkers.set(true);
            long searches = factory.searchAttemptsForTesting();

            // Explicitly finish both admitted executions without acknowledging their terminal receipts.
            for (int execution = 0; execution < 2; execution++) {
                for (int tick = 0; tick < recipe.tickTime(); tick++) {
                    RuntimeTestFixtures.advanceGameTime(level);
                    RuntimeTestFixtures.beginLevelTick(level, true);
                    controller.serverTick();
                    LevelTickFireEvents.completeLevelTick(level);
                }
                if (execution == 0 && !base.active()) {
                    // A queued ASYNC restart is admitted at its next execution boundary.
                    RuntimeTestFixtures.advanceGameTime(level);
                    RuntimeTestFixtures.beginLevelTick(level, true);
                    controller.serverTick();
                    LevelTickFireEvents.completeLevelTick(level);
                    assertThat(base.active()).isTrue();
                    assertThat(base.tickCount()).isZero();
                }
            }
            assertThat(base.active()).isFalse();
            assertThat(base.ledger().state().outputPaid()).isTrue();
            factory.snapshot();
            FactoryRecipeThread lane = laneThreadSnapshots(factory).keySet().stream()
                    .filter(FactoryRecipeThread::isBaseThread).findFirst().orElseThrow();
            assertThat(lane.searchFailureKey()).isNull();
            assertThat(lane.hasFullSearchPending()).isFalse();
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(searches);
            assertThat(SharedIoCoordinator.get(level).reserveExecution(base, lane.laneId())).isFalse();

            coordinator.pumpReceiptDrains();
            assertThat(workers).isNotEmpty();
            var tasksField = MachineAsyncCoordinator.class.getDeclaredField("tasks");
            tasksField.setAccessible(true);
            assertThat((Map<?, ?>) tasksField.get(coordinator)).isEmpty();
            var drainsField = MachineAsyncCoordinator.class.getDeclaredField("receiptDrains");
            drainsField.setAccessible(true);
            int receiptWorkers = 0;
            for (Object drain : ((Map<?, ?>) drainsField.get(coordinator)).values()) {
                var queuedField = drain.getClass().getDeclaredField("queued");
                queuedField.setAccessible(true);
                if (((AtomicBoolean) queuedField.get(drain)).get()) receiptWorkers++;
            }
            assertThat(workers).hasSize(receiptWorkers);
            while (!workers.isEmpty()) workers.removeFirst().run();
            SharedIoCoordinator.get(level).drainReceiptAcknowledgements(level);
            RuntimeTestFixtures.advanceGameTime(level);
            RuntimeTestFixtures.beginLevelTick(level, true);
            controller.serverTick();
            SharedIoCoordinator.get(level).executeInstalled(level);

            assertThat(base.active()).isTrue();
            assertThat(base.recipe()).isSameAs(recipe);
            assertThat(base.installedProgram()).isNotNull();
            assertThat(lane.isStartPending()).isFalse();
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(searches);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void old_multi_candidate_backoff_rebuilds_dependencies_and_starts_the_other_recipe() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe iron = itemInputRecipe("factory_old_backoff_iron", Items.IRON_INGOT);
        MachineRecipe gold = itemInputRecipe("factory_old_backoff_gold", Items.GOLD_INGOT);
        RecipeRegistry.registerStaticBatch(List.of(iron, gold));
        FactoryRuntime saved = new FactoryRuntime();
        saved.ensureBaseLane(controller);
        saved.tick(List.of(iron, gold), 1L, 0L);
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
        saved.save(output);
        var tag = output.buildResult();
        var oldLane = tag.getCompoundOrEmpty("lane_0");
        oldLane.putBoolean("has_last", true);
        oldLane.putString("last_recipe", iron.id().toString());
        tag.put("lane_0", oldLane);
        FactoryRuntime restored = new FactoryRuntime();
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, tag), controller);
        setItem(input.itemStorage(), 0, new ItemStack(Items.GOLD_INGOT));

        restored.tick(List.of(iron, gold), 1L, 1L);
        resolveSharedRequests(controller);

        assertThat(restored.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(gold);
        assertThat(restored.searchAttemptsForTesting()).isEqualTo(1L);
        assertThat(input.itemStorage().amount(0)).isZero();
    }

    @Test
    void pending_lane_counts_even_when_previous_search_failed_and_excludes_its_own_contribution_at_commit() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        installInlineFactoryCoordinator(level);
        try {
            FactoryRuntime runtime = controllerFactoryRuntime(controller);
            runtime.ensureBaseLane(controller);
            runtime.setLaneLimit(2);
            MachineRecipe recipe = inputRecipe("factory_pending_after_failure");
            RecipeRegistry.registerStatic(recipe);
            runtime.tick(List.of(recipe), 1L, level.getGameTime());
            resolveSharedRequests(controller);
            assertThat(runtime.activeRuntimes()).isEmpty();
            setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 2));
            runtime.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT));
            ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
            RuntimeTestFixtures.advanceGameTime(level);
            runtime.tick(List.of(recipe), 1L, level.getGameTime());
            applyAsyncSearchWithoutGrant(controller);

            assertThat(runtime.activeRuntimes()).isEmpty();
            assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(1);
            resolveSharedRequests(controller);

            assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(recipe);
            assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(1);
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void lowering_lane_limit_before_pending_commit_does_not_charge_the_removed_lane() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        installInlineFactoryCoordinator(level);
        try {
            FactoryRuntime runtime = controllerFactoryRuntime(controller);
            runtime.ensureBaseLane(controller);
            runtime.setLaneLimit(2);
            MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_late_limit_change"), MMCR.id("test_cube"),
                    20, List.of(), List.of(), List.of(), 0, 2, false, List.of(), List.of(
                            new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY)));
            RecipeRegistry.registerStatic(recipe);
            setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 2));
            runtime.tick(List.of(recipe), 1L, level.getGameTime());
            resolveSharedRequests(controller);
            RuntimeTestFixtures.advanceGameTime(level);
            runtime.tick(List.of(recipe), 1L, level.getGameTime());
            applyAsyncSearchWithoutGrant(controller);
            assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(recipe);
            assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(2);
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
            runtime.setLaneLimit(1);

            resolveSharedRequests(controller);

            assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(recipe);
            assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(1);
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void clearing_a_factory_before_its_pending_grant_preserves_inputs_and_the_new_lifecycle() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        installInlineFactoryCoordinator(level);
        try {
            FactoryRuntime runtime = controllerFactoryRuntime(controller);
            runtime.ensureBaseLane(controller);
            MachineRecipe recipe = inputRecipe("factory_old_lane_grant");
            RecipeRegistry.registerStatic(recipe);
            setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
            runtime.tick(List.of(recipe), 1L, level.getGameTime());
            applyAsyncSearchWithoutGrant(controller);
            long searches = runtime.searchAttemptsForTesting();
            assertThat(runtime.activeRecipeCountFor(recipe.id())).isEqualTo(1);
            runtime.clear();
            runtime.ensureBaseLane(controller);
            resolveSharedRequests(controller);

            assertThat(runtime.activeRuntimes()).isEmpty();
            assertThat(runtime.activeRecipeCountFor(recipe.id())).isZero();
            assertThat(runtime.searchAttemptsForTesting()).isEqualTo(searches);
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);

            RuntimeTestFixtures.advanceGameTime(level);
            runtime.tick(List.of(recipe), 1L, level.getGameTime());
            resolveSharedRequests(controller);
            assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(recipe);
            assertThat(input.itemStorage().amount(0)).isZero();
            assertThat(runtime.searchAttemptsForTesting()).isEqualTo(searches + 1L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void paused_factory_discards_unpaid_pending_work_and_resumes_without_resource_backoff() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        installInlineFactoryCoordinator(level);
        try {
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            factory.ensureBaseLane(controller);
            MachineRecipe recipe = inputRecipe("factory_pause_pending");
            RecipeRegistry.registerStatic(recipe);
            setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
            factory.tick(List.of(recipe), 1L, level.getGameTime());
            applyAsyncSearchWithoutGrant(controller);
            long searches = factory.searchAttemptsForTesting();
            factory.cancelAsyncState();
            factory.pause();
            resolveSharedRequests(controller);
            assertThat(factory.activeRuntimes()).isEmpty();
            assertThat(factory.activeRecipeCountFor(recipe.id())).isZero();
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(searches);

            factory.resume();
            RuntimeTestFixtures.advanceGameTime(level);
            factory.tick(List.of(recipe), 1L, level.getGameTime());
            resolveSharedRequests(controller);

            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(recipe);
            assertThat(input.itemStorage().amount(0)).isZero();
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(searches + 1L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void cached_recipe_does_not_restart_after_its_required_structure_stage_is_lost() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        MachineControllerBlockEntity controller = stagedController(2);
        FactoryRecipeThread lane = FactoryRecipeThread.simple(controller);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_cached_stage_lost"), MMCR.id("test_cube"),
                1, List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(StageRequirement.input(2)));
        RecipeRegistry.registerStatic(recipe);
        assertThat(lane.searchAndStartRecipe(List.of(recipe), 1L,
                controller.currentRuntimeSnapshot().structure().version())).isEqualTo(RecipeThread.StartResult.STARTED);
        lane.runtime().tick();
        lane.runtime().finish();
        lane.onRecipeFinished();
        var publish = MachineControllerRuntime.class.getDeclaredMethod("publishStructureState",
                boolean.class, boolean.class, Machine.class, int.class);
        publish.setAccessible(true);
        publish.invoke(controllerRuntime(controller), true, true,
                controller.currentStructureSnapshot().configuredMachine(), 1);
        var current = controller.currentRuntimeSnapshot();

        assertThat(lane.tryRestartLastRecipe(List.of(recipe), 1L, current.structure().version(),
                current.capabilityVersion(), current.modifierVersion(), current.stateVersion()))
                .isEqualTo(RecipeThread.StartResult.NO_MATCH);
        assertThat(lane.runtime().active()).isFalse();
        assertThat(lane.hasFullSearchPending()).isTrue();
        assertThat(lane.searchFailureKey()).isNull();
        MachineRecipe alternative = RecipeTestSupport.create(MMCR.id("factory_after_stage_loss"), MMCR.id("test_cube"),
                20, List.of(), List.of());
        RecipeRegistry.registerStatic(alternative);
        assertThat(lane.searchAndStartRecipe(List.of(recipe, alternative), 1L, current.structure().version()))
                .isEqualTo(RecipeThread.StartResult.STARTED);
        assertThat(lane.runtime().recipe()).isSameAs(alternative);
        assertThat(lane.hasFullSearchPending()).isFalse();
    }

    // Take out
    // @ParameterizedTest
    // @EnumSource(MachineWorkMode.class)
    // void factory_lane_continues_the_last_recipe_without_an_idle_boundary(MachineWorkMode mode) {
    //     assertFactoryLaneContinuesLastRecipe(mode, false);
    // }

    // @ParameterizedTest
    // @EnumSource(MachineWorkMode.class)
    // void locked_factory_lane_continues_the_last_recipe_without_an_idle_boundary(MachineWorkMode mode) {
    //     assertFactoryLaneContinuesLastRecipe(mode, true);
    // }

    private void assertFactoryLaneContinuesLastRecipe(MachineWorkMode mode) {
        MachineControllerBlockEntity controller = factoryController("test_cube");
        ServerLevel level = (ServerLevel) controller.getLevel();
        assertThat(StructureClaimRegistry.get(level).claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe recipe = recipe("factory_last_recipe_continuation", 1);
        RecipeRegistry.registerStatic(recipe);
        ConfigTestSupport.setMachineWorkMode(mode);

        runtime.tick(List.of(recipe), 1, level.getGameTime());
        resolveSharedRequests(controller);
        assertThat(runtime.activeRuntimes()).hasSize(1);
        for (int tick = 0; tick < 4; tick++) {
            RuntimeTestFixtures.advanceGameTime(level);
            runtime.tick(List.of(recipe), 1, level.getGameTime());
            resolveSharedRequests(controller);
            assertThat(runtime.activeRuntimes()).hasSize(1);
            assertThat(runtime.activeRuntimes().getFirst().recipe()).isEqualTo(recipe);
        }

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(1L);
    }

    @Test
    void completed_lane_does_not_restart_a_recipe_removed_from_the_current_catalog() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe removed = recipe("z_factory_removed", 1);
        MachineRecipe replacement = recipe("a_factory_replacement", 1);
        RecipeRegistry.replaceDynamic(Map.of(removed.id(), removed));

        runtime.tick(List.of(removed), 1, 0L);
        RecipeRegistry.replaceDynamic(Map.of(replacement.id(), replacement));
        runtime.tick(List.of(removed, replacement), 1, 1L);

        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe)
                .containsExactly(replacement);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deleted_source_is_not_reaccepted_by_full_search_even_when_it_sorts_first(boolean hasAlternative) {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe removed = itemInputRecipe("a_factory_deleted_source", Items.IRON_INGOT);
        MachineRecipe alternative = itemInputRecipe("z_factory_current_source", Items.GOLD_INGOT);
        RecipeRegistry.replaceDynamic(Map.of(removed.id(), removed));
        FactoryRuntime factory = new FactoryRuntime();
        factory.ensureBaseLane(controller);
        factory.tick(List.of(removed), 1L, 0L);
        RecipeRegistry.replaceDynamic(hasAlternative ? Map.of(alternative.id(), alternative) : Map.of());
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
        setItem(input.itemStorage(), 1, new ItemStack(Items.GOLD_INGOT));

        factory.tick(hasAlternative ? List.of(removed, alternative) : List.of(removed), 1L, 1L);

        assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
        if (hasAlternative) {
            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(alternative);
            assertThat(input.itemStorage().amount(1)).isZero();
        } else {
            assertThat(factory.activeRuntimes()).isEmpty();
            assertThat(input.itemStorage().amount(1)).isEqualTo(1L);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void full_search_rebinds_equal_catalog_sources_and_rejects_changed_definitions(boolean compatible) {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe original = itemInputRecipe("factory_stale_full_source", Items.IRON_INGOT);
        MachineRecipe current = itemInputRecipe(original.id().getPath(), compatible ? Items.IRON_INGOT : Items.GOLD_INGOT);
        RecipeRegistry.replaceDynamic(Map.of(original.id(), original));
        FactoryRuntime factory = new FactoryRuntime();
        factory.ensureBaseLane(controller);
        factory.tick(List.of(original), 1L, 0L);
        RecipeRegistry.replaceDynamic(Map.of(current.id(), current));
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
        setItem(input.itemStorage(), 1, new ItemStack(Items.GOLD_INGOT));
        factory.wakeSearches(ResourceAvailabilityNotifier.Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT));

        factory.tick(List.of(original), 1L, 1L);

        if (compatible) {
            assertThat(factory.activeRuntimes()).singleElement().satisfies(active ->
                    assertThat(active.recipe()).isSameAs(RecipeRegistry.catalogForPool(current.recipePoolId()).recipes().getFirst()));
            assertThat(input.itemStorage().amount(0)).isZero();
        } else {
            assertThat(factory.activeRuntimes()).isEmpty();
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
        }
        assertThat(input.itemStorage().amount(1)).isEqualTo(1L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void async_capture_failure_retries_without_sync_fallback_and_only_prepares_the_legal_recipe(boolean captureFailure)
            throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = captureFailure ? new CaptureFailingInputBus(new BlockPos(1, 0, 0))
                : RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        List<Identifier> prepared = new ArrayList<>();
        MachineControllerBlockEntity controller = attachedFactoryController(input,
                RecipeBehavior.builder().beforeStart(context -> prepared.add(context.recipeId())).build());
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe invalid = RecipeTestSupport.create(MMCR.id("factory_async_stage_two"), controller.currentRecipePoolId(),
                    20, List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                            StageRequirement.input(2),
                            new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY)));
            MachineRecipe legal = RecipeTestSupport.create(MMCR.id("factory_async_stage_one"), controller.currentRecipePoolId(),
                    20, List.of(), List.of(), List.of(), 1, 1, false, List.of(), List.of(
                            StageRequirement.input(1),
                            new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.GOLD_INGOT), 1, ItemStack.EMPTY)));
            RecipeRegistry.registerStaticBatch(List.of(invalid, legal));
            setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
            setItem(input.itemStorage(), 1, new ItemStack(Items.GOLD_INGOT));

            tickAttachedFactory(controller);

            FactoryRuntime factory = controllerFactoryRuntime(controller);
            if (captureFailure) {
                assertThat(factory.activeRuntimes()).isEmpty();
                assertThat(prepared).isEmpty();
                assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
                assertThat(input.itemStorage().amount(1)).isEqualTo(1L);
                factory.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT));
                tickAttachedFactory(controller);
            }
            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(legal);
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
            assertThat(input.itemStorage().amount(1)).isZero();
            assertThat(prepared).containsExactly(legal.id());
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(captureFailure ? 2L : 1L);
            factory.snapshot();
            assertThat(laneThreadSnapshots(factory).keySet()).allSatisfy(lane ->
                    assertThat(lane.isStartPending()).isFalse());
            if (captureFailure) assertThat(((CaptureFailingInputBus) input).captureFailures).isEqualTo(1);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void stale_core_worker_failure_cannot_poison_the_replacement_search_or_its_gold_wakeup(boolean expand) throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineRecipe iron = itemInputRecipe("factory_core_worker_iron", Items.IRON_INGOT);
        MachineRecipe gold = itemInputRecipe("factory_core_worker_gold", Items.GOLD_INGOT);
        RecipeRegistry.registerStaticBatch(List.of(iron, gold));
        MachineControllerBlockEntity controller = sharedFactoryController(MMCR.id("test_cube"), iron.id(), input);
        ServerLevel level = (ServerLevel) controller.getLevel();
        ArrayDeque<Runnable> workers = new ArrayDeque<>();
        MachineAsyncCoordinator coordinator = MachineAsyncCoordinator.forTesting(workers::addLast);
        installFactoryCoordinator(level, coordinator);
        try {
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            factory.setLaneLimit(2);
            factory.syncCoreLanes(controller, controller.currentStructureSnapshot().machine(), List.of(iron, gold));
            MachineRecipe blocker = recipe("factory_base_pattern_hold", 20);
            assertThat(factory.reservePatternStart(blocker, 1L, List.of())).isNotNull();
            factory.tick(List.of(iron, gold), 1L, level.getGameTime());
            assertThat(workers).hasSize(1);
            factory.snapshot();
            FactoryRecipeThread core = laneThreadSnapshots(factory).keySet().stream()
                    .filter(FactoryRecipeThread::isCoreThread).findFirst().orElseThrow();
            core.replaceRecipeSet(expand ? Set.of(iron, gold) : Set.of(gold));
            RuntimeTestFixtures.advanceGameTime(level);
            factory.tick(List.of(iron, gold), 1L, level.getGameTime());
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(2L);
            assertThat(workers).hasSize(2);

            workers.removeFirst().run();
            coordinator.pumpMainThreadSteps();
            assertThat(core.searchFailureKey()).isNull();
            assertThat(core.matchesAvailability(Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT))).isFalse();
            pumpFactoryWorkers(controller, workers);
            assertThat(factory.activeRuntimes()).isEmpty();
            assertThat(core.searchFailureKey().coreRecipeSetVersion()).isEqualTo(core.coreRecipeSetVersion());
            assertThat(core.matchesAvailability(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT))).isTrue();
            assertThat(core.matchesAvailability(Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT))).isEqualTo(expand);

            setItem(input.itemStorage(), 0, new ItemStack(Items.GOLD_INGOT));
            factory.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT));
            RuntimeTestFixtures.advanceGameTime(level);
            factory.tick(List.of(iron, gold), 1L, level.getGameTime());
            pumpFactoryWorkers(controller, workers);

            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(gold);
            assertThat(core.isStartPending()).isFalse();
            assertThat(core.searchFailureKey()).isNull();
            assertThat(input.itemStorage().amount(0)).isZero();
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(3L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void async_capture_failure_preserves_conservative_wakeups_and_recovers_precise_resource_evidence() throws Exception {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        CaptureFailingInputBus input = new CaptureFailingInputBus(new BlockPos(1, 0, 0));
        List<Identifier> prepared = new ArrayList<>();
        MachineControllerBlockEntity controller = attachedFactoryController(input,
                RecipeBehavior.builder().beforeStart(context -> prepared.add(context.recipeId())).build());
        ServerLevel level = (ServerLevel) controller.getLevel();
        installInlineFactoryCoordinator(level);
        try {
            MachineRecipe gated = RecipeTestSupport.create(MMCR.id("factory_capture_stage_failure"), controller.currentRecipePoolId(),
                    20, List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                            StageRequirement.input(2),
                            new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY)));
            MachineRecipe gold = RecipeTestSupport.create(MMCR.id("factory_capture_resource_failure"), controller.currentRecipePoolId(),
                    20, List.of(), List.of(), List.of(), 1, 1, false, List.of(), List.of(
                            StageRequirement.input(1),
                            new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.GOLD_INGOT), 1, ItemStack.EMPTY)));
            RecipeRegistry.registerStaticBatch(List.of(gated, gold));
            setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
            tickAttachedFactory(controller);
            FactoryRuntime factory = controllerFactoryRuntime(controller);
            assertThat(factory.activeRuntimes()).isEmpty();
            assertThat(input.captureFailures).isEqualTo(1);
            assertThat(prepared).isEmpty();
            factory.snapshot();
            FactoryRecipeThread lane = laneThreadSnapshots(factory).keySet().stream()
                    .filter(FactoryRecipeThread::isBaseThread).findFirst().orElseThrow();
            assertThat(lane.matchesAvailability(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT))).isTrue();
            assertThat(lane.matchesAvailability(Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT))).isTrue();
            // No synchronous search fabricated precise failures after the capture exception. A fresh worker
            // search restores exact evidence, even while gold is still absent.
            factory.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT));
            tickAttachedFactory(controller);
            assertThat(factory.activeRuntimes()).isEmpty();
            assertThat(prepared).isEmpty();
            assertThat(lane.matchesAvailability(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT))).isTrue();
            assertThat(lane.matchesAvailability(Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT))).isFalse();

            setItem(input.itemStorage(), 1, new ItemStack(Items.GOLD_INGOT));
            factory.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT));
            tickAttachedFactory(controller);

            assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(gold);
            assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
            assertThat(input.itemStorage().amount(1)).isZero();
            assertThat(lane.isStartPending()).isFalse();
            assertThat(prepared).containsExactly(gold.id());
            assertThat(factory.searchAttemptsForTesting()).isEqualTo(3L);
        } finally {
            LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
    }

    @Test
    void factory_lane_missing_energy_is_not_reported_as_missing_input() {
        EnergyInputHatchBlockEntity energy = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), energy);
        energy.energyStorage().setAmount(2);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_missing_energy"), MMCR.id("test_cube"), 3,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(new EnergyRequirement(2)));

        runtime.tick(List.of(recipe), 1);
        runtime.tick(List.of(recipe), 1);
        runtime.tick(List.of(recipe), 1);

        assertThat(runtime.snapshot().presentationLanes().getFirst().lastFailureUnloc())
                .isEqualTo("gui.mmcr.controller.failure.missing_energy");
    }

    @Test
    void failureInOneLaneIsPublishedWithoutDiscardingOtherActiveLanes() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        ItemStack stack = new ItemStack(Items.IRON_INGOT, 1);
        stack.set(DataComponents.MAX_STACK_SIZE, 64);
        setItem(input.itemStorage(), 0, stack);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        MachineRecipe failingRecipe = RecipeTestSupport.create(MMCR.id("factory_isolated_failure"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1,
                        ItemStack.EMPTY, 1F, List.of(), DataComponentPredicateSet.EMPTY, 0F)));
        MachineRecipe survivorRecipe = recipe("factory_isolated_survivor", 20);
        List<MachineRecipe> candidates = List.of(failingRecipe, survivorRecipe);
        runtime.tick(candidates, 1);
        assertThat(runtime.activeLaneCount()).isEqualTo(2);

        CraftingRuntime failed = runtime.activeRuntimes().getFirst();
        CraftingRuntime survivor = runtime.activeRuntimes().getLast();
        setItem(input.itemStorage(), 0, ItemStack.EMPTY);
        runtime.tick(candidates, 1);

        FactorySnapshot snapshot = runtime.snapshot();
        assertThat(failed.recipe()).isEqualTo(failingRecipe);
        assertThat(failed.failure()).isNotNull();
        assertThat(snapshot.failure()).isNotNull();
        assertThat(snapshot.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_INPUT);
        assertThat(runtime.activeLaneCount()).isEqualTo(2);
        assertThat(failed.active()).isTrue();
        assertThat(survivor.active()).isTrue();
        assertThat(survivor.failure()).isNull();
        assertThat(input.itemStorage().amount(0)).isZero();
        assertThat(snapshot.presentationLanes()).hasSize(2);
        assertThat(snapshot.presentationLanes().get(0).active()).isTrue();
        assertThat(snapshot.lanes().get(0).failure()).isNotNull();
        assertThat(snapshot.lanes().get(0).failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_INPUT);
        assertThat(snapshot.presentationLanes().get(1).active()).isTrue();
        assertThat(snapshot.lanes().get(1).failure()).isNull();
        assertThat(snapshot.presentationLanes().get(1).lastFailureUnloc()).isEmpty();
        assertThat(snapshot.presentationLanes().get(0).recipeId()).isEqualTo(failingRecipe.id().toString());
        assertThat(snapshot.presentationLanes().get(1).recipeId()).isEqualTo(survivorRecipe.id().toString());
    }

    @Test
    void smart_interface_change_keeps_active_factory_lanes_on_their_effective_snapshots() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        MachineRecipe recipe = recipe("factory_smart_interface_change", 20);

        runtime.tick(List.of(recipe), 1);
        assertThat(runtime.activeLaneCount()).isEqualTo(2);

        runtime.invalidateForSmartInterfaceChange();

        assertThat(runtime.activeLaneCount()).isEqualTo(2);
        assertThat(runtime.snapshot().presentationLanes()).allSatisfy(lane -> {
            assertThat(lane.active()).isTrue();
            assertThat(lane.lastFailureUnloc()).isEmpty();
        });
        assertThat(runtime.snapshot().failure()).isNull();
    }

    @Test
    void runtimeStateRoundTripsThroughValuePersistence() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        MachineRecipe recipe = recipe("factory_persisted", 20);
        RecipeRegistry.registerStatic(recipe);
        FactoryRuntime saved = new FactoryRuntime();
        saved.ensureBaseLane(controller);
        saved.setLaneLimit(2);
        saved.tick(List.of(recipe), 2);
        saved.pause();
        FactorySnapshot before = saved.snapshot();

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
        saved.save(output);
        FactoryRuntime restored = new FactoryRuntime();
        restored.ensureBaseLane(controller);
        restored.snapshot();
        Map<FactoryRecipeThread, FactoryRuntime.ThreadSnapshot> cache = laneThreadSnapshots(restored);
        FactoryRecipeThread previousBase = cache.keySet().iterator().next();
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, output.buildResult()), controller);

        assertThat(cache).isEmpty();
        assertThat(restored.laneLimit()).isEqualTo(2);
        assertThat(restored.isPaused()).isTrue();
        assertThat(restored.laneCount()).isEqualTo(2);
        FactorySnapshot loaded = restored.snapshot();
        assertThat(loaded.presentationLanes()).hasSize(2);
        assertThat(loaded.presentationLanes().getFirst().laneId()).isEqualTo(before.presentationLanes().getFirst().laneId());
        assertThat(loaded.presentationLanes().getFirst()).isNotSameAs(before.presentationLanes().getFirst());
        assertThat(cache).hasSize(2).doesNotContainKey(previousBase);
    }

    @Test
    void loadingCorruptLaneCountsIsBoundedBeforeAllocatingLanes() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
        output.putInt("lane_limit", Integer.MAX_VALUE);
        output.putInt("lane_count", 1025);

        FactoryRuntime restored = new FactoryRuntime();
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, output.buildResult()), controller);

        assertThat(restored.laneLimit()).isLessThanOrEqualTo(1024);
        assertThat(restored.laneCount()).isLessThanOrEqualTo(1024);
    }

    @Test
    void factory_search_exception_becomes_runtime_failure_instead_of_escaping() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        List<MachineRecipe> candidates = new ArrayList<>();
        candidates.add(null);

        assertThatCode(() -> thread.searchAndStartRecipe(candidates, 1, 0L)).doesNotThrowAnyException();
        assertThat(thread.runtime().failure()).isNotNull();
        assertThat(thread.runtime().failure().reason()).isEqualTo(BuiltinFailureReasons.RECIPE_SEARCH);
    }

    @Test
    void failed_lane_searches_only_at_the_initial_and_fifth_tick() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe candidate = inputRecipe("factory_retry_schedule");

        for (long gameTime = 0; gameTime <= 5; gameTime++) {
            runtime.tick(List.of(candidate), 1, gameTime);
        }

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(2);
    }

    @Test
    void unchanged_failed_lane_does_not_read_candidates_before_its_retry_tick() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe candidate = inputRecipe("factory_idle_fast_path");

        runtime.tick(List.of(candidate), 1L, 0L);
        List<MachineRecipe> unreadableCandidates = new AbstractList<>() {
            @Override
            public MachineRecipe get(int index) {
                throw new AssertionError("candidate list was read");
            }

            @Override
            public int size() {
                throw new AssertionError("candidate list was read");
            }
        };

        runtime.tick(unreadableCandidates, 1L, 1L);

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(1L);
    }

    @Test
    void sleeping_dynamic_lane_does_not_force_candidate_context_rebuild() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        runtime.tick(List.of(recipe("factory_dynamic_sleep", 1)), 1L, 0L);
        runtime.tick(List.of(inputRecipe("factory_dynamic_sleep_blocked")), 1L, 1L);
        List<MachineRecipe> unreadableCandidates = new AbstractList<>() {
            @Override
            public MachineRecipe get(int index) {
                throw new AssertionError("candidate list was read");
            }

            @Override
            public int size() {
                throw new AssertionError("candidate list was read");
            }
        };

        runtime.tick(unreadableCandidates, 1L, 2L);

        assertThat(runtime.laneCount()).isEqualTo(2);
    }

    @Test
    void failed_lane_retries_a_same_id_recipe_from_the_new_catalog_on_the_next_tick() {
        Identifier recipeId = MMCR.id("factory_reload_failed_lane");
        MachineRecipe oldRecipe = itemInputRecipe(recipeId.getPath(), Items.IRON_INGOT);
        MachineRecipe newRecipe = recipe(recipeId.getPath(), 20);
        RecipeRegistry.replaceDynamic(Map.of(recipeId, oldRecipe));

        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.tick(List.of(oldRecipe), 1, 0L);

        RecipeRegistry.replaceDynamic(Map.of(recipeId, newRecipe));
        runtime.tick(List.of(newRecipe), 1, 1L);

        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(newRecipe);
    }

    @Test
    void pending_start_is_discarded_when_the_recipe_catalog_changes_before_resolution() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        MachineControllerBlockEntity controller = factoryController("test_cube");
        ServerLevel level = (ServerLevel) controller.getLevel();
        StructureClaimRegistry registry = StructureClaimRegistry.get(level);
        assertThat(registry.claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        StructureClaimRegistry.ResourceDomain domain = controller.resourceDomain();
        assertThat(domain).isNotNull();

        Identifier recipeId = MMCR.id("factory_reload_pending_recipe");
        MachineRecipe oldRecipe = recipe(recipeId.getPath(), 20);
        MachineRecipe newRecipe = RecipeTestSupport.create(recipeId, MMCR.id("test_cube"), 40,
                List.of(), List.of());
        RecipeRegistry.replaceDynamic(Map.of(recipeId, oldRecipe));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);

        assertThat(thread.searchAndStartRecipe(List.of(oldRecipe), 1,
                controller.runtimeSnapshot().structure().version())).isEqualTo(RecipeThread.StartResult.PENDING);
        assertThat(thread.isStartPending()).isTrue();

        RecipeRegistry.replaceDynamic(Map.of(recipeId, newRecipe));
        resolveSharedRequests(controller);

        assertThat(thread.runtime().active()).isFalse();
        assertThat(thread.isStartPending()).isFalse();
    }

    @Test
    void catalog_change_before_shared_tick_commit_stops_the_old_recipe_without_advancing_it() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        Identifier recipeId = MMCR.id("factory_reload_pending_tick_recipe");
        MachineRecipe oldRecipe = RecipeTestSupport.create(recipeId, MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(cn.howxu.mmcr.api.recipe.requirement.StageRequirement.input(1)));
        MachineRecipe replacement = RecipeTestSupport.create(recipeId, MMCR.id("test_cube"), 40,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(cn.howxu.mmcr.api.recipe.requirement.StageRequirement.input(1)));
        RecipeRegistry.replaceDynamic(Map.of(recipeId, oldRecipe));

        MachineControllerBlockEntity controller = factoryController("test_cube");
        ServerLevel level = (ServerLevel) controller.getLevel();
        StructureClaimRegistry registry = StructureClaimRegistry.get(level);
        assertThat(registry.claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);

        assertThat(thread.searchAndStartRecipe(List.of(oldRecipe), 1,
                controller.runtimeSnapshot().structure().version()).ownsStart()).isTrue();
        resolveSharedRequests(controller);
        assertThat(thread.runtime().tickCount()).isZero();

        thread.tick();
        RecipeRegistry.replaceDynamic(Map.of(recipeId, replacement));
        resolveSharedRequests(controller);

        assertThat(thread.runtime().active()).isFalse();
        assertThat(thread.runtime().tickCount()).isZero();
        assertThat(thread.runtime().failure()).isNotNull();
        assertThat(thread.runtime().failure().reason()).isEqualTo(BuiltinFailureReasons.VERSION_INVALIDATED);
    }

    @Test
    void catalog_change_after_shared_tick_commit_invalidates_before_async_continuation() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        Identifier recipeId = MMCR.id("factory_reload_async_tick_recipe");
        MachineRecipe oldRecipe = RecipeTestSupport.create(recipeId, MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(cn.howxu.mmcr.api.recipe.requirement.StageRequirement.input(1)));
        MachineRecipe replacement = RecipeTestSupport.create(recipeId, MMCR.id("test_cube"), 40,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(cn.howxu.mmcr.api.recipe.requirement.StageRequirement.input(1)));
        RecipeRegistry.replaceDynamic(Map.of(recipeId, oldRecipe));

        MachineControllerBlockEntity controller = factoryController("test_cube");
        ServerLevel level = (ServerLevel) controller.getLevel();
        StructureClaimRegistry registry = StructureClaimRegistry.get(level);
        assertThat(registry.claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);

        assertThat(thread.searchAndStartRecipe(List.of(oldRecipe), 1,
                controller.runtimeSnapshot().structure().version()).ownsStart()).isTrue();
        resolveSharedRequests(controller);
        thread.tick();
        SharedIoCoordinator.get(level).resolve(controller.resourceDomain());
        RecipeRegistry.replaceDynamic(Map.of(recipeId, replacement));
        MachineAsyncCoordinator.get(level).completeUntilIdleForTesting(() -> SharedIoCoordinator.get(level).resolve(level));

        assertThat(thread.runtime().active()).isFalse();
        assertThat(thread.runtime().tickCount()).isZero();
        assertThat(thread.runtime().failure()).isNotNull();
        assertThat(thread.runtime().failure().reason()).isEqualTo(BuiltinFailureReasons.VERSION_INVALIDATED);
    }

    @Test
    void loading_a_last_recipe_does_not_use_the_global_registry_fallback() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        Identifier recipeId = MMCR.id("factory_foreign_last_recipe");
        Identifier foreignPool = MMCR.id("factory_foreign_last_pool");
        RuntimeTestFixtures.registerRecipePool(foreignPool);
        MachineRecipe foreign = RecipeTestSupport.create(recipeId, foreignPool, 20, List.of(), List.of());
        RecipeRegistry.replaceDynamic(Map.of(recipeId, foreign));

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
        output.putBoolean("has_last", true);
        output.putString("last_recipe", recipeId.toString());

        FactoryRecipeThread restored = FactoryRecipeThread.load(
                TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, output.buildResult()),
                controller, List.of());

        assertThat(restored.lastRecipeId()).isNull();
    }

    @Test
    void rebinding_versions_clears_a_last_recipe_from_the_previous_machine_pool() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        MachineRecipe recipe = recipe("factory_pool_rebind", 20);

        assertThat(thread.searchAndStartRecipe(List.of(recipe), 1,
                controller.runtimeSnapshot().structure().version()).ownsStart()).isTrue();
        thread.runtime().invalidate();
        Identifier foreignMachineId = MMCR.id("factory_foreign_pool_machine");
        RuntimeTestFixtures.registerRecipePool(foreignMachineId);
        controller.setMachine(new DynamicMachine(foreignMachineId, "foreign pool machine", new BlockArray(Map.of())));

        thread.rebindCurrentVersions();

        assertThat(thread.lastRecipeId()).isNull();
    }

    @Test
    void loading_replaced_embedded_recipe_fails_before_searching_the_current_catalog() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        MachineRecipe oldRecipe = RecipeTestSupport.create(MMCR.id("factory_loaded_old"), MMCR.id("test_cube"), 1,
                List.of(), List.of());
        MachineRecipe replacement = RecipeTestSupport.create(oldRecipe.id(), oldRecipe.recipePoolId(), 20,
                List.of(), List.of());
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);

        assertThat(thread.searchAndStartRecipe(List.of(oldRecipe), 1,
                controller.runtimeSnapshot().structure().version()).ownsStart()).isTrue();
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING,
                HolderLookup.Provider.create(Stream.empty()));
        thread.save(output);
        RecipeRegistry.replaceDynamic(Map.of(replacement.id(), replacement));

        FactoryRecipeThread restored = FactoryRecipeThread.load(
                TagValueInput.create(ProblemReporter.DISCARDING, HolderLookup.Provider.create(Stream.empty()),
                        output.buildResult()), controller, List.of(replacement));
        var snapshot = controller.runtimeSnapshot();

        assertThat(restored.runtime().active()).isFalse();
        assertThat(restored.runtime().failure()).isNotNull();
        assertThat(restored.runtime().failure().reason()).isEqualTo(BuiltinFailureReasons.RECIPE_LOAD);
        assertThat(restored.searchAndStartRecipe(List.of(replacement), 1,
                snapshot.structure().version()).ownsStart()).isTrue();
        assertThat(restored.runtime().recipe().tickTime()).isEqualTo(20);
    }

    @Test
    void async_catalog_invalidation_stops_the_old_recipe_before_retrying_the_current_catalog() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        Identifier machineId = MMCR.id("test_cube");
        Identifier recipeId = MMCR.id("factory_reload_completion_recipe");
        MachineRecipe oldRecipe = RecipeTestSupport.create(recipeId, machineId, 1,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(cn.howxu.mmcr.api.recipe.requirement.StageRequirement.input(1)));
        MachineRecipe newRecipe = RecipeTestSupport.create(recipeId, machineId, 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(cn.howxu.mmcr.api.recipe.requirement.StageRequirement.input(1)));
        RecipeRegistry.replaceDynamic(Map.of(recipeId, oldRecipe));

        MachineControllerBlockEntity controller = factoryController(machineId.getPath());
        ServerLevel level = (ServerLevel) controller.getLevel();
        StructureClaimRegistry registry = StructureClaimRegistry.get(level);
        assertThat(registry.claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);

        runtime.tick(List.of(oldRecipe), 1, level.getGameTime());
        resolveSharedRequests(controller);
        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe).containsExactly(oldRecipe);

        RuntimeTestFixtures.advanceGameTime(level);
        runtime.tick(List.of(oldRecipe), 1, level.getGameTime());
        RecipeRegistry.replaceDynamic(Map.of(recipeId, newRecipe));
        resolveSharedRequests(controller);

        assertThat(runtime.activeRuntimes()).isEmpty();
        long retryAt = level.getGameTime() + 5L;
        RuntimeTestFixtures.advanceGameTime(level);
        runtime.tick(List.of(newRecipe), 1, level.getGameTime());
        assertThat(runtime.threadSnapshots().getFirst().failure()).isNotNull();
        assertThat(runtime.threadSnapshots().getFirst().failure().reason())
                .isEqualTo(BuiltinFailureReasons.VERSION_INVALIDATED);

        while (level.getGameTime() < retryAt) RuntimeTestFixtures.advanceGameTime(level);
        runtime.tick(List.of(newRecipe), 1, level.getGameTime());
        resolveSharedRequests(controller);

        assertThat(runtime.activeRuntimes()).as("search attempts=%s, lanes=%s", runtime.searchAttemptsForTesting(),
                runtime.threadSnapshots()).extracting(CraftingRuntime::recipe).containsExactly(newRecipe);
    }

    @Test
    void input_availability_wakes_a_failed_lane_before_its_backoff_expires() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe candidate = inputRecipe("factory_input_wakeup");

        runtime.tick(List.of(candidate), 1, 0L);
        runtime.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT));
        runtime.tick(List.of(candidate), 1, 1L);

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(2);
    }

    @Test
    void input_availability_wakeup_requires_a_matching_resource() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe candidate = inputRecipe("factory_resource_targeted_wakeup");

        runtime.tick(List.of(candidate), 1, 0L);
        runtime.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT));
        runtime.tick(List.of(candidate), 1, 1L);
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(1);

        runtime.wakeSearches(Reason.INPUT_AVAILABLE, null);
        runtime.tick(List.of(candidate), 1, 2L);
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(1);

        runtime.wakeSearches(Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT));
        runtime.tick(List.of(candidate), 1, 3L);

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(2);
    }

    @Test
    void unrelated_or_unknown_availability_reasons_do_not_wake_an_input_failure() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe candidate = inputRecipe("factory_targeted_wakeup");

        runtime.tick(List.of(candidate), 1, 0L);
        runtime.wakeSearches(Reason.ENERGY_AVAILABLE, null);
        runtime.tick(List.of(candidate), 1, 1L);
        runtime.wakeSearches(Reason.OUTPUT_CAPACITY, null);
        runtime.tick(List.of(candidate), 1, 2L);
        runtime.wakeSearches(null, null);
        runtime.tick(List.of(candidate), 1, 3L);

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(1);

        FactoryRecipeThread unknown = FactoryRecipeThread.simple(controller, "unknown-failure");
        List<MachineRecipe> invalidCandidates = new ArrayList<>();
        invalidCandidates.add(null);
        assertThat(unknown.searchAndStartRecipe(invalidCandidates, 1, 0L)).isEqualTo(RecipeThread.StartResult.NO_MATCH);
        assertThat(unknown.searchFailureReason()).isEqualTo(BuiltinFailureReasons.RECIPE_SEARCH.id());
        assertThat(unknown.matchesAvailability(Reason.OUTPUT_CAPACITY, null)).isFalse();
    }

    @Test
    void shared_finish_release_wakes_output_capacity_lane_on_the_next_tick() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        Identifier machineId = MMCR.id("test_cube");
        Identifier activeId = MMCR.id("shared_finish_release_active");
        Identifier blockedId = MMCR.id("shared_finish_release_blocked");
        MachineRecipe active = RecipeTestSupport.create(activeId, machineId, 1,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of());
        MachineRecipe blocked = RecipeTestSupport.create(blockedId, machineId, 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                new ItemRequirement(RecipeModifier.IOType.OUTPUT, null, 0,
                        new ItemStack(Items.IRON_NUGGET, 1))), false, List.of(), true);
        RecipeRegistry.registerStatic(active);
        RecipeRegistry.registerStatic(blocked);

        ItemOutputBusBlockEntity output = RuntimeTestFixtures.itemOutput(new BlockPos(2, 0, 0));
        MachineControllerBlockEntity controller = sharedFactoryController(machineId, blockedId, output);
        for (int slot = 0; slot < output.itemStorage().size(); slot++) {
            setItem(output.itemStorage(), slot, new ItemStack(Items.COBBLESTONE, 64));
        }

        assertThat(controller.hasFactoryController()).isTrue();
        assertThat(controller.structureSnapshot().machine().factoryThreads()).hasSize(1);
        FactoryRuntime runtime = controllerFactoryRuntime(controller);
        runtime.setLaneLimit(2);
        runtime.syncCoreLanes(controller, controller.structureSnapshot().machine(), List.of(active, blocked));
        runtime.tick(List.of(active, blocked), 1, 1L);
        resolveSharedRequests(controller);
        assertThat(runtime.activeLaneCount()).isEqualTo(1);
        assertThat(runtime.threadSnapshots().get(1).lastFailureUnloc())
                .isEqualTo("gui.mmcr.controller.failure.missing_output");

        long beforeFinishEpoch = controller.resourceAvailabilityEpoch();
        runtime.tick(List.of(active, blocked), 1, 2L);
        resolveSharedRequests(controller);
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(beforeFinishEpoch + 1L);

        setItem(output.itemStorage(), 0, ItemStack.EMPTY);
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(beforeFinishEpoch + 1L);
        RuntimeTestFixtures.advanceGameTime(controller.getLevel());
        runtime.tick(List.of(active, blocked), 1, 3L);
        resolveSharedRequests(controller);

        assertThat(runtime.activeLaneCount()).isEqualTo(2);
        assertThat(runtime.threadSnapshots())
                .anySatisfy(lane -> assertThat(lane.recipeId()).isEqualTo(blockedId.toString()));
    }

    @Test
    void output_energy_capacity_wakes_a_failed_output_energy_lane() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe candidate = outputEnergyRecipe("factory_output_energy_wakeup");

        runtime.tick(List.of(candidate), 1, 0L);
        runtime.wakeSearches(Reason.OUTPUT_CAPACITY, new CapabilityType(EnergyRequirement.TYPE.id()));
        runtime.tick(List.of(candidate), 1, 1L);

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(2);
    }

    @Test
    void output_capacity_does_not_wake_a_failed_input_energy_lane() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe candidate = inputEnergyRecipe("factory_input_energy_output_event");

        runtime.tick(List.of(candidate), 1, 0L);
        runtime.wakeSearches(Reason.OUTPUT_CAPACITY, new CapabilityType(EnergyRequirement.TYPE.id()));
        runtime.tick(List.of(candidate), 1, 1L);

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(1);
    }

    @Test
    void loaded_retry_failure_rebuilds_the_matching_resource_predicate() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        MachineRecipe candidate = inputRecipe("factory_retry_matcher_restore");
        RecipeRegistry.registerStatic(candidate);
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);

        assertThat(thread.searchAndStartRecipe(List.of(candidate), 1, 0L)).isEqualTo(RecipeThread.StartResult.NO_MATCH);
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
        thread.save(output);

        FactoryRecipeThread restored = FactoryRecipeThread.load(
                TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, output.buildResult()), controller);

        assertThat(restored.matchesAvailability(Reason.INPUT_AVAILABLE, ItemResource.of(Items.IRON_INGOT))).isTrue();
        assertThat(restored.matchesAvailability(Reason.INPUT_AVAILABLE, ItemResource.of(Items.GOLD_INGOT))).isFalse();
    }

    @Test
    void repeated_failures_use_the_hundred_tick_fallback() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        RecipeSearchContextKey key = new RecipeSearchContextKey(1L, 1L, 1L, 1L, 1L, 1L, 1L);

        for (int failure = 0; failure < 6; failure++) thread.recordSearchFailure(key, 0L);

        assertThat(thread.canSearch(99L, key)).isFalse();
        assertThat(thread.canSearch(100L, key)).isTrue();
    }

    @Test
    void every_search_context_version_change_releases_the_retry_gate() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        RecipeSearchContextKey original = new RecipeSearchContextKey(1L, 2L, 3L, 4L, 5L, 6L, 7L);
        thread.recordSearchFailure(original, 0L);

        assertThat(thread.canSearch(4L, original)).isFalse();
        assertThat(thread.canSearch(1L, new RecipeSearchContextKey(8L, 2L, 3L, 4L, 5L, 6L, 7L))).isTrue();
        assertThat(thread.canSearch(1L, new RecipeSearchContextKey(1L, 8L, 3L, 4L, 5L, 6L, 7L))).isTrue();
        assertThat(thread.canSearch(1L, new RecipeSearchContextKey(1L, 2L, 8L, 4L, 5L, 6L, 7L))).isTrue();
        assertThat(thread.canSearch(1L, new RecipeSearchContextKey(1L, 2L, 3L, 8L, 5L, 6L, 7L))).isTrue();
        assertThat(thread.canSearch(1L, new RecipeSearchContextKey(1L, 2L, 3L, 4L, 8L, 6L, 7L))).isTrue();
        assertThat(thread.canSearch(1L, new RecipeSearchContextKey(1L, 2L, 3L, 4L, 5L, 8L, 7L))).isTrue();
        assertThat(thread.canSearch(1L, new RecipeSearchContextKey(1L, 2L, 3L, 4L, 5L, 6L, 8L))).isTrue();
    }

    @Test
    void modifier_change_does_not_arm_retry_for_an_active_lane() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        MachineRecipe recipe = recipe("factory_active_failure", 20);

        assertThat(thread.searchAndStartRecipe(List.of(recipe), 1, 0L).ownsStart()).isTrue();
        controller.componentRuntime().replaceModifiers(Map.of("changed", List.of()));
        RuntimeTestFixtures.republish(controller);
        thread.tick();

        assertThat(thread.runtime().failure()).isNull();
        assertThat(thread.runtime().active()).isTrue();
    }

    @Test
    void modifier_change_during_async_tick_keeps_the_active_lane() {
        MachineControllerBlockEntity controller = factoryController("test_cube");
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("factory_async_version_failure_recipe"),
                MMCR.id("test_cube"), 20, List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(cn.howxu.mmcr.api.recipe.requirement.StageRequirement.input(1)));
        RecipeRegistry.registerStatic(recipe);

        assertThat(controller.structureSnapshot().formed()).isTrue();
        assertThat(controller.structureSnapshot().structureAreaLoaded()).isTrue();
        controller.serverTick();
        resolveSharedRequests(controller);
        assertThat(controller.runtimeSnapshot().factory().activeLaneCount())
                .as("factory=%s hasFactoryController=%s domain=%s", controller.runtimeSnapshot().factory(),
                        controller.hasFactoryController(), controller.resourceDomain())
                .isEqualTo(1);

        RuntimeTestFixtures.advanceGameTime(controller.getLevel());
        controller.serverTick();
        controller.componentRuntime().replaceModifiers(Map.of("changed", List.of()));
        RuntimeTestFixtures.republish(controller);
        resolveSharedRequests(controller);

        assertThat(controller.runtimeSnapshot().factory().failure()).isNull();

        controller.serverTick();
        assertThat(controller.runtimeSnapshot().factory().activeLaneCount()).isEqualTo(1);
        resolveSharedRequests(controller);

        assertThat(controller.runtimeSnapshot().factory().activeLaneCount()).isEqualTo(1);
    }

    @Test
    void resource_availability_notifications_are_coalesced_per_server_tick() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        long initial = controller.resourceAvailabilityEpoch();

        LevelStub.setGameTime(controller.getLevel(), 10L);
        controller.notifyResourceAvailability(Reason.INPUT_AVAILABLE, null);
        controller.notifyResourceAvailability(Reason.INPUT_AVAILABLE, null);
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial + 1);

        LevelStub.setGameTime(controller.getLevel(), 11L);
        controller.notifyResourceAvailability(Reason.INPUT_AVAILABLE, null);
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial + 2);
    }

    @Test
    void same_amount_resource_replacement_notifies_the_linked_controller() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);

        LevelStub.setGameTime(controller.getLevel(), 20L);
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 1));
        input.flushStorageChanges();
        long afterIron = controller.resourceAvailabilityEpoch();

        LevelStub.setGameTime(controller.getLevel(), 21L);
        setItem(input.itemStorage(), 0, new ItemStack(Items.GOLD_INGOT, 1));
        input.flushStorageChanges();

        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(afterIron + 1);
    }

    @Test
    void multi_slot_input_notifies_every_resource_available_after_a_committed_insert() {
        BlockPos inputPos = new BlockPos(101, 20, 30);
        ExtendedItemBusBlockEntity input = new ExtendedItemBusBlockEntity(inputPos,
                ModBlocks.BLOCKS.get("extended_item_input_bus_basic").get().defaultBlockState());
        RecordingController controller = new RecordingController(inputPos.offset(-1, 0, 0),
                ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState());
        var level = LevelStub.create(
                Map.of(controller.getBlockPos(), controller.getBlockState().getBlock(),
                        input.getBlockPos(), input.getBlockState().getBlock()), List.of(controller, input));
        controller.setLevel(level);
        input.setLevel(level);
        input.linkControllerAppearance(controller.getBlockPos(), null);

        try (Transaction transaction = Transaction.openRoot()) {
            input.itemStorage().insert(0, ItemResource.of(Items.IRON_INGOT), 1L, transaction);
            transaction.commit();
        }
        input.flushStorageChanges();
        controller.notifiedResources.clear();
        controller.notifiedSources.clear();

        try (Transaction transaction = Transaction.openRoot()) {
            input.itemStorage().insert(1, ItemResource.of(Items.GOLD_INGOT), 1L, transaction);
            transaction.commit();
        }
        input.flushStorageChanges();

        assertThat(controller.notifiedResources).containsExactly(ItemResource.of(Items.IRON_INGOT),
                ItemResource.of(Items.GOLD_INGOT));
        assertThat(controller.notifiedSources).containsExactly(inputPos, inputPos);
        assertThat(inputPos).isNotEqualTo(inputPos.subtract(controller.getBlockPos()));
    }

    @Test
    void multi_slot_output_notifies_the_resource_released_from_the_changed_slot() {
        BlockPos outputPos = new BlockPos(101, 20, 30);
        ExtendedItemBusBlockEntity output = new ExtendedItemBusBlockEntity(outputPos,
                ModBlocks.BLOCKS.get("extended_item_output_bus_basic").get().defaultBlockState());
        RecordingController controller = new RecordingController(outputPos.offset(-1, 0, 0),
                ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState());
        var level = LevelStub.create(
                Map.of(controller.getBlockPos(), controller.getBlockState().getBlock(),
                        output.getBlockPos(), output.getBlockState().getBlock()), List.of(controller, output));
        controller.setLevel(level);
        output.setLevel(level);
        output.linkControllerAppearance(controller.getBlockPos(), null);
        ItemResource iron = ItemResource.of(Items.IRON_INGOT);
        ItemResource gold = ItemResource.of(Items.GOLD_INGOT);

        try (Transaction transaction = Transaction.openRoot()) {
            output.itemStorage().insert(0, iron, 2L, transaction);
            output.itemStorage().insert(1, gold, 2L, transaction);
            transaction.commit();
        }
        output.flushStorageChanges();
        controller.notifiedOutputResources.clear();
        controller.notifiedOutputSources.clear();

        try (Transaction transaction = Transaction.openRoot()) {
            output.itemStorage().extract(1, gold, 1L, transaction);
            transaction.commit();
        }
        output.flushStorageChanges();

        assertThat(controller.notifiedOutputResources).containsExactly(gold);
        assertThat(controller.notifiedOutputSources).containsExactly(outputPos);
        assertThat(outputPos).isNotEqualTo(outputPos.subtract(controller.getBlockPos()));
    }

    @Test
    void legacy_availability_entry_records_each_resource_once_with_unknown_source() {
        RecordingController controller = new RecordingController(BlockPos.ZERO,
                ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState());
        ItemResource iron = ItemResource.of(Items.IRON_INGOT);
        ItemResource gold = ItemResource.of(Items.GOLD_INGOT);

        controller.notifyResourceAvailability(Reason.INPUT_AVAILABLE, iron);
        controller.notifyResourceAvailability(Reason.OUTPUT_CAPACITY, gold);

        assertThat(controller.notifiedResources).containsExactly(iron);
        assertThat(controller.notifiedOutputResources).containsExactly(gold);
        assertThat(controller.notifiedSources).containsExactly((BlockPos) null);
        assertThat(controller.notifiedOutputSources).containsExactly((BlockPos) null);
    }

    @Test
    void committed_mmcr_capability_operation_notifies_the_linked_controller() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        ItemBusCapability capability = (ItemBusCapability) input.capabilitySnapshot().capabilities().getFirst();
        CapabilityRequests.ResourceRequest<ItemResource> request = new CapabilityRequests.ResourceRequest<>(
                capability.type(), IOType.INPUT, 1,
                List.of(new CapabilityRequests.ResourceAction<>(0, ItemResource.of(Items.IRON_INGOT), 1, true)));

        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();
        try (Transaction transaction = Transaction.openRoot()) {
            CapabilityResult result = capability.prepare(request).commit(transaction);
            assertThat(result.success()).isTrue();
            transaction.commit();
        }
        input.flushStorageChanges();

        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial + 1);
    }

    @Test
    void rolled_back_energy_capability_operation_does_not_notify_the_linked_controller() {
        EnergyInputHatchBlockEntity energy = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), energy);
        energy.linkControllerAppearance(controller.getBlockPos(), null);
        EnergyHatchCapability capability = (EnergyHatchCapability) energy.capabilitySnapshot().capabilities().getFirst();
        CapabilityRequests.ValueRequest request = new CapabilityRequests.ValueRequest(
                capability.type(), IOType.INPUT, 1, 10L, true);

        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();
        try (Transaction transaction = Transaction.openRoot()) {
            CapabilityResult result = capability.prepare(request).commit(transaction);
            assertThat(result.success()).isTrue();
        }

        assertThat(capability.storage().amount()).isZero();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
    }

    @Test
    void rolled_back_item_capability_operation_does_not_notify_the_linked_controller() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        ItemBusCapability capability = (ItemBusCapability) input.capabilitySnapshot().capabilities().getFirst();
        CapabilityRequests.ResourceRequest<ItemResource> request = new CapabilityRequests.ResourceRequest<>(
                capability.type(), IOType.INPUT, 1,
                List.of(new CapabilityRequests.ResourceAction<>(0, ItemResource.of(Items.IRON_INGOT), 1, true)));

        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();
        try (Transaction transaction = Transaction.openRoot()) {
            CapabilityResult result = capability.prepare(request).commit(transaction);
            assertThat(result.success()).isTrue();
        }

        assertThat(capability.storage().amount(0)).isZero();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
    }

    @Test
    void external_item_capability_does_not_notify_before_root_transaction_commit() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        ResourceHandler<ItemResource> handler = externalItemHandler(input);
        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();

        try (Transaction transaction = Transaction.openRoot()) {
            assertThat(handler.insert(0, ItemResource.of(Items.IRON_INGOT), 1, transaction)).isEqualTo(1);
            assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
        }

        assertThat(input.itemStorage().amount(0)).isZero();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
    }

    @Test
    void external_item_capability_notifies_once_after_root_transaction_commit() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        ResourceHandler<ItemResource> handler = externalItemHandler(input);
        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();

        try (Transaction transaction = Transaction.openRoot()) {
            assertThat(handler.insert(0, ItemResource.of(Items.IRON_INGOT), 1, transaction)).isEqualTo(1);
            assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
            transaction.commit();
        }
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
        input.flushStorageChanges();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial + 1L);
        input.flushStorageChanges();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial + 1L);

        assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
    }

    @Test
    void adding_a_second_resource_wakes_only_the_lane_waiting_for_that_slot_resource() {
        ExtendedItemBusBlockEntity input = new ExtendedItemBusBlockEntity(new BlockPos(1, 0, 0),
                ModBlocks.BLOCKS.get("extended_item_input_bus_basic").get().defaultBlockState());
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        ItemResource iron = ItemResource.of(Items.IRON_INGOT);
        ItemResource gold = ItemResource.of(Items.GOLD_INGOT);
        try (Transaction transaction = Transaction.openRoot()) {
            input.itemStorage().insert(0, iron, 1L, transaction);
            transaction.commit();
        }
        input.flushStorageChanges();

        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        runtime.setLaneLimit(2);
        MachineRecipe ironRecipe = itemInputRecipe("factory_slot_iron", Items.IRON_INGOT);
        MachineRecipe goldRecipe = itemInputRecipe("factory_slot_gold", Items.GOLD_INGOT);
        List<MachineRecipe> candidates = List.of(ironRecipe, goldRecipe);

        runtime.tick(candidates, 1, 0L);
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(2);
        assertThat(runtime.threadSnapshots().get(1).lastFailureUnloc())
                .isEqualTo("gui.mmcr.controller.failure.missing_input");

        runtime.wakeSearches(Reason.INPUT_AVAILABLE, iron);
        runtime.tick(candidates, 1, 1L);
        runtime.wakeSearches(Reason.INPUT_AVAILABLE, null);
        runtime.tick(candidates, 1, 2L);
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(2);

        LevelStub.setGameTime(controller.getLevel(), 3L);
        long beforeGoldInsertEpoch = controller.resourceAvailabilityEpoch();
        try (Transaction transaction = Transaction.openRoot()) {
            assertThat(input.itemStorage().insert(1, gold, 1L, transaction)).isEqualTo(1L);
            transaction.commit();
        }
        input.flushStorageChanges();
        assertThat(input.itemStorage().amount(1)).isEqualTo(1L);
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(beforeGoldInsertEpoch + 1L);
        assertThat(runtime.threadSnapshots().get(1).lastFailureUnloc())
                .isEqualTo("gui.mmcr.controller.failure.missing_input");
        runtime.wakeSearches(Reason.INPUT_AVAILABLE, gold);
        runtime.tick(candidates, 1, 3L);

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(3);
        assertThat(runtime.activeRuntimes()).extracting(CraftingRuntime::recipe)
                .containsExactlyInAnyOrder(ironRecipe, goldRecipe);
    }

    @Test
    void output_energy_capacity_release_wakes_a_failed_output_energy_lane() {
        var energy = RuntimeTestFixtures.energyOutput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), energy);
        energy.linkControllerAppearance(controller.getBlockPos(), null);
        energy.energyStorage().setAmount(energy.energyStorage().getCapacityAsLong());
        energy.flushStorageChanges();
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe candidate = outputEnergyRecipe("factory_output_energy_port_wakeup");

        runtime.tick(List.of(candidate), 1, 0L);
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(1);
        LevelStub.setGameTime(controller.getLevel(), 1L);
        long beforeReleaseEpoch = controller.resourceAvailabilityEpoch();
        assertThat(energy.energyStorage().forceExtract(1L, false)).isEqualTo(1L);
        energy.flushStorageChanges();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(beforeReleaseEpoch + 1L);
        runtime.wakeSearches(Reason.OUTPUT_CAPACITY, new CapabilityType(EnergyRequirement.TYPE.id()));
        runtime.tick(List.of(candidate), 1, 1L);

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(2);
    }

    @Test
    void input_energy_insertion_wakes_a_failed_input_energy_lane_but_output_release_does_not() {
        var energy = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), energy);
        energy.linkControllerAppearance(controller.getBlockPos(), null);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        MachineRecipe candidate = inputEnergyRecipe("factory_input_energy_port_wakeup");

        runtime.tick(List.of(candidate), 1, 0L);
        runtime.wakeSearches(Reason.OUTPUT_CAPACITY, new CapabilityType(EnergyRequirement.TYPE.id()));
        runtime.tick(List.of(candidate), 1, 1L);
        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(1);

        LevelStub.setGameTime(controller.getLevel(), 1L);
        long beforeInsertEpoch = controller.resourceAvailabilityEpoch();
        assertThat(energy.energyStorage().forceInsert(4L, false)).isEqualTo(4L);
        energy.flushStorageChanges();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(beforeInsertEpoch + 1L);
        runtime.wakeSearches(Reason.ENERGY_AVAILABLE, new CapabilityType(EnergyRequirement.TYPE.id()));
        runtime.tick(List.of(candidate), 1, 2L);

        assertThat(runtime.searchAttemptsForTesting()).isEqualTo(2);
    }

    @Test
    void loading_a_core_lane_clears_retry_wait_when_recipe_set_version_cannot_be_verified() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        MachineRecipe candidate = inputRecipe("factory_core_retry_candidate");
        MachineRecipe other = recipe("factory_core_retry_other", 20);
        FactoryRecipeThread thread = FactoryRecipeThread.core(controller, "core", Set.of(candidate));
        thread.replaceRecipeSet(Set.of(candidate, other));
        var snapshot = controller.runtimeSnapshot();
        RecipeSearchContextKey key = new RecipeSearchContextKey(snapshot.structure().version(),
                snapshot.capabilityVersion(), snapshot.modifierVersion(), snapshot.stateVersion(),
                RecipeRegistry.catalogForMachine(MMCR.id("test_cube")).version(), controller.resourceAvailabilityEpoch(),
                thread.coreRecipeSetVersion());
        thread.recordSearchFailure(key, 0L);

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
        thread.save(output);
        FactoryRecipeThread restored = FactoryRecipeThread.load(
                TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, output.buildResult()), controller,
                List.of(candidate, other));

        assertThat(restored.canSearch(1L, key)).isTrue();
    }

    @Test
    void loading_a_simple_lane_uses_the_supplied_candidate_for_last_recipe_retry() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        var components = controller.componentRuntime().components();
        RuntimeTestFixtures.formStructureWithComponents(controller, controller.structureSnapshot().configuredMachine(), input);
        controller.componentRuntime().replaceComponents(components);
        RuntimeTestFixtures.republish(controller);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        MachineRecipe candidate = RecipeTestSupport.create(MMCR.id("factory_supplied_candidate_retry"),
                MMCR.id("test_cube"), 1, List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1,
                        ItemStack.EMPTY)));
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 1));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);

        assertThat(thread.searchAndStartRecipe(List.of(candidate), 1, 0L).ownsStart()).isTrue();
        setItem(input.itemStorage(), 0, ItemStack.EMPTY);
        thread.runtime().tick();
        thread.runtime().finish();
        thread.onRecipeFinished();
        assertThat(thread.runtime().active()).isFalse();

        HolderLookup.Provider lookup = HolderLookup.Provider.create(Stream.of(BuiltInRegistries.ITEM));
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, lookup);
        thread.save(output);
        FactoryRecipeThread restored = FactoryRecipeThread.load(
                TagValueInput.create(ProblemReporter.DISCARDING, lookup, output.buildResult()), controller,
                List.of(candidate));
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 1));
        var snapshot = controller.runtimeSnapshot();

        assertThat(restored.tryRestartLastRecipe(List.of(candidate), 1, snapshot.structure().version(),
                snapshot.capabilityVersion(), snapshot.modifierVersion(), snapshot.stateVersion()).ownsStart()).isTrue();
        assertThat(restored.runtime().recipe()).isSameAs(candidate);
        assertThat(input.itemStorage().amount(0)).isZero();
    }

    @Test
    void core_lane_filters_context_candidates_without_dropping_fallback_candidates() {
        MachineRecipe core = recipe("factory_core_context", 20);
        MachineRecipe fallback = inputRecipe("factory_fallback_context");
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.core(controller, "core", Set.of(core));
        FactorySearchContext context = new FactorySearchContext(controller.runtimeSnapshot(),
                List.of(core, fallback), List.of(), List.of(), 1L, 0L, 1, 0L);

        assertThat(thread.candidatesFor(context.orderedCandidates())).containsExactly(core);
        assertThat(context.orderedCandidates()).containsExactly(core, fallback);
    }

    @Test
    void context_search_uses_its_immutable_versions_for_failure_retry_key() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        ControllerRuntimeSnapshot live = controller.runtimeSnapshot();
        long contextStateVersion = live.stateVersion();
        long contextCatalogVersion = RecipeRegistry.catalogForPool(controller.currentRecipePoolId()).version();
        long contextResourceEpoch = controller.resourceAvailabilityEpoch();
        ControllerRuntimeSnapshot contextSnapshot = live;
        FactorySearchContext context = new FactorySearchContext(contextSnapshot,
                List.of(inputRecipe("factory_context_retry_key")), controller.componentRuntime().capabilities(),
                controller.componentRuntime().modifierList(),
                contextCatalogVersion, contextResourceEpoch, 1, 0L);
        // Initialization can already have notified this tick; availability changes coalesce per tick.
        LevelStub.setGameTime(controller.getLevel(), controller.getLevel().getGameTime() + 1L);
        controller.notifyResourceAvailability(Reason.INPUT_AVAILABLE, null);
        assertThat(controller.resourceAvailabilityEpoch()).isNotEqualTo(contextResourceEpoch);

        assertThat(thread.searchAndStartRecipe(context, contextSnapshot.structure().version()))
                .isEqualTo(RecipeThread.StartResult.NO_MATCH);

        assertThat(thread.searchFailureKey()).isEqualTo(new RecipeSearchContextKey(
                contextSnapshot.structure().version(), contextSnapshot.capabilityVersion(),
                contextSnapshot.modifierVersion(), contextStateVersion, contextCatalogVersion,
                contextResourceEpoch, thread.coreRecipeSetVersion()));
        RecipeSearchContextKey recorded = thread.searchFailureKey();
        var staleResult = FactoryRecipeThread.search(context, context.orderedCandidates(), contextSnapshot.structure().version());
        controller.setFullyInputIsolated(true);
        assertThat(thread.startSearchResult(context, context.orderedCandidates(), contextSnapshot.structure().version(), staleResult))
                .isEqualTo(RecipeThread.StartResult.DEFERRED);
        assertThat(thread.searchFailureKey()).isEqualTo(recorded);
    }

    @Test
    void context_pending_start_is_validated_against_the_context_versions() {
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = asyncFactoryController(input);
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 1));
        ServerLevel level = (ServerLevel) controller.getLevel();
        StructureClaimRegistry registry = StructureClaimRegistry.get(level);
        assertThat(registry.claim(controller.getBlockPos(), List.of()).accepted()).isTrue();
        MachineRecipe candidate = inputRecipe("factory_context_pending_recipe");
        Identifier machineId = controller.structureSnapshot().machine().registryName();
        RecipeRegistry.replaceDynamic(Map.of(candidate.id(), candidate));
        ControllerRuntimeSnapshot live = controller.runtimeSnapshot();
        ControllerRuntimeSnapshot contextSnapshot = live;
        FactorySearchContext context = new FactorySearchContext(contextSnapshot, List.of(candidate),
                controller.componentRuntime().capabilities(),
                controller.componentRuntime().modifierList(),
                RecipeRegistry.catalogForMachine(machineId).version(),
                controller.resourceAvailabilityEpoch(), 1, 0L);
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);

        assertThat(thread.searchAndStartRecipe(context, contextSnapshot.structure().version()))
                .isEqualTo(RecipeThread.StartResult.PENDING);
        assertThat(thread.isStartPending()).isTrue();
        controller.setFullyInputIsolated(true);

        resolveSharedRequests(controller);

        assertThat(thread.isStartPending()).isFalse();
        assertThat(thread.runtime().active()).isFalse();
        assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
    }

    @Test
    void context_already_stale_at_entry_is_rejected_without_retry_key_pollution() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        ControllerRuntimeSnapshot live = controller.currentRuntimeSnapshot();
        FactorySearchContext context = new FactorySearchContext(snapshotWithStateVersion(live, live.stateVersion() + 1L),
                List.of(inputRecipe("factory_context_entry_stale")), controller.componentRuntime().capabilitySnapshot(),
                controller.componentRuntime().modifierList(),
                RecipeRegistry.catalogForPool(controller.currentRecipePoolId()).version(), controller.resourceAvailabilityEpoch(), 1L, 0L);

        assertThat(thread.searchAndStartRecipe(context, live.structure().version())).isEqualTo(RecipeThread.StartResult.DEFERRED);
        assertThat(thread.searchFailureKey()).isNull();
        assertThat(thread.isStartPending()).isFalse();
        assertThat(thread.runtime().active()).isFalse();
    }

    @Test
    void repeated_context_creation_reuses_the_catalog_ordered_candidate_source() {
        MachineRecipe first = recipe("factory_ordered_source_first", 20);
        MachineRecipe second = recipe("factory_ordered_source_second", 20);
        RecipeRegistry.registerStaticBatch(List.of(first, second));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        List<MachineRecipe> candidates = RecipeRegistry.recipesForPool(MMCR.id("test_cube"));

        FactorySearchContext firstContext = runtime.createSearchContext(controller.runtimeSnapshot(), candidates, 1, 0L);
        FactorySearchContext secondContext = runtime.createSearchContext(controller.runtimeSnapshot(), candidates, 1, 1L);

        assertThat(secondContext.orderedCandidates()).isSameAs(firstContext.orderedCandidates());
    }

    @Test
    void core_filter_cache_reuses_equal_candidate_sources() {
        MachineRecipe core = recipe("factory_core_equal_source", 20);
        MachineRecipe fallback = recipe("factory_core_equal_fallback", 20);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.core(controller, "core", Set.of(core));

        List<MachineRecipe> firstSource = List.of(core, fallback);
        List<MachineRecipe> equalSource = List.of(core, fallback);
        List<MachineRecipe> firstFiltered = thread.candidatesFor(firstSource, 9L);
        List<MachineRecipe> secondFiltered = thread.candidatesFor(equalSource, 9L);

        assertThat(secondFiltered).isSameAs(firstFiltered);
    }

    @Test
    void catalog_membership_index_is_reused_for_permuted_sources_and_ordered_subsets() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe first = itemInputRecipe("catalog_members_a", Items.IRON_INGOT);
        MachineRecipe second = itemInputRecipe("catalog_members_b", Items.IRON_INGOT);
        MachineRecipe third = itemInputRecipe("catalog_members_c", Items.IRON_INGOT);
        RecipeRegistry.registerStaticBatch(List.of(first, second, third));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));

        FactorySearchContext full = runtime.createSearchContext(controller.runtimeSnapshot(),
                List.of(third, first, second), 1L, 0L);
        FactorySearchContext subset = runtime.createSearchContext(controller.runtimeSnapshot(),
                List.of(second, first), 1L, 1L);
        FactorySearchContext repeated = runtime.createSearchContext(controller.runtimeSnapshot(),
                List.of(second, first), 1L, 2L);
        FactorySearchContext empty = runtime.createSearchContext(controller.runtimeSnapshot(), List.of(), 1L, 3L);

        assertThat(full.orderedCandidates()).isSameAs(RecipeRegistry.catalogForPool(first.recipePoolId()).orderedRecipes());
        assertThat(subset.orderedCandidates()).containsExactly(first, second);
        assertThat(repeated.orderedCandidates()).isSameAs(subset.orderedCandidates());
        assertThat(empty.orderedCandidates()).isEmpty();
        assertThat(runtime.catalogMembershipBuildCountForTesting()).isEqualTo(1);
    }

    @Test
    void equal_nonidentical_catalog_members_still_use_the_input_index() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe iron = itemInputRecipe("catalog_equal_iron", Items.IRON_INGOT);
        MachineRecipe gold = itemInputRecipe("catalog_equal_gold", Items.GOLD_INGOT);
        MachineRecipe diamond = itemInputRecipe("catalog_equal_diamond", Items.DIAMOND);
        MachineRecipe equal = MachineRecipe.fromCanonical(iron.id(), iron.recipePoolId(), iron.tickTime(),
                iron.requirements(), iron.machineOutputs(), iron.modifiers(), iron.priority(), iron.maxThreads(),
                iron.doesCancelRecipeOnPerTickFailure(), iron.isParallelized(), iron.allowPartialOutputs(), iron.requiredHostIds());
        assertThat(equal).isEqualTo(iron).isNotSameAs(iron);
        RecipeRegistry.registerStaticBatch(List.of(iron, gold, diamond));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        setItem(input.itemStorage(), 0, new ItemStack(Items.GOLD_INGOT));

        FactorySearchContext context = runtime.createSearchContext(controller.runtimeSnapshot(), List.of(equal, gold), 1L, 0L);

        assertThat(context.orderedCandidates()).containsExactly(gold);
        assertThat(runtime.catalogMembershipBuildCountForTesting()).isEqualTo(1);
    }

    @Test
    void same_id_different_definitions_and_unknown_ids_are_not_filtered_by_the_catalog_input_index() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe registered = itemInputRecipe("catalog_foreign_definition", Items.IRON_INGOT);
        MachineRecipe foreign = itemInputRecipe(registered.id().getPath(), Items.GOLD_INGOT);
        MachineRecipe unknown = itemInputRecipe("catalog_foreign_unknown", Items.GOLD_INGOT);
        assertThat(foreign).isNotEqualTo(registered);
        RecipeRegistry.registerStatic(registered);
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));

        FactorySearchContext changed = runtime.createSearchContext(controller.runtimeSnapshot(), List.of(foreign), 1L, 0L);
        FactorySearchContext missing = runtime.createSearchContext(controller.runtimeSnapshot(), List.of(unknown), 1L, 1L);

        assertThat(changed.orderedCandidates()).containsExactly(foreign);
        assertThat(missing.orderedCandidates()).containsExactly(unknown);
        assertThat(runtime.catalogMembershipBuildCountForTesting()).isEqualTo(1);
    }

    @Test
    void catalog_membership_reload_rebuilds_the_index_and_does_not_accept_a_stale_same_id_definition() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe original = itemInputRecipe("catalog_members_reload", Items.IRON_INGOT);
        MachineRecipe replacement = itemInputRecipe(original.id().getPath(), Items.GOLD_INGOT);
        RecipeRegistry.replaceDynamic(Map.of(original.id(), original));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT));
        assertThat(runtime.createSearchContext(controller.runtimeSnapshot(), List.of(original), 1L, 0L)
                .orderedCandidates()).containsExactly(original);
        assertThat(runtime.catalogMembershipBuildCountForTesting()).isEqualTo(1);

        RecipeRegistry.replaceDynamic(Map.of(replacement.id(), replacement));
        FactorySearchContext current = runtime.createSearchContext(controller.runtimeSnapshot(), List.of(replacement), 1L, 1L);
        FactorySearchContext stale = runtime.createSearchContext(controller.runtimeSnapshot(), List.of(original), 1L, 2L);

        assertThat(current.orderedCandidates()).isEmpty();
        assertThat(stale.orderedCandidates()).containsExactly(original);
        assertThat(runtime.catalogMembershipBuildCountForTesting()).isEqualTo(2);
        setItem(input.itemStorage(), 0, new ItemStack(Items.GOLD_INGOT));
        assertThat(runtime.createSearchContext(controller.runtimeSnapshot(), List.of(replacement), 1L, 3L)
                .orderedCandidates()).containsExactly(replacement);
        assertThat(runtime.catalogMembershipBuildCountForTesting()).isEqualTo(2);

        runtime.discardForRecipePoolChange();
        assertThat(runtime.createSearchContext(controller.runtimeSnapshot(), List.of(replacement), 1L, 4L)
                .orderedCandidates()).containsExactly(replacement);
        assertThat(runtime.catalogMembershipBuildCountForTesting()).isEqualTo(3);
    }

    @Test
    void candidate_context_cache_tracks_input_index_changes() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        MachineRecipe iron = itemInputRecipe("factory_index_cache_iron", Items.IRON_INGOT);
        MachineRecipe gold = itemInputRecipe("factory_index_cache_gold", Items.GOLD_INGOT);
        RecipeRegistry.registerStaticBatch(List.of(iron, gold));
        FactoryRuntime runtime = new FactoryRuntime();
        runtime.ensureBaseLane(controller);
        List<MachineRecipe> candidates = RecipeRegistry.recipesForPool(MMCR.id("test_cube"));
        setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT, 1));

        FactorySearchContext ironContext = runtime.createSearchContext(controller.runtimeSnapshot(), candidates, 1, 0L);
        setItem(input.itemStorage(), 0, new ItemStack(Items.GOLD_INGOT, 1));
        FactorySearchContext goldContext = runtime.createSearchContext(controller.runtimeSnapshot(), candidates, 1, 1L);

        assertThat(ironContext.orderedCandidates()).containsExactly(iron);
        assertThat(goldContext.orderedCandidates()).containsExactly(gold);
    }

    private static ControllerRuntimeSnapshot snapshotWithStateVersion(ControllerRuntimeSnapshot snapshot,
                                                                        long stateVersion) {
        return new ControllerRuntimeSnapshot(snapshot.structure(), snapshot.capabilityVersion(),
                snapshot.modifierVersion(), stateVersion, snapshot.foundModifiers(), snapshot.foundLevels(),
                snapshot.linkedPortPositions(), snapshot.moduleConnectionStatus(), snapshot.installedModuleCount(),
                snapshot.crafting(), snapshot.factory(),
                snapshot.componentPresentations(), snapshot.capabilityPresentations(), snapshot.foundLevelIds(),
                snapshot.machineId(), snapshot.machineName(), snapshot.controllerRole(), snapshot.factorySupported(),
                snapshot.factoryControllerPresent(), snapshot.parallelControllerCount(),
                snapshot.maxParallelControllerCount(), snapshot.maxParallelism(), snapshot.dataStorageValues());
    }

    /** Records both availability entry points without duplicating legacy forwarding.
     * @author howxu <dev@howxu.cn>
     */
    private static final class RecordingController extends MachineControllerBlockEntity {
        private final List<Object> notifiedResources = new ArrayList<>();
        private final List<Object> notifiedOutputResources = new ArrayList<>();
        private final List<BlockPos> notifiedSources = new ArrayList<>();
        private final List<BlockPos> notifiedOutputSources = new ArrayList<>();

        private RecordingController(BlockPos pos, BlockState state) {
            super(pos, state);
        }

        @Override
        public void notifyResourceAvailability(Reason reason, Object resource) {
            super.notifyResourceAvailability(reason, resource);
        }

        @Override
        public void notifyResourceAvailability(Reason reason, Object resource, BlockPos sourcePos) {
            if (reason == Reason.INPUT_AVAILABLE) {
                notifiedResources.add(resource);
                notifiedSources.add(sourcePos);
            }
            if (reason == Reason.OUTPUT_CAPACITY) {
                notifiedOutputResources.add(resource);
                notifiedOutputSources.add(sourcePos);
            }
            super.notifyResourceAvailability(reason, resource, sourcePos);
        }
    }

    /** Fails at the real paid Post phase to exercise cancellation publication. @author howxu <dev@howxu.cn> */
    private static final class CancellingInputBus extends ItemInputBusBlockEntity implements MachineCapability, TickFacet {
        private boolean cancelAfterInputs;
        private boolean blockIdle;

        private CancellingInputBus(BlockPos pos) {
            super(pos, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState());
        }

        @Override public CapabilitySnapshot capabilitySnapshot() { return new CapabilitySnapshot(List.of(this)); }
        @Override public CapabilityType type() { return new CapabilityType(MMCR.id("factory_cancel_tick")); }
        @Override public CapabilityDirections directions() { return CapabilityDirections.input(); }
        @Override public CapabilityView view() { return CapabilityFactories.view(type(), directions(), Set.of(TickFacet.class)); }
        @Override public CapabilityOperation prepare(CapabilityRequest request) {
            return transaction -> CapabilityResult.successful();
        }

        @Override
        public CapabilityTickResult plan(CapabilityTickContext context) {
            if (!(blockIdle && context.phase() == CapabilityTickPhase.IDLE)
                    && !(cancelAfterInputs && context.phase() == CapabilityTickPhase.AFTER_INPUTS)) {
                return CapabilityTickResult.empty();
            }
            return new CapabilityTickResult(List.of(), ExecutionStatus.blocked(type().id(), type().id(),
                    FailureOccurrence.at(BuiltinFailureReasons.PER_TICK, type().id(), FailurePhase.PER_TICK,
                            null, null, Map.of())), false);
        }
    }

    private static MachineControllerBlockEntity factoryController(String path) {
        Identifier machineId = MMCR.id(path);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO);
        BlockPos schedulerPos = controller.getBlockPos().offset(-1, 0, 0);
        BlockArray pattern = new BlockArray(Map.of(new BlockPos(1, 0, 0),
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("factory_controller").get())));
        DynamicMachine machine = new DynamicMachine(machineId, path, pattern,
                MachineControllerSpec.defaultsFor(machineId), PortRequirementSpec.none(), List.of(), Map.of(),
                1, false, true, 1);
        FactorySchedulerBlockEntity scheduler = new FactorySchedulerBlockEntity(schedulerPos,
                ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
        RuntimeTestFixtures.formStructureWithComponents(controller, machine, scheduler);
        controller.componentRuntime().replaceComponents(List.of(
                new ProcessingComponent(null, scheduler, scheduler.getBlockPos(), BlockPos.ZERO, (String) null)));
        controller.setFormed(true);
        RuntimeTestFixtures.republish(controller);
        return controller;
    }

    private static MachineControllerBlockEntity stagedController(int stage) {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        ControllerRuntimeSnapshot snapshot = controller.runtimeSnapshot();
        try {
            var method = MachineControllerRuntime.class.getDeclaredMethod("publishStructureState",
                    boolean.class, boolean.class, Machine.class, int.class);
            method.setAccessible(true);
            method.invoke(controllerRuntime(controller), true, true,
                    snapshot.structure().configuredMachine(), stage);
            return controller;
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to publish staged controller snapshot", exception);
        }
    }

    private static MachineControllerBlockEntity asyncFactoryController(ItemInputBusBlockEntity input) {
        Identifier machineId = MMCR.id("test_cube");
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controllerEntity(machineId, BlockPos.ZERO);
        BlockPos schedulerPos = controller.getBlockPos().offset(-1, 0, 0);
        BlockArray pattern = new BlockArray(Map.of(new BlockPos(1, 0, 0),
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("factory_controller").get())));
        DynamicMachine machine = new DynamicMachine(machineId, "async factory", pattern,
                MachineControllerSpec.defaultsFor(machineId), PortRequirementSpec.none(), List.of(), Map.of(),
                1, false, true, 1);
        FactorySchedulerBlockEntity scheduler = new FactorySchedulerBlockEntity(schedulerPos,
                ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
        RuntimeTestFixtures.formStructureWithComponents(controller, machine, scheduler, input);
        controller.componentRuntime().replaceComponents(List.of(
                new ProcessingComponent(null, scheduler, scheduler.getBlockPos(), BlockPos.ZERO, (String) null),
                new ProcessingComponent(new MachineComponent(input.kind(), input.ioType()), input,
                        input.getBlockPos(), input.getBlockPos(), (String) null)));
        controller.setFormed(true);
        RuntimeTestFixtures.republish(controller);
        return controller;
    }

    private static MachineControllerBlockEntity attachedFactoryController(IOPortBlockEntity input) {
        return attachedFactoryController(input, RecipeBehavior.defaults());
    }

    private static MachineControllerBlockEntity attachedFactoryController(IOPortBlockEntity input, RecipeBehavior behavior) {
        Identifier machineId = MMCR.id("factory_attached_fixture");
        RuntimeTestFixtures.registerRecipePool(machineId);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO);
        FactorySchedulerBlockEntity scheduler = new FactorySchedulerBlockEntity(new BlockPos(-1, 0, 0),
                ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
        BlockArray pattern = new BlockArray(Map.of(
                new BlockPos(1, 0, 0), new BlockPredicate.OfBlock(scheduler.getBlockState().getBlock()),
                new BlockPos(-1, 0, 0), new BlockPredicate.OfBlock(input.getBlockState().getBlock())));
        DynamicMachine machine = new DynamicMachine(machineId, "attached factory", pattern,
                MachineControllerSpec.defaultsFor(machineId), MachineAppearanceSpec.defaults(),
                PortRequirementSpec.none(), PortTierRequirementSpec.none(), List.of(), Map.of(),
                1, false, true, 1, List.of(), MachineRole.NORMAL, Set.of(), List.of(),
                RecipeFailureActions.getDefaultAction(), behavior);
        RuntimeTestFixtures.formStructureWithComponents(controller, machine, scheduler, input);
        assertThat(controller.currentStructureSnapshot().machine()).isSameAs(machine);
        assertThat(controller.hasFactoryController()).isTrue();
        assertThat(controller.getFactoryController()).isSameAs(scheduler);
        assertThat(controller.componentRuntime().components()).extracting(ProcessingComponent::getContainer)
                .contains(scheduler, input);
        assertThat(controller.resourceDomain()).isNotNull();
        StructureClaimRegistry claims = StructureClaimRegistry.get((ServerLevel) controller.getLevel());
        assertThat(claims.ownersOf(scheduler.getBlockPos())).containsExactly(controller.getBlockPos());
        assertThat(claims.ownersOf(input.getBlockPos())).containsExactly(controller.getBlockPos());
        return controller;
    }

    private static MachineControllerBlockEntity sharedFactoryController(Identifier machineId,
                                                                         Identifier coreRecipeId,
                                                                         IOPortBlockEntity output) {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO);
        BlockPos schedulerPos = controller.getBlockPos().offset(-1, 0, 0);
        BlockArray pattern = new BlockArray(Map.of(new BlockPos(1, 0, 0),
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("factory_controller").get())));
        DynamicMachine machine = new DynamicMachine(machineId, machineId.getPath(), pattern,
                MachineControllerSpec.defaultsFor(machineId), MachineAppearanceSpec.defaults(),
                PortRequirementSpec.none(), PortTierRequirementSpec.none(),
                List.of(), Map.of(), 1, false, true, 2,
                List.of(new FactoryThreadSpec("blocked", List.of(coreRecipeId))), List.of());
        FactorySchedulerBlockEntity scheduler = new FactorySchedulerBlockEntity(schedulerPos,
                ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
        RuntimeTestFixtures.formStructureWithComponents(controller, machine, scheduler, output);
        controller.componentRuntime().replaceComponents(List.of(
                new ProcessingComponent(null, scheduler, scheduler.getBlockPos(), BlockPos.ZERO, (String) null),
                new ProcessingComponent(new MachineComponent(output.kind(), output.ioType()),
                        output, output.getBlockPos(), output.getBlockPos(), (String) null)));
        controller.setFormed(true);
        RuntimeTestFixtures.republish(controller);
        output.linkControllerAppearance(controller.getBlockPos(), null);
        ServerLevel level = (ServerLevel) controller.getLevel();
        StructureClaimRegistry registry = StructureClaimRegistry.get(level);
        registry.claim(controller.getBlockPos(), List.of(
                new StructureClaimRegistry.Claim(schedulerPos, ComponentClaimPolicy.SHARED_CAPACITY),
                new StructureClaimRegistry.Claim(output.getBlockPos(), ComponentClaimPolicy.SHARED_SERIALIZED)));
        MachineControllerBlockEntity secondController = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), new BlockPos(10, 0, 0));
        registry.claim(secondController.getBlockPos(), List.of(
                new StructureClaimRegistry.Claim(output.getBlockPos(), ComponentClaimPolicy.SHARED_SERIALIZED)));
        return controller;
    }

    private static FactoryRuntime controllerFactoryRuntime(MachineControllerBlockEntity controller) {
        return controllerRuntime(controller).factoryRuntime();
    }

    @SuppressWarnings("unchecked")
    private static CraftingRuntime factoryBaseRuntime(FactoryRuntime factory) throws ReflectiveOperationException {
        var field = FactoryRuntime.class.getDeclaredField("lanes");
        field.setAccessible(true);
        return ((List<FactoryRecipeThread>) field.get(factory)).stream()
                .filter(FactoryRecipeThread::isBaseThread).findFirst().orElseThrow().runtime();
    }

    @SuppressWarnings("unchecked")
    private static void installInlineFactoryCoordinator(ServerLevel level) throws ReflectiveOperationException {
        installFactoryCoordinator(level, MachineAsyncCoordinator.forTesting(Runnable::run));
    }

    @SuppressWarnings("unchecked")
    private static void installFactoryCoordinator(ServerLevel level, MachineAsyncCoordinator coordinator)
            throws ReflectiveOperationException {
        var field = MachineAsyncCoordinator.class.getDeclaredField("COORDINATORS");
        field.setAccessible(true);
        ((Map<ServerLevel, MachineAsyncCoordinator>) field.get(null)).put(level, coordinator);
    }

    private static void tickAttachedFactory(MachineControllerBlockEntity controller) {
        ServerLevel level = (ServerLevel) controller.getLevel();
        RuntimeTestFixtures.advanceGameTime(level);
        RuntimeTestFixtures.beginLevelTick(level, true);
        controller.serverTick();
        LevelTickFireEvents.completeLevelTick(level);
        MachineAsyncCoordinator.get(level).completeUntilIdleForTesting(() -> SharedIoCoordinator.get(level).resolve(level));
        MachineControllerBlockEntity.flushQueuedAsyncRuntimeState(level);
    }

    private static void pumpFactoryWorkers(MachineControllerBlockEntity controller, ArrayDeque<Runnable> workers) {
        ServerLevel level = (ServerLevel) controller.getLevel();
        MachineAsyncCoordinator coordinator = MachineAsyncCoordinator.get(level);
        SharedIoCoordinator shared = SharedIoCoordinator.get(level);
        shared.beginLevelTick(level.getGameTime());
        while (!workers.isEmpty() || coordinator.hasPendingMainStepForTesting()) {
            while (!workers.isEmpty()) workers.removeFirst().run();
            coordinator.pumpMainThreadSteps();
            shared.resolve(level);
        }
        MachineControllerBlockEntity.flushQueuedAsyncRuntimeState(level);
    }

    /** Injects one capture failure while preserving real item planning and payment. @author howxu <dev@howxu.cn> */
    private static final class CaptureFailingInputBus extends ItemInputBusBlockEntity {
        private boolean failNextCapture = true;
        private int captureFailures;

        private CaptureFailingInputBus(BlockPos pos) {
            super(pos, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState());
        }

        @Override
        public CapabilitySnapshot capabilitySnapshot() {
            MachineCapability delegate = super.capabilitySnapshot().capabilities().getFirst();
            return new CapabilitySnapshot(List.of(new MachineCapability() {
                @Override public CapabilityType type() { return delegate.type(); }
                @Override public CapabilityDirections directions() { return delegate.directions(); }
                @Override public CapabilityView view() { return delegate.view(); }
                @Override public CapabilityOperation prepare(CapabilityRequest request) { return delegate.prepare(request); }
                @Override public <F extends CapabilityFacet> Optional<F> facet(Class<F> type) {
                    if (type == AsyncPlanningFacet.class && failNextCapture) {
                        failNextCapture = false;
                        captureFailures++;
                        throw new IllegalStateException("factory test capture failure");
                    }
                    return delegate.facet(type);
                }
            }));
        }
    }

    private static void addIdleLanes(FactoryRuntime factory, MachineControllerBlockEntity controller,
                                     int count, String prefix) throws ReflectiveOperationException {
        var addLane = FactoryRuntime.class.getDeclaredMethod("addLane", FactoryRecipeThread.class);
        addLane.setAccessible(true);
        for (int index = 0; index < count; index++) {
            addLane.invoke(factory, FactoryRecipeThread.simple(controller, prefix + index));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<FactoryRecipeThread, FactoryRuntime.ThreadSnapshot> laneThreadSnapshots(FactoryRuntime runtime) {
        try {
            var field = FactoryRuntime.class.getDeclaredField("laneThreadSnapshots");
            field.setAccessible(true);
            return (Map<FactoryRecipeThread, FactoryRuntime.ThreadSnapshot>) field.get(runtime);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to access factory lane snapshot cache", exception);
        }
    }

    private static MachineControllerRuntime controllerRuntime(MachineControllerBlockEntity controller) {
        try {
            var field = MachineControllerBlockEntity.class.getDeclaredField("runtime");
            field.setAccessible(true);
            return (MachineControllerRuntime) field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to access controller runtime", exception);
        }
    }

    /** Delivers the searched candidate through arbitration but leaves the start payment ungranted. */
    private static void applyAsyncSearchWithoutGrant(MachineControllerBlockEntity controller) {
        ServerLevel level = (ServerLevel) controller.getLevel();
        MachineAsyncCoordinator async = MachineAsyncCoordinator.get(level);
        SharedIoCoordinator sharedIo = SharedIoCoordinator.get(level);
        async.beginLevelTick(level.getGameTime());
        sharedIo.beginLevelTick(level.getGameTime());
        async.pumpMainThreadSteps();
        sharedIo.resolve(controller.resourceDomain());
        async.pumpMainThreadSteps();
    }

    private static void resolveSharedRequests(MachineControllerBlockEntity controller) {
        if (controller.resourceDomain() != null) {
            ServerLevel level = (ServerLevel) controller.getLevel();
            SharedIoCoordinator sharedIo = SharedIoCoordinator.get(level);
            MachineAsyncCoordinator async = MachineAsyncCoordinator.get(level);
            long gameTime = level.getGameTime();
            sharedIo.beginLevelTick(gameTime);
            async.beginLevelTick(gameTime);
            sharedIo.resolve(controller.resourceDomain());
            async.completeUntilIdleForTesting(() -> sharedIo.resolve(level));
            MachineControllerBlockEntity.flushQueuedAsyncRuntimeState(level);
        }
    }

    @Test
    void missing_retry_fields_in_old_lane_nbt_clear_the_wait() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        thread.recordSearchFailure(searchKey(controller), 0L);

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
        thread.save(output);
        var tag = output.buildResult();
        tag.remove("search_failure_streak");
        tag.remove("search_retry_remaining");

        FactoryRecipeThread restored = FactoryRecipeThread.load(
                TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, tag), controller);

        assertThat(restored.canSearch(0L, searchKey(controller))).isTrue();
    }

    @Test
    void restored_retry_remaining_is_clamped_to_one_hundred_ticks() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        MachineRecipe candidate = inputRecipe("retry_remaining_clamped");
        assertThat(thread.searchAndStartRecipe(List.of(candidate), 1, 0L)).isEqualTo(RecipeThread.StartResult.NO_MATCH);

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
        thread.save(output);
        var tag = output.buildResult();
        tag.putInt("search_retry_remaining", Integer.MAX_VALUE);

        FactoryRecipeThread restored = FactoryRecipeThread.load(
                TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, tag), controller, List.of(candidate));

        assertThat(restored.canSearch(99L, searchKey(controller))).isFalse();
        assertThat(restored.canSearch(100L, searchKey(controller))).isTrue();
    }

    @Test
    void waking_a_failed_lane_round_trips_with_no_remaining_retry_wait() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRecipeThread thread = FactoryRecipeThread.simple(controller);
        RecipeSearchContextKey key = searchKey(controller);
        thread.recordSearchFailure(key, 0L);
        thread.wakeSearch();
        LevelStub.setGameTime(controller.getLevel(), 1L);

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
        thread.save(output);
        FactoryRecipeThread restored = FactoryRecipeThread.load(
                TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, output.buildResult()), controller);

        assertThat(restored.canSearch(1L, key)).isTrue();
    }

    private static MachineRecipe inputRecipe(String path) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1,
                 ItemStack.EMPTY)));
    }

    private static MachineRecipe stageRecipe(String path, Identifier machineId) {
        return RecipeTestSupport.create(MMCR.id(path), machineId, 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(cn.howxu.mmcr.api.recipe.requirement.StageRequirement.input(2)));
    }

    private static MachineRecipe itemInputRecipe(String path, Item item) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(
                new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(item), 1, ItemStack.EMPTY)));
    }

    private static void setItem(ResourceStorage<ItemResource> storage, int slot, ItemStack stack) {
        try (Transaction transaction = Transaction.openRoot()) {
            ItemResource current = storage.resource(slot);
            if (current != null && !current.isEmpty()) {
                storage.extract(slot, current, storage.amount(slot), transaction);
            }
            if (!stack.isEmpty()) {
                storage.insert(slot, ItemResource.of(stack), stack.getCount(), transaction);
            }
            transaction.commit();
        }
    }

    @SuppressWarnings("unchecked")
    private static ResourceHandler<ItemResource> externalItemHandler(ItemInputBusBlockEntity input) {
        try {
            Class<?> type = Class.forName("cn.howxu.mmcr.internal.event.ModCapabilities$ResourceStorageHandler");
            var constructor = type.getDeclaredConstructor(ResourceStorage.class, boolean.class, boolean.class);
            constructor.setAccessible(true);
            return (ResourceHandler<ItemResource>) constructor.newInstance(input.itemStorage(), true, true);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to create the production item capability adapter", exception);
        }
    }

    private static MachineRecipe inputEnergyRecipe(String path) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(new EnergyRequirement(RecipeModifier.IOType.INPUT, 4)));
    }

    private static MachineRecipe cancellingInputRecipe(String path) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"), 20,
                 List.of(), List.of(), List.of(), 0, 1, true, List.of(), List.of(
                 new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1,
                 ItemStack.EMPTY, 1F, List.of(), DataComponentPredicateSet.EMPTY, 0F)));
    }

    private static MachineRecipe outputEnergyRecipe(String path) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(new EnergyRequirement(RecipeModifier.IOType.OUTPUT, 4)));
    }

    private static RecipeSearchContextKey searchKey(MachineControllerBlockEntity controller) {
        var snapshot = controller.runtimeSnapshot();
        return new RecipeSearchContextKey(snapshot.structure().version(), snapshot.capabilityVersion(),
                snapshot.modifierVersion(), snapshot.stateVersion(),
                RecipeRegistry.catalogForMachine(MMCR.id("test_cube")).version(), controller.resourceAvailabilityEpoch(),
                0L);
    }

    private static MachineRecipe recipe(String path, int duration) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"),
                duration, List.of(), List.of(), List.of(), 0, 2);
    }
}
