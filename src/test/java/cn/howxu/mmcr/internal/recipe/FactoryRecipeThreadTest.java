package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.internal.storage.LongResourceStorage;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import net.neoforged.neoforge.transfer.item.ItemResource;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.capability.status.FailureReport;
import cn.howxu.mmcr.api.machine.FactoryThreadSpec;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.RecipeSearchResult;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.capability.ItemBusCapability;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.runtime.FactoryRuntime;
import cn.howxu.mmcr.internal.runtime.PatternStartReservation;
import cn.howxu.mmcr.internal.runtime.RecipeCommitLedger;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;

import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static cn.howxu.mmcr.internal.runtime.PatternStartReservation.Status.RESERVED;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** Factory source selection, pending ownership and recovery at the actual payment/Level clock boundary.
 * @author howxu <dev@howxu.cn>
 */
class FactoryRecipeThreadTest {
    private static final BlockPos SOURCE = BlockPos.ZERO.east();
    private final List<ServerLevel> worlds = new ArrayList<>();
    private ServerThreadTestScope serverThread;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        BuiltinFailureReasons.register();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @BeforeEach void install() throws Exception {
        serverThread = ServerThreadTestScope.open();
    }

    @AfterEach void cleanup() throws Exception {
        try {
            for (var level : worlds) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            RecipeRegistry.clearForTesting();
        } finally { serverThread.close(); }
    }

    @Test void a_temporarily_missing_pool_does_not_rebind_a_core_lanes_supplied_sources() {
        var fixture = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        var selected = new AtomicReference<>(MMCR.id("test_cube"));
        var poolReads = new AtomicInteger();
        var controller = new MachineControllerBlockEntity(BlockPos.ZERO, fixture.getBlockState()) {
            @Override public Identifier currentRecipePoolId() { poolReads.incrementAndGet(); return selected.get(); }
        };
        var source = RecipeTestSupport.create(MMCR.id("candidate_temporary_pool"), selected.get(), 20, List.of(), List.of());
        var lane = FactoryRecipeThread.core(controller, "missing-pool", Set.of(source));
        var sources = List.of(source);
        assertThat(lane.candidatesFor(sources)).containsExactly(source);
        selected.set(null);
        poolReads.set(0);
        assertThat(lane.candidatesFor(sources)).isEmpty();
        assertThat(poolReads).hasValue(1);
        selected.set(source.recipePoolId());
        assertThat(lane.candidatesFor(sources)).containsExactly(source);
    }

    @Test void candidate_cache_avoids_deep_hashing_and_observes_mutable_source_lists() {
        try (var ignored = RequirementHandlerRegistry.openTestScope()) {
            var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
            var hashes = new AtomicInteger();
            var registered = new AtomicReference<RequirementType<HashCountingRequirement>>();
            var type = new RequirementType.Definition<HashCountingRequirement>(MMCR.id("candidate_hash_requirement"),
                    MapCodec.unit(() -> new HashCountingRequirement(registered.get(), hashes)),
                    (r, ports, context) -> new RequirementPlan(context.requirementIndex(), context.requestedParallelism(), List.of(), null), r -> r);
            registered.set(type);
            RequirementHandlerRegistry.register(type);
            var first = MachineRecipe.fromCanonical(MMCR.id("candidate_hash_first"), MMCR.id("test_cube"), 20,
                    List.of(new HashCountingRequirement(type, hashes)), List.of(), List.of(), 0, 1, false, false, false, Set.of());
            var second = first.withId(MMCR.id("candidate_hash_second"));
            var lane = FactoryRecipeThread.simple(controller);
            var sources = new ArrayList<>(List.of(first, second, first));
            hashes.set(0);
            var captured = lane.candidatesFor(sources, 123L);
            assertThat(captured).containsExactly(first, second);
            assertThat(lane.candidatesFor(sources, 123L)).isSameAs(captured);
            assertThat(hashes).hasValue(0);
            sources.set(0, second);
            sources.remove(2);
            assertThat(lane.candidatesFor(sources, 123L)).containsExactly(second);
            assertThat(hashes).hasValue(0);
        }
    }

