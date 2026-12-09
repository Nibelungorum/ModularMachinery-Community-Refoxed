package cn.howxu.mmcr.internal.async;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.MachineWorkMode;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.beginLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.craftingRuntime;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** Observes controller lifecycle changes at the material, processing and delivery boundaries.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class ControllerLifecycleIntegrationTest {
    private ServerThreadTestScope thread;
    private ServerLevel level;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap(); TestBootstrap.bootstrapCapabilities(); ConfigTestSupport.ensureServerConfigLoaded();
    }
    @BeforeEach void open() throws Exception { thread = ServerThreadTestScope.open(); }
    @AfterEach void close() throws Exception {
        if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        RecipeRegistry.clearForTesting(); thread.close();
    }

    private RecipeTestMachine form(int slots, RecipeBehavior behavior) throws Exception {
        var cell = RecipeTestMachine.form("controller_lifecycle", slots, behavior);
        level = cell.level(); cell.installWorkers(MachineAsyncCoordinator.forTesting(Runnable::run));
        return cell;
    }
    private static MachineRecipe fund(RecipeTestMachine cell, int copies, int duration) {
        cell.stock(Items.IRON_INGOT, copies); cell.energy().energyStorage().setAmount(100);
        return cell.recipe("work_mode_iron", duration, item(Items.IRON_INGOT), new EnergyRequirement(7));
    }
    private static void start(RecipeTestMachine cell, MachineRecipe recipe) {
        var receipts = new ArrayList<Boolean>();
        cell.owner().submitRecipeCandidate(materialMatch(cell.owner(), recipe), receipts::add);
        endLevelTick(cell.level());
        assertThat(receipts).containsExactly(true);
    }

    @Test void full_machine_ignores_events_twentieth_tick_and_lazy_and_does_not_replay_them_at_release() throws Exception {
        var cell = form(0, RecipeBehavior.defaults());
        cell.stock(Items.IRON_INGOT, 2);
        var source = cell.recipe("iron_timer", 200, item(Items.IRON_INGOT));
        RecipeRegistry.registerStatic(source); runLevelTick(level);
        var search = cell.owner().recipeRuntime();
        assertThat(search.freeSlots()).isZero();
        for (int tick = 1; tick <= 60; tick++) {
            cell.owner().notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.REDSTONE); runLevelTick(level);
        }
        var lane = craftingRuntime(cell.owner()); assertThat(lane.recipe()).isEqualTo(source);
        lane.invalidate(); cell.owner().syncRecipeRuntimeFailure(lane);
        runLevelTick(level);
        assertThat(search.freeSlots()).isOne(); assertThat(search.collectionsForTesting()).isOne();
        assertThat(search.submissionsForTesting()).isOne(); assertThat(search.slotPlacementsForTesting()).isOne();
        assertThat(cell.input().itemHandler().amount(0)).isOne();
    }

    @Test void legacy_config_values_do_not_change_the_payment_boundary_or_replace_the_paid_process() throws Exception {
        var setting = ServerConfig.MACHINE_WORK_MODE;
        var previous = setting.get();
        try {
            var cell = form(0, RecipeBehavior.defaults());
            RuntimeTestFixtures.formNeighbor(cell.owner(), MMCR.id("legacy_energy_peer"), BlockPos.ZERO.south(2), cell.energy());
            start(cell, fund(cell, 1, 20));
            var lane = craftingRuntime(cell.owner());
            var paid = lane.activeRecipe();
            int ticks = 0;
            for (var value : MachineWorkMode.values()) {
                setting.set(value);
                beginLevelTick(level, true);
                cell.owner().serverTick(); cell.owner().runtimeSnapshot();
                assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(100L - ticks * 7L);
                endLevelTick(level); endLevelTick(level);
                assertThat(lane.activeRecipe()).isSameAs(paid);
                assertThat(lane.tickCount()).isEqualTo(++ticks);
                assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(100L - ticks * 7L);
                assertThat(cell.input().itemHandler().amount(0)).isZero();
            }
        } finally { setting.set(previous); }
    }

    @ParameterizedTest @ValueSource(strings = {"frozen", "removed", "replaced", "unloaded", "ports", "late"})
    void only_a_loaded_running_owner_can_pay_at_the_level_boundary(String state) throws Exception {
        var cell = form(0, RecipeBehavior.defaults()); var source = fund(cell, 1, 20);
        start(cell, source);
        var lane = craftingRuntime(cell.owner()); var ledger = lane.ledger(); long payments = ledger.state().paidAttempts();
        beginLevelTick(level, !state.equals("frozen"));
        cell.owner().serverTick(); assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(100);
        switch (state) {
            case "removed" -> cell.owner().setRemoved();
            case "replaced" -> RuntimeTestFixtures.replaceBlockEntity(cell.owner(), RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO));
            case "unloaded" -> LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            case "ports" -> cell.owner().componentRuntime().replaceComponents(List.of());
            case "late" -> beginLevelTick(level, true); // Missed Post: one current payment, no backfill, no ticker permit.
        }
        endLevelTick(level); endLevelTick(level);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(state.equals("late") ? 93 : 100);
        assertThat(ledger.state().paidAttempts()).isEqualTo(payments + (state.equals("late") ? 1 : 0));
        if (state.equals("frozen")) {
            runLevelTick(level); assertThat(lane.tickCount()).isOne(); assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(93);
        }
    }

    @Test void async_main_step_precedes_fifo_payment_in_the_same_post() throws Exception {
        var events = new ArrayList<String>(); var cell = form(0, RecipeBehavior.defaults());
        RuntimeTestFixtures.formNeighbor(cell.owner(), MMCR.id("mode_iron_peer"), BlockPos.ZERO.east(2), cell.input());
        var source = fund(cell, 1, 20);
        beginLevelTick(level, true);
        cell.owner().submitRecipeCandidate(materialMatch(cell.owner(), source), paid -> events.add("receipt:" + paid));
        var async = MachineAsyncCoordinator.get(level);
        async.submitMainThread(new MachineAsyncCoordinator.TaskKey(BlockPos.ZERO.east(9), level.getGameTime()),
                new MainThreadStep.TestStep(() -> events.add("main:" + cell.input().itemHandler().amount(0))), null, MachineAsyncCoordinator.TaskHooks.defaults());
        assertThat(events).isEmpty(); endLevelTick(level); endLevelTick(level);
        assertThat(events).containsExactly("main:1", "receipt:true"); assertThat(cell.input().itemHandler().amount(0)).isZero();
    }

    @ParameterizedTest @ValueSource(strings = {"pause", "reset", "destroyed", "discard", "unload"})
    void lifecycle_change_cancels_an_already_ready_main_step(String action) throws Exception {
        var cell = form(0, RecipeBehavior.defaults());
        var commits = new AtomicInteger(); var coordinator = MachineAsyncCoordinator.get(level);
        assertThat(coordinator.submit(new MachineAsyncCoordinator.TaskKey(cell.owner().getBlockPos(), level.getGameTime()), ignored ->
                AsyncContinuation.Yield.mainThread(new MainThreadStep.TestStep(commits::incrementAndGet), result -> context -> AsyncContinuation.Yield.complete()))).isTrue();
        assertThat(coordinator.hasPendingMainStepForTesting()).isTrue();
        switch (action) {
            case "pause" -> cell.signal(true);
            case "reset" -> cell.owner().invalidateFormedStructure();
            case "destroyed" -> cell.owner().onMachineDestroyed();
            case "discard" -> MachineAsyncCoordinator.discard(level);
            case "unload" -> LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        }
        coordinator.pumpMainThreadSteps(); assertThat(commits).hasValue(0);
    }

    @ParameterizedTest @ValueSource(strings = {"pause", "reset", "removed", "replaced", "pool", "unchanged"})
    void a_late_discovery_cannot_pay_the_wrong_generation_or_start_twice(String action) throws Exception {
        var starts = new AtomicInteger(); var pool = MMCR.id("mode_pool_a"); var other = MMCR.id("mode_pool_b");
        MachineDefinitions.beginRegistryPhase();
        if (MachineDefinitions.getRegistration(pool) == null) MachineDefinitions.register(MachineRegistration.builder(pool).recipePoolIds(List.of(pool, other)).build());
        var cell = RecipeTestMachine.form(pool.getPath(), 0, RecipeBehavior.builder().beforeStart(c -> starts.incrementAndGet()).build());
        level = cell.level(); var owner = cell.owner(); var source = fund(cell, 1, 20); RecipeRegistry.registerStatic(source);
        var waiting = new ArrayDeque<Runnable>(); cell.installWorkers(MachineAsyncCoordinator.forTesting(waiting::add));
        runLevelTick(level); assertThat(waiting).isNotEmpty(); assertThat(starts).hasValue(0);
        var old = waiting.removeFirst();
        switch (action) {
            case "pause" -> cell.signal(true);
            case "reset" -> owner.invalidateFormedStructure();
            case "removed" -> owner.setRemoved();
            case "replaced" -> RuntimeTestFixtures.replaceBlockEntity(owner, RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO));
            case "pool" -> { assertThat(owner.selectRecipePool(other)).isTrue(); }
        }
        old.run(); cell.drain(waiting);
        boolean legal = action.equals("unchanged");
        assertThat(starts).hasValue(legal ? 1 : 0); assertThat(cell.active()).hasSize(legal ? 1 : 0);
        assertThat(cell.input().itemHandler().amount(0)).isEqualTo(legal ? 0 : 1); assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(100);
        if (action.equals("pause") || action.equals("pool")) {
            if (action.equals("pause")) cell.signal(false); else assertThat(owner.selectRecipePool(pool)).isTrue();
            owner.notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.IRON_INGOT); runLevelTick(level); cell.drain(waiting);
            assertThat(starts).hasValue(1); assertThat(cell.input().itemHandler().amount(0)).isZero(); assertThat(craftingRuntime(owner).recipe()).isEqualTo(source);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"pause", "reset"})
    void a_prepared_shared_start_does_not_write_after_lifecycle_interruption(String action) throws Exception {
        var starts = new AtomicInteger(); var cell = form(1, RecipeBehavior.builder().beforeStart(c -> starts.incrementAndGet()).build());
        RuntimeTestFixtures.formNeighbor(cell.owner(), MMCR.id("mode_shared_start"), BlockPos.ZERO.east(2), cell.input());
        var source = fund(cell, 1, 20); var receipts = new ArrayList<Boolean>();
        cell.owner().submitRecipeCandidate(materialMatch(cell.owner(), source), receipts::add);
        assertThat(starts).hasValue(1); assertThat(receipts).isEmpty();
        if (action.equals("pause")) cell.signal(true); else cell.owner().invalidateFormedStructure();
        endLevelTick(level); endLevelTick(level);
        assertThat(receipts).containsExactly(false); assertThat(cell.active()).isEmpty(); assertThat(cell.input().itemHandler().amount(0)).isOne();
    }

    @Test void local_hooks_and_the_single_paid_recipe_callback_remain_ordered() throws Exception {
        var events = new ArrayList<String>();
        var cell = form(0, RecipeBehavior.builder().preServerTick(c -> events.add("pre"))
                .postServerTick(c -> events.add("post")).recipeTick(c -> events.add("recipe")).build());
        start(cell, fund(cell, 1, 20)); events.clear();
        beginLevelTick(level, true); for (int i = 0; i < 1000; i++) cell.owner().serverTick();
        endLevelTick(level); endLevelTick(level);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(93); assertThat(craftingRuntime(cell.owner()).tickCount()).isOne();
        // The public hooks used to surround the recipe callback. A change in driver alone is not permission to reorder them.
        assertThat(events).containsExactly("pre", "recipe", "post");
    }

    @Test void frozen_or_paused_paid_lane_does_not_repeat_a_callback_and_resumes_once() throws Exception {
        var ticks = new AtomicInteger(); var cell = form(0, RecipeBehavior.builder().recipeTick(c -> ticks.incrementAndGet()).build());
        start(cell, fund(cell, 1, 20));
        cell.signal(true); runLevelTick(level); endLevelTick(level); assertThat(ticks).hasValue(0);
        cell.signal(false); beginLevelTick(level, false); cell.owner().serverTick(); endLevelTick(level); assertThat(ticks).hasValue(0);
        runLevelTick(level); endLevelTick(level); assertThat(ticks).hasValue(1);
        assertThat(craftingRuntime(cell.owner()).tickCount()).isOne(); assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(93);
    }

    @ParameterizedTest @ValueSource(ints = {0, 1})
    void start_tick_finish_and_direct_restart_need_no_receipt_worker(int slots) throws Exception {
        var events = new ArrayList<String>(); var server = Thread.currentThread();
        var cell = form(slots, RecipeBehavior.builder().beforeStart(c -> {
            assertThat(Thread.currentThread()).isSameAs(server); events.add("start");
        }).recipeTick(c -> events.add("tick")).beforeFinish(c -> events.add("finish")).build());
        var peer = RuntimeTestFixtures.formNeighbor(cell.owner(), MMCR.id("mode_budget_peer"), BlockPos.ZERO.south(2), cell.energy());
        var source = fund(cell, 3, 1); RecipeRegistry.registerStatic(source);
        var peerSource = RecipeTestSupport.create(MMCR.id("peer_energy"), peer.currentRecipePoolId(), 20,
                List.of(new EnergyRequirement(3)), List.of());
        var other = new ArrayList<Boolean>(); peer.submitRecipeCandidate(materialMatch(peer, peerSource), other::add);
        start(cell, source); assertThat(other).containsExactly(true);
        var waiting = new ArrayDeque<Runnable>(); cell.installWorkers(MachineAsyncCoordinator.forTesting(waiting::add));
        MachineAsyncCoordinator.get(level).submit(new MachineAsyncCoordinator.TaskKey(BlockPos.ZERO.east(100), 0L), ignored -> AsyncContinuation.Yield.complete());
        long submissions = cell.owner().recipeRuntime().submissionsForTesting();
        for (int round = 1; round <= 2; round++) {
            runLevelTick(level); endLevelTick(level); assertThat(cell.active().getFirst().tickCount()).isOne();
            assertThat(cell.output().itemHandler().amount(0)).isEqualTo(round - 1L);
            runLevelTick(level); endLevelTick(level); assertThat(cell.active().getFirst().tickCount()).isZero();
            assertThat(cell.input().itemHandler().amount(0)).isEqualTo(2L - round);
            assertThat(cell.output().itemHandler().amount(0)).isEqualTo(round);
        }
        assertThat(events).containsExactly("start", "tick", "finish", "start", "tick", "finish", "start");
        assertThat(craftingRuntime(peer).tickCount()).isEqualTo(4);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(100 - 14 - 4 * 3);
        assertThat(cell.owner().recipeRuntime().submissionsForTesting()).isEqualTo(submissions);
        assertThat(waiting).isNotEmpty(); cell.drain(waiting); assertThat(events).hasSize(7);
    }

    @Test void denied_last_recipe_leaves_its_iron_and_searches_for_the_funded_alternative_next_tick() throws Exception {
        var cell = form(0, RecipeBehavior.defaults()); var first = fund(cell, 2, 1);
        var second = cell.recipe("mode_alternative", 20, item(Items.IRON_INGOT), new EnergyRequirement(3));
        RecipeRegistry.registerStatic(first); RecipeRegistry.registerStatic(second);
        start(cell, first); runLevelTick(level); cell.energy().energyStorage().setAmount(3);
        long before = cell.owner().recipeRuntime().collectionsForTesting();
        runLevelTick(level); endLevelTick(level);
        assertThat(cell.output().itemHandler().amount(0)).isOne(); assertThat(cell.input().itemHandler().amount(0)).isOne();
        assertThat(cell.active()).isEmpty(); assertThat(craftingRuntime(cell.owner()).failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
        assertThat(cell.owner().recipeRuntime().collectionsForTesting()).isEqualTo(before);
        runLevelTick(level); assertThat(craftingRuntime(cell.owner()).recipe()).isEqualTo(second);
        assertThat(cell.owner().recipeRuntime().collectionsForTesting()).isEqualTo(before + 1);
        assertThat(cell.input().itemHandler().amount(0)).isZero(); assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(3);
        runLevelTick(level); assertThat(cell.energy().energyStorage().getAmountAsLong()).isZero();
    }

    @ParameterizedTest @ValueSource(strings = {"equivalent", "changed", "removed"})
    void pause_preserves_a_paid_finish_and_its_successor_uses_only_current_catalog_and_modifiers(String change) throws Exception {
        var cell = form(0, RecipeBehavior.defaults()); var source = fund(cell, 2, 1);
        RecipeRegistry.replaceDynamic(Map.of(source.id(), source)); start(cell, source); runLevelTick(level);
        var components = cell.owner().componentRuntime(); components.replaceLinkedPortPositions(Set.of(BlockPos.ZERO.east(8)));
        components.setAllowedModifierIds(Set.of(ResourceLocation.parse("current_energy")));
        components.replaceModifiers(Map.of("current_energy", List.of(MachineModifier.numeric("energy", "input", 2D, "multiply", false))));
        cell.signal(true); runLevelTick(level);
        var replacement = cell.recipe(source.id().getPath(), change.equals("changed") ? 20 : 1, item(Items.IRON_INGOT), new EnergyRequirement(7));
        var extra = cell.recipe("mode_added", 20, item(Items.DIAMOND));
        RecipeRegistry.replaceDynamic(change.equals("removed") ? Map.of(extra.id(), extra) : Map.of(extra.id(), extra, replacement.id(), replacement));
        assertThat(cell.output().itemHandler().amount(0)).isZero(); assertThat(cell.input().itemHandler().amount(0)).isOne();
        cell.signal(false); runLevelTick(level); endLevelTick(level);
        assertThat(cell.output().itemHandler().amount(0)).isOne(); assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(93);
        if (change.equals("removed")) {
            runLevelTick(level); assertThat(cell.active()).isEmpty(); assertThat(cell.input().itemHandler().amount(0)).isOne();
        } else {
            assertThat(craftingRuntime(cell.owner()).recipe()).isEqualTo(replacement); assertThat(cell.input().itemHandler().amount(0)).isZero();
            runLevelTick(level); assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(79);
        }
    }
}
