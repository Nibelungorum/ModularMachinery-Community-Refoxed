package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilityRequest;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.facet.TickFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickContext;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickResult;
import cn.howxu.mmcr.api.compat.create.CreateFailureReasons;
import cn.howxu.mmcr.api.compat.create.StressFacet;
import cn.howxu.mmcr.api.compat.create.StressState;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import cn.howxu.mmcr.compat.create.CreateBridgeBootstrap;
import cn.howxu.mmcr.compat.create.StressRequirement;
import cn.howxu.mmcr.compat.create.StressSession;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.beginLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** Exercises real recipe lifecycles and planning with counted native stress facets.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class CraftingRuntimeStressTest {
    private static final ResourceLocation POOL = MMCR.id("stress_lifecycle");
    private static final StressRequirement LOAD = StressRequirement.input(8, 32);
    private static final StressRequirement GENERATOR = StressRequirement.output(16, 64);
    private final StressCapability input = new StressCapability(IOType.INPUT);
    private final StressCapability output = new StressCapability(IOType.OUTPUT);
    private ServerThreadTestScope server;
    private RequirementHandlerRegistry.TestScope requirements;
    private MachineControllerBlockEntity controller;
    private ServerLevel level;
    private CraftingRuntime lane;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }
    @BeforeEach void registerStress() throws ReflectiveOperationException {
        server = ServerThreadTestScope.open();
        requirements = RequirementHandlerRegistry.openTestScope();
        RequirementHandlerRegistry.register(StressRequirement.TYPE);
        CreateBridgeBootstrap.installForTesting(() -> true);
    }
    @AfterEach void close() throws ReflectiveOperationException {
        try {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            CreateBridgeBootstrap.resetForTesting();
            requirements.close();
        } finally { server.close(); }
    }

    private void form(int slots, List<IOPortBlockEntity> nativePorts, MachineCapability... facets) {
        var ports = new ArrayList<>(nativePorts);
        for (int i = 0; i < facets.length; i++) ports.add(RuntimeTestFixtures.capabilityPort(new BlockPos(i, 0, 2), facets[i]));
        var blocks = ports.toArray(IOPortBlockEntity[]::new);
        controller = slots == 0 ? RuntimeTestFixtures.formedController(new DynamicMachine(POOL, POOL.getPath(),
                RuntimeTestFixtures.portPattern(blocks)), blocks) : RuntimeTestFixtures.formedFactory(POOL, slots, 1, blocks);
        level = (ServerLevel) controller.getLevel();
        lane = RuntimeTestFixtures.craftingRuntime(controller);
    }
    private static MachineRecipe recipe(String name, int duration, MachineRequirement... requirements) {
        return MachineRecipe.fromCanonical(MMCR.id(name), POOL, duration, List.of(requirements), List.of(), List.of(),
                0, 1, false, false, false, Set.of());
    }
    // Known-ID admission, not material discovery: the native Create search projection requires a kinetic BE.
    private List<Boolean> submit(MachineRecipe recipe) {
        var receipts = new ArrayList<Boolean>();
        lane.slot().submit(recipe, 1, null, receipts::add);
        return receipts;
    }
    private FactoryRuntime factory() { return RuntimeTestFixtures.controllerRuntime(controller).factoryRuntime(); }
    private CraftingRuntime payPattern(MachineRecipe recipe) {
        var reservation = factory().reservePatternStart(recipe, 1, List.of());
        assertThat(reservation).as("lane for %s", recipe.id()).isNotNull();
        assertThat(reservation.runtime().commitPatternStart(reservation.preparedStart())).isTrue();
        factory().rememberPatternStartedRecipe(reservation);
        return reservation.runtime();
    }
    private void tick() { runLevelTick(level); endLevelTick(level); }
    private void contributions(double load, double generated) {
        assertThat(input.baseStress()).as("input base stress").isEqualTo(load);
        assertThat(output.baseStress()).as("generated capacity").isEqualTo(generated);
    }

    @Test void consumed_item_keeps_its_original_stress_index_without_reapplying_a_valid_clock_condition() {
        var iron = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        iron.itemHandler().setContents(0, new ItemStack(Items.IRON_INGOT), 1);
        form(0, List.of(iron), input);
        assertThat(submit(recipe("watched_load", 30, item(Items.IRON_INGOT), LOAD))).containsExactly(true);
        var owner = input.onlyOwner();
        assertThat(iron.itemHandler().amount(0)).isZero();
        assertThat(input.indexes(owner)).containsExactly(1);
        int admitted = input.applyCalls;
        for (int i = 0; i < 4; i++) tick();
        input.changeSpeed(48);
        for (int i = 0; i < 4; i++) tick();
        assertThat(lane.tickCount()).isEqualTo(8);
        assertThat(input.applyCalls).isEqualTo(admitted);
        assertThat(input.baseStress()).isEqualTo(8D);
        beginLevelTick(level, true);
        input.changeSpeed(16);
        endLevelTick(level);
        assertThat(lane.failure().reason()).isEqualTo(CreateFailureReasons.INSUFFICIENT_RPM);
        for (int i = 0; i < 4; i++) tick();
        assertThat(lane.tickCount()).isEqualTo(8);
        assertThat(input.indexes(owner)).containsExactly(1);
        input.changeSpeed(64);
        tick();
        assertThat(lane.failure()).isNull();
        assertThat(input.indexes(owner)).containsExactly(1);
        for (int i = 0; i < 22; i++) tick();
        assertThat(lane.tickCount()).isEqualTo(30);
        tick();
        assertThat(lane.active()).isFalse();
        contributions(0, 0);
    }

    @Test void two_paid_factory_ids_on_one_port_can_be_cancelled_independently() {
        form(2, List.of(), input, output);
        var first = payPattern(recipe("load_a", 20, LOAD, GENERATOR));
        var second = payPattern(recipe("load_b", 20, LOAD, GENERATOR));
        tick();
        contributions(16, 32);
        assertThat(input.contributions).hasSize(2);
        first.invalidate();
        tick();
        assertThat(second.tickCount()).isEqualTo(2);
        contributions(8, 16);
        second.invalidate();
        contributions(0, 0);
    }

    @Test void output_listed_first_cannot_supply_power_if_a_later_native_energy_debit_fails() {
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        energy.energyStorage().setAmount(100);
        form(0, List.of(energy), input, output);
        assertThat(submit(recipe("output_first", 20, GENERATOR, LOAD, new EnergyRequirement(2)))).containsExactly(true);
        contributions(8, 0);
        input.onApply = () -> energy.energyStorage().setAmount(0);
        tick();
        assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
        assertThat(lane.tickCount()).isZero();
        assertThat(output.applyCalls).isZero();
        contributions(0, 0);
    }

    @ParameterizedTest @ValueSource(strings = {"rpm", "overstressed", "stopped"})
    void only_the_retained_load_survives_a_power_wait_until_a_network_wakeup(String shortage) {
        form(0, List.of(), input, output);
        assertThat(submit(recipe("power_wait", 20, GENERATOR, LOAD))).containsExactly(true);
        contributions(8, 0);
        tick();
        contributions(8, 16);
        var failure = switch (shortage) {
            case "rpm" -> { input.actualRpm = 16; yield CreateFailureReasons.INSUFFICIENT_RPM; }
            case "overstressed" -> { input.overstressed = true; yield CreateFailureReasons.INSUFFICIENT_STRESS; }
            case "stopped" -> { input.actualRpm = 0; yield CreateFailureReasons.MISSING_ROTATION; }
            default -> throw new AssertionError(shortage);
        };
        tick();
        assertThat(lane.tickCount()).isOne();
        assertThat(lane.failure().reason()).isEqualTo(failure);
        contributions(8, 0);
        input.actualRpm = 64;
        input.overstressed = false;
        controller.notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.IRON_INGOT);
        tick();
        contributions(8, 0);
        controller.notifyResourceAvailability(Reason.ENERGY_AVAILABLE, input.type());
        tick();
        assertThat(lane.tickCount()).isEqualTo(2);
        contributions(8, 16);
    }

    @Test void a_non_power_callback_wait_releases_both_contributions_and_the_original_lazy_can_reacquire_them() {
        input.tickFacet = true;
        form(0, List.of(), input, output);
        assertThat(submit(recipe("callback_wait", 20, LOAD, GENERATOR))).containsExactly(true);
        tick();
        long nextLazy = level.getGameTime() + 60;
        contributions(8, 16);
        input.tickFailure = BuiltinFailureReasons.RECIPE_BEHAVIOR;
        tick();
        assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.RECIPE_BEHAVIOR);
        contributions(0, 0);
        input.tickFailure = null;
        while (level.getGameTime() < nextLazy - 1) tick();
        assertThat(lane.tickCount()).isOne();
        contributions(0, 0);
        tick();
        assertThat(lane.tickCount()).isEqualTo(2);
        contributions(8, 16);
    }

    @Test void pause_resume_explicit_cleanup_and_factory_clear_release_every_real_lane() {
        form(2, List.of(), input, output);
        var first = payPattern(recipe("factory_load_a", 20, LOAD, GENERATOR));
        var second = payPattern(recipe("factory_load_b", 20, LOAD, GENERATOR));
        tick();
        contributions(16, 32);
        factory().pause(); tick();
        contributions(0, 0);
        assertThat(first.tickCount()).isOne();
        assertThat(second.tickCount()).isOne();
        factory().resume(); tick();
        contributions(16, 32);
        factory().cancelAsyncState();
        contributions(0, 0);
        tick(); contributions(16, 32);
        factory().releaseStressContributions(); factory().releaseStressContributions();
        contributions(0, 0);
        tick(); contributions(16, 32);
        factory().clear(); tick();
        contributions(0, 0);
        assertThat(factory().activeRuntimes()).isEmpty();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void final_payment_releases_load_and_generation_even_if_the_item_output_is_blocked(boolean blocked) {
        var items = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.east());
        if (blocked) for (int i = 0; i < items.itemHandler().size(); i++)
            items.itemHandler().setContents(i, new ItemStack(Items.COBBLESTONE), 64);
        form(0, List.of(items), input, output);
        var source = recipe("finish_load", 1, LOAD, GENERATOR, MachineRequirement.itemOutput(new ItemStack(Items.IRON_NUGGET)));
        assertThat(submit(source)).containsExactly(true);
        tick();
        assertThat(lane.finishPending()).isTrue();
        contributions(0, 0);
        tick();
        if (blocked) {
            assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_OUTPUT);
            assertThat(lane.finishPending()).isTrue();
            assertThat(items.itemHandler().amount(0)).isEqualTo(64);
            contributions(0, 0);
            items.itemHandler().setContents(0, ItemStack.EMPTY, 0);
            controller.notifyResourceAvailability(Reason.OUTPUT_CAPACITY, Items.IRON_NUGGET);
            tick();
        }
        assertThat(lane.active()).isFalse();
        assertThat(lane.failure()).isNull();
        assertThat(items.itemHandler().getStackInSlot(0).is(Items.IRON_NUGGET)).isTrue();
        assertThat(items.itemHandler().amount(0)).isOne();
        assertThat(output.applyCalls).isOne();
        contributions(0, 0);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void replaced_components_release_old_facets_on_invalidation_or_rebind(boolean rebind) {
        form(0, List.of(), input, output);
        assertThat(submit(recipe("replace_ports", 20, LOAD, GENERATOR))).containsExactly(true);
        tick(); contributions(8, 16);
        controller.componentRuntime().replaceComponents(List.of());
        RuntimeTestFixtures.republish(controller);
        if (rebind) lane.rebindCurrentVersions(); else tick();
        contributions(0, 0);
    }

    @Test void partial_start_releases_prior_load_and_a_fresh_admission_can_acquire_both_indexes() {
        form(0, List.of(), input);
        input.failOnApply = 2;
        var source = recipe("partial_load", 20, LOAD, LOAD);
        assertThat(submit(source)).containsExactly(false);
        assertThat(lane.active()).isFalse();
        contributions(0, 0);
        assertThat(submit(source)).containsExactly(true);
        assertThat(input.indexes(input.onlyOwner())).containsExactly(0, 1);
        contributions(16, 0);
        lane.invalidate();
        contributions(0, 0);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void partial_or_throwing_output_commit_leaves_no_generated_stress(boolean throwing) {
        form(0, List.of(), input, output);
        assertThat(submit(recipe("failed_generator", 20, LOAD, GENERATOR, GENERATOR))).containsExactly(true);
        if (throwing) output.onApply = () -> { throw new IllegalStateException("native stress write"); };
        else output.failOnApply = 2;
        tick();
        assertThat(lane.failure()).isNotNull();
        assertThat(lane.tickCount()).isZero();
        assertThat(output.applyCalls).isEqualTo(throwing ? 1 : 2);
        contributions(0, 0);
    }

    @Test void prefetched_energy_preserves_original_load_indexes_and_rejection_cannot_activate_the_generator() {
        var prefetch = new PrefetchCapability();
        form(0, List.of(), prefetch, input, output);
        var source = recipe("prefetched_load", 20, new EnergyRequirement(2), LOAD, GENERATOR);
        assertThat(submit(source)).containsExactly(true);
        var session = input.onlyOwner();
        tick();
        assertThat(input.indexes(session)).containsExactly(1);
        assertThat(output.indexes(session)).containsExactly(2);
        lane.invalidate();
        prefetch.failCommit = true;
        assertThat(submit(source)).containsExactly(false);
        contributions(0, 0);
    }

    @Test void explicit_cancellation_on_a_power_failure_also_releases_the_retained_input() {
        form(0, List.of(), input, output);
        var source = new MachineRecipe(MMCR.id("cancel_load"), POOL, 20, List.of(LOAD, GENERATOR),
                List.of(), List.of(), 0, 1, true, false, false, Set.of());
        assertThat(submit(source)).containsExactly(true);
        tick(); contributions(8, 16);
        input.actualRpm = 0;
        tick();
        assertThat(lane.active()).isFalse();
        contributions(0, 0);
    }

    @Test void restoring_a_paid_recipe_releases_old_contributions_and_only_the_next_tick_reacquires_them() {
        form(0, List.of(), input, output);
        var source = recipe("restore_load", 20, LOAD, GENERATOR);
        var previous = RecipeRegistry.dynamicSnapshot();
        try {
            RecipeRegistry.replaceDynamic(Map.of(source.id(), source));
            assertThat(submit(source)).containsExactly(true);
            tick(); contributions(8, 16);
            var saved = new CompoundTag();
            lane.save(saved, level.registryAccess());
            lane.invalidate();
            lane.load(saved, controller.resourceDomain(), level.registryAccess());
            lane.rebindCurrentVersions();
            endLevelTick(level);
            assertThat(lane.active()).isTrue();
            assertThat(lane.tickCount()).isOne();
            contributions(0, 0);
            tick();
            assertThat(lane.tickCount()).isEqualTo(2);
            contributions(8, 16);
        } finally { RecipeRegistry.replaceDynamic(previous); }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void replacement_during_output_notification_keeps_the_new_payment_and_its_own_load(boolean throwAfter) {
        var oldInput = new StressCapability(IOType.INPUT, List.of("old"));
        var newInput = new StressCapability(IOType.INPUT, List.of("new"));
        var items = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        items.itemHandler().setContents(0, new ItemStack(Items.IRON_INGOT), 2);
        form(0, List.of(items), oldInput, newInput, output);
        assertThat(submit(recipe("old_load", 20, item(Items.IRON_INGOT), StressRequirement.input(8, 32, List.of("old")), GENERATOR))).containsExactly(true);
        var oldPayment = lane.ledger();
        var replacement = recipe("new_load", 20, item(Items.IRON_INGOT), StressRequirement.input(8, 32, List.of("new")));
        var newPayment = new AtomicReference<RecipeCommitLedger>();
        output.onApply = () -> {
            lane.invalidate();
            assertThat(submit(replacement)).containsExactly(true);
            newPayment.set(lane.ledger());
            if (throwAfter) throw new IllegalStateException("old stress apply notification");
        };
        tick();
        assertThat(lane.ledger()).isSameAs(newPayment.get()).isNotSameAs(oldPayment);
        assertThat(lane.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.READY);
        assertThat(lane.failure()).isNull();
        assertThat(lane.tickCount()).isZero();
        assertThat(items.itemHandler().amount(0)).isZero();
        assertThat(oldInput.baseStress()).isZero();
        assertThat(output.baseStress()).isZero();
        assertThat(newInput.baseStress()).isEqualTo(8D);
        assertThat(newInput.indexes(newInput.onlyOwner())).containsExactly(1);
    }

    @Test void upfront_energy_shortage_releases_all_load_and_only_a_successful_debit_reacquires_it() {
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        energy.energyStorage().setAmount(100);
        form(0, List.of(energy), input, output);
        assertThat(submit(recipe("energy_wait", 20, LOAD, new EnergyRequirement(2), GENERATOR))).containsExactly(true);
        tick(); contributions(8, 16);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(98);
        energy.energyStorage().setAmount(0);
        tick();
        assertThat(lane.active()).isTrue();
        assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
        contributions(0, 0);
        energy.energyStorage().setAmount(100);
        controller.notifyResourceAvailability(Reason.ENERGY_AVAILABLE, new CapabilityType(EnergyRequirement.TYPE.id()));
        tick();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(98);
        assertThat(lane.tickCount()).isEqualTo(2);
        contributions(8, 16);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void partial_native_input_after_resume_or_port_migration_cannot_replay_or_cancel_another_owner(boolean migrate) {
        RequirementHandlerRegistry.register(CommitHookRequirement.TYPE);
        var first = new StressCapability(IOType.INPUT, List.of("first"));
        var next = new StressCapability(IOType.INPUT, List.of("first"));
        var second = new StressCapability(IOType.INPUT, List.of("second"));
        var hook = new CommitHookCapability();
        next.actualRpm = 0;
        var items = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        items.itemHandler().setContents(0, new ItemStack(Items.IRON_INGOT), 2);
        form(2, List.of(items), first, next, second, output, hook);
        var load = StressRequirement.input(8, 32, List.of("first"));
        var other = payPattern(recipe("other_owner", 200, load));
        var otherSession = first.onlyOwner();
        var subject = payPattern(recipe("partial_native", 200, item(Items.IRON_INGOT), load,
                new CommitHookRequirement(RecipeModifier.IOType.INPUT), StressRequirement.input(8, 32, List.of("second")), GENERATOR));
        var session = second.onlyOwner();
        tick();
        assertThat(subject.tickCount()).isOne();
        if (migrate) { first.actualRpm = 0; next.actualRpm = 64; }
        else { subject.pause(); subject.resume(); }
        var selected = migrate ? next : first;
        int applies = selected.applyCalls;
        var commits = new AtomicInteger();
        hook.onCommit = () -> {
            commits.incrementAndGet();
            items.itemHandler().extractItem(0, 1, false);
            second.actualRpm = 0;
        };
        tick();
        assertThat(subject.failure().reason()).isEqualTo(CreateFailureReasons.MISSING_ROTATION);
        assertThat(selected.applyCalls).isEqualTo(applies + 1);
        assertThat(commits.get()).isOne();
        assertThat(items.itemHandler().amount(0)).isZero();
        var isolated = subject.ledger().state();
        var checks = new SoftAssertions();
        checks.assertThat(isolated.phase()).as("after the extension spent iron").isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
        checks.assertThat(first.indexes(session)).isEmpty();
        checks.assertThat(next.indexes(session)).isEmpty();
        checks.assertThat(second.indexes(session)).isEmpty();
        checks.assertThat(output.indexes(session)).isEmpty();
        var failedFirst = selected.applyCalls;
        var failedSecond = second.applyCalls;
        first.actualRpm = second.actualRpm = 64;
        next.actualRpm = 0;
        items.itemHandler().setContents(0, new ItemStack(Items.IRON_INGOT), 1);
        controller.notifyResourceAvailability(Reason.ENERGY_AVAILABLE, first.type());
        subject.resume();
        tick();
        checks.assertThat(subject.tickCount()).isOne();
        checks.assertThat(subject.ledger().state()).isEqualTo(isolated);
        checks.assertThat(commits.get()).isOne();
        checks.assertThat(items.itemHandler().amount(0)).isOne();
        checks.assertThat(selected.applyCalls).isEqualTo(failedFirst);
        checks.assertThat(second.applyCalls).isEqualTo(failedSecond);
        checks.assertThat(first.indexes(otherSession)).containsExactly(0);
        checks.assertThat(other.active()).isTrue();
        checks.assertThat(first.baseStress()).isEqualTo(8D);
        checks.assertThat(next.baseStress()).isZero();
        checks.assertThat(second.baseStress()).isZero();
        checks.assertThat(output.baseStress()).isZero();
        checks.assertAll();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void owner_bound_planning_keeps_original_indexes_with_or_without_pattern_routing(boolean routed) {
        var owner = new StressSession();
        var pos = BlockPos.ZERO.east();
        var snapshot = routed ? new CapabilitySnapshot(List.of(input), List.of(new InputRoutingFacet(1,
                List.of(new InputRoutingFacet.Source(0, pos)), List.of(new InputRoutingFacet.Port(pos, true))))) : new CapabilitySnapshot(List.of(input));
        var context = new CraftingContext(snapshot).withReservationOwner(owner).forPatternStart(List.of(), pos);
        assertThat(context.planAsync(List.of(LOAD), 1, List.of(3)).initialMainThreadRequirements()).containsExactly(3);
        assertThat(input.applyCalls).isZero();
        var plan = context.planRequirements(List.of(LOAD), 1, Map.of(), List.of(3));
        assertThat(plan.plan().commit()).isTrue();
        assertThat(input.onlyOwner()).isSameAs(owner);
        assertThat(input.indexes(owner)).containsExactly(3);
        owner.releaseAll(); contributions(0, 0);
    }

    @Test void a_reused_planning_context_cannot_spend_on_behalf_of_its_old_owner() throws Exception {
        var snapshot = new CapabilitySnapshot(List.of(input));
        var context = new CraftingContext(snapshot).withReservationOwner(new StressSession());
        var reset = CraftingContext.class.getDeclaredMethod("resetFor", CapabilitySnapshot.class, List.class);
        reset.setAccessible(true);
        reset.invoke(context, snapshot, List.of());
        var plan = context.planRequirements(List.of(LOAD), 1, Map.of()).plan();
        assertThat(plan.commit()).isFalse();
        assertThat(plan.failure().reason()).isEqualTo(CreateFailureReasons.MISSING_RECIPE_SCOPE);
        contributions(0, 0);
    }

    @Test void planning_prefetch_keeps_output_feasibility_and_original_input_failure_indexes() {
        var prefetch = new PrefetchCapability();
        var context = new CraftingContext(new CapabilitySnapshot(List.of(prefetch, input, output)));
        var source = recipe("prefetch_indexes", 20, new EnergyRequirement(2), LOAD, GENERATOR);
        input.actualRpm = 16;
        var result = context.planStartResult(source, 1);
        assertThat(result.failureRequirementIndex()).isOne();
        assertThat(result.failure().failure().trace().frames().getFirst().requirementIndex()).isOne();
        assertThat(result.failure().reason()).isEqualTo(CreateFailureReasons.INSUFFICIENT_RPM);
        input.actualRpm = 64;
        result = context.planStartResult(source, 1);
        assertThat(result.plan().requirements()).extracting(RequirementPlan::requirementIndex).containsExactly(1, 2);
        contributions(0, 0);
        // This read-only API does plan outputs; ordinary runtime admission above does not reserve the output.
        result = context.planStartResult(recipe("missing_output", 20, new EnergyRequirement(2), LOAD,
                MachineRequirement.itemOutput(new ItemStack(Items.IRON_NUGGET))), 1);
        assertThat(result.failureRequirementIndex()).isEqualTo(2);
        assertThat(result.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_OUTPUT);
        result = context.planInputs(recipe("spent_item", 20, new EnergyRequirement(2), item(Items.IRON_INGOT), LOAD), 1, Set.of(1), Set.of());
        assertThat(result.plan().requirements()).extracting(RequirementPlan::requirementIndex).containsExactly(2);
        prefetch.unavailable = true;
        assertThat(context.planStartResult(source, 1).failureRequirementIndex()).isZero();
    }

    private static ExecutionStatus blocked(FailureReason reason) {
        return ExecutionStatus.blocked(MMCR.id("stress_test"), StressRequirement.TYPE.id(),
                FailureOccurrence.at(reason, StressRequirement.TYPE.id(), FailurePhase.PER_TICK, null, null, Map.of()));
    }

    /** Only the native kinetic network is represented in memory; sessions and requirements are real.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private static final class StressCapability implements MachineCapability, CapabilityView, StressFacet, TickFacet {
        private final IOType direction;
        private final List<String> tags;
        private final Map<StressSession, Map<Integer, Double>> contributions = new IdentityHashMap<>();
        private double actualRpm = 64;
        private boolean overstressed, tickFacet;
        private int applyCalls, failOnApply;
        private Runnable onApply = () -> {};
        private FailureReason tickFailure;
        StressCapability(IOType direction) { this(direction, List.of()); }
        StressCapability(IOType direction, List<String> tags) { this.direction = direction; this.tags = tags; }
        @Override public CapabilityType type() { return new CapabilityType(StressRequirement.TYPE.id()); }
        @Override public CapabilityDirections directions() { return CapabilityDirections.of(direction); }
        @Override public IOType ioType() { return direction; }
        @Override public List<String> tags() { return tags; }
        @Override public CapabilityView view() { return this; }
        @Override public Set<Class<? extends CapabilityFacet>> facets() { return tickFacet ? Set.of(StressFacet.class, TickFacet.class) : Set.of(StressFacet.class); }
        @Override public CapabilityTickResult plan(CapabilityTickContext context) {
            return tickFailure == null ? CapabilityTickResult.empty() : new CapabilityTickResult(List.of(), blocked(tickFailure), false);
        }
        @Override public CapabilityOperation prepare(CapabilityRequest request) { throw new UnsupportedOperationException(); }
        @Override public Object networkIdentity() { return this; }
        @Override public StressState state() {
            return new StressState(BlockPos.ZERO, actualRpm, 64, 0, baseStress(), baseStress() * 64, 1_000_000, baseStress() * 64, true, overstressed);
        }
        void changeSpeed(double rpm) {
            var previous = state(); actualRpm = rpm;
            for (var session : List.copyOf(contributions.keySet()))
                for (int index : Set.copyOf(indexes(session))) session.rotationChanged(index, previous, state(), false);
        }
        @Override public boolean stressEnabled() { return true; }
        @Override public boolean acceptsGeneratedRpm(StressSession session, int index, double rpm) { return true; }
        @Override public double ownedActualStress(StressSession session, int index) {
            return contributions.getOrDefault(session, Map.of()).getOrDefault(index, 0D) * 64;
        }
        @Override public CapabilityResult apply(StressSession session, int index, double load, double rpm) {
            if (++applyCalls == failOnApply) return CapabilityResult.failure(blocked(BuiltinFailureReasons.PER_TICK));
            contributions.computeIfAbsent(session, unused -> new LinkedHashMap<>()).put(index, load);
            onApply.run();
            return CapabilityResult.successful();
        }
        @Override public void release(StressSession session) { contributions.remove(session); }
        @Override public void release(StressSession session, int index) {
            var owned = contributions.get(session);
            if (owned == null) return;
            owned.remove(index);
            if (owned.isEmpty()) contributions.remove(session);
        }
        double baseStress() { return contributions.values().stream().flatMap(values -> values.values().stream()).mapToDouble(Double::doubleValue).sum(); }
        StressSession onlyOwner() { assertThat(contributions).hasSize(1); return contributions.keySet().iterator().next(); }
        Set<Integer> indexes(StressSession owner) { return contributions.getOrDefault(owner, Map.of()).keySet(); }
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private static final class PrefetchCapability implements MachineCapability, CapabilityView, RecipeEnergyPrefetchFacet {
        private boolean failCommit, unavailable;
        @Override public CapabilityType type() { return new CapabilityType(MMCR.id("stress_test_prefetch")); }
        @Override public CapabilityDirections directions() { return CapabilityDirections.input(); }
        @Override public IOType ioType() { return IOType.INPUT; }
        @Override public CapabilityView view() { return this; }
        @Override public Set<Class<? extends CapabilityFacet>> facets() { return Set.of(RecipeEnergyPrefetchFacet.class); }
        @Override public CapabilityOperation prepare(CapabilityRequest request) { throw new UnsupportedOperationException(); }
        @Override public String reservationKey() { return "stress_test:prefetch"; }
        @Override public Optional<PrefetchPlan> planPrefetch(long amount) {
            return unavailable ? Optional.empty() : Optional.of(new PrefetchPlan(amount, () -> failCommit
                    ? CapabilityResult.failure(blocked(BuiltinFailureReasons.MISSING_ENERGY)) : CapabilityResult.successful()));
        }
        @Override public void restoreReservation(long amount) {}
        @Override public long releaseReservation(long amount) { return amount; }
    }

    /** A real extension can perform an irreversible operation between two stress requirements.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private record CommitHookRequirement(RecipeModifier.IOType io) implements MachineRequirement {
        private static final MapCodec<CommitHookRequirement> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Codec.STRING.fieldOf("type").forGetter(value -> "mmcr_test:stress_commit_hook"),
                RecipeModifier.IO_TYPE_CODEC.fieldOf("io").forGetter(CommitHookRequirement::io)
        ).apply(instance, (ignored, io) -> new CommitHookRequirement(io)));
        private static final RequirementType<CommitHookRequirement> TYPE = new RequirementType.Definition<>(
                ResourceLocation.fromNamespaceAndPath("mmcr_test", "stress_commit_hook"), CODEC,
                (requirement, capabilities, context) -> new RequirementPlan(context.requirementIndex(), context.requestedParallelism(), List.of(() -> {
                    ((CommitHookCapability) capabilities.getFirst()).onCommit.run();
                    return CapabilityResult.successful();
                }), null));
        @Override public RequirementType<CommitHookRequirement> type() { return TYPE; }
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private static final class CommitHookCapability implements MachineCapability {
        private Runnable onCommit = () -> {};
        @Override public CapabilityType type() { return new CapabilityType(CommitHookRequirement.TYPE.id()); }
        @Override public CapabilityDirections directions() { return CapabilityDirections.input(); }
        @Override public CapabilityView view() {
            return new CapabilityView() {
                @Override public CapabilityType type() { return CommitHookCapability.this.type(); }
                @Override public CapabilityDirections directions() { return CommitHookCapability.this.directions(); }
            };
        }
        @Override public CapabilityOperation prepare(CapabilityRequest request) { throw new UnsupportedOperationException(); }
    }
}
