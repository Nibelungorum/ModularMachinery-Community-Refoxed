package cn.howxu.mmcr.internal.async;

import net.neoforged.neoforge.transfer.item.ItemResource;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.level.LevelType;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.api.facade.machine.MachineAdapters;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.runtime.FactoryRuntime;
import cn.howxu.mmcr.internal.runtime.PatternStartReservation;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.registry.ModItems;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.api.recipe.requirement.PositionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.TimeRequirement;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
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
import java.util.Queue;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** Verifies factory lane scheduling through the asynchronous execution chain.
 * @author howxu <dev@howxu.cn>
 */
class AsyncFactoryExecutionTest {
    private ServerLevel level;
    private ServerThreadTestScope thread;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap(); TestBootstrap.bootstrapCapabilities(); ConfigTestSupport.ensureServerConfigLoaded();
    }
    @BeforeEach void setup() throws Exception { thread = ServerThreadTestScope.open(); }
    @AfterEach void cleanup() throws Exception {
        if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        RecipeRegistry.clearForTesting();
        thread.close();
    }

    private RecipeTestMachine form(int slots, RecipeBehavior behavior) throws Exception {
        var cell = RecipeTestMachine.form("async_factory", slots, behavior);
        level = cell.level();
        cell.installWorkers(MachineAsyncCoordinator.forTesting(Runnable::run));
        return cell;
    }

    private static List<MachineRecipe> recipes(RecipeTestMachine cell, int count, int duration) {
        var sources = new ArrayList<MachineRecipe>();
        for (int i = 0; i < count; i++) {
            var recipe = cell.recipe(cell.owner().currentRecipePoolId().getPath() + "_source_" + i, duration,
                    item(Items.IRON_INGOT), new EnergyRequirement(20));
            RecipeRegistry.registerStatic(recipe);
            sources.add(recipe);
        }
        return sources;
    }

    private static void pay(RecipeTestMachine cell, List<MachineRecipe> sources) {
        var receipts = new ArrayList<Boolean>();
        for (var source : sources) cell.owner().submitRecipeCandidate(materialMatch(cell.owner(), source), receipts::add);
        assertThat(receipts).hasSize(sources.size()).containsOnly(true);
    }

    @ParameterizedTest @ValueSource(ints = {2, 3, 4})
    void older_async_work_does_not_serialize_distinct_slots_or_republish_a_previous_snapshot(int slots) throws Exception {
        var cell = form(slots, RecipeBehavior.defaults());
        var recipes = recipes(cell, slots, 20);
        cell.stock(Items.IRON_INGOT, slots); cell.energy().energyStorage().setAmount(1000);
        pay(cell, recipes.subList(0, 1));
        runLevelTick(level); // The first lane pays; one collection discovers all the other IDs.
        var old = cell.owner().runtimeSnapshot().factory();
        assertThat(old.presentationLanes()).hasSize(slots);
        assertThat(old.presentationLanes()).extracting(FactoryRuntime.ThreadSnapshot::tick).containsExactlyElementsOf(
                IntStream.range(0, slots).mapToObj(i -> i == 0 ? 1 : 0).toList());
        assertThat(old.presentationLanes()).extracting(FactoryRuntime.ThreadSnapshot::laneId).containsExactlyElementsOf(
                IntStream.range(0, slots).mapToObj(i -> i == 0 ? "base" : "factory-" + (i - 1)).toList());
        var count = RuntimeTestFixtures.controllerRuntime(cell.owner());
        var builds = count.getClass().getDeclaredMethod("projectionBuildCountForTesting");
        builds.setAccessible(true);
        int before = (int) builds.invoke(count);
        var older = new ArrayList<String>();
        var coordinator = MachineAsyncCoordinator.get(level);
        coordinator.submitMainThread(new MachineAsyncCoordinator.TaskKey(BlockPos.ZERO.east(100), level.getGameTime()),
                new MainThreadStep.TestStep(() -> older.add("ran")), null, MachineAsyncCoordinator.TaskHooks.defaults());
        runLevelTick(level); endLevelTick(level);
        assertThat(older).containsExactly("ran");
        assertThat(cell.input().itemStorage().amount(0)).isZero();
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(1000 - 20L * (slots + 1));
        int beforeRead = (int) builds.invoke(count);
        var now = cell.owner().runtimeSnapshot().factory();
        assertThat(now.presentationLanes()).allSatisfy(lane -> assertThat(lane.parallelism()).isOne());
        assertThat(now.presentationLanes()).extracting(FactoryRuntime.ThreadSnapshot::tick).containsExactlyElementsOf(
                IntStream.range(0, slots).mapToObj(i -> i == 0 ? 2 : 1).toList());
        assertThat(old.presentationLanes().getFirst().tick()).isOne();
        assertThat(beforeRead - before).as("no projection before the reader").isZero();
        assertThat((int) builds.invoke(count) - beforeRead).as("one current projection for the reader").isOne();
    }

    @Test void distinct_paid_lanes_share_the_controllers_java_hook_instance_across_start_and_tick() throws Exception {
        var trace = new ArrayList<String>();
        /** @author HowXu {@literal <dev@howxu.cn>} */
        class Heater { int heat; }
        var draft = MachineAdapters.machine(MMCR.id("factory_instance_fixture")).recipeBehavior(Heater::new, hooks -> hooks
                .beforeStart((heater, start) -> trace.add("start:" + ++heater.heat))
                .recipeTick((heater, tick) -> trace.add("tick:" + ++heater.heat)));
        var cell = form(2, (RecipeBehavior) MachineAdapters.unwrap(draft.build()).behavior());
        var sources = recipes(cell, 2, 20);
        cell.stock(Items.IRON_INGOT, 2);
        cell.energy().energyStorage().setAmount(100);
        pay(cell, sources);
        assertThat(trace).containsExactly("start:1", "start:2");
        runLevelTick(level); endLevelTick(level);
        assertThat(trace).containsExactly("start:1", "start:2", "tick:3", "tick:4");
        assertThat(cell.active()).extracting(CraftingRuntime::recipe).containsExactlyInAnyOrderElementsOf(sources);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(60);
        assertThat(cell.input().itemStorage().amount(0)).isZero();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_tick_hook_can_invalidate_the_binding_before_either_due_lane_debits_it(boolean invalidate) throws Exception {
        var calls = new AtomicInteger();
        var once = new AtomicReference<Runnable>();
        var cell = form(2, RecipeBehavior.builder().recipeTick(context -> {
            calls.incrementAndGet();
            var action = once.getAndSet(null);
            if (action != null) action.run();
        }).build());
        cell.stock(Items.IRON_INGOT, 2);
        cell.energy().energyStorage().setAmount(100);
        pay(cell, recipes(cell, 2, 20));
        runLevelTick(level);
        var ledgers = cell.active().stream().map(CraftingRuntime::ledger).toList();
        var paid = ledgers.stream().map(ledger -> ledger.state().paidAttempts()).toList();
        assertThat(ledgers).hasSize(2);
        assertThat(calls).hasValue(2);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(60);
        if (invalidate) once.set(() -> cell.owner().componentRuntime().replaceComponents(List.of()));
        runLevelTick(level); endLevelTick(level);
        assertThat(calls).hasValue(invalidate ? 3 : 4);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(invalidate ? 60 : 20);
        for (int i = 0; i < ledgers.size(); i++) {
            assertThat(ledgers.get(i).state().paidAttempts()).isEqualTo(paid.get(i) + (invalidate ? 0 : 1));
        }
        assertThat(cell.output().itemStorage().amount(0)).isZero();
    }

    @Test void two_controllers_finish_four_paid_recipes_in_one_post_even_with_workers_held() throws Exception {
        var phase = new ArrayList<String>();
        var serverThread = Thread.currentThread();
        var behavior = RecipeBehavior.builder().beforeFinish(context -> {
            assertThat(Thread.currentThread()).isSameAs(serverThread);
            var owner = context.machineContext().controller();
            var out = (ItemOutputBusBlockEntity) level.getBlockEntity(owner.getBlockPos().west());
            phase.add(owner.currentRecipePoolId().getPath() + ":" + out.itemStorage().amount(0));
        }).build();
        var a = form(2, behavior);
        var b = RecipeTestMachine.form(a.owner(), BlockPos.ZERO.east(8), "async_second", 2, behavior);
        for (var cell : List.of(a, b)) {
            cell.stock(Items.IRON_INGOT, 2); cell.energy().energyStorage().setAmount(1000);
            pay(cell, recipes(cell, 2, 1));
        }
        var waiting = new ArrayDeque<Runnable>();
        a.installWorkers(MachineAsyncCoordinator.forTesting(waiting::add));
        MachineAsyncCoordinator.get(level).submit(new MachineAsyncCoordinator.TaskKey(BlockPos.ZERO.east(60), 0L),
                ignored -> AsyncContinuation.Yield.complete());
        runLevelTick(level);
        var previous = List.of(a.owner().runtimeSnapshot().factory(), b.owner().runtimeSnapshot().factory());
        for (var cell : List.of(a, b)) {
            assertThat(cell.active()).hasSize(2).allSatisfy(lane -> {
                assertThat(lane.finishPending()).isTrue(); assertThat(lane.tickCount()).isOne();
            });
            assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(960);
            assertThat(cell.output().itemStorage().amount(0)).isZero();
        }
        assertThat(phase).isEmpty();
        runLevelTick(level); endLevelTick(level);
        assertThat(phase).containsExactlyInAnyOrder("async_factory:0", "async_factory:1", "async_second:0", "async_second:1");
        assertThat(previous).allSatisfy(snapshot -> assertThat(snapshot.presentationLanes())
                .allSatisfy(lane -> assertThat(lane.active()).isTrue()));
        assertThat(waiting).isNotEmpty();
        while (!waiting.isEmpty()) waiting.remove().run();
        endLevelTick(level);
        for (var cell : List.of(a, b)) {
            assertThat(cell.active()).isEmpty();
            assertThat(cell.output().itemStorage().resource(0).is(Items.GOLD_NUGGET)).isTrue();
            assertThat(cell.output().itemStorage().amount(0)).isEqualTo(2);
            assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(960);
        }
        assertThat(phase).hasSize(4);
    }

    @ParameterizedTest @ValueSource(ints = {2, 4})
    void four_attached_lanes_share_the_real_fifo_budget_without_charging_twice(int budget) throws Exception {
        int previous = ServerConfig.asyncSharedIoRequestsPerLevelTick();
        ServerConfig.ASYNC_SHARED_IO_REQUESTS_PER_LEVEL_TICK.set(4);
        try {
            var phases = new ArrayList<String>();
            var behavior = RecipeBehavior.builder().recipeTick(context -> phases.add(context.recipe().id() + "@" + level.getGameTime())).build();
            var a = form(2, behavior);
            var b = RecipeTestMachine.form(a.owner(), BlockPos.ZERO.east(8), "async_second", 2, behavior);
            for (var cell : List.of(a, b)) {
                RuntimeTestFixtures.formNeighbor(a.owner(), MMCR.id("share_" + cell.owner().currentRecipePoolId().getPath()),
                        cell.owner().getBlockPos().south(2), cell.energy());
                cell.stock(Items.IRON_INGOT, 2); cell.energy().energyStorage().setAmount(1000);
                var receipts = new ArrayList<Boolean>();
                for (var source : recipes(cell, 2, 20)) cell.owner().submitRecipeCandidate(materialMatch(cell.owner(), source), receipts::add);
                assertThat(receipts).isEmpty(); endLevelTick(level);
                assertThat(receipts).containsExactly(true, true);
                assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(1000);
            }
            ServerConfig.ASYNC_SHARED_IO_REQUESTS_PER_LEVEL_TICK.set(budget);
            var waiting = new ArrayDeque<Runnable>();
            a.installWorkers(MachineAsyncCoordinator.forTesting(waiting::add, budget, false));
            MachineAsyncCoordinator.get(level).submit(new MachineAsyncCoordinator.TaskKey(BlockPos.ZERO.east(100), 0L),
                    ignored -> AsyncContinuation.Yield.complete());
            int total = 0;
            for (int tick = 0; tick < 4; tick++) {
                runLevelTick(level);
                int sum = 0;
                for (var cell : List.of(a, b)) {
                    int paid = cell.active().stream().mapToInt(CraftingRuntime::tickCount).sum();
                    assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(1000L - paid * 20L);
                    sum += paid;
                }
                assertThat(sum - total).isEqualTo(budget); total = sum;
                var events = List.copyOf(phases);
                endLevelTick(level); endLevelTick(level);
                assertThat(phases).containsExactlyElementsOf(events).doesNotHaveDuplicates();
            }
            for (var cell : List.of(a, b)) assertThat(cell.active()).hasSize(2).allSatisfy(lane -> assertThat(lane.tickCount()).isPositive());
            assertThat(waiting).isNotEmpty();
        } finally { ServerConfig.ASYNC_SHARED_IO_REQUESTS_PER_LEVEL_TICK.set(previous); }
    }

    @ParameterizedTest @CsvSource({"false,false", "true,false", "false,true"})
    void stale_shared_payment_cannot_release_a_different_lane_or_replay_its_delivery(boolean finishing, boolean replace) throws Exception {
        var cell = form(2, RecipeBehavior.defaults());
        var sources = recipes(cell, 2, finishing ? 1 : 20);
        cell.stock(Items.IRON_INGOT, 2); cell.energy().energyStorage().setAmount(1000);
        pay(cell, sources.subList(0, 1));
        RuntimeTestFixtures.formNeighbor(cell.owner(), MMCR.id("async_iron_peer"), BlockPos.ZERO.east(2), cell.input());
        if (finishing) {
            // Keep the second lane empty through the first paid tick, without granting it a discovery result.
            Queue<Runnable> held = new ArrayDeque<>();
            cell.installWorkers(MachineAsyncCoordinator.forTesting(held::add));
            runLevelTick(level);
            assertThat(cell.active().getFirst().finishPending()).isTrue();
        }
        var old = new ArrayList<Boolean>();
        var next = sources.getLast();
        cell.owner().submitRecipeCandidate(materialMatch(cell.owner(), next), old::add);
        assertThat(old).isEmpty(); assertThat(cell.active()).hasSize(1);
        var components = cell.owner().componentRuntime();
        long before = components.capabilityVersion();
        assertThat(components.replaceLinkedPortPositions(Set.of(BlockPos.ZERO.east(99)))).isTrue();
        assertThat(components.capabilityVersion()).isEqualTo(before);
        endLevelTick(level);
        assertThat(old).containsExactly(false);
        assertThat(cell.owner().recipeRuntime().freeSlots()).isOne();
        assertThat(cell.input().itemStorage().amount(0)).isOne();
        if (replace) {
            cell.owner().submitRecipeCandidate(materialMatch(cell.owner(), next), old::add);
            endLevelTick(level); endLevelTick(level);
            assertThat(old).containsExactly(false, true);
            assertThat(cell.input().itemStorage().amount(0)).isZero();
        }
        runLevelTick(level); endLevelTick(level);
        if (finishing) {
            assertThat(cell.output().itemStorage().amount(0)).isOne();
            assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(980);
        } else {
            assertThat(cell.active()).filteredOn(lane -> lane.recipe().id().equals(sources.getFirst().id())).singleElement()
                    .satisfies(lane -> assertThat(lane.tickCount()).isOne());
            assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(replace ? 960 : 980);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"pause", "shrink", "paid"})
    void held_factory_search_rechecks_real_pause_capacity_and_occupied_ids(String change) throws Exception {
        var cell = form(1, RecipeBehavior.defaults());
        var scheduler = cell.owner().getFactoryController();
        RuntimeTestFixtures.setItem(scheduler.itemStorage(), 0, new ItemStack(ModItems.THREAD_DISPERSER.get()), 2);
        var sources = recipes(cell, 3, 20);
        cell.stock(Items.IRON_INGOT, 3); cell.energy().energyStorage().setAmount(1000);
        var waiting = new ArrayDeque<Runnable>();
        var coordinator = MachineAsyncCoordinator.forTesting(waiting::add);
        cell.installWorkers(coordinator);
        runLevelTick(level);
        assertThat(waiting).isNotEmpty(); assertThat(cell.active()).isEmpty();
        if (change.equals("pause")) cell.signal(true);
        else if (change.equals("shrink")) RuntimeTestFixtures.extractItem(scheduler.itemStorage(), 0, 2, false);
        else pay(cell, sources.subList(0, 1));
        cell.drain(waiting);
        int started = change.equals("pause") ? 0 : change.equals("shrink") ? 1 : 3;
        assertThat(cell.active()).hasSize(started).extracting(lane -> lane.recipe().id()).doesNotHaveDuplicates();
        assertThat(cell.input().itemStorage().amount(0)).isEqualTo(3L - started);
        if (change.equals("pause")) {
            cell.signal(false);
            runLevelTick(level); cell.drain(waiting);
            assertThat(cell.active()).hasSize(3);
            assertThat(cell.input().itemStorage().amount(0)).isZero();
        }
    }

    @ParameterizedTest @ValueSource(ints = {0, 1})
    void changing_time_does_not_stop_a_paid_batch_but_blocks_its_remembered_restart(int slots) throws Exception {
        var cell = form(slots, RecipeBehavior.defaults());
        var source = cell.recipe("morning", 1, new TimeRequirement(List.of("[18000,24000]")), item(Items.IRON_INGOT));
        RecipeRegistry.registerStatic(source);
        cell.stock(Items.IRON_INGOT, 2);
        RuntimeTestFixtures.setOverworldTime(level, 24000 + 19000);
        runLevelTick(level);
        assertThat(cell.active()).hasSize(1);
        RuntimeTestFixtures.setOverworldTime(level, 9000);
        runLevelTick(level);
        runLevelTick(level);
        endLevelTick(level);
        assertThat(cell.active()).isEmpty();
        assertThat(cell.output().itemStorage().amount(0)).isOne();
        assertThat(cell.input().itemStorage().amount(0)).isOne();
    }

    @ParameterizedTest @ValueSource(ints = {0, 1})
    void exact_pattern_checks_time_at_admission_not_again_during_payment(int slots) throws Exception {
        var cell = form(slots, RecipeBehavior.builder().beforeStart(start -> RuntimeTestFixtures.setOverworldTime(level, 9000)).build());
        var source = cell.recipe("pattern_morning", 20, new TimeRequirement(List.of("[0,6000]")));
        RecipeRegistry.registerStatic(source);
        var outputs = cell.owner().effectivePatternRecipe(source).outputs();
        var port = cell.input().getBlockPos();
        RuntimeTestFixtures.setOverworldTime(level, 9000);
        try (var blocked = cell.owner().reserveExactPatternStart(port, source.id(), outputs, 1, List.of())) {
            assertThat(blocked.status()).isEqualTo(PatternStartReservation.Status.UNAVAILABLE);
        }
        RuntimeTestFixtures.setOverworldTime(level, 1000);
        try (var admitted = cell.owner().reserveExactPatternStart(port, source.id(), outputs, 1, List.of())) {
            assertThat(admitted.status()).isEqualTo(PatternStartReservation.Status.RESERVED);
            assertThat(admitted.commit()).isTrue();
        }
        assertThat(cell.active()).hasSize(1);
    }

    @Test void factory_filters_environment_and_does_not_pay_for_an_ineligible_callback_addition() throws Exception {
        var invalid = PositionRequirement.of(null, "[1000000,)", null);
        var cell = form(1, RecipeBehavior.builder().beforeStart(start -> {
            var next = new ArrayList<>(start.requirements());
            next.add(invalid);
            start.setRequirements(next);
        }).build());
        cell.stock(Items.IRON_INGOT, 2);
        RecipeRegistry.registerStatic(cell.recipe("wrong_height", 20, invalid, item(Items.IRON_INGOT)));
        RecipeRegistry.registerStatic(cell.recipe("changed_in_callback", 20, item(Items.IRON_INGOT)));
        runLevelTick(level);
        assertThat(cell.active()).isEmpty();
        assertThat(cell.input().itemStorage().amount(0)).isEqualTo(2);
    }

    @Test void unfunded_factory_creates_no_speculative_lane_then_restarts_at_delivery() throws Exception {
        var cell = form(8, RecipeBehavior.defaults());
        recipes(cell, 1, 1);
        cell.energy().energyStorage().setAmount(1000);
        runLevelTick(level);
        assertThat(RuntimeTestFixtures.controllerRuntime(cell.owner()).factoryRuntime().laneCount()).isOne();
        assertThat(cell.active()).isEmpty();
        cell.stock(Items.IRON_INGOT, 2); cell.owner().notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.IRON_INGOT);
        runLevelTick(level);
        assertThat(cell.active()).singleElement().satisfies(lane -> assertThat(lane.tickCount()).isZero());
        long searches = cell.owner().recipeRuntime().collectionsForTesting();
        runLevelTick(level); runLevelTick(level); endLevelTick(level);
        assertThat(cell.active()).singleElement().satisfies(lane -> assertThat(lane.tickCount()).isZero());
        assertThat(cell.input().itemStorage().amount(0)).isZero();
        assertThat(cell.output().itemStorage().amount(0)).isOne();
        assertThat(cell.owner().recipeRuntime().collectionsForTesting()).isEqualTo(searches);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_missing_specific_input_or_machine_level_does_not_delay_a_funded_fallback(boolean levelRequired) throws Exception {
        var cell = form(1, RecipeBehavior.defaults());
        cell.stock(Items.IRON_INGOT, 1);
        var pool = cell.owner().currentRecipePoolId();
        var type = MMCR.id("factory_pending_input_level_type"); var required = MMCR.id("factory_pending_input_level");
        if (levelRequired) {
            TestBootstrap.registerType(new LevelType(type, Component.literal("Factory Test Level")));
            TestBootstrap.registerLevel(new MachineLevel(required, type, 1, new BlockPredicate.OfBlockState(Blocks.IRON_BLOCK.defaultBlockState()),
                    ItemStack.EMPTY, ModifierDefinition.EMPTY));
        }
        var specific = cell.recipe("specific", 20, item(Items.IRON_INGOT), item(Items.GOLD_INGOT));
        if (levelRequired) specific = RecipeTestSupport.create(specific.id(), pool, 20, List.of(), List.of(), List.of(), 0, 1,
                false, List.of(), specific.requirements(), false, List.of(LevelRequirement.input(type, required)));
        else {
            var bus = cell.output().itemStorage();
            for (int slot = 0; slot < bus.size(); slot++) RuntimeTestFixtures.setItem(bus, slot, new ItemStack(Items.COBBLESTONE), bus.capacity(slot, ItemResource.of(Items.COBBLESTONE)));
        }
        var fallback = cell.recipe("fallback", 20, item(Items.IRON_INGOT));
        RecipeRegistry.registerStatic(specific); RecipeRegistry.registerStatic(fallback);
        runLevelTick(level);
        assertThat(cell.active()).extracting(lane -> lane.recipe().id()).containsExactly(fallback.id());
        assertThat(cell.input().itemStorage().amount(0)).isZero();
    }

}
