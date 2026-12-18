package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilityHost;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilityRequest;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.NativeCapabilityOperation;
import cn.howxu.mmcr.api.capability.storage.LongValueStorage;
import cn.howxu.mmcr.api.capability.storage.FloatValueStorage;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.api.machine.level.LevelType;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.recipe.IntegrationTypeHelper;
import cn.howxu.mmcr.api.recipe.MachineComponent;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirement;
import cn.howxu.mmcr.api.recipe.requirement.SmartInterfaceRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.compat.appliedflux.loaded.capability.FluxEnergyInputCapability;
import cn.howxu.mmcr.compat.appliedflux.loaded.storage.FluxEnergyBuffer;
import cn.howxu.mmcr.compat.fluxnetworks.FluxNetworksTestBootstrap;
import cn.howxu.mmcr.compat.fluxnetworks.loaded.FluxNetworkInputCapability;
import cn.howxu.mmcr.compat.fluxnetworks.loaded.FluxNetworkPointHandler;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.capability.ItemBusCapability;
import cn.howxu.mmcr.internal.storage.LongItemStorage;
import cn.howxu.mmcr.internal.capability.SmartInterfaceCapability;
import cn.howxu.mmcr.internal.multiblock.ModuleConnectionStatus;
import cn.howxu.mmcr.internal.tile.FactorySchedulerBlockEntity;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.registry.ModItems;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Controller admission and reservation boundary tests.
 *
 * @author howxu <dev@howxu.cn>
 */
