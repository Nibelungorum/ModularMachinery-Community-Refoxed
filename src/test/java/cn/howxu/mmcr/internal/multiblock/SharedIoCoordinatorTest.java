package cn.howxu.mmcr.internal.multiblock;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.recipe.RecipeInputPorts;
import cn.howxu.mmcr.internal.runtime.ControllerRecipeRuntime;
import cn.howxu.mmcr.internal.runtime.RecipeCommitLedger;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.internal.storage.LongEnergyStorage;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.capabilities.ICapabilityInvalidationListener;
import net.neoforged.neoforge.event.level.LevelEvent;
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

import static cn.howxu.mmcr.test.RuntimeTestFixtures.craftingRuntime;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** Contested physical stores, receipts and the process which requested each debit.
 * @author howxu <dev@howxu.cn>
 */
class SharedIoCoordinatorTest {
    private ServerThreadTestScope thread;
    private int previousBudget;
    private ServerLevel level;
    private MachineControllerBlockEntity a, b;
    private EnergyInputHatchBlockEntity shared, privateA, privateB;
    private ItemInputBusBlockEntity iron, privateIron;
    private ItemOutputBusBlockEntity output;
    private SharedIoCoordinator fifo;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @BeforeEach void form() throws Exception {
        thread = ServerThreadTestScope.open();
        previousBudget = ServerConfig.asyncSharedIoRequestsPerLevelTick();
        budget(32);
        shared = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        privateA = RuntimeTestFixtures.energyInput(BlockPos.ZERO.west());
        privateB = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east(3));
        iron = RuntimeTestFixtures.itemInput(shared.getBlockPos().south());
        privateIron = RuntimeTestFixtures.itemInput(BlockPos.ZERO.north());
        output = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.south());
        a = RuntimeTestFixtures.formedController(new DynamicMachine(MMCR.id("fifo_a"), "A",
                RuntimeTestFixtures.portPattern(shared, privateA, iron, privateIron, output)), shared, privateA, iron, privateIron, output);
        level = (ServerLevel) a.getLevel();
        b = RuntimeTestFixtures.formNeighbor(a, MMCR.id("fifo_b"), BlockPos.ZERO.east(2), shared, privateB, iron);
        assertThat(StructureClaimRegistry.get(level).sharedPortsOf(a.getBlockPos())).containsExactlyInAnyOrder(shared.getBlockPos(), iron.getBlockPos());
        fifo = SharedIoCoordinator.get(level);
    }

    @AfterEach void cleanup() throws Exception {
        try {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            budget(previousBudget);
        } finally { thread.close(); }
    }

    @Test void shared_debits_settle_in_submission_order_without_reserving_a_failed_prefix() {
        shared.energyStorage().setAmount(100);
        var receipts = new ArrayList<String>();
        submit(b, "copper", 30, receipts);
        submit(a, "iron", 50, receipts);
        submit(b, "tin", 25, receipts);
        submit(a, "lead", 5, receipts);
        assertThat(receipts).isEmpty();
        assertThat(balance()).isEqualTo(100);
        fifo.settle(level);
        assertThat(receipts).containsExactly("copper:true:70", "iron:true:20", "tin:false:20", "lead:true:15");
        assertThat(fifo.settle(level)).isZero();
        assertThat(balance()).isEqualTo(15);
    }

    @Test void shared_debit_drains_only_its_own_private_hatch_then_the_shared_shortfall() {
        privateA.energyStorage().setAmount(40);
        privateB.energyStorage().setAmount(20);
        shared.energyStorage().setAmount(30);
        var receipts = new ArrayList<String>();
        for (int i = 0; i < 3; i++) {
            int index = i;
            debit(i == 2 ? b : a, List.of(71L, 50L, 40L).get(i)).submit(() -> true, () -> {}, result ->
                    receipts.add(index + ":" + result.success() + ":" + privateA.energyStorage().getAmountAsLong() + ":"
                            + privateB.energyStorage().getAmountAsLong() + ":" + balance()));
        }
        assertThat(receipts).isEmpty();
        fifo.settle(level);
        assertThat(receipts).containsExactly("0:false:40:20:30", "1:true:0:20:20", "2:true:0:0:0");
    }

    @Test void the_next_round_does_not_rotate_the_previous_winner_to_the_back() {
        for (var first : List.of(a, a, b, b)) {
            var other = first == a ? b : a;
            shared.energyStorage().setAmount(15);
            var receipts = new ArrayList<String>();
            submit(first, "first", 15, receipts);
            submit(other, "other", 15, receipts);
            assertThat(receipts).isEmpty();
            tick();
            assertThat(receipts).containsExactly("first:true:0", "other:false:0");
        }
    }

    @Test void having_enough_private_fe_does_not_skip_arbitration_or_use_the_shared_reserve() {
        privateA.energyStorage().setAmount(40);
        shared.energyStorage().setAmount(30);
        var receipts = new ArrayList<String>();
        submit(b, "first", 10, receipts);
        submit(a, "private", 30, receipts);
        assertThat(receipts).isEmpty();
        assertThat(privateA.energyStorage().getAmountAsLong()).isEqualTo(40);
        fifo.settle(level);
        assertThat(receipts).containsExactly("first:true:20", "private:true:20");
        assertThat(privateA.energyStorage().getAmountAsLong()).isEqualTo(10);
    }

    @ParameterizedTest @ValueSource(ints = {0, 1})
    void a_material_start_with_a_contested_source_waits_even_when_its_private_bus_can_pay(int own) {
        setIron(iron, 1);
        setIron(privateIron, own);
        shared.energyStorage().setAmount(100);
        var unit = new ItemRequirement(IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY);
        var first = RecipeTestSupport.create(MMCR.id("use_shared"), b.currentRecipePoolId(), 3, List.of(unit), List.of());
        var next = RecipeTestSupport.create(MMCR.id("can_use_private"), a.currentRecipePoolId(), 3, List.of(unit), List.of());
        var receipts = new ArrayList<String>();
        b.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(b, first), ok -> receipts.add("B:" + ok));
        var match = RuntimeTestFixtures.materialMatch(a, next);
        var group = a.componentRuntime().recipeInputPorts().bind(a, next.requirements().getFirst(), 0, 1,
                match.planningResult().plan().inputScope());
        assertThat(group.shared()).as("both buses are allowed by the material match").isTrue();
        a.submitRecipeCandidate(match, ok -> receipts.add("A:" + ok));
        assertThat(receipts).as("no receipts before FIFO; private=%s, shared=%s", privateIron.itemHandler().amount(0), iron.itemHandler().amount(0)).isEmpty();
        assertThat(privateIron.itemHandler().amount(0)).isEqualTo(own);
        assertThat(iron.itemHandler().amount(0)).isOne();
        fifo.settle(level);
        assertThat(receipts).containsExactly("B:true", "A:" + (own == 1));
        assertThat(privateIron.itemHandler().amount(0)).isZero();
        assertThat(iron.itemHandler().amount(0)).isZero();
        assertThat(craftingRuntime(b).recipe()).isSameAs(first);
        assertThat(craftingRuntime(a).active()).isEqualTo(own == 1);
        assertThat(balance()).isEqualTo(100);
    }

    @Test void reentrant_submission_appends_after_waiters_and_shares_the_outer_budget() {
        budget(2);
        shared.energyStorage().setAmount(40);
        var receipts = new ArrayList<String>();
        debit(b, 5).submit(() -> true, () -> {}, first -> {
            record(receipts, "outer", first);
            submit(b, "nested", 16, receipts);
            assertThat(fifo.settle(level)).isZero();
        });
        submit(a, "waiting", 20, receipts);
        assertThat(fifo.settle(level)).isEqualTo(2);
        assertThat(receipts).containsExactly("outer:true:35", "waiting:true:15");
        assertThat(fifo.settle(level)).isZero();
        tick();
        assertThat(receipts).containsExactly("outer:true:35", "waiting:true:15", "nested:false:15");
    }

    @Test void later_requests_observe_topology_and_owner_changes_during_the_receipt_not_at_submission() {
        shared.energyStorage().setAmount(30);
        var receipts = new ArrayList<String>();
        var invalidations = new AtomicInteger();
        ICapabilityInvalidationListener listener = () -> { invalidations.incrementAndGet(); return false; };
        level.registerCapabilityListener(b.getBlockPos(), listener);
        debit(a, 5).submit(() -> true, () -> {}, first -> {
            record(receipts, "paid", first);
            b.setRemoved();
        });
        submit(b, "removed", 10, receipts);
        submit(a, "survivor", 20, receipts);
        fifo.settle(level);
        assertThat(invalidations).hasValue(1);
        assertThat(receipts).containsExactly("paid:true:25", "removed:false:25", "survivor:true:5");
        assertThat(debit(a, 5).shared()).isFalse();
        submit(a, "local", 5, receipts);
        assertThat(receipts.getLast()).isEqualTo("local:true:0");
    }

    @Test void sharing_an_item_bus_does_not_queue_a_noncontested_fe_group() {
        b.setRemoved();
        b = RuntimeTestFixtures.formNeighbor(a, MMCR.id("fifo_item_neighbor"), b.getBlockPos(), privateB, iron);
        assertThat(a.resourceDomain()).isEqualTo(b.resourceDomain());
        assertThat(StructureClaimRegistry.get(level).sharedPortsOf(a.getBlockPos())).containsExactly(iron.getBlockPos());
        shared.energyStorage().setAmount(21);
        var receipts = new ArrayList<String>();
        submit(a, "uncontested", 7, receipts);
        assertThat(receipts).containsExactly("uncontested:true:14");
        assertThat(fifo.settle(level)).isZero();
        assertThat(privateB.energyStorage().getAmountAsLong()).isZero();
    }

    @Test void a_discarded_level_cannot_pay_old_requests_or_reuse_its_claims_and_budget() {
        shared.energyStorage().setAmount(21);
        var stale = debit(a, 7);
        var receipts = new ArrayList<CapabilityResult>();
        stale.submit(() -> true, () -> {}, receipts::add);
        assertThat(receipts).isEmpty();
        LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        assertThat(fifo.settle(level)).isZero();
        stale.submit(() -> true, () -> {}, receipts::add);
        assertThat(receipts).singleElement().satisfies(rejected -> {
            assertThat(rejected.success()).isFalse();
            assertThat(rejected.status().reason()).isEqualTo(BuiltinFailureReasons.VERSION_INVALIDATED);
        });
        assertThat(SharedIoCoordinator.get(level).settle(level)).isZero();
        assertThat(balance()).isEqualTo(21);
    }

    @Test void the_cached_group_follows_a_real_new_claim_after_its_other_owner_has_been_removed() {
        var request = debit(a, 7);
        shared.energyStorage().setAmount(21);
        var receipts = new ArrayList<Boolean>();
        b.setRemoved();
        request.submit(() -> true, () -> {}, r -> receipts.add(r.success()));
        assertThat(receipts).containsExactly(true);
        assertThat(balance()).isEqualTo(14);
        RuntimeTestFixtures.formNeighbor(a, MMCR.id("fifo_new_owner"), b.getBlockPos(), shared, iron);
        request.submit(() -> true, () -> {}, r -> receipts.add(r.success()));
        assertThat(receipts).containsExactly(true);
        assertThat(balance()).isEqualTo(14);
        fifo.settle(level);
        assertThat(receipts).containsExactly(true, true);
        assertThat(balance()).isEqualTo(7);
    }

    @Test void only_the_budgeted_requests_are_touched_and_failed_or_completed_ones_are_not_replayed() {
        budget(8);
        shared.energyStorage().setAmount(400);
        int count = 192;
        var checks = new int[count];
        var writes = new int[count];
        var receipts = new ArrayList<Integer>();
        for (int i = 0; i < count; i++) {
            int seq = i;
            debit(i % 3 == 0 ? b : a, i % 5 == 0 ? 500 : 1).submit(() -> { checks[seq]++; return true; },
                    () -> writes[seq]++, result -> receipts.add(result.success() ? seq + 1 : -seq - 1));
        }
        int paid = 0;
        for (int start = 0; start < count; start += 8) {
            var before = checks.clone();
            RuntimeTestFixtures.beginLevelTick(level, true);
            assertThat(fifo.settle(level)).isEqualTo(8);
            assertThat(fifo.settle(level)).isZero();
            RuntimeTestFixtures.endLevelTick(level);
            assertThat(receipts).hasSize(start + 8);
            for (int i = 0; i < count; i++) {
                if (i < start || i >= start + 8) {
                    assertThat(checks[i]).as("unselected request %d", i).isEqualTo(before[i]);
                } else {
                    boolean payable = i % 5 != 0;
                    assertThat(checks[i]).isGreaterThan(before[i]);
                    assertThat(writes[i]).isEqualTo(payable ? 1 : 0);
                    assertThat(receipts.get(i)).isEqualTo(payable ? i + 1 : -i - 1);
                    if (payable) paid++;
                }
            }
            assertThat(balance()).isEqualTo(400L - paid);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"catalog", "unform", "ports", "state", "unload", "replace-owner"})
    void a_stale_unpaid_start_cannot_consume_native_materials(String invalidation) {
        setIron(iron, 2);
        shared.energyStorage().setAmount(30);
        var recipe = recipe(a, 3);
        var previous = RecipeRegistry.dynamicSnapshot();
        try {
            RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
            var receipts = new ArrayList<Boolean>();
            a.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(a, recipe), receipts::add);
            assertThat(receipts).isEmpty();
            switch (invalidation) {
                case "catalog" -> RecipeRegistry.replaceDynamic(Map.of());
                case "unform" -> a.invalidateFormedStructure();
                case "ports" -> a.componentRuntime().replaceComponents(List.of());
                case "state" -> a.componentRuntime().replaceLinkedPortPositions(Set.of(privateA.getBlockPos()));
                case "unload" -> a.onChunkUnloaded();
                case "replace-owner" -> RuntimeTestFixtures.replaceBlockEntity(a,
                        RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), a.getBlockPos()));
                default -> throw new AssertionError(invalidation);
            }
            fifo.settle(level);
            assertThat(receipts).containsExactly(false);
            assertThat(craftingRuntime(a).active()).isFalse();
            assertThat(a.recipeRuntime().occupied(recipe.id())).isFalse();
            assertThat(iron.itemHandler().amount(0)).isEqualTo(2);
            assertThat(balance()).isEqualTo(30);
        } finally { RecipeRegistry.replaceDynamic(previous); }
    }

    @Test void a_be_tick_between_enqueue_and_receipt_cannot_duplicate_a_payment() {
        start(3);
        RuntimeTestFixtures.beginLevelTick(level, true);
        ControllerRecipeRuntime.dispatch(level);
        assertThat(balance()).isEqualTo(1_000);
        a.serverTick();
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(craftingRuntime(a).tickCount()).isOne();
        assertThat(balance()).isEqualTo(993);
        a.serverTick();
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(craftingRuntime(a).tickCount()).isOne();
        assertThat(balance()).isEqualTo(993);
        tick();
        assertThat(craftingRuntime(a).tickCount()).isEqualTo(2);
        assertThat(balance()).isEqualTo(986);
    }

    @ParameterizedTest @ValueSource(ints = {19, 20, 21, 60})
    void progress_is_visible_on_demand_until_delivery_without_receipt_worker_mirroring(int duration) {
        start(duration);
        var lane = craftingRuntime(a);
        var initial = a.runtimeSnapshot().crafting();
        for (int n = 1; n <= duration; n++) {
            tick();
            assertThat(lane.tickCount()).isEqualTo(n);
            assertThat(a.runtimeSnapshot().crafting().tick()).isEqualTo(n);
            assertThat(balance()).isEqualTo(1_000L - 7L * n);
            assertThat(output.itemHandler().amount(0)).isZero();
        }
        assertThat(initial.tick()).isZero();
        assertThat(lane.finishPending()).isTrue();
        tick();
        assertThat(lane.active()).isFalse();
        assertThat(output.itemHandler().resource(0).is(Items.GOLD_NUGGET)).isTrue();
        assertThat(output.itemHandler().amount(0)).isOne();
        assertThat(balance()).isEqualTo(1_000L - 7L * duration);
    }

    @Test void a_large_time_jump_does_not_backfill_unattempted_native_payments() {
        start(60);
        tick();
        for (int n = 0; n < 100; n++) RuntimeTestFixtures.advanceGameTime(level);
        assertThat(a.runtimeSnapshot().crafting().tick()).isOne();
        tick();
        assertThat(craftingRuntime(a).tickCount()).isEqualTo(2);
        assertThat(balance()).isEqualTo(986);
    }

    @ParameterizedTest @ValueSource(strings = {"pause", "unload", "unform", "replace-owner"})
    void a_late_receipt_cannot_write_for_a_detached_or_paused_paid_process(String invalidation) {
        start(20);
        tick();
        assertThat(balance()).isEqualTo(993);
        RuntimeTestFixtures.beginLevelTick(level, true);
        ControllerRecipeRuntime.dispatch(level);
        var lane = craftingRuntime(a);
        var paid = lane.activeRecipe();
        switch (invalidation) {
            case "pause" -> lane.pause();
            case "unload" -> a.onChunkUnloaded();
            case "unform" -> a.invalidateFormedStructure();
            case "replace-owner" -> RuntimeTestFixtures.replaceBlockEntity(a, RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), a.getBlockPos()));
            default -> throw new AssertionError(invalidation);
        }
        RuntimeTestFixtures.endLevelTick(level);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(balance()).isEqualTo(993);
        assertThat(iron.itemHandler().amount(0)).isZero();
        assertThat(output.itemHandler().amount(0)).isZero();
        if (invalidation.equals("pause")) {
            assertThat(lane.activeRecipe()).isSameAs(paid);
            assertThat(lane.tickCount()).isOne();
            lane.resume();
            tick();
            assertThat(lane.tickCount()).isEqualTo(2);
            assertThat(balance()).isEqualTo(986);
        }
    }

    @Test void a_shortfall_keeps_the_paid_slot_and_waking_it_charges_the_next_tick_only_once() {
        start(20);
        var lane = craftingRuntime(a);
        var paid = lane.activeRecipe();
        tick();
        shared.energyStorage().setAmount(6);
        tick();
        assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
        for (int i = 0; i < 5; i++) tick();
        assertThat(lane.activeRecipe()).isSameAs(paid);
        assertThat(lane.tickCount()).isOne();
        assertThat(a.recipeRuntime().freeSlots()).isZero();
        assertThat(balance()).isEqualTo(6);
        shared.energyStorage().forceInsert(8, false);
        for (int i = 0; i < 3; i++) a.notifyResourceAvailability(Reason.ENERGY_AVAILABLE, null);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(balance()).isEqualTo(14);
        tick();
        assertThat(lane.failure()).isNull();
        assertThat(lane.tickCount()).isEqualTo(2);
        assertThat(balance()).isEqualTo(7);
    }

    @Test void native_notification_failure_after_the_first_write_cannot_replay_or_poison_the_next_owner() throws Exception {
        start(20);
        setIron(iron, 1);
        var receipts = new ArrayList<Boolean>();
        b.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(b, recipe(b, 20)), receipts::add);
        fifo.settle(level);
        assertThat(receipts).containsExactly(true);
        var failOnce = new AtomicBoolean(true);
        var field = LongEnergyStorage.class.getDeclaredField("onChange");
        field.setAccessible(true);
        var storage = shared.energyStorage();
        var original = (Runnable) field.get(storage);
        field.set(storage, (Runnable) () -> {
            original.run();
            if (failOnce.getAndSet(false)) throw new IllegalStateException("native notification after debit");
        });
        Throwable escaped;
        try { escaped = catchThrowable(this::tick); }
        finally { field.set(storage, original); }
        var failed = craftingRuntime(a);
        assertThat(escaped).as("FE=%d; A phase=%s tick=%d; B tick=%d", balance(), failed.ledger().state().phase(),
                failed.tickCount(), craftingRuntime(b).tickCount()).isNull();
        assertThat(failed.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
        assertThat(failed.tickCount()).isZero();
        assertThat(craftingRuntime(b).tickCount()).isOne();
        assertThat(balance()).isEqualTo(986); // both writes happened, only B gained progress
        failed.resume();
        tick();
        assertThat(failed.tickCount()).isZero();
        assertThat(craftingRuntime(b).tickCount()).isEqualTo(2);
        assertThat(balance()).isEqualTo(979);
        failed.invalidate();
        setIron(iron, 1);
        var fresh = recipe(a, 3);
        a.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(a, fresh), receipts::add);
        fifo.settle(level);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(receipts).containsExactly(true, true);
        assertThat(failed.recipe()).isSameAs(fresh);
        assertThat(failed.tickCount()).isZero();
        assertThat(balance()).isEqualTo(979);
        tick();
        assertThat(failed.tickCount()).isOne();
        assertThat(balance()).isEqualTo(965);
    }

    @Test void an_uncontested_native_notification_failure_is_confined_to_its_paid_process() throws Exception {
        b.setRemoved();
        shared.energyStorage().setAmount(100);
        setIron(iron, 1);
        var receipts = new ArrayList<Boolean>();
        a.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(a, recipe(a, 20)), receipts::add);
        assertThat(receipts).containsExactly(true);
        var field = LongEnergyStorage.class.getDeclaredField("onChange");
        field.setAccessible(true);
        var storage = shared.energyStorage();
        var original = (Runnable) field.get(storage);
        field.set(storage, (Runnable) () -> { original.run(); throw new IllegalStateException("native notification after debit"); });
        try { tick(); }
        finally { field.set(storage, original); }
        var lane = craftingRuntime(a);
        assertThat(lane.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
        assertThat(lane.tickCount()).isZero();
        assertThat(balance()).isEqualTo(93);
        lane.resume();
        tick();
        assertThat(balance()).isEqualTo(93);
        assertThat(iron.itemHandler().amount(0)).isZero();
    }

    @Test void blocked_finish_retries_the_original_batch_without_paying_the_final_tick_again() {
        var store = output.itemHandler();
        for (int i = 0; i < store.size(); i++) store.setContents(i, new ItemStack(Items.COBBLESTONE), store.getSlotLimit(i));
        start(1);
        var paid = craftingRuntime(a).activeRecipe();
        tick();
        assertThat(craftingRuntime(a).finishPending()).isTrue();
        tick();
        assertThat(craftingRuntime(a).failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_OUTPUT);
        for (int n = 0; n < 10; n++) tick();
        assertThat(craftingRuntime(a).activeRecipe()).isSameAs(paid);
        assertThat(balance()).isEqualTo(993);
        store.forceExtract(0, store.amount(0), false);
        a.notifyResourceAvailability(Reason.OUTPUT_CAPACITY, null);
        a.notifyResourceAvailability(Reason.OUTPUT_CAPACITY, null);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(store.amount(0)).isZero();
        tick();
        assertThat(craftingRuntime(a).active()).isFalse();
        assertThat(store.resource(0).is(Items.GOLD_NUGGET)).isTrue();
        assertThat(store.amount(0)).isOne();
        assertThat(balance()).isEqualTo(993);
    }

    @Test void delivery_may_pay_a_replacement_from_the_fifo_but_not_process_it_in_the_same_tick() {
        var previous = RecipeRegistry.dynamicSnapshot();
        try {
            var recipe = recipe(a, 1);
            RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
            shared.energyStorage().setAmount(100);
            setIron(iron, 2);
            var receipts = new ArrayList<Boolean>();
            a.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(a, recipe), receipts::add);
            fifo.settle(level);
            assertThat(receipts).containsExactly(true);
            var first = craftingRuntime(a).activeRecipe();
            assertThat(iron.itemHandler().amount(0)).isOne();
            tick();
            assertThat(craftingRuntime(a).finishPending()).isTrue();
            assertThat(balance()).isEqualTo(93);
            assertThat(output.itemHandler().amount(0)).isZero();
            long searches = a.recipeRuntime().collectionsForTesting();
            tick();
            assertThat(output.itemHandler().amount(0)).isOne();
            assertThat(iron.itemHandler().amount(0)).isZero();
            assertThat(a.recipeRuntime().collectionsForTesting()).isEqualTo(searches);
            assertThat(craftingRuntime(a).activeRecipe()).isNotNull().isNotSameAs(first);
            assertThat(craftingRuntime(a).tickCount()).isZero();
            assertThat(balance()).isEqualTo(93);
            tick();
            assertThat(craftingRuntime(a).finishPending()).isTrue();
            assertThat(balance()).isEqualTo(86);
            tick();
            assertThat(output.itemHandler().amount(0)).isEqualTo(2);
            assertThat(craftingRuntime(a).active()).isFalse();
            assertThat(balance()).isEqualTo(86);
        } finally { RecipeRegistry.replaceDynamic(previous); }
    }

    private void start(int duration) {
        shared.energyStorage().setAmount(1_000);
        setIron(iron, 1);
        var receipts = new ArrayList<Boolean>();
        a.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(a, recipe(a, duration)), receipts::add);
        assertThat(receipts).isEmpty();
        fifo.settle(level);
        assertThat(receipts).containsExactly(true);
        assertThat(iron.itemHandler().amount(0)).isZero();
        assertThat(balance()).isEqualTo(1_000);
    }

    private MachineRecipe recipe(MachineControllerBlockEntity owner, int duration) {
        return RecipeTestSupport.create(owner.currentRecipePoolId().withSuffix("_" + duration), owner.currentRecipePoolId(), duration,
                List.of(new ItemRequirement(IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY), new EnergyRequirement(7)),
                List.of(new ItemStack(Items.GOLD_NUGGET)));
    }

    private static void setIron(ItemInputBusBlockEntity bus, long amount) {
        bus.itemHandler().setContents(0, new ItemStack(Items.IRON_INGOT), amount);
    }

    private void tick() {
        RuntimeTestFixtures.beginLevelTick(level, true);
        RuntimeTestFixtures.endLevelTick(level);
        RuntimeTestFixtures.endLevelTick(level);
    }

    private long balance() { return shared.energyStorage().getAmountAsLong(); }

    private RecipeInputPorts.Debit debit(MachineControllerBlockEntity owner, long amount) {
        return owner.componentRuntime().recipeInputPorts().bind(owner, new EnergyRequirement(amount), 0, 1, InputScope.legacy());
    }

    private void submit(MachineControllerBlockEntity owner, String id, long amount, List<String> receipts) {
        debit(owner, amount).submit(() -> true, () -> {}, result -> record(receipts, id, result));
    }

    private void record(List<String> receipts, String id, CapabilityResult result) {
        receipts.add(id + ":" + result.success() + ":" + balance());
    }

    private static void budget(int value) {
        ServerConfig.ASYNC_SHARED_IO_REQUESTS_PER_LEVEL_TICK.clearCache();
        ServerConfig.ASYNC_SHARED_IO_REQUESTS_PER_LEVEL_TICK.set(value);
    }
}