    @Test void candidate_cache_preserves_distinct_semantics_and_uses_the_actual_catalog_revision() {
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        var original = RecipeTestSupport.create(MMCR.id("candidate_distinct"), MMCR.id("test_cube"), 20, List.of(), List.of());
        var equal = RecipeTestSupport.create(original.id(), original.recipePoolId(), 20, List.of(), List.of());
        var different = RecipeTestSupport.create(original.id(), original.recipePoolId(), 21, List.of(), List.of());
        var sources = List.of(original, equal, different);
        var lane = FactoryRecipeThread.simple(controller);
        assertThat(lane.candidatesFor(sources, 123L)).containsExactly(original, different);
        RecipeRegistry.replaceDynamic(Map.of(original.id(), equal));
        assertThat(lane.candidatesFor(sources, 123L)).containsExactly(equal);
        RecipeRegistry.replaceDynamic(Map.of());
        assertThat(lane.candidatesFor(sources, 123L)).isEmpty();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_custom_gate_wakes_only_for_its_declared_resource_and_actual_failure_reason(boolean outputMissing) {
        try (var ignored = RequirementHandlerRegistry.openTestScope()) {
            var cell = form("custom_gate", 1);
            var denied = new AtomicReference<FailureReason>();
            var plans = new AtomicInteger();
            var commits = new AtomicInteger();
            var gate = gate(new RequirementHandler<>() {
                @Override public RequirementPlan plan(VirtualGate gate, List<MachineCapability> ports, PlanningContext c) {
                    plans.incrementAndGet();
                    if (denied.get() != null) return new RequirementPlan(c.requirementIndex(), 0, List.of(), failure(denied.get(), MMCR.id("virtual_gate")));
                    return new RequirementPlan(c.requirementIndex(), c.requestedParallelism(), List.of(tx -> {
                        commits.incrementAndGet(); return CapabilityResult.successful();
                    }), null);
                }
                @Override public List<ResourceWakeup> resourceWakeups(VirtualGate gate) {
                    return List.of(new ResourceWakeup(Set.of(BuiltinFailureReasons.MISSING_INPUT.id()), WakeupReason.INPUT_AVAILABLE,
                                    "virtual-input"::equals), new ResourceWakeup(Set.of(BuiltinFailureReasons.MISSING_OUTPUT.id()),
                                    WakeupReason.OUTPUT_CAPACITY, "virtual-output"::equals));
                }
            });
            var recipe = recipe(cell.pool(), "virtual_gate", 3, List.of(input(Items.IRON_INGOT), gate, new EnergyRequirement(7)));
            RecipeRegistry.registerStatic(recipe);
            put(cell.input.itemStorage(), Items.IRON_INGOT, 1);
            cell.energy.energyStorage().setAmount(100L);
            cell.start(recipe);
            var runtime = cell.onlyActive();
            denied.set(outputMissing ? BuiltinFailureReasons.MISSING_OUTPUT : BuiltinFailureReasons.MISSING_INPUT);
            cell.tick();
            assertThat(runtime.failure().reason()).isEqualTo(denied.get());
            assertThat(runtime.tickCount()).isZero();
            int before = plans.get(), written = commits.get();
            denied.set(null);
            var reason = outputMissing ? Reason.OUTPUT_CAPACITY : Reason.INPUT_AVAILABLE;
            var resource = outputMissing ? "virtual-output" : "virtual-input";
            cell.owner.notifyResourceAvailability(reason, "wrong-resource");
            cell.owner.notifyResourceAvailability(outputMissing ? Reason.INPUT_AVAILABLE : Reason.OUTPUT_CAPACITY, resource);
            for (int i = 0; i < 4; i++) cell.tick();
            assertThat(plans).hasValue(before);
            assertThat(commits).hasValue(written);
            assertThat(cell.energy.energyStorage().getAmountAsLong()).isEqualTo(100);
            cell.owner.notifyResourceAvailability(reason, resource);
            cell.owner.notifyResourceAvailability(reason, resource);
            assertThat(runtime.tickCount()).isZero();
            cell.tick();
            RuntimeTestFixtures.endLevelTick(cell.level());
            assertThat(commits).hasValue(written + 1);
            assertThat(runtime.tickCount()).isOne();
            assertThat(runtime.failure()).isNull();
            assertThat(cell.energy.energyStorage().getAmountAsLong()).isEqualTo(93);
            assertThat(cell.input.itemStorage().amount(0)).isZero();
        }
    }

    @ParameterizedTest @ValueSource(strings = {"duplicate", "unknown", "absent", "empty"})
    void idle_failure_reports_do_not_build_per_lane_matchers_or_pay_unrelated_inputs(String kind) {
        try (var ignored = RequirementHandlerRegistry.openTestScope()) {
            var cell = form("factory_missed", 8);
            var lookups = new AtomicInteger();
            var derivations = new AtomicInteger();
            var gate = gate(new RequirementHandler<>() {
                @Override public VirtualGate applyModifiers(VirtualGate gate, List<RecipeModifier> modifiers) {
                    derivations.incrementAndGet();
                    return gate;
                }
                @Override public RequirementPlan plan(VirtualGate r, List<MachineCapability> ports, PlanningContext c) {
                    return new RequirementPlan(c.requirementIndex(), c.requestedParallelism(), List.of(), null);
                }
                @Override public List<ResourceWakeup> resourceWakeups(VirtualGate r) { lookups.incrementAndGet(); return List.of(); }
            });
            var recipe = recipe(cell.pool(), "trace_gate", 3, List.of(input(Items.IRON_INGOT), gate));
            RecipeRegistry.registerStatic(recipe);
            var report = FailureReport.forRecipeSearch();
            if (!kind.equals("empty")) {
                var id = kind.equals("absent") ? null : kind.equals("unknown") ? MMCR.id("no_such_recipe") : recipe.id();
                report = report.plus(failure(BuiltinFailureReasons.MISSING_INPUT, id), 0F);
                if (kind.equals("duplicate")) report = report.plus(failure(BuiltinFailureReasons.MISSING_INPUT, id), 0F)
                        .plus(failure(BuiltinFailureReasons.MISSING_OUTPUT, id), 0F);
            }
            var snap = cell.owner.executionRuntimeSnapshot();
            var result = RecipeSearchResult.failure(cell.pool(), snap.structure().version(),
                    snap.capabilityVersion(), snap.modifierVersion(), report, 0F);
            derivations.set(0);
            cell.owner.recordDiscoveryFailure(result);
            cell.owner.recordDiscoveryFailure(result);
            assertThat(derivations).hasValue(0);
            assertThat(lookups).hasValue(0);
            var missed = RuntimeTestFixtures.craftingRuntime(cell.owner).failure();
            assertThat(missed.reason()).isEqualTo(kind.equals("empty") ? BuiltinFailureReasons.RECIPE_SEARCH : report.primary().reason());
            cell.tick();
            assertThat(cell.factory().activeRuntimes()).isEmpty();
            assertThat(cell.owner.recipeRuntime().freeSlots()).isEqualTo(8);
            assertThat(lookups).hasValue(0);
            put(cell.input.itemStorage(), Items.IRON_INGOT, 1);
            cell.owner.notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.IRON_INGOT);
            cell.tick();
            assertThat(cell.onlyActive().recipe().id()).isEqualTo(recipe.id());
            assertThat(cell.input.itemStorage().amount(0)).isZero();
            assertThat(lookups).hasValue(0);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_native_capture_exception_takes_nothing_and_does_not_strand_the_next_due_controller(boolean throwOnce) {
        var armed = new AtomicBoolean();
        var faults = new AtomicInteger();
        var storage = new LongResourceStorage<>(ItemResource.class, 1, 64L, ItemResource::isEmpty, null) {
            @Override public ItemResource resource(int slot) {
                if (armed.compareAndSet(true, false)) { faults.incrementAndGet(); throw new IllegalStateException("native capture"); }
                return super.resource(slot);
            }
        };
        var input = new ItemInputBusBlockEntity(SOURCE, RuntimeTestFixtures.itemInput(SOURCE).getBlockState()) {
            @Override public ResourceStorage<ItemResource> itemStorage() { return storage; }
        };
        var cell = form("capture_retry", 1, List.of(), input);
        var recipe = recipe(cell.pool(), "retry_after_capture", 3, List.of(input(Items.IRON_INGOT)));
        RecipeRegistry.registerStatic(recipe);
        var neighborPos = BlockPos.ZERO.east(8);
        var iron = RuntimeTestFixtures.itemInput(neighborPos.east());
        var neighbor = RuntimeTestFixtures.formNeighbor(cell.owner, MMCR.id("capture_healthy"), neighborPos, iron);
        var healthy = RecipeTestSupport.create(MMCR.id("capture_independent"), neighbor.currentRecipePoolId(), 20,
                List.of(input(Items.IRON_INGOT)), List.of());
        RecipeRegistry.registerStatic(healthy);
        put(storage, Items.IRON_INGOT, 1);
        put(iron.itemStorage(), Items.IRON_INGOT, 1);
        armed.set(throwOnce);
        Throwable escaped = catchThrowable(cell::tick);
        MachineAsyncCoordinator.get(cell.level()).completeUntilIdleForTesting(() -> SharedIoCoordinator.get(cell.level()).settle(cell.level()));
        var checks = new SoftAssertions();
        checks.assertThat(escaped).as("one failed immutable-value capture must not escape Level Post").isNull();
        checks.assertThat(iron.itemStorage().amount(0)).as("independent iron paid at the same deadline").isZero();
        checks.assertThat(RuntimeTestFixtures.craftingRuntime(neighbor).active()).as("independent process started").isTrue();
        assertThat(faults).hasValue(throwOnce ? 1 : 0);
        if (throwOnce) {
            assertThat(storage.amount(0)).isOne();
            assertThat(cell.factory().activeRuntimes()).isEmpty();
            cell.owner.notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.IRON_INGOT);
            cell.tick();
        }
        assertThat(cell.onlyActive().recipe().id()).isEqualTo(recipe.id());
        assertThat(storage.amount(0)).isZero();
        checks.assertAll();
    }

    @ParameterizedTest @ValueSource(strings = {"insufficient_resource", "legacy:removed_reason", "not a valid identifier"})
    void an_idle_lane_reload_uses_a_current_typed_miss_and_not_the_old_retry_key(String legacyReason) {
        var original = form("idle_failure_reload", 1);
        var recipe = recipe(original.pool(), "missing_on_load", 2, List.of(input(Items.IRON_INGOT)));
        RecipeRegistry.registerStatic(recipe);
        original.factory().ensureBaseLane(original.owner);
        original.tick();
        assertThat(original.factory().activeRuntimes()).isEmpty();
        var saved = original.saveFactory();
        assertThat(saved.getIntOr("lane_count", 0)).isOne();
        saved.getCompoundOrEmpty("lane_0").putString("search_failure_reason", legacyReason);
        original.owner.onChunkUnloaded();
        var restored = form("idle_failure_reload", 1);
        restored.loadFactory(saved);
        restored.tick();
        assertThat(restored.factory().activeRuntimes()).isEmpty();
        assertThat(RuntimeTestFixtures.craftingRuntime(restored.owner).failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_INPUT);
        put(restored.input.itemStorage(), Items.IRON_INGOT, 1);
        restored.owner.notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.IRON_INGOT);
        restored.tick();
        assertThat(restored.onlyActive().recipe().id()).isEqualTo(recipe.id());
        assertThat(restored.input.itemStorage().amount(0)).isZero();
    }

