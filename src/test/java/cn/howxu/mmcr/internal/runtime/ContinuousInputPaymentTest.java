package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickPhase;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickResult;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport.Sampling;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.recipe.RequirementPlanner;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** A continuous addon input delegates its probability and physical debit to the native item handler.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class ContinuousInputPaymentTest {
    private ServerThreadTestScope thread;
    private RequirementHandlerRegistry.TestScope types;
    private Map<Identifier, MachineRecipe> previous;
    private ServerLevel level;
    private CraftingRuntime lane;
    private EnergyInputHatchBlockEntity energy;
    private ItemInputBusBlockEntity iron;
    private final List<Long> reserved = new ArrayList<>(), materialized = new ArrayList<>(), committed = new ArrayList<>();
    private final List<Long> energyAtCommit = new ArrayList<>();
    private int draws, plans;
    private double sample;
    private boolean reject;
    private Runnable afterPayment = () -> {};

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        BuiltinFailureReasons.register();
        ConfigTestSupport.ensureServerConfigLoaded();
    }
    @BeforeEach void setup() throws Exception {
        thread = ServerThreadTestScope.open();
        types = RequirementHandlerRegistry.openTestScope();
        previous = RecipeRegistry.dynamicSnapshot();
    }
    @AfterEach void close() throws Exception {
        try {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            RecipeRegistry.replaceDynamic(previous);
            types.close();
        } finally { thread.close(); }
    }

    private void start(float chance) { start(chance, false); }

    private MachineControllerBlockEntity start(float chance, boolean shared) { return start(chance, shared, false); }

    private MachineControllerBlockEntity start(float chance, boolean shared, boolean cancelOnFailure) {
        energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
        iron = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        var entry = RuntimeTestFixtures.itemInput(BlockPos.ZERO.west());
        var observer = RuntimeTestFixtures.tickPort(BlockPos.ZERO.above(), ctx -> ctx.phase() == CapabilityTickPhase.AFTER_INPUTS
                ? new CapabilityTickResult(List.of(tx -> { afterPayment.run(); return CapabilityResult.successful(); }), null, false)
                : CapabilityTickResult.empty());
        var pool = MMCR.id("continuous_input");
        var owner = RuntimeTestFixtures.formedController(new DynamicMachine(pool, pool.getPath(),
                RuntimeTestFixtures.portPattern(energy, iron, entry, observer)), energy, iron, entry, observer);
        level = (ServerLevel) owner.getLevel();
        var neighbor = shared ? RuntimeTestFixtures.formNeighbor(owner, MMCR.id("iron_neighbor"), BlockPos.ZERO.east(2), iron) : null;
        lane = RuntimeTestFixtures.craftingRuntime(owner);
        RuntimeTestFixtures.setItem(iron.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 16);
        RuntimeTestFixtures.setItem(entry.itemStorage(), 0, new ItemStack(Items.COPPER_INGOT), 1);
        energy.energyStorage().setAmount(1000);
        var rule = item(Items.IRON_INGOT);
        var ironRule = new ItemRequirement(rule.io(), rule.item(), rule.count(), rule.stack(), rule.chance(), rule.tags(), rule.components(), chance);
        var nativeItems = new ItemRequirementHandler();
        RequirementType<Continuous> type = new RequirementType<>() {
            public Identifier id() { return MMCR.id("continuous_test_iron"); }
            public Set<Identifier> capabilityIds() { return ItemRequirement.TYPE.capabilityIds(); }
            public MapCodec<Continuous> codec() {
                return Identifier.CODEC.fieldOf("type").xmap(ignored -> new Continuous(this), value -> id());
            }
            public Continuous copy(Continuous value) { return value; }
            public RequirementHandler<Continuous> handler() { return (r, ports, context) -> {
                if (!lane.active()) return nativeItems.plan(ironRule, ports, context);
                plans++;
                var sampling = new Sampling(() -> { draws++; return sample; });
                var fixed = new PlanningContext(context.requestedParallelism(), context.requirementIndex(), false,
                        context.reservations(), context.outputPolicies(), context.inputRouting(), context.inputScope(), sampling);
                return observe(nativeItems.plan(ironRule, ports, fixed), ironRule, fixed);
            }; }
        };
        RequirementHandlerRegistry.register(type);
        var recipe = MachineRecipe.fromCanonical(MMCR.id("paid_continuous_iron"), pool, 20,
                List.of(item(Items.COPPER_INGOT), new EnergyRequirement(7), new Continuous(type)), List.of(), List.of(), 0, 1, cancelOnFailure, false, false, Set.of());
        RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
        var receipts = new ArrayList<Boolean>();
        lane.slot().submit(recipe, 1, null, receipts::add);
        if (shared) {
            assertThat(receipts).isEmpty();
            endLevelTick(level);
        }
        assertThat(receipts).containsExactly(true);
        assertThat(entry.itemStorage().amount(0)).isZero();
        assertThat(iron.itemStorage().amount(0)).isEqualTo(16);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1000);
        assertThat(plans).isZero();
        return neighbor;
    }
    /** @author HowXu {@literal <dev@howxu.cn>} */
    private record Continuous(RequirementType<Continuous> type) implements MachineRequirement {
        public IOType io() { return IOType.INPUT; }
        public boolean preflightInput() { return true; }
    }

    private RequirementPlan observe(RequirementPlan real, ItemRequirement rule, PlanningContext context) {
        var store = iron.itemStorage();
        return new RequirementPlan(real.requirementIndex(), real.maxParallelism(), real.operations(), real.failure(), real.outputSimulation(),
                (batches, reservations) -> {
                    long before = reservations.amount(store, 0);
                    var nativePlan = real.operationFactory().create(batches, reservations);
                    materialized.add(before - reservations.amount(store, 0));
                    long initial = store.amount(0);
                    var ops = new ArrayList<CapabilityOperation>(nativePlan.operations());
                    ops.add(tx -> {
                        committed.add(initial - store.amount(0));
                        energyAtCommit.add(energy.energyStorage().getAmountAsLong());
                        return reject ? CapabilityResult.failure(RequirementHandlerSupport.blocked(rule, context,
                                BuiltinFailureReasons.COMMIT_LOST_INPUT)) : CapabilityResult.successful();
                    });
                    return new RequirementPlan.OperationPlan(ops, nativePlan.failure(), nativePlan.outputSimulation());
                }, (batches, reservations) -> {
                    long before = reservations.amount(store, 0);
                    var failure = real.reservationFactory().reserve(batches, reservations);
                    reserved.add(before - reservations.amount(store, 0));
                    return failure;
                }, real.preparedParallelism());
    }

    @ParameterizedTest @CsvSource({"0.25,1,false", "0.75,0,false", "0.25,1,true"})
    void a_shared_addon_input_rolls_and_pays_only_at_its_turn(double draw, long debit, boolean failAfterWrite) {
        var neighbor = start(0.5F, true);
        sample = draw;
        reject = failAfterWrite;
        var receipts = new ArrayList<Long>();
        neighbor.componentRuntime().recipeInputPorts().bind(neighbor, item(Items.IRON_INGOT), 0, 1, InputScope.legacy())
                .submit(() -> true, paid -> {
                    assertThat(paid.success()).isTrue();
                    assertThat(draws).isZero();
                    receipts.add(iron.itemStorage().amount(0));
                });
        runLevelTick(level);
        endLevelTick(level);
        assertThat(receipts).containsExactly(15L);
        assertThat(committed).containsExactly(debit).isEqualTo(reserved).isEqualTo(materialized);
        assertThat(draws).isOne();
        assertThat(iron.itemStorage().amount(0)).isEqualTo(15 - (failAfterWrite ? 0 : debit));
        assertThat(lane.tickCount()).isEqualTo(failAfterWrite ? 0 : 1);
        if (failAfterWrite) {
            assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.COMMIT_LOST_INPUT);
            assertThat(lane.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.READY);
        }
    }

    @Test void missing_energy_waits_even_when_other_tick_failures_cancel_the_recipe() {
        start(1F, false, true);
        var order = lane.activeRecipe();
        var payment = lane.ledger().state();
        energy.energyStorage().setAmount(0);
        runLevelTick(level);
        assertThat(lane.activeRecipe()).isSameAs(order);
        assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
        assertThat(lane.ledger().state()).isEqualTo(payment);
        assertThat(iron.itemStorage().amount(0)).isEqualTo(16);

        energy.energyStorage().setAmount(7);
        endLevelTick(level); // Publish the refill; recovery is due on the next Level tick.
        assertThat(lane.ledger().state()).isEqualTo(payment);
        runLevelTick(level);
        assertThat(lane.activeRecipe()).isSameAs(order);
        assertThat(lane.tickCount()).isOne();
        assertThat(iron.itemStorage().amount(0)).isEqualTo(15);
        assertThat(energy.energyStorage().getAmountAsLong()).isZero();
    }

    @Test void two_paid_ticks_use_their_own_single_decision_and_duplicate_posts_never_draw_or_pay() {
        start(0.5F);
        var start = lane.ledger().state();
        for (int round = 1; round <= 2; round++) {
            sample = round == 1 ? 0.25 : 0.75;
            runLevelTick(level);
            var paid = lane.ledger().state();
            endLevelTick(level); endLevelTick(level);
            assertThat(lane.ledger().state()).isEqualTo(paid);
            assertThat(paid.paidAttempts()).isEqualTo(start.paidAttempts() + round);
            assertThat(lane.tickCount()).isEqualTo(round);
            assertThat(plans).isEqualTo(round);
            assertThat(draws).isEqualTo(round);
            assertThat(reserved).hasSize(round).isEqualTo(materialized).isEqualTo(committed);
            assertThat(iron.itemStorage().amount(0)).isEqualTo(15);
            assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1000 - 7L * round);
        }
        assertThat(committed).containsExactly(1L, 0L);
        assertThat(energyAtCommit).containsExactly(993L, 986L);
    }

    @ParameterizedTest @CsvSource({"0.5,0.1,1", "0.5,0.9,0", "1,0.9,1"})
    void a_late_rejection_rolls_back_the_whole_paid_tick_without_another_roll_or_grant(float chance, double draw, long debit) {
        start(chance);
        sample = draw;
        reject = true;
        var before = lane.ledger().state();
        runLevelTick(level);
        var paid = lane.ledger().state();
        assertThat(paid).isEqualTo(before);
        var failure = lane.failure();
        assertThat(paid.phase()).isEqualTo(RecipeCommitLedger.Phase.READY);
        endLevelTick(level);
        assertThat(lane.tickCount()).isZero();
        assertThat(lane.ledger().state()).isEqualTo(paid);
        assertThat(energyAtCommit).containsExactly(993L);
        assertThat(committed).containsExactly(debit).isEqualTo(reserved).isEqualTo(materialized);
        assertThat(draws).isEqualTo(chance == 1F ? 0 : 1);
        assertThat(plans).isOne();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1000);
        assertThat(iron.itemStorage().amount(0)).isEqualTo(16);
        assertThat(failure).isNotNull();
        assertThat(failure.reason()).isEqualTo(BuiltinFailureReasons.COMMIT_LOST_INPUT);
    }

    @ParameterizedTest @CsvSource({"0.5,0.1,1", "0.5,0.9,0", "1,0.9,1"})
    void aborting_the_callers_root_restores_probability_resources_and_payment_together(float chance, double draw, long debit) {
        start(chance);
        sample = draw;
        var before = lane.ledger().state();
        var components = lane.controller().componentRuntime();
        var requirements = lane.recipe().runtimeRequirements();
        var context = new PlanningContext(1, -1, false, new PlanningReservations(), Map.of(),
                components.inputRouting(), lane.activeInputScope(), new Sampling());
        var quote = new RequirementPlanner().planFixed(requirements.subList(1, 3), components.capabilities(), context, List.of(1, 2));
        assertThat(quote.successful()).isTrue();
        try (var transaction = Transaction.openRoot()) {
            assertThat(quote.plan().commit(transaction)).isTrue();
            lane.ledger().markResourcePaid(lane.tickCount(), false, transaction);
            assertThat(lane.ledger().state().paidAttempts()).isEqualTo(before.paidAttempts() + 1);
            assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(993);
            assertThat(iron.itemStorage().amount(0)).isEqualTo(16 - debit);
        }
        assertThat(committed).containsExactly(debit).isEqualTo(reserved).isEqualTo(materialized);
        assertThat(draws).isEqualTo(chance == 1F ? 0 : 1);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1000);
        assertThat(iron.itemStorage().amount(0)).isEqualTo(16);
        assertThat(lane.ledger().state()).isEqualTo(before);
        assertThat(lane.tickCount()).isZero();
    }

    @ParameterizedTest @CsvSource({"0.5,0.9,0", "1,0.1,1"})
    void saving_after_payment_before_progress_cannot_replay_either_resource(float chance, double draw, long debit) {
        start(chance); sample = draw;
        var saved = new CompoundTag();
        var start = lane.ledger().state();
        afterPayment = () -> {
            assertThat(lane.tickCount()).isZero();
            assertThat(lane.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.RESOURCE_PAID);
            assertThat(lane.ledger().state().paidAttempts()).isEqualTo(start.paidAttempts() + 1);
            RuntimeTestFixtures.save(lane, saved, level.registryAccess());
        };
        runLevelTick(level);
        assertThat(lane.tickCount()).isOne();
        assertThat(saved.getBooleanOr("active", false)).isTrue();
        var owner = lane.controller();
        lane.invalidate(); lane.load(RuntimeTestFixtures.input(saved, level.registryAccess()), owner.resourceDomain()); lane.rebindCurrentVersions();
        assertThat(lane.active()).isTrue();
        assertThat(lane.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
        lane.resume(); endLevelTick(level); runLevelTick(level);
        assertThat(lane.tickCount()).isZero();
        assertThat(plans).isOne();
        assertThat(draws).isEqualTo(chance == 1F ? 0 : 1);
        assertThat(committed).containsExactly(debit).isEqualTo(reserved).isEqualTo(materialized);
        assertThat(iron.itemStorage().amount(0)).isEqualTo(16 - debit);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(993);
    }
}
