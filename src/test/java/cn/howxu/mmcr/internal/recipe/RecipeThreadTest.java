package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.compat.mekanism.MekanismFailureReasons;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineAppearanceSpec;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.PortTierRequirementSpec;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.ParallelTier;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import cn.howxu.mmcr.compat.mekanism.MekanismBridgeBootstrap;
import cn.howxu.mmcr.compat.mekanism.MekanismRecipeTypes;
import cn.howxu.mmcr.compat.mekanism.loaded.HeatPortCapability;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedHeatRequirement;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.multiblock.ModuleConnectionStatus;
import cn.howxu.mmcr.internal.port.IOPortKind;
import cn.howxu.mmcr.internal.runtime.RecipeCommitLedger;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.internal.tile.FactorySchedulerBlockEntity;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.ParallelControllerBlockEntity;
import cn.howxu.mmcr.registry.ModBlockEntities;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.registry.ModItems;
import cn.howxu.mmcr.registry.PortKinds;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import com.mojang.serialization.Codec;
import mekanism.common.capabilities.heat.BasicHeatCapacitor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.beginLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.craftingRuntime;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

/** Admission, direct continuation and live IO through the attached recipe slot.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class RecipeThreadTest {
    private ServerThreadTestScope thread;
    private ServerLevel level;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @BeforeEach void open() throws Exception { thread = ServerThreadTestScope.open(); }

    @AfterEach void close() throws Exception {
        try {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            RecipeRegistry.clearForTesting();
        } finally { thread.close(); }
    }

    private RecipeTestMachine form(int slots, RecipeBehavior behavior) throws Exception {
        var cell = RecipeTestMachine.form("recipe_thread", slots, behavior);
        level = cell.level();
        cell.installWorkers(MachineAsyncCoordinator.forTesting(Runnable::run));
        cell.stock(Items.IRON_INGOT, 2);
        cell.energy().energyStorage().setAmount(100);
        return cell;
    }

    private static void shareInput(RecipeTestMachine cell) {
        RuntimeTestFixtures.formNeighbor(cell.owner(), MMCR.id("thread_input_peer"), BlockPos.ZERO.east(2), cell.input());
    }

    private static List<Boolean> submit(MachineControllerBlockEntity owner, MachineRecipe recipe) {
        var receipts = new ArrayList<Boolean>();
        owner.submitRecipeCandidate(materialMatch(owner, recipe), receipts::add);
        return receipts;
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void cancelled_candidates_release_the_slot_and_continue_the_same_collection(boolean acceptSecond) throws Exception {
        var ids = new ArrayList<String>();
        var cell = form(0, RecipeBehavior.builder().beforeStart(context -> {
            ids.add(context.recipeId().getPath());
            if (!acceptSecond || ids.size() == 1) context.cancel();
        }).build());
        for (var id : List.of("b_alternative", "a_preferred")) {
            RecipeRegistry.registerStatic(cell.recipe(id, 20, item(Items.IRON_INGOT), new EnergyRequirement(7)));
        }
        runLevelTick(level);
        endLevelTick(level);
        assertThat(ids).containsExactly("a_preferred", "b_alternative");
        assertThat(cell.owner().recipeRuntime().collectionsForTesting()).isOne();
        assertThat(cell.owner().recipeRuntime().freeSlots()).isEqualTo(acceptSecond ? 0 : 1);
        assertThat(craftingRuntime(cell.owner()).failure()).isNull();
        assertThat(cell.active()).hasSize(acceptSecond ? 1 : 0);
        assertThat(cell.input().itemHandler().amount(0)).isEqualTo(acceptSecond ? 1 : 2);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(100);
        if (acceptSecond) assertThat(cell.active().getFirst().recipe().id()).isEqualTo(MMCR.id("b_alternative"));
    }

    @ParameterizedTest @CsvSource({"0,unchanged", "1,unchanged", "0,isolation", "1,isolation",
            "0,linked", "1,linked", "0,module", "1,module"})
    void before_start_may_restore_isolation_but_cannot_mask_other_binding_changes(int slots, String change) throws Exception {
        var calls = new AtomicInteger();
        var cell = form(slots, RecipeBehavior.builder().beforeStart(context -> {
            if (calls.incrementAndGet() != 1 || change.equals("unchanged")) return;
            var owner = context.machineContext().controller();
            var input = (IOPortBlockEntity) level.getBlockEntity(owner.getBlockPos().east());
            input.setInputIsolated(true); owner.onInputIsolationChanged();
            input.setInputIsolated(false); owner.onInputIsolationChanged();
            var components = owner.componentRuntime();
            if (change.equals("linked")) {
                var original = components.linkedPortPositions();
                components.replaceLinkedPortPositions(Set.of(BlockPos.ZERO.east(99)));
                components.replaceLinkedPortPositions(original);
            } else if (change.equals("module")) {
                var status = components.moduleConnectionStatus();
                int installed = components.installedModuleCount();
                components.replaceModuleConnectionState(ModuleConnectionStatus.connected(MMCR.id("hook_host")), 1);
                components.replaceModuleConnectionState(status, installed);
            }
        }).build());
        var owner = cell.owner();
        owner.setFullyInputIsolated(true);
        var linked = owner.componentRuntime().linkedPortPositions();
        var modules = owner.componentRuntime().moduleConnectionStatus();
        var source = cell.recipe("state_round_trip", 20, item(Items.IRON_INGOT));
        var before = owner.executionRuntimeSnapshot();
        long isolation = owner.componentRuntime().inputIsolationChangeVersion();
        var receipts = submit(owner, source);
        endLevelTick(level);
        boolean accepted = change.equals("unchanged") || change.equals("isolation");
        assertThat(calls).hasValue(1);
        assertThat(cell.input().isInputIsolated()).isFalse();
        assertThat(owner.componentRuntime().linkedPortPositions()).isEqualTo(linked);
        assertThat(owner.componentRuntime().moduleConnectionStatus()).isEqualTo(modules);
        var after = owner.executionRuntimeSnapshot();
        assertThat(receipts).as("state %d→%d; isolation changes %d; iron %d; free %d", before.stateVersion(), after.stateVersion(),
                owner.componentRuntime().inputIsolationChangeVersion() - isolation, cell.input().itemHandler().amount(0), owner.recipeRuntime().freeSlots())
                .containsExactly(accepted);
        assertThat(cell.input().itemHandler().amount(0)).isEqualTo(accepted ? 1 : 2);
        if (!accepted) {
            assertThat(cell.active()).isEmpty();
            assertThat(owner.recipeRuntime().freeSlots()).isOne();
            assertThat(submit(owner, source)).containsExactly(true);
            assertThat(calls).hasValue(2);
        }
        assertThat(cell.active()).singleElement().satisfies(lane -> assertThat(lane.recipe()).isEqualTo(source));
        assertThat(cell.input().itemHandler().amount(0)).isOne();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void losing_the_tail_slot_inside_before_start_cannot_charge_its_inputs(boolean shrink) throws Exception {
        var attempts = new ArrayList<String>();
        var cell = form(1, RecipeBehavior.builder().beforeStart(c -> {
            attempts.add(c.recipeId().getPath());
            if (shrink && c.recipeId().equals(MMCR.id("tail"))) {
                c.machineContext().controller().getFactoryController().itemHandler().extractItem(0, 1, false);
            }
        }).build());
        cell.owner().getFactoryController().itemHandler().setContents(0, new ItemStack(ModItems.THREAD_DISPERSER.get()), 1);
        var base = cell.recipe("head", 20, item(Items.IRON_INGOT), new EnergyRequirement(7));
        var tail = cell.recipe("tail", 20, item(Items.IRON_INGOT), new EnergyRequirement(7));
        assertThat(submit(cell.owner(), base)).containsExactly(true);
        var retained = cell.active().getFirst().activeRecipe();
        assertThat(submit(cell.owner(), tail)).containsExactly(!shrink);
        assertThat(attempts).containsExactly("head", "tail");
        assertThat(cell.input().itemHandler().amount(0)).isEqualTo(shrink ? 1 : 0);
        runLevelTick(level); endLevelTick(level);
        assertThat(cell.active()).hasSize(shrink ? 1 : 2);
        assertThat(cell.active().getFirst().activeRecipe()).isSameAs(retained);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(shrink ? 93 : 86);
    }

    @ParameterizedTest @ValueSource(strings = {"domain", "catalog", "pause-in-flight", "pause-settled"})
    void a_rejected_shared_start_cannot_take_the_next_owners_payment(String change) throws Exception {
        var cell = form(0, RecipeBehavior.defaults());
        shareInput(cell);
        var owner = cell.owner();
        var old = cell.recipe("obsolete_start", 20, item(Items.IRON_INGOT));
        var replacement = cell.recipe("current_start", 20, item(Items.IRON_INGOT));
        RecipeRegistry.replaceDynamic(Map.of(old.id(), old, replacement.id(), replacement));
        var receipts = submit(owner, old);
        assertThat(receipts).isEmpty();
        switch (change) {
            case "domain" -> {
                var before = owner.resourceDomain();
                RuntimeTestFixtures.formNeighbor(owner, MMCR.id("thread_energy_peer"), BlockPos.ZERO.south(2), cell.energy());
                assertThat(owner.resourceDomain()).isNotEqualTo(before);
            }
            case "catalog" -> RecipeRegistry.replaceDynamic(Map.of(replacement.id(), replacement));
            case "pause-in-flight", "pause-settled" -> { cell.signal(true); cell.signal(false); }
        }
        if (!change.equals("pause-in-flight")) endLevelTick(level);
        var fresh = submit(owner, replacement);
        var beforeSettlement = List.copyOf(fresh);
        assertThat(cell.input().itemHandler().amount(0)).isEqualTo(2);
        endLevelTick(level); endLevelTick(level);
        assertSoftly(soft -> {
            soft.assertThat(receipts).as("obsolete receipt").containsExactly(false);
            soft.assertThat(beforeSettlement).as("replacement queued").isEmpty();
            soft.assertThat(fresh).as("replacement paid").containsExactly(true);
            soft.assertThat(craftingRuntime(owner).recipe()).isEqualTo(replacement);
            soft.assertThat(cell.input().itemHandler().amount(0)).isOne();
        });
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void changing_the_catalog_inside_before_start_cannot_pay_the_obsolete_successor(boolean replace) throws Exception {
        var starts = new AtomicInteger();
        var updated = new AtomicReference<MachineRecipe>();
        var cell = form(0, RecipeBehavior.builder().beforeStart(context -> {
            if (starts.incrementAndGet() == 2) RecipeRegistry.replaceDynamic(replace ? Map.of(updated.get().id(), updated.get()) : Map.of());
        }).build());
        var old = cell.recipe("changing_successor", 1, item(Items.IRON_INGOT), new EnergyRequirement(7));
        updated.set(cell.recipe("changing_successor", 20, item(Items.IRON_INGOT), new EnergyRequirement(3)));
        RecipeRegistry.replaceDynamic(Map.of(old.id(), old));
        assertThat(submit(cell.owner(), old)).containsExactly(true);
        runLevelTick(level);
        long searches = cell.owner().recipeRuntime().collectionsForTesting();
        runLevelTick(level); endLevelTick(level);
        assertThat(starts).hasValue(2);
        assertThat(cell.active()).isEmpty();
        assertThat(cell.owner().recipeRuntime().collectionsForTesting()).isEqualTo(searches);
        assertThat(cell.output().itemHandler().amount(0)).isOne();
        assertThat(cell.input().itemHandler().amount(0)).isOne();
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(93);
        runLevelTick(level);
        assertThat(cell.active()).hasSize(replace ? 1 : 0);
        assertThat(cell.input().itemHandler().amount(0)).isEqualTo(replace ? 0 : 1);
        if (replace) assertThat(cell.active().getFirst().recipe()).isEqualTo(updated.get());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void selecting_another_pool_discards_pending_or_paid_work_but_never_refunds_spent_material(boolean paid) throws Exception {
        var first = MMCR.id("thread_pool_machine"); var second = MMCR.id("thread_other_pool");
        MachineDefinitions.beginRegistryPhase();
        if (MachineDefinitions.getRegistration(first) == null) {
            MachineDefinitions.register(MachineRegistration.builder(first).recipePoolIds(List.of(first, second)).build());
        }
        var cell = RecipeTestMachine.form(first.getPath(), 0, RecipeBehavior.defaults());
        level = cell.level(); cell.installWorkers(MachineAsyncCoordinator.forTesting(Runnable::run));
        shareInput(cell); cell.stock(Items.IRON_INGOT, 3);
        var a = cell.recipe("pool_a_source", 1, item(Items.IRON_INGOT));
        var b = RecipeTestSupport.create(MMCR.id("pool_b_source"), second, 20, List.of(item(Items.IRON_INGOT)), List.of());
        RecipeRegistry.replaceDynamic(Map.of(a.id(), a, b.id(), b), ignored -> true);
        var receipts = submit(cell.owner(), a);
        assertThat(receipts).isEmpty();
        if (paid) { endLevelTick(level); assertThat(receipts).containsExactly(true); }
        assertThat(cell.owner().selectRecipePool(second)).isTrue();
        endLevelTick(level); endLevelTick(level);
        assertThat(receipts).containsExactly(paid);
        assertThat(cell.active()).isEmpty();
        assertThat(cell.input().itemHandler().amount(0)).isEqualTo(paid ? 2 : 3);
        var discovery = cell.owner().recipeRuntime();
        int free = discovery.freeSlots();
        boolean remembersFirst = discovery.occupied(a.id());
        long collections = discovery.collectionsForTesting();
        cell.owner().notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.IRON_INGOT);
        runLevelTick(level); endLevelTick(level);
        assertSoftly(soft -> {
            soft.assertThat(free).as("empty after pool change").isOne();
            soft.assertThat(remembersFirst).as("retired pool A slot").isFalse();
            soft.assertThat(discovery.collectionsForTesting()).isGreaterThan(collections);
            soft.assertThat(craftingRuntime(cell.owner()).recipe()).isEqualTo(b);
            soft.assertThat(cell.input().itemHandler().amount(0)).isEqualTo(paid ? 1 : 2);
            soft.assertThat(cell.output().itemHandler().amount(0)).isZero();
        });
    }

    @Test void an_owner_without_a_server_world_cannot_schedule_a_search() {
        var owner = TestBootstrap.newController();
        assertThat(owner.getLevel()).isNotInstanceOf(ServerLevel.class);
        owner.recipeRuntime().changed(Reason.INPUT_AVAILABLE);
        assertThat(owner.recipeRuntime().collectionsForTesting()).isZero();
        assertThat(owner.recipeRuntime().submissionsForTesting()).isZero();
        assertThat(craftingRuntime(owner).active()).isFalse();
    }

    @ParameterizedTest @ValueSource(strings = {"copy", "plan", "fifo-plan"})
    void extension_failure_before_payment_releases_its_claim_and_allows_another_candidate(String boundary) throws Exception {
        try (var ignored = RequirementHandlerRegistry.openTestScope()) {
            RequirementHandlerRegistry.register(FaultRequirement.TYPE);
            var callbacks = new AtomicInteger();
            var cell = form(0, RecipeBehavior.builder().beforeStart(c -> callbacks.incrementAndGet()).build());
            if (boundary.equals("fifo-plan")) shareInput(cell);
            var fault = new FaultRequirement();
            var source = cell.recipe("exception_source", 20, item(Items.IRON_INGOT), fault);
            var match = materialMatch(cell.owner(), source);
            var initial = craftingRuntime(cell.owner()).ledger().state();
            var receipts = new ArrayList<Boolean>();
            var fires = new AtomicInteger();
            Runnable fail = () -> { fires.incrementAndGet(); throw new IllegalStateException("injected " + boundary); };
            if (boundary.equals("copy")) fault.copy = fail;
            if (boundary.equals("plan")) fault.plan = fail;
            cell.owner().submitRecipeCandidate(match, receipts::add);
            if (boundary.equals("fifo-plan")) { assertThat(receipts).isEmpty(); fault.plan = fail; }
            var escaped = catchThrowable(() -> endLevelTick(level));
            endLevelTick(level);
            assertThat(fires).hasValue(1);
            int free = cell.owner().recipeRuntime().freeSlots();
            assertThat(craftingRuntime(cell.owner()).ledger().state()).isEqualTo(initial);
            assertThat(cell.input().itemHandler().amount(0)).isEqualTo(2);
            assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(100);
            var other = cell.recipe("after_fault", 20, item(Items.IRON_INGOT));
            var accepted = submit(cell.owner(), other);
            endLevelTick(level);
            assertSoftly(soft -> {
                soft.assertThat(escaped).as("a failed price must not abort Post").isNull();
                soft.assertThat(receipts).as("failed request").containsExactly(false);
                soft.assertThat(free).as("claim released").isOne();
                soft.assertThat(accepted).as("independent next candidate").containsExactly(true);
                soft.assertThat(callbacks).hasValue(boundary.equals("copy") ? 1 : 2);
                soft.assertThat(cell.input().itemHandler().amount(0)).isOne();
            });
        }
    }

    @ParameterizedTest @ValueSource(strings = {"copy", "plan"})
    void a_fault_pricing_the_successor_never_replays_or_loses_the_delivered_batch(String boundary) throws Exception {
        try (var ignored = RequirementHandlerRegistry.openTestScope()) {
            RequirementHandlerRegistry.register(FaultRequirement.TYPE);
            var starts = new AtomicInteger(); var finishes = new AtomicInteger(); var fires = new AtomicInteger();
            var cell = form(0, RecipeBehavior.builder().beforeStart(c -> starts.incrementAndGet())
                    .beforeFinish(c -> finishes.incrementAndGet()).build());
            var fault = new FaultRequirement();
            var source = cell.recipe("exception_continuation", 1, item(Items.IRON_INGOT), new EnergyRequirement(7), fault);
            RecipeRegistry.registerStatic(source);
            assertThat(submit(cell.owner(), source)).containsExactly(true);
            var paid = craftingRuntime(cell.owner()).ledger();
            runLevelTick(level);
            assertThat(cell.output().itemHandler().amount(0)).isZero();
            Runnable fail = () -> { fires.incrementAndGet(); throw new IllegalStateException("successor " + boundary); };
            if (boundary.equals("copy")) fault.copy = fail; else fault.plan = fail;
            runLevelTick(level); endLevelTick(level);
            assertThat(fires).hasValue(1);
            assertThat(finishes).hasValue(1);
            assertThat(starts).hasValue(boundary.equals("copy") ? 1 : 2);
            assertThat(paid.state().outputPaid()).isTrue();
            assertThat(cell.input().itemHandler().amount(0)).isOne();
            assertThat(cell.output().itemHandler().amount(0)).isOne();
            assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(93);
            assertThat(cell.owner().recipeRuntime().freeSlots()).isOne();
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void an_obsolete_throwing_preparation_does_not_clear_a_new_generation(boolean replace) throws Exception {
        try (var ignored = RequirementHandlerRegistry.openTestScope()) {
            RequirementHandlerRegistry.register(FaultRequirement.TYPE);
            var cell = form(0, RecipeBehavior.builder().beforeStart(c -> {}).build());
            var fault = new FaultRequirement();
            var old = materialMatch(cell.owner(), cell.recipe("obsolete_copy", 20, item(Items.IRON_INGOT), fault));
            var fresh = materialMatch(cell.owner(), cell.recipe("replacement_copy", 20, item(Items.IRON_INGOT)));
            var newer = new ArrayList<Boolean>(); var older = new ArrayList<Boolean>();
            fault.copy = () -> {
                cell.signal(true);
                if (replace) { cell.signal(false); cell.owner().submitRecipeCandidate(fresh, newer::add); }
                throw new IllegalStateException("obsolete copy");
            };
            cell.owner().submitRecipeCandidate(old, older::add);
            endLevelTick(level); endLevelTick(level);
            assertThat(older).containsExactly(false);
            assertThat(newer).isEqualTo(replace ? List.of(true) : List.of());
            assertThat(cell.owner().recipeRuntime().freeSlots()).isEqualTo(replace ? 0 : 1);
            assertThat(cell.input().itemHandler().amount(0)).isEqualTo(replace ? 1 : 2);
            if (replace) assertThat(craftingRuntime(cell.owner()).recipe()).isEqualTo(fresh.recipe());
        }
    }

    /** A real extension whose next copy or plan can fail after the material proof has completed.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private static final class FaultRequirement implements MachineRequirement {
        private Runnable copy, plan;
        private static final RequirementType<FaultRequirement> TYPE = new RequirementType.Definition<>(
                MMCR.id("thread_fault_requirement"), Codec.STRING.fieldOf("type").xmap(id -> new FaultRequirement(), r -> "thread_fault_requirement"),
                (r, ports, context) -> {
                    var action = r.plan; r.plan = null; if (action != null) action.run();
                    return new RequirementPlan(context.requirementIndex(), context.requestedParallelism(), List.of(), null);
                }, r -> { var action = r.copy; r.copy = null; if (action != null) action.run(); return r; });
        @Override public RequirementType<FaultRequirement> type() { return TYPE; }
        @Override public RecipeModifier.IOType io() { return RecipeModifier.IOType.INPUT; }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_native_start_notification_after_the_debit_does_not_allow_a_second_payment(boolean shared) throws Exception {
        var starts = new AtomicInteger();
        var cell = form(0, RecipeBehavior.builder().beforeStart(c -> starts.incrementAndGet()).build());
        if (shared) shareInput(cell);
        var source = cell.recipe("paid_notification", 20, item(Items.IRON_INGOT));
        var match = materialMatch(cell.owner(), source);
        var receipts = new ArrayList<Boolean>();
        var storage = cell.input().itemHandler();
        var backing = storage.getClass().getDeclaredField("storage"); backing.setAccessible(true);
        var slots = backing.get(storage);
        var change = slots.getClass().getDeclaredField("onChange"); change.setAccessible(true);
        var original = (Runnable) change.get(slots);
        change.set(slots, (Runnable) () -> { original.run(); throw new IllegalStateException("native start notification"); });
        try {
            cell.owner().submitRecipeCandidate(match, receipts::add);
            if (shared) assertThat(receipts).isEmpty();
            endLevelTick(level);
        } finally { change.set(slots, original); }
        assertThat(storage.amount(0)).as("first physical debit").isOne();
        var lane = craftingRuntime(cell.owner());
        var firstRecipe = lane.recipe(); var failure = lane.failure(); var paid = lane.ledger().state();
        cell.owner().submitRecipeCandidate(match, receipts::add);
        runLevelTick(level); endLevelTick(level);
        assertSoftly(soft -> {
            soft.assertThat(receipts).as("ownership, duplicate").containsExactly(true, false);
            soft.assertThat(firstRecipe).isEqualTo(source);
            soft.assertThat(paid.phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
            soft.assertThat(failure).isNotNull();
            soft.assertThat(lane.ledger().state()).isEqualTo(paid);
            soft.assertThat(storage.amount(0)).as("no replay of the accepted debit").isOne();
            soft.assertThat(starts).hasValue(1);
        });
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void short_recipes_reprice_actual_parallelism_without_waiting_for_search_workers(boolean factory) throws Exception {
        var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
        var out = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
        var parallel = new ParallelControllerBlockEntity(ParallelTier.PLUS, BlockPos.ZERO.north(),
                ModBlocks.BLOCKS.get(ParallelTier.PLUS.idSuffix()).get().defaultBlockState());
        var blocks = new ArrayList<BlockEntity>(List.of(input, energy, out, parallel));
        if (factory) blocks.add(new FactorySchedulerBlockEntity(BlockPos.ZERO.above(), ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState()));
        var ports = blocks.toArray(BlockEntity[]::new);
        var id = MMCR.id("thread_parallel");
        var machine = new DynamicMachine(id, id.getPath(), RuntimeTestFixtures.portPattern(ports), MachineControllerSpec.defaultsFor(id),
                MachineAppearanceSpec.defaults(), PortRequirementSpec.none(), PortTierRequirementSpec.none(), List.of(), Map.of(), 16, true, factory, 1);
        var owner = RuntimeTestFixtures.formedController(machine, ports);
        var cell = new RecipeTestMachine(owner, input, energy, out);
        level = cell.level();
        var workers = new ArrayDeque<Runnable>(); cell.installWorkers(MachineAsyncCoordinator.forTesting(workers::add));
        var nugget = new ItemStack(Items.GOLD_NUGGET);
        var source = MachineRecipe.fromCanonical(MMCR.id("short_parallel"), id, 2,
                List.of(item(Items.IRON_INGOT), new EnergyRequirement(7), MachineRequirement.itemOutput(nugget)),
                List.of(new MachineOutput.ItemOutput(nugget, 1F)), List.of(), 0, 1, false, true, false, Set.of());
        RecipeRegistry.registerStatic(source);
        cell.stock(Items.IRON_INGOT, 13); energy.energyStorage().setAmount(21);
        assertThat(submit(owner, source)).containsExactly(true);
        assertThat(cell.active().getFirst().parallelism()).isEqualTo(3);
        assertThat(input.itemHandler().amount(0)).isEqualTo(10);
        energy.energyStorage().setAmount(112);
        runLevelTick(level); runLevelTick(level);
        assertThat(out.itemHandler().amount(0)).isZero();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(70);
        runLevelTick(level); endLevelTick(level);
        assertThat(out.itemHandler().amount(0)).isEqualTo(3);
        assertThat(input.itemHandler().amount(0)).isZero();
        assertThat(cell.active().getFirst().parallelism()).isEqualTo(10);
        assertThat(cell.active().getFirst().tickCount()).isZero();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(70);
        energy.energyStorage().setAmount(140);
        runLevelTick(level); runLevelTick(level); runLevelTick(level); endLevelTick(level);
        assertThat(out.itemHandler().resource(0).is(Items.GOLD_NUGGET)).isTrue();
        assertThat(out.itemHandler().amount(0)).isEqualTo(13);
        assertThat(energy.energyStorage().getAmountAsLong()).isZero();
        assertThat(cell.active()).isEmpty();
        assertThat(owner.recipeRuntime().collectionsForTesting()).isZero();
    }

    @Test void removing_a_zero_consumption_start_input_does_not_waive_live_tick_energy() throws Exception {
        var cell = form(0, RecipeBehavior.defaults());
        var mold = new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1,
                ItemStack.EMPTY, 1F, List.of(), DataComponentPredicateSet.EMPTY, 0F);
        var source = cell.recipe("removable_mold", 2, mold, new EnergyRequirement(20));
        assertThat(submit(cell.owner(), source)).containsExactly(true);
        assertThat(cell.input().itemHandler().amount(0)).isEqualTo(2);
        cell.stock(Items.IRON_INGOT, 0);
        beginLevelTick(level, true); cell.energy().energyStorage().setAmount(19); endLevelTick(level);
        var lane = craftingRuntime(cell.owner());
        assertThat(lane.tickCount()).isZero();
        assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(19);
        cell.energy().energyStorage().setAmount(40);
        cell.owner().notifyResourceAvailability(Reason.ENERGY_AVAILABLE, null);
        runLevelTick(level); endLevelTick(level);
        assertThat(lane.tickCount()).isOne(); assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(20);
        runLevelTick(level); runLevelTick(level); endLevelTick(level);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isZero();
        assertThat(cell.output().itemHandler().amount(0)).isOne();
        assertThat(cell.active()).isEmpty();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_live_heat_threshold_gates_output_and_resumes_on_its_own_resource_event(boolean includeEnergy) {
        try (var requirements = RequirementHandlerRegistry.openTestScope(); var outputs = OutputRegistry.openTestScope()) {
            var bridge = MekanismBridgeBootstrap.selectForTesting(true);
            MekanismBridgeBootstrap.installForTesting(bridge);
            bridge.registerRecipeTypes(MekanismRecipeTypes.CHEMICAL, MekanismRecipeTypes.HEAT_TEMPERATURE, MekanismRecipeTypes.HEAT);
            var hot = new HeatProbePort(BlockPos.ZERO.east(), IOType.INPUT);
            var sink = new HeatProbePort(BlockPos.ZERO.west(), IOType.OUTPUT);
            var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
            var id = MMCR.id("thread_live_heat");
            var owner = RuntimeTestFixtures.formedController(new DynamicMachine(id, id.getPath(), RuntimeTestFixtures.portPattern(hot, sink, energy)), hot, sink, energy);
            level = (ServerLevel) owner.getLevel();
            hot.capacitor.setHeat(6000); energy.energyStorage().setAmount(100);
            var rules = new ArrayList<MachineRequirement>(List.of(LoadedHeatRequirement.minimumTemperature(10), LoadedHeatRequirement.outputHeat(5)));
            if (includeEnergy) rules.add(new EnergyRequirement(20));
            var source = RecipeTestSupport.create(MMCR.id("scalar_heat"), id, 20, rules, List.of());
            assertThat(submit(owner, source)).containsExactly(true);
            beginLevelTick(level, true); hot.capacitor.setHeat(0); endLevelTick(level); sink.capacitor.update();
            var lane = craftingRuntime(owner);
            assertThat(lane.tickCount()).isZero();
            assertThat(lane.failure().reason()).isEqualTo(MekanismFailureReasons.HEAT_TEMPERATURE_INSUFFICIENT);
            assertThat(sink.capacitor.getHeat()).isZero(); assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(100);
            hot.capacitor.setHeat(6000);
            owner.notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.IRON_INGOT); runLevelTick(level);
            assertThat(lane.tickCount()).isZero();
            owner.notifyResourceAvailability(Reason.INPUT_AVAILABLE, new CapabilityType(MekanismRecipeTypes.HEAT));
            for (int tick = 1; tick <= 3; tick++) {
                runLevelTick(level); endLevelTick(level); sink.capacitor.update();
                assertThat(lane.tickCount()).isEqualTo(tick);
                assertThat(sink.capacitor.getHeat()).isEqualTo(tick * 5D);
                assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(100L - (includeEnergy ? tick * 20L : 0L));
            }
            assertThat(owner.recipeRuntime().submissionsForTesting()).isZero();
        } finally { MekanismBridgeBootstrap.resetForTesting(); }
    }

    /** Real heat capability with deterministic ambient temperature.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private static final class HeatProbePort extends IOPortBlockEntity {
        private final IOType direction;
        private final BasicHeatCapacitor capacitor = BasicHeatCapacitor.create(300D, () -> 0D, () -> {});
        HeatProbePort(BlockPos pos, IOType direction) {
            super(ModBlockEntities.BES.get(direction == IOType.INPUT ? "item_input_bus" : "item_output_bus").get(), pos,
                    ModBlocks.BLOCKS.get(direction == IOType.INPUT ? "item_input_bus" : "item_output_bus").get().defaultBlockState());
            this.direction = direction;
        }
        @Override public IOType ioType() { return direction; }
        @Override public IOPortKind kind() { return direction == IOType.INPUT ? PortKinds.ITEM_INPUT : PortKinds.ITEM_OUTPUT; }
        @Override public CapabilitySnapshot capabilitySnapshot() { return new CapabilitySnapshot(List.of(new HeatPortCapability(capacitor, direction))); }
    }
}