    @Test void factory_lane_save_load_preserves_final_payment_and_does_not_repay_continuous_energy() {
        var original = form("factory_paid_reload", 2);
        var recipe = recipe(original.pool(), "paid_non_base", 1, List.of(input(Items.IRON_INGOT), new EnergyRequirement(7)));
        var guard = recipe.withId(MMCR.id("held_base"));
        RecipeRegistry.registerStatic(recipe);
        RecipeRegistry.registerStatic(guard);
        original.energy.energyStorage().setAmount(100);
        var escrow = new LongResourceStorage<>(ItemResource.class, 1, 64, ItemResource::isEmpty, null);
        put(escrow, Items.IRON_INGOT, 1);
        try (var base = original.request(guard, escrow); var paid = original.request(recipe, escrow)) {
            assertThat(base.laneId()).isEqualTo("base");
            assertThat(paid.laneId()).isEqualTo("factory-0");
            assertThat(paid.commit()).isTrue();
        }
        original.tick();
        assertThat(original.onlyActive().finishPending()).isTrue();
        assertThat(original.energy.energyStorage().getAmountAsLong()).isEqualTo(93);
        assertThat(original.output.itemStorage().amount(0)).isZero();
        var saved = original.saveFactory();
        original.owner.onChunkUnloaded();
        var restored = form("factory_paid_reload", 2);
        restored.energy.loadWithComponents(RuntimeTestFixtures.input(original.energy.saveWithFullMetadata(original.level().registryAccess()), restored.level().registryAccess()));
        restored.loadFactory(saved);
        var paid = restored.onlyActive();
        assertThat(restored.owner.factoryThreadSnapshots()).filteredOn(FactoryRuntime.ThreadSnapshot::active)
                .extracting(FactoryRuntime.ThreadSnapshot::laneId).containsExactly("factory-0");
        assertThat(paid.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.WAITING_FINISH);
        assertThat(paid.ledger().state().finalTickPaid()).isTrue();
        restored.tick();
        RuntimeTestFixtures.endLevelTick(restored.level());
        assertThat(paid.active()).isFalse();
        assertThat(restored.output.itemStorage().amount(0)).isOne();
        assertThat(restored.energy.energyStorage().getAmountAsLong()).isEqualTo(93);
        assertThat(escrow.amount(0)).isZero();
        var terminal = restored.saveFactory();
        restored.owner.onChunkUnloaded();
        var finished = form("factory_paid_reload", 2);
        finished.output.loadWithComponents(RuntimeTestFixtures.input(restored.output.saveWithFullMetadata(restored.level().registryAccess()), finished.level().registryAccess()));
        finished.energy.loadWithComponents(RuntimeTestFixtures.input(restored.energy.saveWithFullMetadata(restored.level().registryAccess()), finished.level().registryAccess()));
        finished.loadFactory(terminal);
        finished.tick();
        assertThat(finished.factory().activeRuntimes()).isEmpty();
        assertThat(finished.output.itemStorage().amount(0)).isOne();
        assertThat(finished.energy.energyStorage().getAmountAsLong()).isEqualTo(93);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void short_factory_recipe_prices_one_restart_at_delivery_and_only_pays_a_supplied_one(boolean supplied) {
        try (var ignored = RequirementHandlerRegistry.openTestScope()) {
            var planningCalls = new AtomicInteger();
            var requirement = gate(true, (r, ports, c) -> {
                planningCalls.incrementAndGet();
                return new RequirementPlan(c.requirementIndex(), c.requestedParallelism(), List.of(), null);
            });
            checkRestart(supplied, requirement, planningCalls);
        }
    }

    private void checkRestart(boolean supplied, VirtualGate requirement, AtomicInteger planningCalls) {
        var cell = form("factory_restart", 1);
        var recipe = recipe(cell.pool(), "restart_price", 1, List.of(input(Items.IRON_INGOT), new EnergyRequirement(7), requirement));
        RecipeRegistry.registerStatic(recipe);
        put(cell.input.itemStorage(), Items.IRON_INGOT, 2);
        cell.energy.energyStorage().setAmount(100);
        cell.start(recipe);
        cell.tick();
        assertThat(cell.onlyActive().tickCount()).isOne();
        assertThat(cell.energy.energyStorage().getAmountAsLong()).isEqualTo(93);
        if (!supplied) cell.energy.energyStorage().setAmount(0);
        long searches = cell.owner.recipeRuntime().submissionsForTesting();
        planningCalls.set(0);
        RuntimeTestFixtures.endLevelTick(cell.level());
        assertThat(planningCalls).hasValue(0);
        cell.tick();
        RuntimeTestFixtures.endLevelTick(cell.level());
        assertThat(cell.owner.recipeRuntime().submissionsForTesting()).isEqualTo(searches);
        assertThat(cell.output.itemStorage().amount(0)).isOne();
        assertThat(cell.input.itemStorage().amount(0)).isEqualTo(supplied ? 0 : 1);
        assertThat(cell.energy.energyStorage().getAmountAsLong()).isEqualTo(supplied ? 93 : 0);
        if (supplied) {
            int atDelivery = planningCalls.get();
            assertThat(cell.onlyActive().tickCount()).isZero();
            cell.tick();
            assertThat(cell.energy.energyStorage().getAmountAsLong()).isEqualTo(86);
            assertThat(atDelivery).as("custom admission plans for the one direct continuation").isOne();
        } else {
            assertThat(cell.factory().activeRuntimes()).isEmpty();
            assertThat(cell.owner.factoryThreadSnapshots().getFirst().failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
            cell.tick();
            assertThat(cell.owner.recipeRuntime().submissionsForTesting()).isEqualTo(searches + 1);
            assertThat(cell.input.itemStorage().amount(0)).isOne();
        }
    }

    @Test void factory_search_uses_the_controller_selected_recipe_pool() {
        var id = MMCR.id("factory_selected_pool_machine");
        var first = MMCR.id("factory_selected_pool_first");
        var second = MMCR.id("factory_selected_pool_second");
        MachineDefinitions.beginRegistryPhase();
        if (MachineDefinitions.getRegistration(id) == null) MachineDefinitions.register(MachineRegistration.builder(id)
                .recipePoolIds(List.of(first, second)).build());
        var cell = form(id.getPath(), 1);
        assertThat(cell.owner.selectRecipePool(second)).isTrue();
        var a = recipe(first, "other_pool", 20, List.of(input(Items.IRON_INGOT)));
        var b = recipe(second, "selected_pool", 20, List.of(input(Items.IRON_INGOT)));
        RecipeRegistry.replaceDynamic(Map.of(a.id(), a, b.id(), b), ignored -> true);
        put(cell.input.itemStorage(), Items.IRON_INGOT, 2);
        cell.tick();
        assertThat(cell.onlyActive().recipe().id()).isEqualTo(b.id());
        assertThat(cell.input.itemStorage().amount(0)).isOne();
    }

    @ParameterizedTest @ValueSource(strings = {"component", "equivalent", "changed"})
    void a_factory_pattern_hint_rebinds_only_a_current_definition_and_reprices_the_next_copy(String change) {
        var cell = form("factory_memory", 1);
        var original = recipe(cell.pool(), "factory_source", 1, List.of(input(Items.IRON_INGOT)));
        RecipeRegistry.replaceDynamic(Map.of(original.id(), original));
        var escrow = new LongResourceStorage<>(ItemResource.class, 1, 64L, ItemResource::isEmpty, null);
        put(escrow, Items.IRON_INGOT, 2);
        try (var start = cell.request(original, escrow)) { assertThat(start.commit()).isTrue(); }
        cell.tick(); cell.tick();
        assertThat(cell.factory().activeRuntimes()).isEmpty();
        assertThat(cell.output.itemStorage().amount(0)).isOne();
        boolean changed = change.equals("changed");
        var current = recipe(cell.pool(), "factory_source", changed ? 2 : 1, List.of(input(Items.IRON_INGOT)));
        if (change.equals("component")) {
            cell.owner.setFullyInputIsolated(true);
        } else RecipeRegistry.replaceDynamic(Map.of(current.id(), current));
        try (var next = cell.request(current, escrow)) {
            assertThat(next.recipeSelection()).isEqualTo(changed ? PatternStartReservation.RecipeSelection.CATALOG
                    : PatternStartReservation.RecipeSelection.LAST_RECIPE);
            assertThat(next.commit()).isTrue();
        }
        assertThat(cell.onlyActive().totalTick()).isEqualTo(changed ? 2 : 1);
        assertThat(escrow.amount(0)).isZero();
        if (change.equals("component")) {
            assertThat(cell.onlyActive().activeInputScope().kind()).isEqualTo(InputScope.Kind.ISOLATED);
            assertThat(cell.onlyActive().activeInputScope().sources()).containsExactly(SOURCE);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"removed", "changed", "unregistered"})
    void full_search_cannot_resurrect_a_stale_supplied_source(String change) {
        var cell = form("cutoff_source", 1);
        var recipe = recipe(cell.pool(), "iron_to_gold", 1, List.of(input(Items.IRON_INGOT)));
        if (!change.equals("unregistered")) RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
        put(cell.input.itemStorage(), Items.IRON_INGOT, 2);
        var old = materialMatch(cell.owner, recipe);
        cell.start(recipe);
        cell.tick();
        var replacement = recipe(cell.pool(), change.equals("unregistered") ? "unrelated" : "iron_to_gold", 1,
                List.of(input(Items.GOLD_INGOT)));
        RecipeRegistry.replaceDynamic(change.equals("removed") ? Map.of() : Map.of(replacement.id(), replacement));
        cell.tick(); cell.tick();
        var receipts = new ArrayList<Boolean>();
        cell.owner.submitRecipeCandidate(old, receipts::add);
        assertThat(receipts).containsExactly(false);
        assertThat(cell.input.itemStorage().amount(0)).isOne();
        assertThat(cell.factory().activeRuntimes()).isEmpty();
        assertThat(cell.output.itemStorage().amount(0)).isOne();
    }

    @Test void two_slots_do_not_couple_a_pending_shared_id_to_a_paid_private_one() {
        var iron = RuntimeTestFixtures.itemInput(SOURCE);
        var copper = RuntimeTestFixtures.itemInput(BlockPos.ZERO.west());
        iron.setInputIsolated(true);
        copper.setInputIsolated(true);
        var pool = MMCR.id("independent_factory_payments");
        var owner = RuntimeTestFixtures.formedFactory(pool, 2, 4, iron, copper);
        var level = (ServerLevel) owner.getLevel();
        worlds.add(level);
        RuntimeTestFixtures.formNeighbor(owner, MMCR.id("other_iron_owner"), BlockPos.ZERO.east(2), iron);
        var a = MachineRecipe.fromCanonical(MMCR.id("two_iron"), pool, 20, List.of(new ItemRequirement(IOType.INPUT,
                Ingredient.of(Items.IRON_INGOT), 2, ItemStack.EMPTY)), List.of(), List.of(), 0, 8, false, true, false, Set.of());
        var b = MachineRecipe.fromCanonical(MMCR.id("one_copper"), pool, 20, List.of(input(Items.COPPER_INGOT)),
                List.of(), List.of(), 0, 1, false, false, false, Set.of());
        RecipeRegistry.registerStatic(a); RecipeRegistry.registerStatic(b);
        put(iron.itemStorage(), Items.IRON_INGOT, 5);
        put(copper.itemStorage(), Items.COPPER_INGOT, 1);
        var shared = materialMatch(owner, a);
        var local = materialMatch(owner, b);
        assertThat(shared.planningResult().plan().inputScope().sources()).containsExactly(iron.getBlockPos());
        assertThat(local.planningResult().plan().inputScope().sources()).containsExactly(copper.getBlockPos());
        var receipts = new ArrayList<String>();
        var factory = RuntimeTestFixtures.controllerRuntime(owner).factoryRuntime();
        owner.submitRecipeCandidate(shared, paid -> receipts.add("iron:" + paid));
        assertThat(receipts).isEmpty();
        assertThat(owner.recipeRuntime().freeSlots()).isOne();
        assertThat(owner.recipeRuntime().occupied(a.id())).isTrue();
        assertThat(factory.activeRuntimes()).isEmpty();
        owner.submitRecipeCandidate(shared, paid -> receipts.add("duplicate:" + paid));
        owner.submitRecipeCandidate(local, paid -> receipts.add("copper:" + paid));
        assertThat(receipts).containsExactly("duplicate:false", "copper:true");
        assertThat(owner.recipeRuntime().freeSlots()).isZero();
        assertThat(iron.itemStorage().amount(0)).isEqualTo(5);
        assertThat(copper.itemStorage().amount(0)).isZero();
        assertThat(factory.activeRuntimes()).extracting(runtime -> runtime.recipe().id()).containsExactly(b.id());
        RuntimeTestFixtures.endLevelTick(level);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(receipts).containsExactly("duplicate:false", "copper:true", "iron:true");
        assertThat(iron.itemStorage().amount(0)).isOne();
        assertThat(factory.activeRuntimes()).filteredOn(runtime -> runtime.recipe().id().equals(a.id()))
                .extracting(CraftingRuntime::parallelism).containsExactly(2L);
        assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::tickCount).containsExactly(0, 0);
        RuntimeTestFixtures.runLevelTick(level);
        assertThat(factory.activeRuntimes()).extracting(CraftingRuntime::tickCount).containsExactly(1, 1);
    }

    @Test void changing_the_core_whitelist_before_shared_payment_rejects_only_its_unpaid_request() throws Exception {
        var aId = MMCR.id("core_pending_old");
        var bId = MMCR.id("core_pending_new");
        var cell = form("core_pending", 2, List.of(new FactoryThreadSpec("eligible", List.of(aId, bId))), RuntimeTestFixtures.itemInput(SOURCE));
        var a = recipe(cell.pool(), aId.getPath(), 2, List.of(input(Items.IRON_INGOT)));
        var b = a.withId(bId);
        RecipeRegistry.registerStatic(a); RecipeRegistry.registerStatic(b);
        RuntimeTestFixtures.formNeighbor(cell.owner, MMCR.id("core_pending_neighbor"), BlockPos.ZERO.east(2), cell.input);
        var lane = cell.lane("core-eligible");
        put(cell.input.itemStorage(), Items.IRON_INGOT, 1);
        var receipts = new ArrayList<Boolean>();
        lane.submitCandidate(materialMatch(cell.owner, a), 1, receipts::add);
        assertThat(lane.isStartPending()).isTrue();
        assertThat(receipts).isEmpty();
        lane.replaceRecipeSet(Set.of(b));
        SharedIoCoordinator.get(cell.level()).settle(cell.level());
        assertThat(receipts).containsExactly(false);
        assertThat(lane.isStartPending()).isFalse();
        assertThat(lane.runtime().active()).isFalse();
        assertThat(cell.input.itemStorage().amount(0)).isOne();
        lane.submitCandidate(materialMatch(cell.owner, b), 1, receipts::add);
        SharedIoCoordinator.get(cell.level()).settle(cell.level());
        assertThat(receipts).containsExactly(false, true);
        assertThat(lane.runtime().recipe().id()).isEqualTo(b.id());
        assertThat(cell.input.itemStorage().amount(0)).isZero();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_finish_miss_waits_for_the_next_real_search_instead_of_retrying_the_same_hint(boolean changeCoreSet) throws Exception {
        var aId = MMCR.id("factory_hint_a");
        var bId = MMCR.id("factory_hint_b");
        var cell = form("core_retry", 2, List.of(new FactoryThreadSpec("eligible", List.of(aId, bId))), RuntimeTestFixtures.itemInput(SOURCE));
        var a = recipe(cell.pool(), aId.getPath(), 1, List.of(input(Items.IRON_INGOT)));
        var b = recipe(cell.pool(), bId.getPath(), 2, List.of(input(Items.IRON_INGOT)));
        var guard = recipe(cell.pool(), "core_guard", 200, List.of(input(Items.GOLD_INGOT)));
        RecipeRegistry.registerStatic(a); RecipeRegistry.registerStatic(b); RecipeRegistry.registerStatic(guard);
        var escrow = new LongResourceStorage<>(ItemResource.class, 1, 64, ItemResource::isEmpty, null);
        put(escrow, Items.GOLD_INGOT, 1);
        try (var base = cell.request(guard, escrow)) { assertThat(base.commit()).isTrue(); }
        put(cell.input.itemStorage(), Items.IRON_INGOT, 2);
        cell.start(a);
        var lane = cell.lane("core-eligible");
        assertThat(lane.runtime().recipe().id()).isEqualTo(aId);
        cell.tick();
        if (changeCoreSet) lane.replaceRecipeSet(Set.of(b));
        else lane.setStartEligibility(ignored -> false);
        cell.tick();
        long searched = cell.owner.recipeRuntime().collectionsForTesting();
        assertThat(cell.output.itemStorage().amount(0)).isOne();
        assertThat(cell.input.itemStorage().amount(0)).isOne();
        assertThat(lane.runtime().active()).isFalse();
        if (!changeCoreSet) lane.setStartEligibility(ignored -> true);
        RuntimeTestFixtures.endLevelTick(cell.level());
        assertThat(lane.runtime().active()).isFalse();
        cell.tick();
        assertThat(cell.owner.recipeRuntime().collectionsForTesting()).isEqualTo(searched + 1);
        assertThat(lane.runtime().recipe().id()).isEqualTo(changeCoreSet ? bId : aId);
        assertThat(cell.input.itemStorage().amount(0)).isZero();
    }

    private Cell form(String name, int slots) { return form(name, slots, List.of(), RuntimeTestFixtures.itemInput(SOURCE)); }
    private Cell form(String name, int slots, List<FactoryThreadSpec> cores, ItemInputBusBlockEntity input) {
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
        var out = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
        var owner = RuntimeTestFixtures.formedFactory(MMCR.id(name), slots, 1, cores, input, energy, out);
        worlds.add((ServerLevel) owner.getLevel());
        return new Cell(owner, input, energy, out);
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private record Cell(MachineControllerBlockEntity owner, ItemInputBusBlockEntity input, EnergyInputHatchBlockEntity energy,
                        ItemOutputBusBlockEntity output) {
        Identifier pool() { return owner.currentRecipePoolId(); }
        ServerLevel level() { return (ServerLevel) owner.getLevel(); }
        FactoryRuntime factory() { return RuntimeTestFixtures.controllerRuntime(owner).factoryRuntime(); }
        CraftingRuntime onlyActive() {
            var lanes = factory().activeRuntimes();
            assertThat(lanes).hasSize(1);
            return lanes.getFirst();
        }
        void start(MachineRecipe recipe) {
            var receipts = new ArrayList<Boolean>();
            owner.submitRecipeCandidate(materialMatch(owner, recipe), receipts::add);
            assertThat(receipts).containsExactly(true);
        }
        void tick() {
            RuntimeTestFixtures.runLevelTick(level());
            MachineAsyncCoordinator.get(level()).completeUntilIdleForTesting(() -> SharedIoCoordinator.get(level()).settle(level()));
        }
        PatternStartReservation request(MachineRecipe recipe, ResourceStorage<ItemResource> escrow) {
            var start = owner.reserveExactPatternStart(SOURCE, recipe.id(), recipe.machineOutputs(), 1,
                    List.of(new ItemBusCapability(escrow, cn.howxu.mmcr.util.IOType.INPUT)));
            assertThat(start.status()).isEqualTo(RESERVED);
            return start;
        }
        @SuppressWarnings("unchecked") FactoryRecipeThread lane(String name) throws ReflectiveOperationException {
            factory().syncCoreLanesIfNeeded(owner, owner.currentStructureSnapshot().machine(), owner.recipesForMachine());
            var field = FactoryRuntime.class.getDeclaredField("lanes");
            field.setAccessible(true);
            return ((List<FactoryRecipeThread>) field.get(factory())).stream().filter(lane -> name.equals(lane.laneId())).findFirst().orElseThrow();
        }
        CompoundTag saveFactory() { var tag = new CompoundTag(); RuntimeTestFixtures.save(factory(), tag, level().registryAccess()); return tag; }
        void loadFactory(CompoundTag tag) { factory().load(RuntimeTestFixtures.input(tag, level().registryAccess()), owner); factory().rebindCurrentVersions(); }
    }

    private static MachineRecipe recipe(Identifier pool, String name, int time, List<MachineRequirement> rules) {
        var stack = new ItemStack(Items.GOLD_NUGGET);
        var requirements = new ArrayList<>(rules);
        requirements.add(MachineRequirement.itemOutput(stack));
        return MachineRecipe.fromCanonical(MMCR.id(name), pool, time, requirements, List.of(new MachineOutput.ItemOutput(stack, 1F)),
                List.of(), 0, 1, false, false, false, Set.of());
    }
    private static ItemRequirement input(Item item) { return new ItemRequirement(IOType.INPUT, Ingredient.of(item), 1, ItemStack.EMPTY); }
    private static void put(ResourceStorage<ItemResource> storage, Item item, int amount) { RuntimeTestFixtures.setItem(storage, 0, new ItemStack(item), amount); }
    private static ExecutionStatus failure(FailureReason reason, Identifier recipeId) {
        var source = MMCR.id("factory_typed_gate");
        return ExecutionStatus.blocked(reason.id(), source, FailureOccurrence.at(reason, source, FailurePhase.REQUIREMENT_PLAN, recipeId, 0, Map.of()));
    }
    private static VirtualGate gate(RequirementHandler<VirtualGate> handler) {
        return gate(false, handler);
    }
    private static VirtualGate gate(boolean participatesInSearch, RequirementHandler<VirtualGate> handler) {
        var registered = new AtomicReference<RequirementType<VirtualGate>>();
        var type = new RequirementType.Definition<>(MMCR.id("factory_typed_gate"), MapCodec.unit(() -> new VirtualGate(registered.get(), participatesInSearch)), handler, r -> r);
        registered.set(type);
        RequirementHandlerRegistry.register(type);
        return new VirtualGate(type, participatesInSearch);
    }
    /** @author HowXu {@literal <dev@howxu.cn>} */
    private record VirtualGate(RequirementType<VirtualGate> type, boolean participatesInSearch) implements MachineRequirement {
        @Override public IOType io() { return IOType.INPUT; }
    }
    /** @author howxu <dev@howxu.cn> */
    private record HashCountingRequirement(RequirementType<HashCountingRequirement> type, AtomicInteger hashes) implements MachineRequirement {
        @Override public IOType io() { return IOType.INPUT; }
        @Override public int hashCode() { hashes.incrementAndGet(); return System.identityHashCode(hashes); }
    }
}
