package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.api.recipe.helper.CraftingStatus;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.config.ServerConfig;
import com.electronwill.nightconfig.core.CommentedConfig;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilityHost;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.CapabilityRequest;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReasonRegistry;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.MachineAppearanceSpec;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.MachineRole;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.PortTierRequirementSpec;
import cn.howxu.mmcr.api.machine.RecipeFailureActions;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.capability.storage.LongValueStorage;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.machine.definition.MachineBehavior;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.definition.RecipeStartContext;
import cn.howxu.mmcr.api.recipe.ActiveMachineRecipe;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.storage.LongResourceStorage;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.registry.ModBlockEntities;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.util.IOType;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import java.nio.charset.StandardCharsets;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.junit.jupiter.api.AfterEach;
import net.neoforged.fml.config.IConfigSpec;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Final crafting runtime behavior tests.
 *
 * @author howxu <dev@howxu.cn>
 */
class CraftingRuntimeTest {
    private ServerThreadTestScope serverThreadScope;
    private ServerLevel startFixtureLevel;
    private static final HolderLookup.Provider EMPTY_LOOKUP = HolderLookup.Provider.create(Stream.empty());
    private static final FailureReason REGISTERED_RUNTIME_REASON = new FailureReason(
            MMCR.id("runtime_registered_restore"), "gui.mmcr.failure.runtime_registered_restore", 50);

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrap();
        CommentedConfig config = CommentedConfig.inMemory();
        ServerConfig.SPEC.correct(config);
        var constructor = Class.forName("net.neoforged.fml.config.LoadedConfig").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        ServerConfig.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) constructor.newInstance(config, null, null));
        if (FailureReasonRegistry.isFrozen()) FailureReasonRegistry.clearForTesting();
        if (FailureReasonRegistry.find(BuiltinFailureReasons.UNKNOWN.id()) == null) {
            BuiltinFailureReasons.register();
        }
        if (FailureReasonRegistry.find(REGISTERED_RUNTIME_REASON.id()) == null) {
            FailureReasonRegistry.register(REGISTERED_RUNTIME_REASON);
        }
    }

    @BeforeEach
    void installServerThread() throws Exception {
        serverThreadScope = ServerThreadTestScope.open();
    }

    @AfterEach
    void cleanup() throws Exception {
        try {
            RecipeRegistry.clearForTesting();
        } finally {
            try {
                if (startFixtureLevel != null) {
                    MachineAsyncCoordinator.discard(startFixtureLevel);
                    SharedIoCoordinator.discard(startFixtureLevel);
                    StructureClaimRegistry.discard(startFixtureLevel);
                }
            } finally {
                if (serverThreadScope != null) serverThreadScope.close();
            }
        }
    }

    @Test
    void crystal_shards_are_admitted_in_one_scope_and_not_charged_again_after_reload() {
        try (var scope = RequirementHandlerRegistry.openTestScope()) {
            RequirementHandlerRegistry.register(CrystalShard.TYPE);
            var first = new CrystalShard.Port(new BlockPos(1, 0, 0));
            var second = new CrystalShard.Port(new BlockPos(2, 0, 0));
            first.setInputIsolated(true);
            second.setInputIsolated(true);
            var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), first, second);
            controller.setFormed(true);
            var runtime = new CraftingRuntime(controller, controller.componentRuntime());
            var recipe = recipe("crystal_shard_scope", 4, List.of(
                    new CrystalShard(RecipeModifier.IOType.INPUT, "blue", 2, 1F),
                    new CrystalShard(RecipeModifier.IOType.INPUT, "amber", 1, 0F)));
            RecipeRegistry.registerStatic(recipe);
            first.store.cell("blue").setAmount(4L);
            second.store.cell("amber").setAmount(1L);
            assertThat(RuntimeTestFixtures.submit(runtime, recipe, 1).isCrafting()).isFalse();
            assertThat(first.store.cell("blue").amount()).isEqualTo(4L);

            first.store.cell("amber").setAmount(1L);
            assertThat(RuntimeTestFixtures.submit(runtime, recipe, 1).isCrafting()).isTrue();
            assertThat(runtime.activeInputScope().sources()).containsExactly(first.getBlockPos());
            assertThat(first.store.cell("blue").amount()).isEqualTo(2L);
            var lookup = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            var saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, lookup);
            runtime.save(saved);
            var restored = new CraftingRuntime(controller, controller.componentRuntime());
            restored.load(TagValueInput.create(ProblemReporter.DISCARDING, lookup, saved.buildResult()), null);

            assertThat(restored.active()).isTrue();
            assertThat(advance(restored).isCrafting()).isTrue();
            assertThat(first.store.cell("blue").amount()).isEqualTo(2L);
            assertThat(first.store.cell("amber").amount()).isEqualTo(1L);
            int paidTick = restored.tickCount();
            first.store.cell("amber").setAmount(0L);
            LevelStub.setGameTime(controller.getLevel(), 2L);
            restored.processTick(() -> {});
            assertThat(restored.tickCount()).isEqualTo(paidTick + 1);
            assertThat(restored.failure()).isNull();
            assertThat(second.store.cell("amber").amount()).isEqualTo(1L);
        }
    }

    @Test
    void crystal_shard_outputs_keep_color_quantity_and_chance_when_start_requirements_change() {
        try (var scope = RequirementHandlerRegistry.openTestScope(); var outputs = OutputRegistry.openTestScope()) {
            RequirementHandlerRegistry.register(CrystalShard.TYPE);
            OutputRegistry.register(CrystalShard.Output.TYPE);
            var output = new CrystalShard.Output("blue", 3, 0.25F);
            var recipe = MachineRecipe.fromCanonical(MMCR.id("crystal_output"), MMCR.id("test_cube"), 2,
                    List.of(), List.of(output), List.of(), 0, 1, false, false, false, Set.of());
            var start = new RecipeStartContext(recipe, 1L, 1L);
            var replacement = new CrystalShard.Output("amber", 2, 0.5F);
            start.setRequirements(List.of(replacement.asRequirement()));
            assertThat(start.outputs()).containsExactly(replacement);
            assertThat(output.displayAggregationKey()).isNotEqualTo(replacement.displayAggregationKey());
        }
    }

    @Test
    void root_paid_start_saves_and_activates_the_paid_scope_during_routing_notification_reentry() {
        var lookup = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        AtomicReference<Runnable> notification = new AtomicReference<>(() -> { });
        LongResourceStorage<ItemResource> storage = new LongResourceStorage<>(ItemResource.class, 2, 64L,
                ItemResource::isEmpty, () -> notification.get().run());
        ItemInputBusBlockEntity input = new ItemInputBusBlockEntity(new BlockPos(1, 0, 0),
                ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState()) {
            @Override public LongResourceStorage<ItemResource> itemStorage() { return storage; }
        };
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        controller.setFullyInputIsolated(true);
        setItem(storage, 0, stack(Items.IRON_INGOT, 1));
        MachineRecipe recipe = recipe("runtime_paid_scope_reentry", 2, List.of(input(Items.IRON_INGOT, 1)));
        RecipeRegistry.registerStatic(recipe);
        CraftingRuntime runtime = new CraftingRuntime(controller, controller.componentRuntime());
        AtomicReference<CompoundTag> saved = new AtomicReference<>();
        notification.set(() -> {
            controller.setFullyInputIsolated(false);
            assertThat(runtime.activeInputScope()).isEqualTo(new InputScope(InputScope.Kind.ISOLATED,
                    List.of(input.getBlockPos())));
            TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, lookup);
            runtime.save(output);
            saved.set(output.buildResult());
        });
        assertThat(RuntimeTestFixtures.submit(runtime, recipe, 1).isCrafting()).isTrue();
        assertThat(runtime.activeInputScope()).isEqualTo(new InputScope(InputScope.Kind.ISOLATED, List.of(input.getBlockPos())));
        assertThat(saved.get()).isNotNull();
        CraftingRuntime restored = new CraftingRuntime(controller, controller.componentRuntime());
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, lookup, saved.get()), null);
        assertThat(restored.active()).isTrue();
        assertThat(restored.activeInputScope()).isEqualTo(runtime.activeInputScope());
        assertThat(storage.amount(0)).isZero();
    }

    @Test
    void paid_start_notification_failure_keeps_the_execution_and_blocks_a_second_payment() {
        AtomicReference<Runnable> notification = new AtomicReference<>(() -> { });
        LongResourceStorage<ItemResource> storage = new LongResourceStorage<>(ItemResource.class, 1, 64L,
                ItemResource::isEmpty, () -> notification.get().run());
        ItemInputBusBlockEntity input = new ItemInputBusBlockEntity(new BlockPos(1, 0, 0),
                ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState()) {
            @Override
            public LongResourceStorage<ItemResource> itemStorage() { return storage; }
        };
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        AtomicInteger starts = new AtomicInteger();
        controller.setMachine(machine(controller.machineId(), RecipeBehavior.builder()
                .beforeStart(context -> starts.incrementAndGet()).build()));
        CraftingRuntime runtime = new CraftingRuntime(controller, controller.componentRuntime());
        setItem(storage, 0, stack(Items.IRON_INGOT, 2));
        AtomicReference<CraftingRuntime.StartPreparation> reentrant = new AtomicReference<>();
        MachineRecipe recipe = recipe("runtime_paid_start_notification", 20, List.of(input(Items.IRON_INGOT, 1)));
        notification.set(() -> {
            reentrant.set(runtime.prepareStartAttempt(recipe, 1L));
            throw new IllegalStateException("expected paid start notification failure");
        });

        assertThatCode(() -> RuntimeTestFixtures.submit(runtime, recipe, 1L)).doesNotThrowAnyException();
        assertThat(reentrant.get().result()).isEqualTo(CraftingRuntime.PreparationResult.DEFERRED);
        assertThat(reentrant.get().execution()).isNull();
        assertThat(runtime.active()).isTrue();
        assertThat(runtime.recipe()).isSameAs(recipe);
        assertThat(runtime.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
        assertThat(storage.amount(0)).isEqualTo(1L);
        var payment = runtime.ledger().state();
        ActiveMachineRecipe active = runtime.activeRecipe();
        ExecutionStatus failure = runtime.failure();
        assertThat(failure).isNotNull();

        assertThat(runtime.prepareStartAttempt(recipe, 1L).result())
                .isEqualTo(CraftingRuntime.PreparationResult.DEFERRED);
        RuntimeTestFixtures.submit(runtime, recipe("runtime_paid_start_replacement", 20, List.of(input(Items.IRON_INGOT, 1))), 1L);
        RuntimeTestFixtures.submit(runtime, null, 1L);
        runtime.processTick(() -> {});
        assertThat(runtime.activeRecipe()).isSameAs(active);
        assertThat(runtime.failure()).isSameAs(failure);
        assertThat(runtime.ledger().state()).isSameAs(payment);
        assertThat(payment.paidAttempts()).isEqualTo(1L);
        assertThat(storage.amount(0)).isEqualTo(1L);
        assertThat(starts).hasValue(1);
    }

    @Test
    void finish_capability_operation_exception_uses_the_retry_gate() {
        ThrowingItemOutputBus output = new ThrowingItemOutputBus(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), output);
        controller.setFormed(true);
        CraftingRuntime runtime = new CraftingRuntime(controller, controller.componentRuntime());

        assertThat(RuntimeTestFixtures.submit(runtime, recipe("runtime_finish_operation_exception", 1,
                List.of(output(Items.IRON_NUGGET, 1))), 1).isCrafting()).isTrue();
        runtime.processTick(() -> {});

        assertThatCode(runtime::finish).doesNotThrowAnyException();
        assertThat(runtime.active()).isTrue();
        assertThat(runtime.finishPending()).isTrue();
        assertThat(runtime.failure()).isNotNull();
        assertThat(runtime.failure().reason()).isEqualTo(BuiltinFailureReasons.FINISH);


        LevelStub.setGameTime(controller.getLevel(), 10);

        assertThatCode(runtime::finish).doesNotThrowAnyException();

    }

    @Test
    void finish_notification_exception_is_terminal_even_when_save_reenters_before_runtime_cleanup() {
        AtomicReference<CraftingRuntime> owner = new AtomicReference<>();
        AtomicReference<CompoundTag> saved = new AtomicReference<>();
        LongResourceStorage<ItemResource> storage = new LongResourceStorage<>(ItemResource.class, 1, 64L,
                ItemResource::isEmpty, () -> {
                    var outputTag = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, EMPTY_LOOKUP);
                    owner.get().save(outputTag);
                    saved.set(outputTag.buildResult());
                    throw new IllegalStateException("output notification");
                });
        ItemOutputBusBlockEntity output = new ItemOutputBusBlockEntity(new BlockPos(1, 0, 0),
                ModBlocks.BLOCKS.get("item_output_bus").get().defaultBlockState()) {
            @Override
            public LongResourceStorage<ItemResource> itemStorage() { return storage; }
        };
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), output);
        controller.setFormed(true);
        var runtime = new CraftingRuntime(controller, controller.componentRuntime());
        owner.set(runtime);
        var recipe = recipe("runtime_terminal_notification", 1, List.of(output(Items.IRON_NUGGET, 1)));
        RecipeRegistry.registerStatic(recipe);
        RuntimeTestFixtures.submit(runtime, recipe, 1);
        runtime.processTick(() -> {});
        assertThatCode(runtime::finish).doesNotThrowAnyException();
        assertThat(runtime.active()).isFalse();
        assertThat(runtime.ledger().state().outputPaid()).isTrue();
        assertThat(saved.get().getBooleanOr("active", true)).isFalse();
        var restored = new CraftingRuntime(controller, controller.componentRuntime());
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, EMPTY_LOOKUP, saved.get()), null);
        restored.processTick(() -> {});
        restored.finish();
        assertThat(restored.active()).isFalse();
        assertThat(storage.amount(0)).isEqualTo(1L);
    }

    @Test
    void failedStartReportsStructuredMissingResourceAndRollsBackRootTransaction() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        setItem(input.itemStorage(), 0, stack(Items.IRON_INGOT, 1));
        CraftingRuntime runtime = new CraftingRuntime(controller, controller.componentRuntime());
        MachineRecipe recipe = recipe("runtime_missing_input", 20, List.of(
                input(Items.IRON_INGOT, 2)));

        RuntimeTestFixtures.submit(runtime, recipe, 1);

        assertThat(runtime.active()).isFalse();
        assertThat(runtime.failure()).isNotNull();
        assertThat(runtime.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_INPUT);
        assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
    }

    @Test
    void patternStartCommitsPrefetchesWithItsInputTransactionAndRollsBackPreparedReservations() {
        PrefetchNetworkCapability network = new PrefetchNetworkCapability(6L);
        MachineControllerBlockEntity controller = controllerWithPrefetchNetwork(network);
        CraftingRuntime runtime = new CraftingRuntime(controller, controller.componentRuntime());
        MachineRecipe recipe = energyRecipe("runtime_flux_pattern", 3, 2);

        CraftingRuntime.PreparedStart prepared = runtime.preparePatternStart(recipe, 1, List.of());
        assertThat(prepared).isNotNull();
        assertThat(runtime.preparePatternStart(recipe, 1, List.of())).isNull();
        CraftingRuntime.PreparedStart stale = new CraftingRuntime.PreparedStart(prepared.recipe(), prepared.runtime(),
                prepared.effective(), prepared.plan(), prepared.prefetches());
        assertThat(runtime.reservePatternStart()).isTrue();
        assertThat(runtime.commitPatternStart(stale)).isFalse();
        runtime.releasePatternStart();
        assertThat(network.reserved()).isZero();

        prepared = runtime.preparePatternStart(recipe, 1, List.of());
        assertThat(runtime.reservePatternStart()).isTrue();
        assertThat(runtime.commitPatternStart(prepared)).isTrue();
        assertThat(network.extracted()).isEqualTo(6L);
    }

    @Test
    void prefetchCommitFailureRollsBackEarlierInputOperationsAndPreservesItsStatus() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        setItem(input.itemStorage(), 0, stack(Items.IRON_INGOT, 1));
        PrefetchNetworkCapability network = new PrefetchNetworkCapability(6L, true);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        List<ProcessingComponent> components = new ArrayList<>(controller.componentRuntime().components());
        components.add(new ProcessingComponent(null, new TickCapabilityHost(network), BlockPos.ZERO, BlockPos.ZERO,
                (String) null));
        controller.componentRuntime().replaceComponents(components);
        RuntimeTestFixtures.republish(controller);
        CraftingRuntime runtime = new CraftingRuntime(controller, controller.componentRuntime());
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("runtime_flux_commit_failure"), MMCR.id("test_cube"), 3,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.<MachineRequirement>of(input(Items.IRON_INGOT, 1), new EnergyRequirement(2)));

        RuntimeTestFixtures.submit(runtime, recipe, 1);

        assertThat(runtime.active()).isFalse();
        assertThat(runtime.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
        assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
        assertThat(network.reserved()).isZero();
    }

    // Captured with CraftingRuntime.save on b78869fe, before the payment and prefetch refactors.
    private static CompoundTag legacyFixture(String name) throws Exception {
        try (var stream = CraftingRuntimeTest.class.getResourceAsStream("/legacy/b78869fe/" + name + ".snbt")) {
            return TagParser.parseCompoundFully(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void legacyPaidBatchFinishesWithItsOriginalOutputWithoutAnotherInput() throws Exception {
        var input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        var output = RuntimeTestFixtures.itemOutput(new BlockPos(2, 0, 0));
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input, output);
        controller.setMachine(machine(controller.machineId(), RecipeBehavior.builder()
                .beforeStart(ignored -> { throw new AssertionError("restoring a paid admission must not restart it"); }).build()));
        controller.setFormed(true);
        RecipeRegistry.registerStatic(recipe("runtime_persisted_effective_snapshot", 20, List.of(
                input(Items.IRON_INGOT, 1), output(Items.IRON_NUGGET, 1), output(Items.DIAMOND, 1))));
        var restored = new CraftingRuntime(controller, controller.componentRuntime());
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING,
                RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY), legacyFixture("paid")), null);
        assertThat(restored.active()).isTrue();
        restored.rebindCurrentVersions();
        assertThat(restored.activeRecipe().inputConsumptionPlan().consumedBatches(0)).isOne();
        restored.processTick(() -> {});
        restored.processTick(() -> {});
        restored.finish();
        assertThat(restored.active()).isFalse();
        assertThat(item(output.itemStorage(), 0).is(Items.GOLD_NUGGET)).isTrue();
        assertThat(output.itemStorage().amount(0)).isEqualTo(2);
    }

    @Test
    void legacyPrefetchFinishesOnlyFromItsRemainingReservation() throws Exception {
        var network = new PrefetchNetworkCapability(0L);
        var controller = controllerWithPrefetchNetwork(network);
        controller.setFormed(true);
        RecipeRegistry.registerStatic(RecipeTestSupport.create(MMCR.id("runtime_flux_restore_combined"),
                MMCR.id("test_cube"), 3, List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(new EnergyRequirement(1), new EnergyRequirement(1))));
        var restored = new CraftingRuntime(controller, controller.componentRuntime());
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING,
                RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY), legacyFixture("prefetch")), null);
        assertThat(restored.active()).isTrue();
        restored.rebindCurrentVersions();
        assertThat(network.reserved()).isEqualTo(4);
        restored.processTick(() -> {});
        restored.processTick(() -> {});
        assertThat(restored.finishPending()).isTrue();
        restored.finish();
        assertThat(restored.active()).isFalse();
        assertThat(network.extracted()).isZero();
        assertThat(network.released()).isZero();
    }

    private static MachineRecipe recipe(String path, int duration, List<? extends MachineRequirement> requirements) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"), duration,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(), new ArrayList<>(requirements));
    }

    private static Machine machine(Identifier id, MachineBehavior behavior) {
        return new DynamicMachine(id, id.toString(), new BlockArray(Map.of()),
                MachineControllerSpec.defaultsFor(id), MachineAppearanceSpec.defaults(), PortRequirementSpec.none(),
                PortTierRequirementSpec.none(), List.of(), Map.of(), 1, false, false, 1, List.of(), MachineRole.NORMAL,
                Set.of(), List.of(), RecipeFailureActions.getDefaultAction(), behavior);
    }

    private static ItemRequirement input(Item item, int count) {
        return new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(item), count, ItemStack.EMPTY);
    }

    private static ItemRequirement output(Item item, int count) {
        return new ItemRequirement(RecipeModifier.IOType.OUTPUT, null, 0, stack(item, count));
    }

    private static ItemStack stack(Item item, int count) {
        ItemStack stack = new ItemStack(item, count);
        stack.set(DataComponents.MAX_STACK_SIZE, 64);
        return stack;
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

    private static ItemStack item(ResourceStorage<ItemResource> storage, int slot) {
        ItemResource resource = storage.resource(slot);
        return resource == null || resource.isEmpty() ? ItemStack.EMPTY
                : resource.toStack((int) Math.min(storage.amount(slot), resource.getMaxStackSize()));
    }

    private static MachineControllerBlockEntity controllerWithPrefetchNetwork(PrefetchNetworkCapability network) {
        return controllerWithPrefetchNetworks(network);
    }

    private static MachineControllerBlockEntity controllerWithPrefetchNetworks(PrefetchNetworkCapability... networks) {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        List<ProcessingComponent> components = new ArrayList<>();
        for (int index = 0; index < networks.length; index++) {
            components.add(new ProcessingComponent(null, new TickCapabilityHost(networks[index]),
                    new BlockPos(index, 0, 0), new BlockPos(index, 0, 0), (String) null));
        }
        controller.componentRuntime().replaceComponents(components);
        RuntimeTestFixtures.republish(controller);
        return controller;
    }

    private static MachineRecipe energyRecipe(String path, int duration, long energyPerTick) {
        return energyRecipe(path, duration, energyPerTick, 1);
    }

    private static MachineRecipe energyRecipe(String path, int duration, long energyPerTick, int maxParallelism) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"), duration,
                List.of(), List.of(), List.of(), 0, maxParallelism, false, List.of(),
                List.of(new EnergyRequirement(energyPerTick)));
    }

    private static final class TickCapabilityHost extends BlockEntity implements CapabilityHost {
        private final CapabilitySnapshot snapshot;

        private TickCapabilityHost(MachineCapability capability) {
            super(ModBlockEntities.BES.get("item_input_bus").get(), BlockPos.ZERO,
                    ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState());
            snapshot = new CapabilitySnapshot(List.of(capability));
        }

        @Override
        public CapabilitySnapshot capabilitySnapshot() {
            return snapshot;
        }
    }

    private static final class PrefetchNetworkCapability implements MachineCapability, RecipeEnergyPrefetchFacet {
        private final LongValueStorage storage;
        private final String reservationKey;
        private final CapabilityType type = new CapabilityType(MMCR.id("test_prefetch_network"));
        private final CapabilityView view = new CapabilityView() {
            @Override
            public CapabilityType type() {
                return PrefetchNetworkCapability.this.type;
            }

            @Override
            public CapabilityDirections directions() {
                return CapabilityDirections.input();
            }

            @Override
            public Set<Class<? extends CapabilityFacet>> facets() {
                return Set.of(RecipeEnergyPrefetchFacet.class);
            }
        };
        private long planned;
        private long reserved;
        private long released;
        private long releaseCalls;
        private long extractionBaseline;
        private final boolean failCommit;
        private boolean failPlan;
        private boolean failRestore;
        private boolean failRelease;

        private PrefetchNetworkCapability(long available) {
            this("test:prefetch", available, false);
        }

        private PrefetchNetworkCapability(long available, boolean failCommit) {
            this("test:prefetch", available, failCommit);
        }

        private PrefetchNetworkCapability(String reservationKey, long available) {
            this(reservationKey, available, false);
        }

        private PrefetchNetworkCapability(String reservationKey, long available, boolean failCommit) {
            storage = new LongValueStorage(available, available, null);
            storage.setAmount(available);
            this.reservationKey = reservationKey;
            extractionBaseline = available;
            this.failCommit = failCommit;
        }

        @Override
        public String reservationKey() {
            return reservationKey;
        }

        @Override
        public Optional<PrefetchPlan> planPrefetch(long requestedAmount) {
            if (failPlan) throw new IllegalStateException("expected prefetch planning failure");
            long accepted = Math.min(Math.max(0L, requestedAmount), Math.max(0L, storage.amount() - planned));
            if (accepted <= 0L) return Optional.empty();
            planned += accepted;
            return Optional.of(new PrefetchPlan(accepted, transaction -> {
                long extracted = storage.extract(accepted, transaction);
                if (extracted != accepted) return CapabilityResult.failure(ExecutionStatus.blocked(type.id(), type.id(),
                        FailureOccurrence.at(BuiltinFailureReasons.MISSING_INPUT, type.id(),
                                FailurePhase.CAPABILITY_COMMIT, null, null, Map.of())));
                if (failCommit) return CapabilityResult.failure(ExecutionStatus.blocked(type.id(), type.id(),
                        FailureOccurrence.at(BuiltinFailureReasons.MISSING_ENERGY, type.id(),
                                FailurePhase.CAPABILITY_COMMIT, null, null, Map.of())));
                planned -= accepted;
                reserved += accepted;
                return CapabilityResult.successful();
            }));
        }

        @Override
        public void restoreReservation(long amount) {
            long restored = Math.max(0L, amount);
            if (failRestore) {
                reserved += restored;
                throw new IllegalStateException("expected restore failure");
            }
            if (planned >= restored) {
                planned -= restored;
            } else {
                reserved += restored;
            }
        }

        @Override
        public long releaseReservation(long amount) {
            releaseCalls++;
            if (failRelease) throw new IllegalStateException("expected release failure");
            long result = Math.min(Math.max(0L, amount), reserved);
            reserved -= result;
            released += result;
            return result;
        }

        @Override
        public CapabilityType type() {
            return type;
        }

        @Override
        public CapabilityView view() {
            return view;
        }

        @Override
        public CapabilityOperation prepare(CapabilityRequest request) {
            throw new UnsupportedOperationException("prefetch network has no generic operations");
        }

        private long extracted() {
            return extractionBaseline - storage.amount();
        }

        private long reserved() {
            return reserved;
        }

        private long released() {
            return released;
        }

        private long releaseCalls() {
            return releaseCalls;
        }

        private void resetExtractionCounter() {
            extractionBaseline = storage.amount();
        }

        private void clearReservations() {
            planned = 0L;
            reserved = 0L;
            released = 0L;
        }

        private void failRestore() {
            failRestore = true;
        }

        private void failRelease() {
            failRelease = true;
        }
    }

    private static final class ThrowingItemOutputBus extends ItemOutputBusBlockEntity {
        private final ThrowingItemStorage storage = new ThrowingItemStorage();

        private ThrowingItemOutputBus(BlockPos pos) {
            super(pos, ModBlocks.BLOCKS.get("item_output_bus").get().defaultBlockState());
        }

        @Override
        public ThrowingItemStorage itemStorage() {
            return storage;
        }
    }

    private static final class ThrowingItemStorage extends LongResourceStorage<ItemResource> {
        private ThrowingItemStorage() {
            super(ItemResource.class, 1, 100L, ItemResource::isEmpty, () -> {});
        }

        @Override
        public long insert(int slot, ItemResource resource, long amount, TransactionContext transaction) {
            throw new IllegalStateException("expected finish capability operation failure");
        }
    }

    private static CraftingStatus advance(CraftingRuntime runtime) {
        runtime.processTick(() -> {});
        return runtime.snapshot().status();
    }
}