class PatternStartReservationTest {
    private static final BlockPos PATTERN_PORT = new BlockPos(3, 0, 0);
    private static final List<ServerLevel> clockWorlds = new ArrayList<>();

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
        TestBootstrap.registerType(new LevelType(MMCR.id("missing_coil"), Component.empty()));
        TestBootstrap.registerLevel(new MachineLevel(MMCR.id("missing_level"), MMCR.id("missing_coil"), 1,
                new BlockPredicate.OfBlockState(Blocks.IRON_BLOCK.defaultBlockState()), ItemStack.EMPTY, ModifierDefinition.EMPTY));
    }

    @AfterEach
    void cleanup() {
        unloadClockWorlds();
        RecipeRegistry.clearForTesting();
    }

    static void unloadClockWorlds() {
        for (var level : clockWorlds) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        clockWorlds.clear();
    }

    @Test
    void inactive_or_unlinked_controllers_reject_admission() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        MachineRecipe recipe = recipe("reservation_inactive", List.of());
        RecipeRegistry.registerStatic(recipe);

        assertThat(controller.reservePatternStart(PATTERN_PORT, List.of(), List.of()).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);

        formForPattern(controller, false);
        assertThat(controller.reservePatternStart(PATTERN_PORT, List.of(), List.of()).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pattern_request_cannot_top_up_materials_from_another_input_group(boolean isolatedHost) {
        ItemInputBusBlockEntity host = RuntimeTestFixtures.itemInput(PATTERN_PORT);
        ItemInputBusBlockEntity other = RuntimeTestFixtures.itemInput(new BlockPos(4, 0, 0));
        host.setInputIsolated(isolatedHost);
        other.setInputIsolated(!isolatedHost);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), host, other);
        controller.componentRuntime().replaceLinkedPortPositions(Set.of(PATTERN_PORT));
        setItem(other.itemHandler(), 0, stack(Items.IRON_INGOT, 2));
        var requested = new LongItemStorage(1, 64L, () -> { });
        setItem(requested, 0, stack(Items.IRON_INGOT, 1));
        MachineRecipe recipe = recipe("pattern_request_group_boundary", List.of(input(Items.IRON_INGOT, 2)));
        CraftingRuntime runtime = new CraftingRuntime(controller, controller.componentRuntime());

        assertThat(runtime.preparePatternStart(recipe, 1L,
                List.of(new ItemBusCapability(requested, IOType.INPUT)), PATTERN_PORT)).isNull();
        assertThat(requested.amount(0)).isEqualTo(1L);
        assertThat(other.itemHandler().amount(0)).isEqualTo(2L);

        setItem(requested, 0, stack(Items.IRON_INGOT, 2));
        var prepared = runtime.preparePatternStart(recipe, 1L,
                List.of(new ItemBusCapability(requested, IOType.INPUT)), PATTERN_PORT);
        assertThat(prepared).isNotNull();
        assertThat(prepared.plan().inputScope().kind()).isEqualTo(isolatedHost
                ? InputScope.Kind.ISOLATED : InputScope.Kind.ORDINARY);
        assertThat(prepared.plan().inputScope().sources()).containsExactly(PATTERN_PORT);
        assertThat(runtime.reservePatternStart()).isTrue();
        assertThat(runtime.commitPatternStart(prepared)).isTrue();
        assertThat(requested.amount(0)).isZero();
        assertThat(other.itemHandler().amount(0)).isEqualTo(2L);
        assertThat(runtime.activeInputScope()).isEqualTo(prepared.plan().inputScope());
    }

    @Test
    void unpaid_pattern_plan_is_rejected_when_input_routing_changes() {
        ItemInputBusBlockEntity host = RuntimeTestFixtures.itemInput(PATTERN_PORT);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), host);
        controller.componentRuntime().replaceLinkedPortPositions(Set.of(PATTERN_PORT));
        var requested = new LongItemStorage(1, 64L, () -> { });
        setItem(requested, 0, stack(Items.IRON_INGOT, 1));
        CraftingRuntime runtime = new CraftingRuntime(controller, controller.componentRuntime());
        var prepared = runtime.preparePatternStart(recipe("pattern_request_stale_scope", List.of(input(Items.IRON_INGOT, 1))),
                1L, List.of(new ItemBusCapability(requested, IOType.INPUT)), PATTERN_PORT);
        assertThat(prepared).isNotNull();
        assertThat(runtime.reservePatternStart()).isTrue();
        controller.setFullyInputIsolated(true);
        assertThat(runtime.commitPatternStart(prepared)).isFalse();
        assertThat(runtime.active()).isFalse();
        assertThat(requested.amount(0)).isEqualTo(1L);
    }

    static Stream<Arguments> patternCallbackChanges() {
        return Stream.of(false, true).flatMap(factory -> Stream.of("full", "masked_local_roundtrip", "unlink",
                "linked_roundtrip", "capability", "catalog", "module_roundtrip", "lifecycle")
                .flatMap(change -> Stream.of(false, true).map(pending -> Arguments.of(factory, change, pending))));
    }

    @ParameterizedTest
    @MethodSource("patternCallbackChanges")
    void pattern_before_start_only_recaptures_pure_isolation_changes(boolean factory, String change, boolean pending) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            AtomicReference<PaidPatternFixture> owner = new AtomicReference<>();
            AtomicInteger callbacks = new AtomicInteger();
            RecipeBehavior behavior = RecipeBehavior.builder().beforeStart(context -> {
                callbacks.incrementAndGet();
                PaidPatternFixture fixture = owner.get();
                MachineControllerBlockEntity controller = fixture.controller;
                controller.setFullyInputIsolated(true);
                var components = controller.componentRuntime();
                switch (change) {
                    case "masked_local_roundtrip" -> {
                        ItemInputBusBlockEntity host = (ItemInputBusBlockEntity) components.components().stream()
                                .filter(component -> PATTERN_PORT.equals(component.getPos())).findFirst().orElseThrow().getContainer();
                        host.setInputIsolated(true);
                        controller.onInputIsolationChanged();
                        host.setInputIsolated(false);
                        controller.onInputIsolationChanged();
                    }
                    case "unlink" -> components.replaceLinkedPortPositions(Set.of());
                    case "linked_roundtrip" -> {
                        var linked = components.linkedPortPositions();
                        components.replaceLinkedPortPositions(Set.of());
                        components.replaceLinkedPortPositions(linked);
                    }
                    case "capability" -> {
                        ItemInputBusBlockEntity replacement = RuntimeTestFixtures.itemInput(PATTERN_PORT);
                        replacement.setLevel(controller.getLevel());
                        components.replaceComponents(components.components().stream().map(component ->
                                PATTERN_PORT.equals(component.getPos()) ? new ProcessingComponent(
                                        new MachineComponent(replacement.kind(), replacement.ioType()), replacement,
                                        PATTERN_PORT, PATTERN_PORT, (String) null) : component).toList());
                    }
                    case "catalog" -> RecipeRegistry.clearForTesting();
                    case "module_roundtrip" -> {
                        var status = components.moduleConnectionStatus();
                        int installed = components.installedModuleCount();
                        components.replaceModuleConnectionState(ModuleConnectionStatus.connected(MMCR.id("pattern_callback_host")), 1);
                        components.replaceModuleConnectionState(status, installed);
                    }
                    case "lifecycle" -> controller.setMachine(null);
                }
            }).build();
            PaidPatternFixture fixture = new PaidPatternFixture("pattern_callback_fence", behavior);
            owner.set(fixture);
            if (change.equals("masked_local_roundtrip")) fixture.controller.setFullyInputIsolated(true);
            List<MachineCapability> request = List.of(new ItemBusCapability(fixture.inputs, IOType.INPUT));
            PatternStartReservation admission;
            CraftingRuntime runtime = fixture.runtime;
            if (factory) {
                FactoryRuntime lanes = new FactoryRuntime();
                lanes.ensureBaseLane(fixture.controller);
                var lane = pending ? lanes.reservePendingPatternStart(fixture.recipe, 1L, copies -> request, PATTERN_PORT)
                        : lanes.reservePatternStart(fixture.recipe, 1L, request, PATTERN_PORT);
                admission = lane == null ? PatternStartReservation.unavailable() : reservation(fixture.recipe, lanes, lane);
                if (lane != null) runtime = lane.runtime();
            } else {
                admission = pending ? fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(), 1L, copies -> request)
                        : fixture.controller.reservePatternStart(PATTERN_PORT, List.of(), request);
            }
            assertThat(callbacks).hasValue(1);
            if (change.equals("full") || change.equals("masked_local_roundtrip")) {
                assertThat(admission.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                assertThat(admission.commit()).isTrue();
                assertThat(runtime.activeInputScope()).isEqualTo(new InputScope(InputScope.Kind.ISOLATED, List.of(PATTERN_PORT)));
                assertThat(fixture.inputs.amount(0)).isEqualTo(1L);
                assertThat(fixture.network.amount()).isEqualTo(96L);
                assertThat(fixture.buffer.reserved()).isEqualTo(4L);
            } else {
                assertThat(admission.status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
                assertThat(runtime.active()).isFalse();
                assertThat(fixture.inputs.amount(0)).isEqualTo(2L);
                assertThat(fixture.network.amount()).isEqualTo(100L);
                assertThat(fixture.buffer.amount()).isZero();
                assertThat(fixture.buffer.reserved()).isZero();
                assertThat(fixture.networkCommits).hasValue(0);
            }
        }
    }

    @Test
    void normal_controller_reserves_one_slot_and_releases_it_on_rollback() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        formForPattern(controller, true);
        MachineRecipe recipe = recipe("reservation_normal", List.of());
        RecipeRegistry.registerStatic(recipe);

        PatternStartReservation first = controller.reservePatternStart(PATTERN_PORT, List.of(), List.of());
        assertThat(first.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        assertThat(controller.reservePatternStart(PATTERN_PORT, List.of(), List.of()).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);

        first.rollback();
        assertThat(first.rolledBack()).isTrue();
        PatternStartReservation retried = controller.reservePatternStart(PATTERN_PORT, List.of(), List.of());
        assertThat(retried.commit()).isTrue();
        assertThat(retried.status()).isEqualTo(PatternStartReservation.Status.COMMITTED);
        assertThat(controller.runtimeSnapshot().crafting().recipeId()).isEqualTo(recipe.id());
    }

    @Test
    void exact_start_never_shrinks_to_available_inputs_or_spreads_over_factory_lanes() {
        PendingStartFixture fixture = new PendingStartFixture("exact_no_prefix", RecipeBehavior.defaults(),
                List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(1L)));
        List<MachineCapability> request = fixture.view(10L, stack(Items.IRON_INGOT, 10));
        assertThat(fixture.controller.reserveExactPatternStart(PATTERN_PORT, fixture.recipe.id(), List.of(),
                10L, request).status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(fixture.views.getFirst().amount(0)).isEqualTo(10L);
        assertThat(fixture.energy.energyStorage().getAmountAsLong()).isEqualTo(3L);
        assertThat(fixture.runtime.pendingPatternRecipeId()).isNull();

        FactoryRuntime factory = new FactoryRuntime();
        factory.ensureBaseLane(fixture.controller);
        factory.setLaneLimit(4);
        assertThat(factory.reserveExactPatternStart(fixture.recipe, 10L, request, PATTERN_PORT)).isNull();
        assertThat(factory.laneCount()).isEqualTo(1);
        var lane = factory.reserveExactPatternStart(fixture.recipe, 3L, request, PATTERN_PORT);
        assertThat(lane).isNotNull();
        assertThat(lane.preparedStart().plan().parallelism()).isEqualTo(3L);
        assertThat(factory.laneCount()).isEqualTo(1);
        factory.releasePatternStart(lane);
    }

    @Test
    void exact_start_respects_recipe_parallelized_toggle_without_taking_a_prefix() {
        PendingStartFixture fixture = new PendingStartFixture("exact_parallel_toggle", RecipeBehavior.defaults(),
                List.of(input(Items.IRON_INGOT, 1)));
        MachineRecipe single = MachineRecipe.fromCanonical(MMCR.id("exact_single_only"), MMCR.id("test_cube"), 20,
                List.of(input(Items.IRON_INGOT, 1)), List.of(), List.of(), 0, 2, false, false, false, Set.of());
        RecipeRegistry.registerStatic(single);
        var request = fixture.view(2L, stack(Items.IRON_INGOT, 2));
        assertThat(fixture.controller.reserveExactPatternStart(PATTERN_PORT, single.id(), List.of(), 2L, request).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(fixture.views.getFirst().amount(0)).isEqualTo(2L);
    }

    @Test
    void exact_start_rejects_a_changed_output_promise_not_a_full_receiver() {
        ItemOutputBusBlockEntity outputBus = RuntimeTestFixtures.itemOutput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), outputBus);
        formForPattern(controller, true);
        List<MachineOutput> promised = List.of(new MachineOutput.ItemOutput(stack(Items.IRON_INGOT, 1), 1F));
        MachineRecipe recipe = recipeWithOutputs("exact_output_capacity", promised);
        RecipeRegistry.registerStatic(recipe);
        var reservation = controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), promised, 1L, List.of());
        assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        for (int slot = 0; slot < outputBus.itemHandler().getSlots(); slot++) {
            outputBus.itemHandler().setContents(slot, stack(Items.GOLD_INGOT, 1), outputBus.itemHandler().capacity(slot));
        }
        assertThat(reservation.commit()).isTrue();
        assertThat(reservation.ownershipAccepted()).isTrue();
        assertThat(RuntimeTestFixtures.craftingRuntime(controller).active()).isTrue();

        PaidPatternFixture mutated = new PaidPatternFixture("exact_mutated_output", RecipeBehavior.builder()
                .beforeStart(context -> context.setOutputs(promised)).build());
        assertThat(mutated.controller.reserveExactPatternStart(PATTERN_PORT, mutated.recipe.id(), List.of(), 1L,
                List.of(new ItemBusCapability(mutated.inputs, IOType.INPUT))).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(mutated.inputs.amount(0)).isEqualTo(2L);
        assertThat(mutated.networkCommits).hasValue(0);
    }

    @Test
    void probability_fallback_does_not_reserve_space_for_a_possible_finish_output() {
        var outputBus = RuntimeTestFixtures.itemOutput(new BlockPos(1, 0, 0));
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), outputBus);
        formForPattern(controller, true);
        List<MachineOutput> outputs = List.of(new MachineOutput.ItemOutput(stack(Items.IRON_INGOT, 1), 0.5F));
        var recipe = recipeWithOutputs("exact_probability_fallback", outputs);
        RecipeRegistry.registerStatic(recipe);
        var ordinary = controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), outputs, 1L, List.of());
        assertThat(ordinary.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        ordinary.close();
        for (int slot = 0; slot < outputBus.itemHandler().getSlots(); slot++) {
            outputBus.itemHandler().setContents(slot, stack(Items.GOLD_INGOT, 1), outputBus.itemHandler().capacity(slot));
        }
        try (var full = controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), outputs, 1L, List.of())) {
            assertThat(full.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void an_external_order_pays_once_then_waits_for_finish_space(boolean exact) {
        var receiver = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.east());
        var owner = timedController("pattern_finish_space", RecipeBehavior.defaults(), 1,
                RuntimeTestFixtures.itemInput(PATTERN_PORT), receiver);
        var level = (ServerLevel) owner.getLevel();
        var outputs = List.<MachineOutput>of(new MachineOutput.ItemOutput(stack(Items.GOLD_NUGGET, 1), 1F));
        var recipe = MachineRecipe.fromCanonical(MMCR.id("ordered_nugget"), owner.currentRecipePoolId(), 1,
                List.of(input(Items.IRON_INGOT, 1), output(Items.GOLD_NUGGET, 1)), outputs,
                List.of(), 0, 1, false, false, false, Set.of());
        RecipeRegistry.registerStatic(recipe);
        var escrow = ironEscrow(2);
        var inputs = List.<MachineCapability>of(new ItemBusCapability(escrow, IOType.INPUT));
        var store = receiver.itemHandler();
        for (int slot = 0; slot < store.getSlots(); slot++) store.setContents(slot, stack(Items.STONE, 1), store.capacity(slot));
        assertThat(owner.previewHostedPattern(PATTERN_PORT, outputs, inputs, Set.of(), recipe.id()).payable()).isOne();
        assertThat(owner.probeHostedPattern(PATTERN_PORT, outputs, inputs, Set.of()).payable()).isOne();
        var order = exact ? owner.reserveExactPatternStart(PATTERN_PORT, recipe.id(), outputs, 1L, inputs)
                : owner.reserveHostedPatternStart(PATTERN_PORT, recipe.id(), outputs, 1L, inputs);
        assertThat(order.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        assertThat(escrow.amount(0)).isEqualTo(2L);
        assertThat(order.commit()).isTrue();
        assertThat(order.ownershipAccepted()).isTrue();
        assertThat(owner.probeHostedPattern(PATTERN_PORT, outputs, inputs, Set.of())).isNull();
        assertThat(owner.previewHostedPattern(PATTERN_PORT, outputs, inputs, Set.of(), recipe.id()).payable()).isOne();
        assertThat(escrow.amount(0)).isOne();
        var lane = RuntimeTestFixtures.craftingRuntime(owner);
        RuntimeTestFixtures.runLevelTick(level);
        RuntimeTestFixtures.runLevelTick(level);
        assertThat(lane.finishPending()).isTrue();
        assertThat(store.getStackInSlot(0).is(Items.STONE)).isTrue();
        assertThat(escrow.amount(0)).isOne();
        store.setContents(0, ItemStack.EMPTY, 0);
        owner.notifyResourceAvailability(ResourceAvailabilityNotifier.Reason.OUTPUT_CAPACITY, null);
        RuntimeTestFixtures.runLevelTick(level);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(store.getStackInSlot(0).is(Items.GOLD_NUGGET)).isTrue();
        assertThat(store.amount(0)).isOne();
        assertThat(escrow.amount(0)).isOne();
    }

    @Test
    void native_admission_guard_rejects_before_prefetch_or_item_payment() {
        PaidPatternFixture fixture = new PaidPatternFixture("exact_native_guard");
        PatternStartReservation reservation = fixture.reserve().guard(() -> false);
        assertThat(reservation.preflight()).isFalse();
        assertThat(reservation.commit()).isFalse();
        assertThat(reservation.ownershipAccepted()).isFalse();
        assertThat(fixture.networkCommits).hasValue(0);
        assertThat(fixture.inputs.amount(0)).isEqualTo(2L);
    }

    @Test
    void exact_native_payment_save_reentry_records_request_only_provenance() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("exact_payment_provenance");
            AtomicReference<CompoundTag> saved = new AtomicReference<>();
            fixture.prefetchWrite.set(() -> {
                CompoundTag tag = new CompoundTag();
                fixture.runtime.save(tag, fixture.controller.getLevel().registryAccess());
                saved.set(tag);
            });
            var reservation = fixture.controller.reserveExactPatternStart(PATTERN_PORT, fixture.recipe.id(), List.of(),
                    1L, List.of(new ItemBusCapability(fixture.inputs, IOType.INPUT)));
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(reservation.commit()).isTrue();
            assertThat(saved.get()).isNotNull();
            assertThat(saved.get().getBoolean("requires_pattern_request")).isTrue();
            assertThat(fixture.runtime.requiresPatternRequest()).isTrue();
        }
    }

    @Test
    void exact_factory_rejection_only_prepares_one_of_several_idle_lanes() {
        AtomicInteger hooks = new AtomicInteger();
        var fixture = new PendingStartFixture("exact_once", RecipeBehavior.builder().beforeStart(context -> {
            if (context.recipeId().equals(MMCR.id("exact_once"))) {
                hooks.incrementAndGet();
                context.cancel();
            }
        }).build(), List.of());
        var factory = new FactoryRuntime();
        factory.ensureBaseLane(fixture.controller);
        factory.setLaneLimit(4);
        fillThenReleaseDistinctLanes(factory, fixture.recipe, 4);
        assertThat(factory.reserveExactPatternStart(fixture.recipe, 10L, List.of(), PATTERN_PORT)).isNull();
        assertThat(hooks).hasValue(1);
        assertThat(factory.laneCount()).isEqualTo(4);
    }

    @Test
    void the_next_external_request_selects_the_real_remembered_candidate() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var host = RuntimeTestFixtures.itemInput(PATTERN_PORT);
            var controller = timedController("exact_cache_host", RecipeBehavior.defaults(), 1, host);
            var recipe = RecipeTestSupport.create(MMCR.id("exact_real_cache"), controller.currentRecipePoolId(), 20,
                    List.of(input(Items.IRON_INGOT, 1)), List.of());
            RecipeRegistry.registerStatic(recipe);
            var escrow = new LongItemStorage(1, 64L, null);
            escrow.setContents(0, stack(Items.IRON_INGOT, 1), 2L);
            List<MachineCapability> request = List.of(new ItemBusCapability(escrow, IOType.INPUT));
            var first = controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), List.of(), 1L, request);
            assertThat(first.recipeSelection()).isEqualTo(PatternStartReservation.RecipeSelection.CATALOG);
            assertThat(first.commit()).isTrue();
            assertThat(escrow.amount(0)).isOne();
            var level = (ServerLevel) controller.getLevel();
            for (int n = 0; n < recipe.tickTime(); n++) RuntimeTestFixtures.runLevelTick(level);
            assertThat(RuntimeTestFixtures.craftingRuntime(controller).tickCount()).isEqualTo(recipe.tickTime());
            RuntimeTestFixtures.runLevelTick(level);
            assertThat(RuntimeTestFixtures.craftingRuntime(controller).active()).isFalse();
            assertThat(escrow.amount(0)).isOne();
            var second = controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), List.of(), 1L, request);
            assertThat(second.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(second.recipeSelection()).isEqualTo(PatternStartReservation.RecipeSelection.LAST_RECIPE);
            assertThat(second.commit()).isTrue();
            assertThat(escrow.amount(0)).isZero();
        }
    }

    @Test
    void exact_paid_long_batch_restores_without_truncating_materials_or_losing_source() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var fixture = new PendingStartFixture("exact_long_reload", RecipeBehavior.defaults(),
                    List.of(input(Items.IRON_INGOT, 2)), Integer.MAX_VALUE);
            long total = Math.multiplyExact(2L, Integer.MAX_VALUE);
            var materials = new LongItemStorage(1, Long.MAX_VALUE, null);
            materials.setContents(0, stack(Items.IRON_INGOT, 1), total);
            var reservation = fixture.controller.reserveExactPatternStart(PATTERN_PORT, fixture.recipe.id(), List.of(),
                    Integer.MAX_VALUE, List.of(new ItemBusCapability(materials, IOType.INPUT)));
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(reservation.commit()).isTrue();
            assertThat(materials.amount(0)).isZero();
            var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            var saved = new CompoundTag();
            fixture.runtime.save(saved, registries);
            fixture.controller.componentRuntime().replaceModifiers(Map.of());
            var restored = new CraftingRuntime(fixture.controller, fixture.controller.componentRuntime());
            restored.load(saved, fixture.controller.resourceDomain(), registries);
            assertThat(restored.active()).isTrue();
            assertThat(restored.parallelism()).isEqualTo((long) Integer.MAX_VALUE);
            assertThat(restored.requiresPatternRequest()).isTrue();
            assertThat(materials.amount(0)).isZero();
        }
    }

    @Test
    void pendingStartAdmitsAvailablePrefix() {
        PendingStartFixture fixture = new PendingStartFixture("pending_prefix", RecipeBehavior.defaults(),
                List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(1L)));
        PatternStartReservation reservation = fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(),
                10L, copies -> fixture.view(copies, stack(Items.IRON_INGOT, (int) copies)));

        assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        assertThat(reservation.ownershipAccepted()).isFalse();
        assertThat(reservation.parallelism()).isEqualTo(3L);
        assertThat(fixture.plannedCopies).containsExactly(10L, 3L);
        assertThat(fixture.views.getLast().amount(0)).isEqualTo(3L);
        assertThat(fixture.energy.energyStorage().getAmountAsLong()).isEqualTo(3L);
        assertThat(reservation.commit()).isTrue();
        assertThat(reservation.ownershipAccepted()).isTrue();
        assertThat(fixture.runtime.parallelism()).isEqualTo(3L);
        assertThat(fixture.views.getLast().amount(0)).isZero();
        assertThat(fixture.views.getFirst().amount(0)).isEqualTo(10L);
    }

    @Test
    void alternativeInputsReplanWithinAdmittedCopies() {
        AtomicInteger beforeStart = new AtomicInteger();
        PendingStartFixture fixture = new PendingStartFixture("pending_alternative",
                RecipeBehavior.builder().beforeStart(context -> beforeStart.incrementAndGet()).build(), List.of(
                new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS),
                        2, ItemStack.EMPTY), new EnergyRequirement(1L)));
        PatternStartReservation reservation = fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(),
                10L, copies -> fixture.view(copies, stack(Items.OAK_PLANKS, (int) copies),
                        stack(Items.BIRCH_PLANKS, (int) copies)));

        assertThat(beforeStart).hasValue(1);
        assertThat(reservation.parallelism()).isEqualTo(3L);
        assertThat(fixture.plannedCopies).containsExactly(10L, 3L);
        assertThat(fixture.views.getLast().amount(0)).isEqualTo(3L);
        assertThat(fixture.views.getLast().amount(1)).isEqualTo(3L);
        assertThat(reservation.commit()).isTrue();
        assertThat(fixture.views.getLast().amount(0)).isZero();
        assertThat(fixture.views.getLast().amount(1)).isZero();
        assertThat(fixture.views.getFirst().amount(0)).isEqualTo(10L);
        assertThat(fixture.views.getFirst().amount(1)).isEqualTo(10L);
    }

    @Test
    void pendingStartKeepsTheSuccessfulCandidatesFinalView() {
        PendingStartFixture fixture = new PendingStartFixture("pending_candidate_success", RecipeBehavior.defaults(),
                List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(1L)));
        MachineRecipe blocked = MachineRecipe.fromCanonical(MMCR.id("pending_candidate_blocked"), MMCR.id("test_cube"),
                20, List.of(input(Items.GOLD_INGOT, 1)), List.of(), List.of(), Integer.MIN_VALUE, 2,
                false, true, false, Set.of());
        RecipeRegistry.clearForTesting();
        RecipeRegistry.registerStatic(blocked);
        RecipeRegistry.registerStatic(fixture.recipe);
        assertThat(fixture.controller.recipesForMachine().getFirst()).isEqualTo(blocked);

        PatternStartReservation reservation = fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(),
                10L, copies -> fixture.view(copies, stack(Items.IRON_INGOT, (int) copies)));

        assertThat(reservation.recipe()).isSameAs(fixture.recipe);
        assertThat(fixture.plannedCopies).containsExactly(10L, 1L, 10L, 3L);
        assertThat(reservation.parallelism()).isEqualTo(3L);
        assertThat(reservation.commit()).isTrue();
        assertThat(fixture.views.getLast().amount(0)).isZero();
        assertThat(fixture.views.subList(0, 3)).allSatisfy(view -> assertThat(view.amount(0)).isPositive());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fallbackToOneIsBoundedAndDoesNotRepeatBeforeStart(boolean lastPlanFails) {
        AtomicInteger beforeStart = new AtomicInteger();
        PendingStartFixture fixture = new PendingStartFixture("pending_bounded",
                RecipeBehavior.builder().beforeStart(context -> {
                    beforeStart.incrementAndGet();
                    context.setDuration(7);
                }).build(), List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(1L)));
        PatternStartReservation reservation = fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(),
                10L, copies -> fixture.view(copies, stack(Items.IRON_INGOT,
                        copies == 3L ? 2 : copies == 1L && lastPlanFails ? 0 : (int) copies)));

        assertThat(beforeStart).hasValue(1);
        assertThat(fixture.plannedCopies).containsExactly(10L, 3L, 1L);
        assertThat(fixture.views.getFirst().amount(0)).isEqualTo(10L);
        assertThat(fixture.views.get(1).amount(0)).isEqualTo(2L);
        if (lastPlanFails) {
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
            assertThat(reservation.parallelism()).isZero();
            assertThat(fixture.runtime.pendingPatternRecipeId()).isNull();
            assertThat(fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(), 1L,
                    copies -> fixture.view(copies, stack(Items.IRON_INGOT, 1))).commit()).isTrue();
            assertThat(beforeStart).hasValue(2);
        } else {
            assertThat(reservation.parallelism()).isEqualTo(1L);
            assertThat(reservation.commit()).isTrue();
            assertThat(fixture.views.getLast().amount(0)).isZero();
            assertThat(fixture.runtime.totalTick()).isEqualTo(7);
        }
    }

    @Test
    void pendingFactoryStartReservesOneLane() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
            var controller = RuntimeTestFixtures.formedFactory(MMCR.id("pending_factory_host"), 3, 10,
                    RuntimeTestFixtures.itemInput(PATTERN_PORT), energy, RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west()));
            var level = (ServerLevel) controller.getLevel();
            clockWorlds.add(level);
            energy.energyStorage().setAmount(3L);
            var gold = new MachineOutput.ItemOutput(stack(Items.GOLD_NUGGET, 1), 1F);
            var iron = new MachineOutput.ItemOutput(stack(Items.IRON_NUGGET, 1), 1F);
            for (var product : List.of(gold, iron)) {
                var recipe = MachineRecipe.fromCanonical(MMCR.id(product == gold ? "pending_factory" : "pending_factory_neighbor"),
                        controller.currentRecipePoolId(), 20, List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(1L),
                        OutputRegistry.tryToRequirement(product, List.of())), List.of(product), List.of(), 0, 2, false, true, false, Set.of());
                RecipeRegistry.registerStatic(recipe);
            }
            var views = new ArrayList<LongItemStorage>();
            LongFunction<List<MachineCapability>> source = copies -> {
                var escrow = ironEscrow(Math.toIntExact(copies));
                views.add(escrow);
                return List.of(new ItemBusCapability(escrow, IOType.INPUT));
            };
            try (var first = controller.reservePendingPatternStart(PATTERN_PORT, List.of(gold), 10L, source)) {
                assertThat(first.laneId()).isEqualTo("base");
                assertThat(first.parallelism()).isEqualTo(3L);
                assertThat(controller.recipeRuntime().freeSlots()).isEqualTo(2);
                var firstEscrow = views.getLast();
                int attempts = views.size();
                assertThat(controller.reservePendingPatternStart(PATTERN_PORT, List.of(gold), 10L, source).status())
                        .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
                assertThat(views).hasSize(attempts);
                try (var other = controller.reservePendingPatternStart(PATTERN_PORT, List.of(iron), 10L, source)) {
                    assertThat(other.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                    assertThat(other.laneId()).isNotEqualTo(first.laneId());
                    assertThat(other.parallelism()).isEqualTo(3L);
                    assertThat(controller.recipeRuntime().freeSlots()).isOne();
                }
                assertThat(firstEscrow.amount(0)).isEqualTo(3L);
                assertThat(first.commit()).isTrue();
                assertThat(firstEscrow.amount(0)).isZero();
                assertThat(views.getLast().amount(0)).isEqualTo(3L);
                // This recipe uses FE per processing tick, not a three-FE start charge.
                assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(3L);
                RuntimeTestFixtures.runLevelTick(level);
                RuntimeTestFixtures.endLevelTick(level);
                assertThat(energy.energyStorage().getAmountAsLong()).isZero();
                assertThat(controller.factoryThreadSnapshots()).filteredOn(FactoryRuntime.ThreadSnapshot::active)
                        .extracting(FactoryRuntime.ThreadSnapshot::tick).containsExactly(1);
            }
        }
    }

    @Test
    void blockedPendingFactoryPreparesOnlyOneApplicableIdleLane() {
        AtomicInteger beforeStart = new AtomicInteger();
        ResourceLocation blockedId = MMCR.id("pending_factory_blocked_once");
        PendingStartFixture fixture = new PendingStartFixture("pending_factory_blocked_once",
                RecipeBehavior.builder().beforeStart(context -> {
                    if (context.recipeId().equals(blockedId)) {
                        beforeStart.incrementAndGet();
                        context.cancel();
                    }
                }).build(), List.of());
        FactoryRuntime factory = new FactoryRuntime();
        factory.ensureBaseLane(fixture.controller);
        factory.setLaneLimit(1024);
        fillThenReleaseDistinctLanes(factory, fixture.recipe, 1024);

        assertThat(factory.reservePendingPatternStart(fixture.recipe, 10L,
                copies -> fixture.view(copies), PATTERN_PORT)).isNull();

        assertThat(beforeStart).hasValue(1);
        assertThat(factory.laneCount()).isEqualTo(1024);
        assertThat(fixture.plannedCopies).isEmpty();
    }

    @Test
    void pendingCandidateBudgetResumesWithoutSkippingAnUnattemptedRecipe() {
        List<ResourceLocation> preparedRecipes = new ArrayList<>();
        ResourceLocation viableId = MMCR.id("pending_budget_viable");
        PendingStartFixture fixture = new PendingStartFixture("pending_budget_viable",
                RecipeBehavior.builder().beforeStart(context -> {
                    preparedRecipes.add(context.recipeId());
                    if (!context.recipeId().equals(viableId)) context.cancel();
                }).build(), List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(1L)));
        for (int index = 0; index < 9; index++) {
            RecipeRegistry.registerStatic(MachineRecipe.fromCanonical(MMCR.id("pending_budget_blocked_" + index),
                    MMCR.id("test_cube"), 20, List.of(), List.of(), List.of(), -100 + index, 2,
                    false, true, false, Set.of()));
        }
        var candidates = fixture.controller.recipesForMachine();
        AtomicInteger remaining = new AtomicInteger(8);
        var cursor = new MachineControllerBlockEntity.PendingPatternCursor();
        Supplier<PatternStartReservation> reserve = () -> fixture.controller.reservePendingPatternStart(PATTERN_PORT,
                List.of(), 10L, copies -> fixture.view(copies, stack(Items.IRON_INGOT, (int) copies)),
                () -> remaining.getAndUpdate(value -> Math.max(0, value - 1)) > 0, cursor);

        assertThat(reserve.get().status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(preparedRecipes).containsExactlyElementsOf(candidates.subList(0, 8).stream()
                .map(MachineRecipe::id).toList());
        assertThat(reserve.get().status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(preparedRecipes).hasSize(8);
        AtomicInteger otherBudget = new AtomicInteger(1);
        assertThat(fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(), 10L,
                copies -> fixture.view(copies, stack(Items.IRON_INGOT, (int) copies)),
                () -> otherBudget.getAndDecrement() > 0, new MachineControllerBlockEntity.PendingPatternCursor()).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(preparedRecipes.removeLast()).isEqualTo(candidates.getFirst().id());
        remaining.set(1);
        assertThat(reserve.get().status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(preparedRecipes).hasSize(9);
        assertThat(preparedRecipes.getLast()).isEqualTo(candidates.get(8).id());
        remaining.set(1);
        PatternStartReservation admitted = reserve.get();
        assertThat(admitted.recipe()).isSameAs(fixture.recipe);
        assertThat(preparedRecipes).hasSize(10);
        assertThat(preparedRecipes.getLast()).isEqualTo(viableId);
        assertThat(admitted.commit()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"false,close", "false,rollback", "false,commit", "false,ownership_failure",
            "true,close", "true,rollback", "true,commit", "true,ownership_failure"})
    void pendingFluxPrefetchFallsBackWithinPlanningBudgetAndConservesNativeOwnership(boolean materialLimited,
                                                                                     String outcome) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            AtomicInteger beforeStart = new AtomicInteger();
            PendingStartFixture fixture = new PendingStartFixture("pending_flux_fallback",
                    RecipeBehavior.builder().beforeStart(context -> {
                        beforeStart.incrementAndGet();
                        context.setDuration(2);
                    }).build(), List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(1L)));
            LongValueStorage network = new LongValueStorage(3L, 3L, null);
            network.setAmount(3L);
            FluxEnergyBuffer buffer = new FluxEnergyBuffer();
            List<Long> prefetchAttempts = new ArrayList<>();
            var flux = new FluxEnergyInputCapability(buffer, "pending-limited", requested -> {
                prefetchAttempts.add(requested);
                if (requested > network.amount()) return Optional.empty();
                return Optional.of(() -> {
                    assertThat(network.extract(requested, false)).isEqualTo(requested);
                    return CapabilityResult.successful();
                });
            });
            var components = new ArrayList<>(fixture.controller.componentRuntime().components().stream()
                    .filter(component -> component.getContainer() != fixture.energy).toList());
            components.add(new ProcessingComponent(null, new PatternFluxHost(flux), BlockPos.ZERO, BlockPos.ZERO,
                    (String) null));
            fixture.controller.componentRuntime().replaceComponents(components);
            formForPattern(fixture.controller, true);
            LongFunction<List<MachineCapability>> views = copies -> fixture.view(copies,
                    stack(Items.IRON_INGOT, materialLimited && copies == 10L ? 3 : (int) copies));
            PatternStartReservation reservation = fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(),
                    10L, views);

            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(reservation.parallelism()).isEqualTo(1L);
            assertThat(beforeStart).hasValue(1);
            assertThat(fixture.plannedCopies).containsExactlyElementsOf(materialLimited
                    ? List.of(10L, 3L, 1L) : List.of(10L, 1L));
            assertThat(prefetchAttempts).containsExactlyElementsOf(materialLimited ? List.of(6L, 2L) : List.of(20L, 2L));
            assertThat(network.amount()).isEqualTo(3L);
            assertThat(buffer.amount()).isZero();
            assertThat(buffer.reserved()).isZero();
            if (outcome.equals("close") || outcome.equals("rollback")) {
                if (outcome.equals("close")) reservation.close();
                else reservation.rollback();
                assertThat(reservation.rolledBack()).isTrue();
                assertThat(reservation.ownershipAccepted()).isFalse();
                assertThat(fixture.views.getLast().amount(0)).isEqualTo(1L);
                assertThat(network.amount()).isEqualTo(3L);
                assertThat(buffer.amount()).isZero();
                assertThat(buffer.reserved()).isZero();
                assertThat(fixture.runtime.pendingPatternRecipeId()).isNull();
                var retried = fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(), 10L, views);
                assertThat(retried.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                retried.close();
            } else {
                if (outcome.equals("ownership_failure")) {
                    // Native resources have already been paid; this is not a transactional rollback.
                    assertThat(reservation.commit(() -> { throw new IllegalStateException("native holder settlement"); }))
                            .isTrue();
                    assertThat(fixture.runtime.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
                } else assertThat(reservation.commit()).isTrue();
                assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.COMMITTED);
                assertThat(reservation.ownershipAccepted()).isTrue();
                assertThat(reservation.rolledBack()).isFalse();
                assertThat(fixture.views.getLast().amount(0)).isZero();
                assertThat(network.amount()).isEqualTo(1L);
                assertThat(buffer.amount()).isEqualTo(2L);
                assertThat(reservation.commit()).isFalse();
                reservation.close();
                fixture.runtime.invalidate();
                assertThat(buffer.reserved()).isZero();
                assertThat(buffer.idleExcess()).isEqualTo(2L);
                assertThat(network.amount() + buffer.amount()).isEqualTo(3L);
            }
            assertThat(fixture.views.getFirst().amount(0)).isEqualTo(materialLimited ? 3L : 10L);
        }
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void failedSearchFinishedReleasesRealFluxCandidatesBeforeRetry(boolean pending, boolean cleanupThrows) throws Exception {
        FluxNetworksTestBootstrap.bootstrap();
        try (var ignored = ServerThreadTestScope.open()) {
            AtomicInteger beforeStart = new AtomicInteger();
            PendingStartFixture fixture = new PendingStartFixture("pending_flux_search_finished",
                    RecipeBehavior.builder().beforeStart(context -> {
                        beforeStart.incrementAndGet();
                        context.setDuration(2);
                    }).build(), List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(2L)));
            var first = new SearchFinishedFluxCapability("pending-first", 20L);
            var second = new SearchFinishedFluxCapability("pending-second", 20L);
            first.throwOnFinished = true;
            first.throwOnRestore = cleanupThrows;
            var components = new ArrayList<>(fixture.controller.componentRuntime().components().stream()
                    .filter(component -> component.getContainer() != fixture.energy).toList());
            components.add(new ProcessingComponent(null, new PatternFluxHost(first), new BlockPos(1, 0, 0),
                    new BlockPos(1, 0, 0), (String) null));
            components.add(new ProcessingComponent(null, new PatternFluxHost(second), new BlockPos(2, 0, 0),
                    new BlockPos(2, 0, 0), (String) null));
            fixture.controller.componentRuntime().replaceComponents(components);
            formForPattern(fixture.controller, true);
            Supplier<PatternStartReservation> reserve = () -> {
                if (pending) return fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(), 10L,
                        copies -> fixture.view(copies, stack(Items.IRON_INGOT, (int) copies)));
                var prepared = fixture.runtime.preparePatternStart(fixture.recipe, 10L,
                        fixture.view(10L, stack(Items.IRON_INGOT, 10)), PATTERN_PORT);
                assertThat(prepared).isNotNull();
                assertThat(fixture.runtime.reservePatternStart()).isTrue();
                return PatternStartReservation.reserved(fixture.recipe, "", fixture.runtime, prepared,
                        () -> fixture.runtime.releasePatternStart(prepared));
            };

            assertThatThrownBy(reserve::get).isInstanceOf(IllegalStateException.class)
                    .hasMessage("prefetch search finished");
            assertThat(beforeStart).hasValue(1);
            assertThat(fixture.runtime.pendingPatternRecipeId()).isNull();
            for (var capability : List.of(first, second)) {
                assertThat(capability.planned).hasValue(1);
                assertThat(capability.restored).hasValue(1);
                assertThat(capability.handler.availableForPrefetch()).isEqualTo(20L);
                assertThat(capability.handler.getBuffer()).isEqualTo(20L);
                assertThat(capability.handler.reserved()).isZero();
                assertThat(capability.nativeCommits).hasValue(0);
            }
            first.throwOnFinished = false;
            first.throwOnRestore = false;
            PatternStartReservation retried = reserve.get();
            assertThat(retried.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(retried.parallelism()).isEqualTo(10L);
            assertThat(beforeStart).hasValue(2);
            for (var capability : List.of(first, second)) {
                assertThat(capability.planned).hasValue(2);
                assertThat(capability.restored).hasValue(1);
                assertThat(capability.handler.availableForPrefetch()).isZero();
            }
            retried.close();
            retried.close();
            for (var capability : List.of(first, second)) {
                assertThat(capability.restored).hasValue(2);
                assertThat(capability.handler.availableForPrefetch()).isEqualTo(20L);
                assertThat(capability.handler.getBuffer()).isEqualTo(20L);
                assertThat(capability.handler.reserved()).isZero();
                assertThat(capability.nativeCommits).hasValue(0);
            }
            assertThat(fixture.runtime.ledger().state().paidAttempts()).isZero();
            assertThat(fixture.runtime.pendingPatternRecipeId()).isNull();
            assertThat(fixture.views).allSatisfy(view -> assertThat(view.amount(0)).isEqualTo(10L));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pendingStartCloseAndRollbackReleaseUnpaidSlot(boolean factoryLane) {
        PendingStartFixture fixture = new PendingStartFixture("pending_rollback", RecipeBehavior.defaults(),
                List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(1L)));
        FactoryRuntime factory = new FactoryRuntime();
        factory.ensureBaseLane(fixture.controller);
        Supplier<PatternStartReservation> reserve = () -> {
            if (!factoryLane) return fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(), 10L,
                    copies -> fixture.view(copies, stack(Items.IRON_INGOT, (int) copies)));
            var lane = factory.reservePendingPatternStart(fixture.recipe, 10L,
                    copies -> fixture.view(copies, stack(Items.IRON_INGOT, (int) copies)), PATTERN_PORT);
            return lane == null ? PatternStartReservation.unavailable() : reservation(fixture.recipe, factory, lane);
        };
        PatternStartReservation first = reserve.get();
        assertThat(first.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        assertThat(reserve.get().status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        var firstView = fixture.views.getLast();
        first.close();
        assertThat(first.rolledBack()).isTrue();
        assertThat(firstView.amount(0)).isEqualTo(3L);
        PatternStartReservation retried = reserve.get();
        assertThat(retried.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        var secondView = fixture.views.getLast();
        retried.rollback();
        assertThat(retried.rolledBack()).isTrue();
        assertThat(secondView.amount(0)).isEqualTo(3L);
        assertThat(fixture.energy.energyStorage().getAmountAsLong()).isEqualTo(3L);
        assertThat(reserve.get().commit()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"catalog", "linked", "structure"})
    void pendingStartRejectsStalePreparation(String change) {
        PendingStartFixture fixture = new PendingStartFixture("pending_stale", RecipeBehavior.defaults(),
                List.of(input(Items.IRON_INGOT, 1), new EnergyRequirement(1L)));
        PatternStartReservation reservation = fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(),
                10L, copies -> fixture.view(copies, stack(Items.IRON_INGOT, (int) copies)));
        assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        switch (change) {
            case "catalog" -> RecipeRegistry.clearForTesting();
            case "linked" -> fixture.controller.componentRuntime().replaceLinkedPortPositions(Set.of());
            case "structure" -> fixture.controller.setFormed(false);
        }
        assertThat(reservation.commit()).isFalse();
        assertThat(fixture.views.getLast().amount(0)).isEqualTo(3L);
        assertThat(fixture.runtime.active()).isFalse();
    }

    @Test
    void effectivePatternRecipeDoesNotPrepareOrRunBeforeStart() {
        AtomicInteger beforeStart = new AtomicInteger();
        PendingStartFixture fixture = new PendingStartFixture("pending_effective",
                RecipeBehavior.builder().beforeStart(context -> {
                    beforeStart.incrementAndGet();
                    context.setDuration(1);
                }).build(), List.of());
        fixture.controller.componentRuntime().setAllowedModifierIds(Set.of(ResourceLocation.parse("effective")));
        fixture.controller.componentRuntime().replaceModifiers(Map.of("effective", List.of(
                MachineModifier.numeric("parallelism", "machine", 9D, "add", false),
                MachineModifier.numeric("duration", "input", 0.2D, "multiply", false))));
        var effective = fixture.controller.effectivePatternRecipe(fixture.recipe);
        assertThat(effective).isNotNull();
        assertThat(effective.duration()).isEqualTo(4);
        assertThat(effective.parallelismLimit()).isEqualTo(10L);
        assertThat(effective.recipeThreadLimit()).isEqualTo(2);
        assertThat(beforeStart).hasValue(0);
        assertThat(fixture.runtime.pendingPatternRecipeId()).isNull();
        var reservation = fixture.controller.reservePendingPatternStart(PATTERN_PORT, List.of(), 1L,
                copies -> fixture.view(copies));
        assertThat(reservation.commit()).isTrue();
        assertThat(beforeStart).hasValue(1);
        assertThat(fixture.controller.effectivePatternRecipe(fixture.recipe)).isNotNull();
    }

    @Test
    void pendingCursorRestartsAfterCatalogChanges() {
        List<ResourceLocation> preparedRecipes = new ArrayList<>();
        PendingStartFixture fixture = new PendingStartFixture("pending_catalog_last",
                RecipeBehavior.builder().beforeStart(context -> {
                    preparedRecipes.add(context.recipeId());
                    context.cancel();
                }).build(), List.of());
        MachineRecipe first = MachineRecipe.fromCanonical(MMCR.id("pending_catalog_first"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), -100, 2, false, true, false, Set.of());
        RecipeRegistry.registerStatic(first);
        var cursor = new MachineControllerBlockEntity.PendingPatternCursor();
        AtomicInteger budget = new AtomicInteger(1);
        Supplier<PatternStartReservation> reserve = () -> fixture.controller.reservePendingPatternStart(PATTERN_PORT,
                List.of(), 10L, copies -> fixture.view(copies), () -> budget.getAndDecrement() > 0, cursor);
        assertThat(reserve.get().status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(preparedRecipes).containsExactly(first.id());

        RecipeRegistry.registerStatic(MachineRecipe.fromCanonical(MMCR.id("pending_catalog_added"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), -200, 2, false, true, false, Set.of()));
        MachineRecipe newFirst = fixture.controller.recipesForMachine().getFirst();
        budget.set(1);
        assertThat(reserve.get().status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(preparedRecipes).containsExactly(first.id(), newFirst.id());
    }

    @Test
    void nativeOwnershipIsAcceptedDuringUncertainPaymentAndAfterFailure() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("pending_uncertain_ownership");
            assertThat(PatternStartReservation.unavailable().ownershipAccepted()).isFalse();
            PatternStartReservation reservation = fixture.controller.reservePendingPatternStart(PATTERN_PORT,
                    List.of(), 1L, copies -> List.of(new ItemBusCapability(fixture.inputs, IOType.INPUT)));
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(reservation.ownershipAccepted()).isFalse();
            AtomicInteger uncertainCallbacks = new AtomicInteger();
            fixture.prefetchWrite.set(() -> {
                uncertainCallbacks.incrementAndGet();
                assertThat(fixture.runtime.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.UNCERTAIN);
                assertThat(fixture.runtime.ledger().state().paidAttempts()).isZero();
                assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                assertThat(reservation.ownershipAccepted()).isTrue();
                throw new IllegalStateException("native prefetch debited before failure");
            });

            assertThat(reservation.commit(() -> {
                assertThat(fixture.runtime.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
                assertThat(fixture.runtime.ledger().state().paidAttempts()).isZero();
                assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                assertThat(reservation.ownershipAccepted()).isTrue();
            })).isTrue();
            assertThat(uncertainCallbacks).hasValue(1);
            assertThat(fixture.runtime.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
            assertThat(fixture.runtime.ledger().state().paidAttempts()).isZero();
            assertThat(reservation.ownershipAccepted()).isTrue();
            assertThat(reservation.rolledBack()).isFalse();
            assertThat(fixture.inputs.amount(0)).isEqualTo(2L);
            assertThat(fixture.network.amount()).isEqualTo(96L);
            reservation.close();
            assertThat(reservation.ownershipAccepted()).isTrue();
            assertThat(reservation.commit()).isFalse();
            assertThat(fixture.networkCommits).hasValue(1);
        }
    }

    @Test
    void successful_linked_controller_admissions_rotate_without_reordering_the_provider_group() {
        MachineControllerBlockEntity first = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        MachineControllerBlockEntity second = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        formForPattern(first, true);
        formForPattern(second, true);
        MachineRecipe recipe = recipe("reservation_rotation", List.of());
        RecipeRegistry.registerStatic(recipe);
        AtomicInteger cursor = new AtomicInteger();

        PatternStartReservation firstStart = MachineControllerBlockEntity.reserveNextPatternStart(
                List.of(first, second), cursor, PATTERN_PORT, List.of(), List.of());
        assertThat(firstStart.commit()).isTrue();
        assertThat(cursor).hasValue(1);
        PatternStartReservation secondStart = MachineControllerBlockEntity.reserveNextPatternStart(
                List.of(first, second), cursor, PATTERN_PORT, List.of(), List.of());

        assertThat(firstStart.recipe()).isEqualTo(recipe);
        assertThat(secondStart.commit()).isTrue();
        assertThat(first.runtimeSnapshot().crafting().recipeId()).isEqualTo(recipe.id());
        assertThat(second.runtimeSnapshot().crafting().recipeId()).isEqualTo(recipe.id());
    }

    @Test
    void linked_controller_batch_reserves_every_controller_before_advancing_rotation() {
        MachineControllerBlockEntity first = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        MachineControllerBlockEntity second = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        formForPattern(first, true);
        formForPattern(second, true);
        MachineRecipe recipe = recipe("reservation_batch_rotation", List.of());
        RecipeRegistry.registerStatic(recipe);
        AtomicInteger cursor = new AtomicInteger();

        PatternStartBatchReservation batch = MachineControllerBlockEntity.reserveNextPatternStarts(
                List.of(first, second), cursor, PATTERN_PORT, List.of(), 2L, ignored -> List.of());

        assertThat(cursor).hasValue(0);
        assertThat(batch.parallelism()).isEqualTo(2L);
        assertThat(batch.commit()).isTrue();
        assertThat(cursor).hasValue(0);
        assertThat(first.runtimeSnapshot().crafting().recipeId()).isEqualTo(recipe.id());
        assertThat(second.runtimeSnapshot().crafting().recipeId()).isEqualTo(recipe.id());
    }

    @Test
    void linked_rotation_skips_an_unavailable_candidate_before_committing_the_next_controller() {
        MachineControllerBlockEntity unavailable = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        MachineControllerBlockEntity available = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        formForPattern(available, true);
        MachineRecipe recipe = recipe("reservation_skip_unavailable", List.of());
        RecipeRegistry.registerStatic(recipe);
        AtomicInteger cursor = new AtomicInteger();

        PatternStartReservation reservation = MachineControllerBlockEntity.reserveNextPatternStart(
                List.of(unavailable, available), cursor, PATTERN_PORT, List.of(), List.of());

        assertThat(reservation.commit()).isTrue();
        assertThat(available.runtimeSnapshot().crafting().recipeId()).isEqualTo(recipe.id());
        assertThat(cursor).hasValue(0);
    }

    @Test
    void output_matching_selects_only_the_compatible_recipe() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        formForPattern(controller, true);
        MachineRecipe incompatible = recipe("reservation_output_incompatible", List.of(output(Items.GOLD_NUGGET, 1)));
        MachineRecipe compatible = recipe("reservation_output_compatible", List.of(output(Items.IRON_NUGGET, 1)));
        RecipeRegistry.registerStatic(incompatible);
        RecipeRegistry.registerStatic(compatible);

        PatternStartReservation reservation = controller.reservePatternStart(PATTERN_PORT,
                List.of(new MachineOutput.ItemOutput(stack(Items.IRON_NUGGET, 1), 1F)), List.of());

        assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        assertThat(reservation.recipe()).isEqualTo(compatible);
        reservation.rollback();
    }

    @Test
    void output_matching_requires_components_and_fluid_identity_not_amount() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        formForPattern(controller, true);
        ItemStack componentOutput = stack(Items.IRON_NUGGET, 1);
        componentOutput.set(DataComponents.CUSTOM_NAME, Component.literal("recipe"));
        MachineRecipe exact = recipeWithOutputs("reservation_output_strict", List.of(
                new MachineOutput.ItemOutput(componentOutput, 1F),
                new MachineOutput.FluidOutput(new FluidStack(Fluids.WATER, 1_000), 1F)));
        RecipeRegistry.registerStatic(exact);

        assertThat(controller.reservePatternStart(PATTERN_PORT,
                List.of(new MachineOutput.ItemOutput(stack(Items.IRON_NUGGET, 2), 1F),
                        new MachineOutput.FluidOutput(new FluidStack(Fluids.WATER, 1_000), 1F)), List.of()).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(controller.reservePatternStart(PATTERN_PORT,
                List.of(new MachineOutput.ItemOutput(stack(Items.IRON_NUGGET, 1), 1F),
                        new MachineOutput.FluidOutput(new FluidStack(Fluids.WATER, 1_000), 1F)), List.of()).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(controller.reservePatternStart(PATTERN_PORT,
                List.of(new MachineOutput.ItemOutput(componentOutput, 1F),
                        new MachineOutput.FluidOutput(new FluidStack(Fluids.LAVA, 500), 1F)), List.of()).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        try (var reservation = controller.reservePatternStart(PATTERN_PORT,
                List.of(new MachineOutput.FluidOutput(new FluidStack(Fluids.WATER, 500), 1F)), List.of())) {
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        }
    }

    @Test
    void output_matching_accepts_a_probabilistic_recipe_output() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        formForPattern(controller, true);
        MachineRecipe recipe = recipeWithOutputs("reservation_output_probability", List.of(
                new MachineOutput.ItemOutput(stack(Items.GOLD_NUGGET, 1), 0.5F)));
        RecipeRegistry.registerStatic(recipe);

        PatternStartReservation reservation = controller.reservePatternStart(PATTERN_PORT,
                List.of(new MachineOutput.ItemOutput(stack(Items.GOLD_NUGGET, 1), 1F)), List.of());

        assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        reservation.rollback();
    }

    @Test
    void output_matching_uses_the_runtime_modifier_context() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        formForPattern(controller, true);
        controller.componentRuntime().setAllowedModifierIds(Set.of(ResourceLocation.parse("runtime")));
        controller.componentRuntime().replaceModifiers(Map.of("runtime", List.of(
                MachineModifier.numeric("output", "output", 2D, "multiply", false))));
        MachineRecipe recipe = recipeWithOutputs("reservation_output_context",
                List.of(new MachineOutput.ItemOutput(stack(Items.IRON_NUGGET, 1), 1F)));
        RecipeRegistry.registerStatic(recipe);

        PatternStartReservation reservation = controller.reservePatternStart(PATTERN_PORT,
                List.of(new MachineOutput.ItemOutput(stack(Items.IRON_NUGGET, 2), 1F)), List.of());

        assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        reservation.rollback();
    }

    @Test
    void redstone_paused_controller_rejects_admission() {
        MachineControllerBlockEntity controller = factoryController();
        RecipeRegistry.registerStatic(RecipeTestSupport.create(MMCR.id("reservation_redstone_paused"),
                controller.currentRecipePoolId(), 20, List.of(), List.of()));
        try (var unpowered = controller.reservePatternStart(PATTERN_PORT, List.of(), List.of())) {
            assertThat(unpowered.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        }
        controller.getLevel().setBlock(controller.getBlockPos().below(), Blocks.REDSTONE_TORCH.defaultBlockState(), 3);
        controller.refreshDirectSignal();

        assertThat(controller.isRedstonePaused()).isTrue();
        assertThat(controller.reservePatternStart(PATTERN_PORT, List.of(), List.of()).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
    }

    @Test
    void ordinary_start_cannot_preempt_a_live_reservation() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var port = RuntimeTestFixtures.itemInput(PATTERN_PORT);
            var controller = timedController("reservation_ordinary_host", RecipeBehavior.defaults(), 1, port);
            var recipe = RecipeTestSupport.create(MMCR.id("reservation_ordinary_preemption"), controller.currentRecipePoolId(),
                    20, List.of(input(Items.IRON_INGOT, 1)), List.of());
            RecipeRegistry.registerStatic(recipe);
            setItem(port.itemHandler(), 0, stack(Items.IRON_INGOT, 1));
            try (var held = controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), List.of(), 1L, List.of())) {
                assertThat(held.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                var receipts = new ArrayList<Boolean>();
                controller.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(controller, recipe), receipts::add);
                assertThat(receipts).containsExactly(false);
                assertThat(port.itemHandler().amount(0)).isOne();
                assertThat(held.commit()).isTrue();
                assertThat(port.itemHandler().amount(0)).isZero();
                assertThat(RuntimeTestFixtures.craftingRuntime(controller).requiresPatternRequest()).isTrue();
            }
        }
    }

    @Test
    void request_and_linked_input_ports_are_planned_and_committed_together() {
        ItemInputBusBlockEntity ordinaryInput = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), ordinaryInput);
        formForPattern(controller, true);
        setItem(ordinaryInput.itemHandler(), 0, stack(Items.IRON_INGOT, 1));
        LongItemStorage requestStorage = new LongItemStorage(1, 64, null);
        requestStorage.setContents(0, stack(Items.IRON_INGOT, 1), 1);
        MachineCapability request = new ItemBusCapability(requestStorage, IOType.INPUT);
        MachineRecipe recipe = recipe("reservation_atomic_inputs", List.of(input(Items.IRON_INGOT, 2)));
        RecipeRegistry.registerStatic(recipe);

        PatternStartReservation reservation = controller.reservePatternStart(PATTERN_PORT, List.of(), List.of(request));

        assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        assertThat(reservation.commit()).isTrue();
        assertThat(ordinaryInput.itemHandler().amount(0)).isZero();
        assertThat(requestStorage.amount(0)).isZero();
    }

    @Test
    void failed_request_plan_leaves_both_resources_and_the_normal_slot_available() {
        ItemInputBusBlockEntity ordinaryInput = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), ordinaryInput);
        formForPattern(controller, true);
        setItem(ordinaryInput.itemHandler(), 0, stack(Items.IRON_INGOT, 1));
        LongItemStorage requestStorage = new LongItemStorage(1, 64, null);
        requestStorage.setContents(0, stack(Items.IRON_INGOT, 1), 1);
        MachineCapability request = new ItemBusCapability(requestStorage, IOType.INPUT);
        RecipeRegistry.registerStatic(recipe("reservation_insufficient_request", List.of(input(Items.IRON_INGOT, 3))));

        assertThat(controller.reservePatternStart(PATTERN_PORT, List.of(), List.of(request)).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        assertThat(ordinaryInput.itemHandler().amount(0)).isEqualTo(1L);
        assertThat(requestStorage.amount(0)).isEqualTo(1L);

        MachineRecipe viable = recipe("reservation_request_retry", List.of(input(Items.IRON_INGOT, 2)));
        RecipeRegistry.registerStatic(viable);
        PatternStartReservation retried = controller.reservePatternStart(PATTERN_PORT, List.of(), List.of(request));
        assertThat(retried.recipe()).isEqualTo(viable);
        retried.rollback();
    }

    @Test
    void factory_reserves_a_concrete_idle_lane_until_commit_or_rollback() {
        MachineControllerBlockEntity controller = factoryController();
        formForPattern(controller, true);
        assertThat(controller.hasFactoryController()).isTrue();
        assertThat(controller.runtimeSnapshot().linkedPortPositions()).contains(PATTERN_PORT);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("reservation_factory"), MMCR.id("reservation_factory"),
                20, List.of(), List.of());
        RecipeRegistry.registerStatic(recipe);

        PatternStartReservation first = controller.reservePatternStart(PATTERN_PORT, List.of(), List.of());
        assertThat(first.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        assertThat(first.laneId()).isEqualTo("base");
        assertThat(controller.reservePatternStart(PATTERN_PORT, List.of(), List.of()).status())
                .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);

        first.rollback();
        PatternStartReservation retried = controller.reservePatternStart(PATTERN_PORT, List.of(), List.of());
        assertThat(retried.commit()).isTrue();
        assertThat(retried.laneId()).isEqualTo("base");
    }

    @Test
    void a_factory_batch_admits_one_same_id_prefix_and_leaves_its_remainder_to_the_caller() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var controller = factoryController();
            setDispersers(controller, 1);
            var recipe = registerFactoryIronRecipe(controller, "reservation_factory_batch");
            var escrow = ironEscrow(2);
            var input = new ItemBusCapability(escrow, IOType.INPUT);
            assertThat(controller.effectiveFactoryThreadLimit()).isEqualTo(2);
            try (var batch = controller.reservePatternStarts(PATTERN_PORT, List.of(), 2L, copies -> List.of(input))) {
                assertThat(batch.reservations()).extracting(PatternStartReservation::laneId).containsExactly("base");
                assertThat(batch.parallelism()).isOne();
                assertThat(controller.recipeRuntime().freeSlots()).isOne();
                assertThat(controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), List.of(), 1L, List.of(input)).status())
                        .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
                assertThat(escrow.amount(0)).isEqualTo(2);
                assertThat(batch.commit()).isTrue();
                assertThat(batch.commit()).isFalse();
                assertThat(escrow.amount(0)).isOne();
                assertThat(controller.runtimeSnapshot().factory().activeLaneCount()).isOne();
            }
        }
    }

    @Test
    void batch_commit_starts_every_distinct_reserved_recipe_and_pays_each_escrow_once() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var controller = factoryController();
            setDispersers(controller, 1);
            var a = registerFactoryIronRecipe(controller, "reservation_batch_a");
            var b = registerFactoryIronRecipe(controller, "reservation_batch_b");
            var first = ironEscrow(2);
            var second = ironEscrow(2);
            try (var head = exactCopy(controller, a, first); var tail = exactCopy(controller, b, second);
                 var batch = PatternStartBatchReservation.reserved(List.of(head, tail))) {
                assertThat(head.laneId()).isNotEqualTo(tail.laneId());
                assertThat(controller.recipeRuntime().freeSlots()).isZero();
                assertThat(first.amount(0)).isEqualTo(2);
                assertThat(second.amount(0)).isEqualTo(2);
                assertThat(batch.commit()).isTrue();
                assertThat(batch.commit()).isFalse();
                assertThat(first.amount(0)).isOne();
                assertThat(second.amount(0)).isOne();
                assertThat(controller.factoryThreadSnapshots()).filteredOn(FactoryRuntime.ThreadSnapshot::active)
                        .extracting(FactoryRuntime.ThreadSnapshot::recipeId).containsExactlyInAnyOrder(a.id().toString(), b.id().toString());
            }
        }
    }

    @Test
    void factory_scheduler_cannot_preempt_a_live_reservation() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var controller = factoryController();
            var level = (ServerLevel) controller.getLevel();
            var source = (ItemInputBusBlockEntity) level.getBlockEntity(PATTERN_PORT);
            setItem(source.itemHandler(), 0, stack(Items.IRON_INGOT, 1));
            var recipe = RecipeTestSupport.create(MMCR.id("reservation_factory_preemption"), controller.currentRecipePoolId(),
                    20, List.of(input(Items.IRON_INGOT, 1)), List.of());
            RecipeRegistry.registerStatic(recipe);
            try (var reservation = controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), List.of(), 1L, List.of())) {
                assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                long collections = controller.recipeRuntime().collectionsForTesting();
                RuntimeTestFixtures.runLevelTick(level);
                assertThat(controller.recipeRuntime().collectionsForTesting()).isEqualTo(collections);
                assertThat(source.itemHandler().amount(0)).isOne();
                assertThat(reservation.commit()).isTrue();
                assertThat(source.itemHandler().amount(0)).isZero();
            }
        }
    }

    @Test
    void cancelling_factory_async_state_releases_pattern_reservations_and_prevents_commit() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        FactoryRuntime factory = new FactoryRuntime();
        factory.ensureBaseLane(controller);
        MachineRecipe recipe = recipe("reservation_factory_lifecycle_cancel", List.of());
        FactoryRuntime.PatternLane lane = factory.reservePatternStart(recipe, 1L, List.of());
        assertThat(lane).isNotNull();
        PatternStartReservation reservation = reservation(recipe, factory, lane);

        factory.cancelAsyncState();

        assertThat(reservation.commit()).isFalse();
        assertThat(factory.reservePatternStart(recipe, 1L, List.of())).isNotNull();
    }

    @Test
    void removing_a_disperser_releases_only_the_tail_reservation_before_it_can_take_payment() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var controller = factoryController();
            setDispersers(controller, 1);
            var a = registerFactoryIronRecipe(controller, "reservation_shrink_head");
            var b = registerFactoryIronRecipe(controller, "reservation_shrink_tail");
            var headEscrow = ironEscrow(1);
            var tailEscrow = ironEscrow(1);
            try (var head = exactCopy(controller, a, headEscrow); var tail = exactCopy(controller, b, tailEscrow)) {
                assertThat(head.laneId()).isEqualTo("base");
                assertThat(tail.laneId()).isNotEqualTo(head.laneId());
                setDispersers(controller, 0);
                assertThat(controller.effectiveFactoryThreadLimit()).isOne();
                assertThat(tail.commit()).isFalse();
                assertThat(tailEscrow.amount(0)).isOne();
                assertThat(head.commit()).isTrue();
                assertThat(headEscrow.amount(0)).isZero();
                assertThat(controller.factoryThreadSnapshots()).filteredOn(FactoryRuntime.ThreadSnapshot::active)
                        .extracting(FactoryRuntime.ThreadSnapshot::recipeId).containsExactly(a.id().toString());
            }
        }
    }

    @Test
    void caller_owned_notification_throw_reports_payment_and_keeps_the_real_allocation() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("pattern_paid_throw");
            PatternStartReservation reservation = fixture.reserve();
            RecipeCommitLedger payment = fixture.runtime.ledger();
            fixture.notification.set(() -> { throw new IllegalStateException("root notification"); });

            assertThat(reservation.commit()).isTrue();
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.COMMITTED);
            assertThat(reservation.rolledBack()).isFalse();
            assertThat(fixture.afterCommit).hasValue(0);
            fixture.assertPausedPayment(payment);
            assertThat(reservation.commit()).isFalse();
            reservation.close();
            fixture.assertPausedPayment(payment);
            fixture.runtime.invalidate();
            assertThat(fixture.buffer.reserved()).isZero();
            assertThat(fixture.buffer.idleExcess()).isEqualTo(4L);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void caller_owned_cancelled_payment_is_terminal_without_activation_or_after_commit(boolean notifyThrow) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("pattern_paid_cancel");
            PatternStartReservation reservation = fixture.reserve();
            RecipeCommitLedger payment = fixture.runtime.ledger();
            fixture.notification.set(() -> {
                fixture.runtime.invalidate();
                if (notifyThrow) throw new IllegalStateException("cancelled root notification");
            });

            assertThat(reservation.commit()).isTrue();
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.COMMITTED);
            assertThat(reservation.rolledBack()).isFalse();
            assertThat(payment.state().paidAttempts()).isZero();
            assertThat(fixture.runtime.active()).isFalse();
            assertThat(fixture.afterCommit).hasValue(0);
            reservation.close();
            assertThat(reservation.commit()).isFalse();
            fixture.assertCancelledPayment();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void old_paid_continuation_does_not_release_a_reentrant_new_pending_pattern(boolean notifyThrow) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("pattern_paid_reentrant");
            PatternStartReservation old = fixture.reserve();
            AtomicReference<PatternStartReservation> replacement = new AtomicReference<>();
            AtomicReference<RecipeCommitLedger> replacementPayment = new AtomicReference<>();
            fixture.notification.set(() -> {
                fixture.runtime.invalidate();
                replacement.set(fixture.reserve());
                replacementPayment.set(fixture.runtime.ledger());
                if (notifyThrow) throw new IllegalStateException("old root notification");
            });

            assertThat(old.commit()).isTrue();
            old.close();
            fixture.assertPendingReplacement(replacement.get(), replacementPayment.get());
            assertThat(fixture.afterCommit).hasValue(0);
            assertThat(replacement.get().commit()).isTrue();
            fixture.assertReplacementPaid();
        }
    }

    @Test
    void ownership_write_failure_keeps_native_payment_and_does_not_invite_provider_replay() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("pattern_unpaid_failure");
            PatternStartReservation reservation = fixture.reserve();
            RecipeCommitLedger payment = fixture.runtime.ledger();

            assertThat(reservation.commit(() -> { throw new IllegalStateException("native holder settlement"); }))
                    .isTrue();
            assertThat(reservation.rolledBack()).isFalse();
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.COMMITTED);
            fixture.assertPausedPayment(payment, 1L);
            assertThat(fixture.afterCommit).hasValue(0);
            assertThat(reservation.commit()).isFalse();
        }
    }

    static Stream<Arguments> finalPatternWriteChanges() {
        return Stream.of(false, true).flatMap(direct -> Stream.of("full", "local", "lifecycle", "ledger")
                .map(change -> Arguments.of(direct, change)));
    }

    @ParameterizedTest
    @MethodSource("finalPatternWriteChanges")
    void native_ownership_write_after_payment_never_rolls_back_joint_inputs(boolean direct, String change) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("pattern_final_write", true);
            RecipeCommitLedger payment;
            if (direct) {
                var prepared = fixture.runtime.preparePatternStart(fixture.recipe, 1L,
                        List.of(new ItemBusCapability(fixture.inputs, IOType.INPUT)), PATTERN_PORT);
                assertThat(prepared).isNotNull();
                assertThat(fixture.runtime.reservePatternStart()).isTrue();
                payment = fixture.runtime.ledger();
                assertThat(fixture.runtime.commitPatternStart(prepared, () -> {
                    fixture.assertProvisionalJointPayment(payment);
                    fixture.changeUnpaidFence(change);
                })).isTrue();
            } else {
                PatternStartReservation reservation = fixture.reserve();
                payment = fixture.runtime.ledger();
                assertThat(reservation.commit(() -> {
                    fixture.assertProvisionalJointPayment(payment);
                    fixture.changeUnpaidFence(change);
                })).isTrue();
                assertThat(reservation.rolledBack()).isFalse();
                assertThat(reservation.commit()).isFalse();
            }
            assertThat(payment.state().paidAttempts()).isEqualTo(1L);
            assertThat(fixture.inputs.amount(0)).isZero();
            assertThat(fixture.physicalInput.itemHandler().amount(0)).isZero();
            assertThat(fixture.network.amount()).isEqualTo(96L);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void root_notification_isolation_change_keeps_paid_joint_scope(boolean direct) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("pattern_final_paid_scope", true);
            fixture.notification.set(() -> fixture.controller.setFullyInputIsolated(true));
            if (direct) {
                var prepared = fixture.runtime.preparePatternStart(fixture.recipe, 1L,
                        List.of(new ItemBusCapability(fixture.inputs, IOType.INPUT)), PATTERN_PORT);
                assertThat(prepared).isNotNull();
                assertThat(fixture.runtime.reservePatternStart()).isTrue();
                assertThat(fixture.runtime.commitPatternStart(prepared)).isTrue();
            } else {
                assertThat(fixture.reserve().commit()).isTrue();
                assertThat(fixture.afterCommit).hasValue(1);
            }
            assertThat(fixture.controller.isFullyInputIsolated()).isTrue();
            assertThat(fixture.runtime.active()).isTrue();
            assertThat(fixture.runtime.activeInputScope()).isEqualTo(new InputScope(InputScope.Kind.ORDINARY,
                    List.of(fixture.physicalInput.getBlockPos(), PATTERN_PORT)));
            assertThat(fixture.runtime.ledger().state().paidAttempts()).isEqualTo(1L);
            assertThat(fixture.inputs.amount(0)).isZero();
            assertThat(fixture.physicalInput.itemHandler().amount(0)).isZero();
            assertThat(fixture.network.amount()).isEqualTo(96L);
            assertThat(fixture.buffer.amount()).isEqualTo(4L);
            assertThat(fixture.buffer.reserved()).isEqualTo(4L);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void factory_old_paid_release_keeps_reentrant_lane_reservation_accounting(boolean notifyThrow) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("factory_pattern_reentrant");
            FactoryRuntime factory = new FactoryRuntime();
            factory.ensureBaseLane(fixture.controller);
            List<MachineCapability> capabilities = List.of(new ItemBusCapability(fixture.inputs, IOType.INPUT));
            FactoryRuntime.PatternLane oldLane = factory.reservePatternStart(fixture.recipe, 1L, capabilities, PATTERN_PORT);
            assertThat(oldLane).isNotNull();
            PatternStartReservation old = reservation(fixture.recipe, factory, oldLane)
                    .afterCommit(fixture.afterCommit::incrementAndGet);
            AtomicReference<FactoryRuntime.PatternLane> newLane = new AtomicReference<>();
            AtomicReference<PatternStartReservation> replacement = new AtomicReference<>();
            AtomicReference<RecipeCommitLedger> payment = new AtomicReference<>();
            fixture.notification.set(() -> {
                factory.cancelAsyncState();
                newLane.set(factory.reservePatternStart(fixture.recipe, 1L, capabilities, PATTERN_PORT));
                assertThat(newLane.get()).isNotNull();
                replacement.set(reservation(fixture.recipe, factory, newLane.get())
                        .afterCommit(fixture.afterCommit::incrementAndGet));
                payment.set(newLane.get().runtime().ledger());
                if (notifyThrow) throw new IllegalStateException("factory old root notification");
            });

            assertThat(old.commit()).isTrue();
            old.close();
            assertThat(oldLane.runtime()).isSameAs(newLane.get().runtime());
            assertThat(newLane.get().runtime().pendingPatternRecipeId()).isEqualTo(fixture.recipe.id());
            assertThat(newLane.get().runtime().ledger()).isSameAs(payment.get());
            assertThat(payment.get().state().paidAttempts()).isZero();
            assertThat(payment.get().state().phase()).isEqualTo(RecipeCommitLedger.Phase.READY);
            assertThat(factory.reservePatternStart(fixture.recipe, 1L, capabilities, PATTERN_PORT)).isNull();
            assertThat(fixture.afterCommit).hasValue(0);
            fixture.assertCancelledPayment();
            assertThat(replacement.get().commit()).isTrue();
            assertThat(newLane.get().runtime().active()).isTrue();
            assertThat(fixture.inputs.amount(0)).isZero();
            assertThat(fixture.network.amount()).isEqualTo(92L);
            assertThat(fixture.buffer.reserved()).isEqualTo(4L);
            // Only the old payment notification throws; the replacement successfully activates.
            assertThat(fixture.afterCommit).hasValue(1);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void same_reservation_nested_commit_is_rejected_through_writes_and_root_notification(boolean notifyThrow) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            PaidPatternFixture fixture = new PaidPatternFixture("pattern_attempt_guard");
            PatternStartReservation reservation = fixture.reserve();
            AtomicInteger nestedWrites = new AtomicInteger();
            AtomicInteger notifications = new AtomicInteger();
            Runnable nestedCommit = () -> assertThat(reservation.commit(() -> nestedWrites.incrementAndGet()))
                    .isFalse();
            fixture.notification.set(() -> {
                notifications.incrementAndGet();
                nestedCommit.run();
                if (notifyThrow) throw new IllegalStateException("guarded root notification");
            });

            AtomicInteger ownershipWrites = new AtomicInteger();
            assertThat(reservation.commit(() -> {
                ownershipWrites.incrementAndGet();
                nestedCommit.run();
            })).isTrue();
            assertThat(ownershipWrites).hasValue(1);
            assertThat(notifications).hasValue(1);
            assertThat(nestedWrites).hasValue(0);
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.COMMITTED);
            assertThat(reservation.rolledBack()).isFalse();
            if (notifyThrow) fixture.assertPausedPayment(fixture.runtime.ledger());
            else fixture.assertSinglePayment();
            reservation.close();
            assertThat(reservation.commit()).isFalse();
            assertThat(fixture.networkCommits).hasValue(1);
            assertThat(ownershipWrites).hasValue(1);
            assertThat(fixture.afterCommit).hasValue(notifyThrow ? 0 : 1);

            fixture.runtime.invalidate();
            assertThat(fixture.reserve().commit()).isTrue();
            assertThat(fixture.runtime.ledger().state().paidAttempts()).isEqualTo(1L);
            assertThat(fixture.inputs.amount(0)).isZero();
            assertThat(fixture.network.amount()).isEqualTo(92L);
            assertThat(fixture.networkCommits).hasValue(2);
            assertThat(fixture.buffer.reserved()).isEqualTo(4L);
            assertThat(fixture.afterCommit).hasValue(notifyThrow ? 1 : 2);
        }
    }

    /** Real Point candidate reservations with failures injected only at lifecycle notifications.
     * @author howxu <dev@howxu.cn>
     */
    private static final class SearchFinishedFluxCapability implements MachineCapability, RecipeEnergyPrefetchFacet {
        private final FluxNetworkPointHandler handler = new FluxNetworkPointHandler(() -> true, () -> 1L, () -> { });
        private final FluxNetworkInputCapability delegate;
        private final AtomicInteger planned = new AtomicInteger();
        private final AtomicInteger restored = new AtomicInteger();
        private final AtomicInteger nativeCommits = new AtomicInteger();
        private boolean throwOnFinished;
        private boolean throwOnRestore;

        private SearchFinishedFluxCapability(String key, long energy) {
            handler.setLimit(1000L);
            handler.requestWarmup(energy);
            handler.onCycleStart();
            handler.addToBuffer(energy);
            handler.clearDemand();
            delegate = new FluxNetworkInputCapability(handler, () -> key);
        }

        @Override public CapabilityType type() { return delegate.type(); }
        @Override public CapabilityDirections directions() { return delegate.directions(); }
        @Override public CapabilityView view() { return delegate.view(); }
        @Override public CapabilityOperation prepare(CapabilityRequest request) { return delegate.prepare(request); }
        @Override public <F extends CapabilityFacet> Optional<F> facet(Class<F> type) {
            return type == RecipeEnergyPrefetchFacet.class ? Optional.of(type.cast(this)) : delegate.facet(type);
        }
        @Override public String reservationKey() { return delegate.reservationKey(); }
        @Override public Optional<PrefetchPlan> planPrefetch(long requested) {
            return delegate.planPrefetch(requested).map(plan -> {
                planned.incrementAndGet();
                return new PrefetchPlan(plan.amount(), (NativeCapabilityOperation) () -> {
                    nativeCommits.incrementAndGet();
                    return plan.operation().commit();
                }, plan.committedAmount());
            });
        }
        @Override public void restoreReservation(long amount) {
            restored.incrementAndGet();
            delegate.restoreReservation(amount);
            if (throwOnRestore) throw new IllegalStateException("prefetch restore notification");
        }
        @Override public long releaseReservation(long amount) { return delegate.releaseReservation(amount); }
        @Override public void onRecipeSearchStarted(Object owner) { delegate.onRecipeSearchStarted(owner); }
        @Override public void onRecipeSearchCandidate(Object owner, boolean eligible) {
            delegate.onRecipeSearchCandidate(owner, eligible);
        }
        @Override public void onRecipeSearchFinished(Object owner, boolean found, boolean patternRequest) {
            delegate.onRecipeSearchFinished(owner, found, patternRequest);
            if (throwOnFinished) {
                assertThat(found).isTrue();
                assertThat(planned).hasValue(1);
                assertThat(handler.availableForPrefetch()).isZero();
                throw new IllegalStateException("prefetch search finished");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(floats = {0F, 0.5F, 1F})
    void probabilisticOutputPromisesAcceptUnchangedProbabilitiesButRejectCallbackChanges(float chance) {
        List<MachineOutput> expected = List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_INGOT, 3), chance),
                new MachineOutput.FluidOutput(new FluidStack(Fluids.LAVA, 100), chance));
        List<MachineOutput> same = List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_INGOT, 3), chance),
                new MachineOutput.FluidOutput(new FluidStack(Fluids.LAVA, 100), chance));
        assertThat(CraftingRuntime.samePromisedOutputs(expected, same, 4L)).isTrue();
        for (int index = 0; index < expected.size(); index++) {
            var changed = new ArrayList<>(same);
            changed.set(index, same.get(index).withChance(chance == 1F ? 0.5F : 1F));
            assertThat(CraftingRuntime.samePromisedOutputs(expected, changed, 4L)).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"key", "amount", "components", "chance"})
    void beforeStartChangesPromisedOutputsRejectsWithoutPayment(String change) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            AtomicInteger hooks = new AtomicInteger();
            var behavior = RecipeBehavior.builder().beforeStart(context -> {
                hooks.incrementAndGet();
                ItemStack output = new ItemStack(change.equals("key") ? Items.DIAMOND : Items.GOLD_INGOT,
                        change.equals("amount") ? 2 : 1);
                if (change.equals("components")) output.set(DataComponents.CUSTOM_NAME, Component.literal("changed"));
                context.setOutputs(List.of(new MachineOutput.ItemOutput(output, change.equals("chance") ? 0.5F : 1F)));
            }).build();
            var fixture = new PendingStartFixture("exact_changed_promise_" + change, behavior,
                    List.of(input(Items.IRON_INGOT, 1)), 256L);
            var materials = new LongItemStorage(1, 1024L, () -> { });
            materials.setContents(0, stack(Items.IRON_INGOT, 1), 256L);
            var recipe = MachineRecipe.fromCanonical(MMCR.id("exact_promise_" + change), MMCR.id("test_cube"), 20,
                    List.of(input(Items.IRON_INGOT, 1),
                            new ItemRequirement(RecipeModifier.IOType.OUTPUT, null, 0, new ItemStack(Items.GOLD_INGOT))),
                    List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_INGOT), 1F)),
                    List.of(), 0, 1, false, true, false, Set.of());
            RecipeRegistry.registerStatic(recipe);
            assertThat(fixture.controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), recipe.runtimeMachineOutputs(),
                    256L, List.of(new ItemBusCapability(materials, IOType.INPUT))).status())
                    .isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
            assertThat(hooks).hasValue(1);
            assertThat(materials.amount(0)).isEqualTo(256L);
            assertThat(fixture.runtime.pendingPatternRecipeId()).isNull();
            assertThat(fixture.runtime.ledger().state().paidAttempts()).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"level", "stage", "callback_level", "callback_stage", "cancel"})
    void batchDeliveryCannotBypassStaticConditionsOrCallbackCancellation(String condition) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            MachineRequirement guard = condition.endsWith("level")
                    ? new LevelRequirement(MMCR.id("missing_coil"), MMCR.id("missing_level"))
                    : new StageRequirement(2);
            var requirements = new ArrayList<MachineRequirement>(List.of(input(Items.IRON_INGOT, 1)));
            if (!condition.startsWith("callback_") && !condition.equals("cancel")) requirements.add(guard);
            var behavior = RecipeBehavior.builder().beforeStart(context -> {
                if (condition.startsWith("callback_")) {
                    var modified = new ArrayList<>(context.requirements());
                    modified.add(guard);
                    context.setRequirements(modified);
                }
                if (condition.equals("cancel")) context.cancel();
            }).build();
            var fixture = new PendingStartFixture("guarded_batch_" + condition, behavior, requirements, 4L);
            var materials = new LongItemStorage(1, 64L, () -> { });
            setItem(materials, 0, stack(Items.IRON_INGOT, 4));
            var reservation = fixture.controller.reserveExactPatternStart(PATTERN_PORT, fixture.recipe.id(), List.of(),
                    4L, List.of(new ItemBusCapability(materials, IOType.INPUT)));
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
            assertThat(materials.getStackInSlot(0).getCount()).isEqualTo(4);
            assertThat(fixture.runtime.pendingPatternRecipeId()).isNull();
            assertThat(fixture.runtime.active()).isFalse();
        }
    }

    @Test
    void batchUsesActualBeforeStartInputDemandWithoutAcceptingAPrefix() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var fixture = new PendingStartFixture("batch_changed_input", RecipeBehavior.builder().beforeStart(context ->
                    context.replaceExactItemInputCount(Items.IRON_INGOT, 1, 2)).build(),
                    List.of(input(Items.IRON_INGOT, 1), new StageRequirement(1)), 4L);
            var materials = new LongItemStorage(1, 64L, () -> { });
            setItem(materials, 0, stack(Items.IRON_INGOT, 4));
            List<MachineCapability> capabilities = List.of(new ItemBusCapability(materials, IOType.INPUT));
            assertThat(fixture.controller.reserveExactPatternStart(PATTERN_PORT, fixture.recipe.id(), List.of(),
                    4L, capabilities).status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
            assertThat(materials.getStackInSlot(0).getCount()).isEqualTo(4);
            setItem(materials, 0, stack(Items.IRON_INGOT, 8));
            try (var reservation = fixture.controller.reserveExactPatternStart(PATTERN_PORT, fixture.recipe.id(), List.of(),
                    4L, capabilities)) {
                assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                assertThat(reservation.parallelism()).isEqualTo(4L);
                assertThat(reservation.commit()).isTrue();
            }
            assertThat(materials.getStackInSlot(0).isEmpty()).isTrue();
            assertThat(fixture.runtime.parallelism()).isEqualTo(4L);
        }
    }

    @Test
    void smartConditionRejectsBulkDeliveryUntilItsActualValueMatches() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var fixture = new PendingStartFixture("batch_smart_condition", RecipeBehavior.defaults(), List.of(
                    input(Items.IRON_INGOT, 1), SmartInterfaceRequirement.input("temperature", 10F, 20F)), 4L);
            var values = new FloatValueStorage();
            values.set("temperature", 5F);
            var smart = new PatternFluxHost(RuntimeTestFixtures.itemInput(new BlockPos(5, 0, 0)),
                    new SmartInterfaceCapability(values, IOType.INPUT));
            smart.setLevel(fixture.controller.getLevel());
            var components = new ArrayList<>(fixture.controller.componentRuntime().components());
            components.add(new ProcessingComponent(null, smart, smart.getBlockPos(), smart.getBlockPos(), List.of()));
            fixture.controller.componentRuntime().replaceComponents(components);
            RuntimeTestFixtures.republish(fixture.controller);
            var materials = new LongItemStorage(1, 64L, () -> { });
            setItem(materials, 0, stack(Items.IRON_INGOT, 4));
            List<MachineCapability> capabilities = List.of(new ItemBusCapability(materials, IOType.INPUT));
            assertThat(fixture.controller.reserveExactPatternStart(PATTERN_PORT, fixture.recipe.id(), List.of(),
                    4L, capabilities).status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
            assertThat(materials.getStackInSlot(0).getCount()).isEqualTo(4);
            values.set("temperature", 15F);
            try (var reservation = fixture.controller.reserveExactPatternStart(PATTERN_PORT, fixture.recipe.id(), List.of(),
                    4L, capabilities)) {
                assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                assertThat(reservation.parallelism()).isEqualTo(4L);
                assertThat(reservation.commit()).isTrue();
            }
            assertThat(materials.getStackInSlot(0).isEmpty()).isTrue();
            assertThat(values.value("temperature")).contains(15F);
        }
    }

    @ParameterizedTest
    @CsvSource({"0,false,false", "1,false,false", "1,true,false", "2,false,false", "4,false,false", "4,true,false", "4,false,true", "4,true,true"})
    void requestSuppliedRetainedRecipeQuantitySkipsContinuousChecksAfterReload(int requestCatalysts,
                                                                              boolean saveDuringCommit, boolean overlaps) throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var catalystItem = overlaps ? Items.IRON_INGOT : Items.DIAMOND;
            var catalyst = new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(catalystItem), 1,
                    ItemStack.EMPTY, 1F, List.of(), DataComponentPredicateSet.EMPTY, 0F);
            var physical = RuntimeTestFixtures.itemInput(new BlockPos(5, 0, 0));
            var host = RuntimeTestFixtures.itemInput(PATTERN_PORT);
            var output = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
            var controller = timedController("retained_request_host", RecipeBehavior.defaults(), 4, host, physical, output);
            var runtime = RuntimeTestFixtures.craftingRuntime(controller);
            var level = (ServerLevel) controller.getLevel();
            var promised = new MachineOutput.ItemOutput(stack(Items.GOLD_NUGGET, 1), 1F);
            var recipe = RecipeTestSupport.create(MMCR.id("exact_retained_request"), controller.currentRecipePoolId(), 3,
                    List.of(input(Items.IRON_INGOT, overlaps ? 2 : 1), catalyst, output(Items.GOLD_NUGGET, 1)), List.of(promised), List.of(), 0, 1,
                    false, true, List.of(), false, Set.of());
            RecipeRegistry.registerStatic(recipe);
            setItem(physical.itemHandler(), 0, stack(catalystItem, 4));
            var request = new LongItemStorage(2, 64L, () -> { });
            request.setContents(0, stack(Items.IRON_INGOT, 1), 4L);
            request.setContents(1, stack(Items.DIAMOND, 1), overlaps ? 0 : requestCatalysts);
            var saved = new CompoundTag();
            try (var reservation = controller.reserveExactPatternStart(PATTERN_PORT, recipe.id(), List.of(promised),
                    4L, List.of(new ItemBusCapability(request, IOType.INPUT)))) {
                assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
                assertThat(reservation.commit(() -> {
                    if (saveDuringCommit) runtime.save(saved, level.registryAccess());
                })).isTrue();
            }
            assertThat(request.amount(0)).isZero();
            assertThat(request.amount(1)).isEqualTo(overlaps ? 0 : requestCatalysts);
            assertThat(physical.itemHandler().amount(0)).isEqualTo(overlaps ? 0L : 4L);
            if (!saveDuringCommit) runtime.save(saved, level.registryAccess());
            // AE owns the unconsumed request again; it is not a persistent physical input source.
            request.setContents(1, stack(Items.DIAMOND, 1), 0L);
            if (!overlaps) assertThat(physical.itemHandler().forceExtract(0, 4L, false)).isEqualTo(4L);
            controller.onChunkUnloaded();
            var empty = RuntimeTestFixtures.itemInput(physical.getBlockPos());
            var restoredOutput = RuntimeTestFixtures.itemOutput(output.getBlockPos());
            var restoredOwner = timedController("retained_request_host", RecipeBehavior.defaults(), 4,
                    RuntimeTestFixtures.itemInput(PATTERN_PORT), empty, restoredOutput);
            var fresh = (ServerLevel) restoredOwner.getLevel();
            var restored = RuntimeTestFixtures.craftingRuntime(restoredOwner);
            restored.load(saved, restoredOwner.resourceDomain(), fresh.registryAccess());
            assertThat(restored.active()).isTrue();
            restored.rebindCurrentVersions();
            RuntimeTestFixtures.runLevelTick(fresh);
            assertThat(restored.tickCount()).isEqualTo(saveDuringCommit ? 0 : 1);
            if (saveDuringCommit) {
                assertThat(restored.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
                assertThat(restored.failure()).isNotNull();
            } else assertThat(restored.failure()).isNull();
            for (int n = 0; n < recipe.tickTime(); n++) RuntimeTestFixtures.runLevelTick(fresh);
            assertThat(restoredOutput.itemHandler().amount(0)).isEqualTo(saveDuringCommit ? 0 : 4);
            if (!saveDuringCommit) assertThat(restoredOutput.itemHandler().resource(0).is(Items.GOLD_NUGGET)).isTrue();
            assertThat(request.amount(0)).isZero();
            assertThat(empty.itemHandler().amount(0)).isZero();
        }
    }

    @Test
    void exactPaidReloadRetainsLongBatchAndSourceConstraint() throws Exception {
        try (var ignored = ServerThreadTestScope.open()) {
            var fixture = new PendingStartFixture("exact_paid_reload", RecipeBehavior.defaults(),
                    List.of(input(Items.IRON_INGOT, 2)), Integer.MAX_VALUE);
            long total = Math.multiplyExact(2L, Integer.MAX_VALUE);
            var materials = new LongItemStorage(1, Long.MAX_VALUE, () -> { });
            materials.setContents(0, stack(Items.IRON_INGOT, 1), total);
            var reservation = fixture.controller.reserveExactPatternStart(PATTERN_PORT, fixture.recipe.id(), List.of(),
                    Integer.MAX_VALUE, List.of(new ItemBusCapability(materials, IOType.INPUT)));
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(reservation.commit()).isTrue();
            assertThat(materials.amount(0)).isZero();
            var lookup = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            var output = new CompoundTag();
            fixture.runtime.save(output, lookup);
            fixture.controller.componentRuntime().replaceModifiers(Map.of());
            var restored = new CraftingRuntime(fixture.controller, fixture.controller.componentRuntime());
            restored.load(output, fixture.controller.resourceDomain(), lookup);
            assertThat(restored.active()).isTrue();
            assertThat(restored.parallelism()).isEqualTo((long) Integer.MAX_VALUE);
            assertThat(restored.requiresPatternRequest()).isTrue();
            assertThat(restored.activeRecipe().inputConsumptionPlan().isValidFor(restored.activeRecipe().effectiveRequirements())).isTrue();
            assertThat(materials.amount(0)).isZero();
        }
    }

    @Test
    void hostedProbeIsReadOnlyAndActualStartRunsHookOnce() {
        AtomicInteger hooks = new AtomicInteger();
        var fixture = new PendingStartFixture("hosted_probe", RecipeBehavior.builder()
                .beforeStart(context -> hooks.incrementAndGet()).build(), List.of(input(Items.IRON_INGOT, 1)));
        var inputs = fixture.view(1, new ItemStack(Items.IRON_INGOT));
        var probe = fixture.controller.probeHostedPattern(PATTERN_PORT, List.of(), inputs, Set.of());
        assertThat(probe).isNotNull();
        assertThat(probe.payable()).isOne();
        assertThat(hooks).hasValue(0);
        try (var start = fixture.controller.reserveHostedPatternStart(PATTERN_PORT, probe.recipeId(),
                List.of(), probe.payable(), inputs)) {
            assertThat(start.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(hooks).hasValue(1);
        }
        assertThat(fixture.views.getFirst().amount(0)).isOne();
    }

    /** Pending views use real input routing and a physical energy limit, never a mocked plan.
     * @author howxu <dev@howxu.cn>
     */
    private static final class PendingStartFixture {
        final EnergyInputHatchBlockEntity energy = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        final MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), energy);
        final CraftingRuntime runtime;
        final MachineRecipe recipe;
        final List<Long> plannedCopies = new ArrayList<>();
        final List<LongItemStorage> views = new ArrayList<>();

        PendingStartFixture(String name, RecipeBehavior behavior, List<MachineRequirement> requirements) {
            this(name, behavior, requirements, 10L);
        }

        PendingStartFixture(String name, RecipeBehavior behavior, List<MachineRequirement> requirements, long maxParallelism) {
            Machine original = controller.currentStructureSnapshot().configuredMachine();
            controller.setMachine(new Machine() {
                @Override public ResourceLocation registryName() { return original.registryName(); }
                @Override public BlockArray pattern() { return original.pattern(); }
                @Override public MachineControllerSpec controller() { return original.controller(); }
                @Override public RecipeBehavior behavior() { return behavior; }
                @Override public boolean parallelizable() { return true; }
                @Override public long maxParallelism() { return maxParallelism; }
            });
            controller.componentRuntime().setAllowedModifierIds(Set.of(ResourceLocation.parse("parallelism")));
            controller.componentRuntime().replaceModifiers(Map.of("parallelism", List.of(
                    MachineModifier.numeric("parallelism", "machine", maxParallelism - 1D, "add", false))));
            energy.energyStorage().setAmount(3L);
            formForPattern(controller, true);
            runtime = RuntimeTestFixtures.craftingRuntime(controller);
            recipe = MachineRecipe.fromCanonical(MMCR.id(name), MMCR.id("test_cube"), 20, requirements, List.of(),
                    List.of(), 0, 2, false, true, false, Set.of());
            RecipeRegistry.registerStatic(recipe);
        }
        List<MachineCapability> view(long copies, ItemStack... inputs) {
            plannedCopies.add(copies);
            var storage = new LongItemStorage(Math.max(1, inputs.length), 64L, null);
            for (int slot = 0; slot < inputs.length; slot++) {
                ItemStack stack = inputs[slot];
                if (!stack.isEmpty()) storage.setContents(slot, stack, stack.getCount());
            }
            views.add(storage);
            return List.of(new ItemBusCapability(storage, IOType.INPUT));
        }
    }

    /** Shared real caller-owned payment boundary for single and multi-reservation tests.
     * @author howxu <dev@howxu.cn>
     */
    static final class PaidPatternFixture {
        final AtomicReference<Runnable> notification = new AtomicReference<>();
        final AtomicReference<Runnable> prefetchWrite = new AtomicReference<>();
        final AtomicInteger afterCommit = new AtomicInteger();
        final AtomicInteger networkCommits = new AtomicInteger();
        final FluxEnergyBuffer buffer = new FluxEnergyBuffer();
        final LongValueStorage network = new LongValueStorage(100L, 100L, null);
        final LongItemStorage inputs = new LongItemStorage(1, 64L, () -> {
            // Native start commits prefetch before inputs; observe the actual final item mutation.
            Runnable action = notification.getAndSet(null);
            if (action != null) action.run();
        });
        final MachineControllerBlockEntity controller;
        final ItemInputBusBlockEntity physicalInput = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        final CraftingRuntime runtime;
        final MachineRecipe recipe;

        PaidPatternFixture(String name) {
            this(name, null);
        }

        PaidPatternFixture(String name, RecipeBehavior behavior) {
            this(name, behavior, false);
        }

        PaidPatternFixture(String name, boolean jointInputs) {
            this(name, null, jointInputs);
        }

        private PaidPatternFixture(String name, RecipeBehavior behavior, boolean jointInputs) {
            network.setAmount(100L);
            int requestAmount = jointInputs ? 1 : 2;
            inputs.setContents(0, stack(Items.IRON_INGOT, requestAmount), requestAmount);
            var flux = new FluxEnergyInputCapability(buffer, "pattern", amount -> Optional.of(() -> {
                networkCommits.incrementAndGet();
                assertThat(network.extract(amount, false)).isEqualTo(amount);
                Runnable action = prefetchWrite.getAndSet(null);
                if (action != null) action.run();
                return CapabilityResult.successful();
            }));
            var host = RuntimeTestFixtures.itemInput(PATTERN_PORT);
            controller = timedController(name + "_host", behavior == null ? RecipeBehavior.defaults() : behavior, 1,
                    jointInputs ? new IOPortBlockEntity[]{physicalInput, host} : new IOPortBlockEntity[]{host});
            var components = new ArrayList<>(controller.componentRuntime().components());
            if (jointInputs) setItem(physicalInput.itemHandler(), 0, stack(Items.IRON_INGOT, 1));
            var fluxHost = new PatternFluxHost(RuntimeTestFixtures.energyInput(BlockPos.ZERO.east(2)), flux);
            RuntimeTestFixtures.replaceBlockEntity(controller, fluxHost);
            components.add(new ProcessingComponent(null, fluxHost, fluxHost.getBlockPos(), fluxHost.getBlockPos(), (String) null));
            controller.componentRuntime().replaceComponents(components);
            RuntimeTestFixtures.republish(controller);
            runtime = RuntimeTestFixtures.craftingRuntime(controller);
            recipe = MachineRecipe.fromCanonical(MMCR.id(name), controller.currentRecipePoolId(), 2,
                    List.of(input(Items.IRON_INGOT, jointInputs ? 2 : 1), new EnergyRequirement(2L)), List.of(),
                    List.of(), 0, 1, false, false, false, Set.of());
            RecipeRegistry.registerStatic(recipe);
        }

        PatternStartReservation reserve() {
            PatternStartReservation reservation = controller.reservePatternStart(PATTERN_PORT, List.of(),
                    List.of(new ItemBusCapability(inputs, IOType.INPUT)));
            assertThat(reservation.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            return reservation.afterCommit(afterCommit::incrementAndGet);
        }

        void changeUnpaidFence(String change) {
            switch (change) {
                case "full" -> controller.setFullyInputIsolated(true);
                case "local" -> {
                    physicalInput.setInputIsolated(true);
                    controller.onInputIsolationChanged();
                }
                case "lifecycle" -> controller.setMachine(null);
                case "ledger" -> runtime.invalidate();
                default -> throw new IllegalArgumentException(change);
            }
        }

        void assertProvisionalJointPayment(RecipeCommitLedger payment) {
            assertThat(payment.state().paidAttempts()).isEqualTo(1L);
            assertThat(inputs.amount(0)).isZero();
            assertThat(physicalInput.itemHandler().amount(0)).isZero();
            assertThat(network.amount()).isEqualTo(96L);
            assertThat(buffer.amount()).isEqualTo(4L);
            assertThat(buffer.reserved()).isEqualTo(4L);
        }

        void assertPausedPayment(RecipeCommitLedger payment) {
            assertPausedPayment(payment, 0L);
        }

        void assertPausedPayment(RecipeCommitLedger payment, long confirmedAttempts) {
            assertThat(runtime.ledger()).isSameAs(payment);
            assertThat(payment.state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
            assertThat(payment.state().paidAttempts()).isEqualTo(confirmedAttempts);
            assertThat(inputs.amount(0)).isEqualTo(1L);
            assertThat(network.amount()).isEqualTo(96L);
            assertThat(buffer.amount()).isEqualTo(4L);
            assertThat(buffer.reserved() + buffer.idleExcess()).isEqualTo(4L);
            if (runtime.active()) assertAllocation();
            var state = payment.state();
            int calls = afterCommit.get(), withdrawals = networkCommits.get();
            runtime.resume();
            var level = (ServerLevel) controller.getLevel();
            for (int tick = 0; tick <= recipe.tickTime(); tick++) RuntimeTestFixtures.runLevelTick(level);
            RuntimeTestFixtures.endLevelTick(level);
            assertThat(payment.state()).isEqualTo(state);
            assertThat(afterCommit).hasValue(calls);
            assertThat(networkCommits).hasValue(withdrawals);
            assertThat(inputs.amount(0)).isEqualTo(1L);
            assertThat(network.amount()).isEqualTo(96L);
            assertThat(buffer.reserved() + buffer.idleExcess()).isEqualTo(4L);
        }

        void assertSinglePayment() {
            assertThat(runtime.active()).isTrue();
            assertThat(runtime.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.READY);
            assertThat(runtime.ledger().state().paidAttempts()).isEqualTo(1L);
            assertThat(inputs.amount(0)).isEqualTo(1L);
            assertThat(network.amount()).isEqualTo(96L);
            assertThat(networkCommits).hasValue(1);
            assertThat(buffer.amount()).isEqualTo(4L);
            assertThat(buffer.reserved()).isEqualTo(4L);
            assertThat(buffer.idleExcess()).isZero();
            assertThat(afterCommit).hasValue(1);
            assertAllocation();
        }

        void assertCancelledPayment() {
            assertThat(inputs.amount(0)).isEqualTo(1L);
            assertThat(network.amount()).isEqualTo(96L);
            assertThat(buffer.amount()).isEqualTo(4L);
            assertThat(buffer.reserved()).isZero();
            assertThat(buffer.idleExcess()).isEqualTo(4L);
        }

        void assertPendingReplacement(PatternStartReservation replacement, RecipeCommitLedger payment) {
            assertThat(replacement.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(replacement.rolledBack()).isFalse();
            assertThat(runtime.active()).isFalse();
            assertThat(runtime.pendingPatternRecipeId()).isEqualTo(recipe.id());
            assertThat(runtime.ledger()).isSameAs(payment);
            assertThat(payment.state().phase()).isEqualTo(RecipeCommitLedger.Phase.READY);
            assertThat(payment.state().paidAttempts()).isZero();
            assertCancelledPayment();
        }

        void assertReplacementPaid() {
            assertThat(runtime.active()).isTrue();
            assertThat(runtime.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.READY);
            assertThat(runtime.ledger().state().paidAttempts()).isEqualTo(1L);
            assertThat(inputs.amount(0)).isZero();
            assertThat(network.amount()).isEqualTo(92L);
            assertThat(buffer.amount()).isEqualTo(8L);
            assertThat(buffer.reserved()).isEqualTo(4L);
            assertThat(buffer.idleExcess()).isEqualTo(4L);
            assertThat(afterCommit).hasValue(1);
            assertAllocation();
        }

        void assertSinglePaymentAfterSecondStart(int expectedCallbacks) {
            assertThat(runtime.active()).isTrue();
            assertThat(runtime.ledger().state().paidAttempts()).isEqualTo(1L);
            assertThat(inputs.amount(0)).isZero();
            assertThat(network.amount()).isEqualTo(92L);
            assertThat(networkCommits).hasValue(2);
            assertThat(buffer.amount()).isEqualTo(8L);
            assertThat(buffer.reserved()).isEqualTo(4L);
            assertThat(buffer.idleExcess()).isEqualTo(4L);
            assertThat(afterCommit).hasValue(expectedCallbacks);
        }

        private void assertAllocation() {
            CompoundTag saved = new CompoundTag();
            runtime.save(saved, HolderLookup.Provider.create(Stream.empty()));
            var allocations = saved.getCompound("recipe").getCompound("data")
                    .getList("prefetched_energy_allocations", 10);
            assertThat(allocations.size()).isEqualTo(1);
            assertThat(allocations.getCompound(0).getString("key")).isEqualTo("pattern");
            assertThat(allocations.getCompound(0).getLong("amount")).isEqualTo(4L);
        }
    }

    /** Exposes the real Flux facet through the controller's usual component boundary.
     * @author howxu <dev@howxu.cn>
     */
    private static final class PatternFluxHost extends BlockEntity implements CapabilityHost {
        private final CapabilitySnapshot capabilities;

        private PatternFluxHost(MachineCapability capability) {
            this(RuntimeTestFixtures.energyInput(BlockPos.ZERO), capability);
        }

        private PatternFluxHost(BlockEntity entity, MachineCapability capability) {
            super(entity.getType(), entity.getBlockPos(), entity.getBlockState());
            capabilities = new CapabilitySnapshot(List.of(capability));
        }

        @Override
        public CapabilitySnapshot capabilitySnapshot() { return capabilities; }
    }

    private static void formForPattern(MachineControllerBlockEntity controller, boolean linked) {
        if (linked && controller.componentRuntime().components().stream()
                .noneMatch(component -> PATTERN_PORT.equals(component.getPos()))) {
            ItemInputBusBlockEntity source = RuntimeTestFixtures.itemInput(PATTERN_PORT);
            source.setLevel(controller.getLevel());
            List<ProcessingComponent> components = new ArrayList<>(controller.componentRuntime().components());
            components.add(new ProcessingComponent(new MachineComponent(source.kind(), source.ioType()), source,
                    PATTERN_PORT, PATTERN_PORT, (String) null));
            controller.componentRuntime().replaceComponents(components);
        }
        controller.setFormed(true);
        controller.componentRuntime().replaceLinkedPortPositions(linked ? Set.of(PATTERN_PORT) : Set.of());
        RuntimeTestFixtures.republish(controller);
    }

    private static MachineRecipe recipe(String path, List<ItemRequirement> requirements) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"), 20,
                List.of(), List.of(), List.of(), 0, 4, false, List.of(), requirements);
    }

    private static MachineRecipe recipeWithOutputs(String path, List<MachineOutput> outputs) {
        List<MachineRequirement> requirements = outputs.stream()
                .map(output -> OutputRegistry.tryToRequirement(output, List.of()))
                .toList();
        return MachineRecipe.fromCanonical(MMCR.id(path), MMCR.id("test_cube"), 20, requirements, outputs,
                List.of(), 0, 1, false, false, false, Set.of());
    }

    private static PatternStartReservation reservation(MachineRecipe recipe, FactoryRuntime factory,
                                                        FactoryRuntime.PatternLane lane) {
        return PatternStartReservation.reserved(recipe, lane.laneId(), lane.runtime(), lane.preparedStart(),
                () -> factory.releasePatternStart(lane));
    }

    private static ItemRequirement input(Item item, int count) {
        return new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(item), count, ItemStack.EMPTY);
    }

    private static ItemRequirement output(Item item, int count) {
        return new ItemRequirement(RecipeModifier.IOType.OUTPUT, null, 0, stack(item, count),
                1F, List.of(), DataComponentPredicateSet.EMPTY, 1F);
    }

    private static ItemStack stack(Item item, int count) {
        ItemStack stack = new ItemStack(item, count);
        stack.set(DataComponents.MAX_STACK_SIZE, 64);
        return stack;
    }

    private static void setItem(LongItemStorage storage, int slot, ItemStack stack) {
        storage.setContents(slot, stack, stack.getCount());
    }

    private static MachineControllerBlockEntity timedController(String name, RecipeBehavior behavior, long limit, IOPortBlockEntity... ports) {
        var id = MMCR.id(name);
        var pattern = RuntimeTestFixtures.portPattern(ports);
        var controller = RuntimeTestFixtures.formedController(new Machine() {
            @Override public ResourceLocation registryName() { return id; }
            @Override public BlockArray pattern() { return pattern; }
            @Override public MachineControllerSpec controller() { return MachineControllerSpec.defaultsFor(id); }
            @Override public RecipeBehavior behavior() { return behavior; }
            @Override public boolean parallelizable() { return limit > 1; }
            @Override public long maxParallelism() { return limit; }
        }, ports);
        if (limit > 1) {
            controller.componentRuntime().setAllowedModifierIds(Set.of(ResourceLocation.parse("parallelism")));
            controller.componentRuntime().replaceModifiers(Map.of("parallelism", List.of(
                    MachineModifier.numeric("parallelism", "machine", limit - 1D, "add", false))));
            RuntimeTestFixtures.republish(controller);
        }
        clockWorlds.add((ServerLevel) controller.getLevel());
        return controller;
    }

    // Materialize real eligible lanes, rather than using multiple slots for a single warm-up ID.
    private static void fillThenReleaseDistinctLanes(FactoryRuntime factory, MachineRecipe template, int count) {
        var held = new ArrayList<FactoryRuntime.PatternLane>();
        for (int n = 0; n < count; n++) {
            var warmup = template.withId(MMCR.id("pattern_warmup_" + n));
            var lane = factory.reserveExactPatternStart(warmup, 1L, List.of(), PATTERN_PORT);
            assertThat(lane).as("warm-up lane %s", n).isNotNull();
            held.add(lane);
        }
        assertThat(factory.laneCount()).isEqualTo(count);
        held.forEach(factory::releasePatternStart);
    }

    private static LongItemStorage ironEscrow(int count) {
        var escrow = new LongItemStorage(1, 64L, null);
        setItem(escrow, 0, stack(Items.IRON_INGOT, count));
        return escrow;
    }

    private static MachineRecipe registerFactoryIronRecipe(MachineControllerBlockEntity owner, String name) {
        var recipe = RecipeTestSupport.create(MMCR.id(name), owner.currentRecipePoolId(), 20,
                List.of(input(Items.IRON_INGOT, 1)), List.of());
        RecipeRegistry.registerStatic(recipe);
        return recipe;
    }

    private static PatternStartReservation exactCopy(MachineControllerBlockEntity owner, MachineRecipe recipe, LongItemStorage escrow) {
        var result = owner.reserveExactPatternStart(PATTERN_PORT, recipe.id(), List.of(), 1L,
                List.of(new ItemBusCapability(escrow, IOType.INPUT)));
        assertThat(result.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
        return result;
    }

    private static void setDispersers(MachineControllerBlockEntity owner, int count) {
        var scheduler = (FactorySchedulerBlockEntity) owner.getLevel().getBlockEntity(BlockPos.ZERO.above());
        scheduler.itemHandler().setContents(0, count == 0 ? ItemStack.EMPTY : new ItemStack(ModItems.THREAD_DISPERSER.get()), count);
    }

    private static MachineControllerBlockEntity factoryController() {
        var controller = RuntimeTestFixtures.formedFactory(MMCR.id("reservation_factory"), 1, 1,
                RuntimeTestFixtures.itemInput(PATTERN_PORT));
        clockWorlds.add((ServerLevel) controller.getLevel());
        return controller;
    }

}
