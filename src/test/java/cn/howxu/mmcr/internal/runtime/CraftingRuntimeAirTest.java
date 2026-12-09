package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilityRequest;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.compat.pneumaticcraft.AirState;
import cn.howxu.mmcr.api.compat.pneumaticcraft.PneumaticAirFacet;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.compat.pneumaticcraft.AirFailureReasons;
import cn.howxu.mmcr.compat.pneumaticcraft.AirRequirement;
import cn.howxu.mmcr.compat.pneumaticcraft.PneumaticCraftBridge;
import cn.howxu.mmcr.compat.pneumaticcraft.PneumaticCraftBridgeBootstrap;
import cn.howxu.mmcr.compat.pneumaticcraft.PneumaticIds;
import cn.howxu.mmcr.compat.pneumaticcraft.PneumaticRecipeTypes;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.port.IOPortKind;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.capabilityPort;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.craftingRuntime;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** Exercises production air planning and recipe lifecycle with neutral, counted storage facets.
 * @author howxu <dev@howxu.cn>
 */
class CraftingRuntimeAirTest {
    private static final ResourceLocation POOL = MMCR.id("air_lifecycle");
    private RequirementHandlerRegistry.TestScope requirements;
    private ServerThreadTestScope serverThread;
    private ServerLevel level;
    private MachineControllerBlockEntity owner;
    private CraftingRuntime lane;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }
    @BeforeEach void registerAir() throws ReflectiveOperationException {
        serverThread = ServerThreadTestScope.open();
        requirements = RequirementHandlerRegistry.openTestScope();
        PneumaticRecipeTypes.register();
        PneumaticCraftBridgeBootstrap.installForTesting(new AvailableBridge());
    }
    @AfterEach void cleanup() throws ReflectiveOperationException {
        try {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            PneumaticCraftBridgeBootstrap.resetForTesting();
            requirements.close();
        } finally { serverThread.close(); }
    }

    private void form(List<IOPortBlockEntity> nativePorts, MachineCapability... facets) {
        var ports = new ArrayList<>(nativePorts);
        for (int i = 0; i < facets.length; i++) ports.add(capabilityPort(new BlockPos(i, 0, 2), facets[i]));
        var blocks = ports.toArray(IOPortBlockEntity[]::new);
        owner = RuntimeTestFixtures.formedController(new DynamicMachine(POOL, POOL.getPath(), RuntimeTestFixtures.portPattern(blocks)), blocks);
        level = (ServerLevel) owner.getLevel();
        lane = craftingRuntime(owner);
    }

    private static MachineRecipe recipe(String name, int duration, MachineRequirement... rules) {
        return recipe(name, duration, List.of(rules), false, false);
    }
    private static MachineRecipe recipe(String name, int duration, List<MachineRequirement> rules, boolean cancel, boolean partial) {
        return new MachineRecipe(MMCR.id(name), POOL, duration, rules, List.of(), List.of(), 0, 1, cancel, false, partial, Set.of());
    }
    private static List<Boolean> submit(MachineControllerBlockEntity controller, MachineRecipe source) {
        var receipts = new ArrayList<Boolean>();
        controller.submitRecipeCandidate(materialMatch(controller, source), receipts::add);
        return receipts;
    }
    private static ItemInputBusBlockEntity iron(BlockPos pos, long amount) {
        var items = RuntimeTestFixtures.itemInput(pos);
        items.itemHandler().setContents(0, new ItemStack(Items.IRON_INGOT), amount);
        return items;
    }
    private CraftingRuntime.PreparedStart reserve(MachineRecipe source) {
        var prepared = lane.preparePatternStart(source, 1, List.of());
        assertThat(prepared).isNotNull();
        assertThat(lane.reservePatternStart()).isTrue();
        return prepared;
    }
    private void notifyAir(Reason reason) { owner.notifyResourceAvailability(reason, PneumaticIds.AIR); }

    @ParameterizedTest @ValueSource(ints = {1, 3})
    void startup_and_finish_do_not_move_air_and_each_paid_tick_moves_one_batch(int duration) {
        var input = new AirCapability(IOType.INPUT, 480);
        var output = new AirCapability(IOType.OUTPUT, 0);
        form(List.of(), input, output);
        assertThat(submit(owner, recipe("exact_air", duration, AirRequirement.input(40, 4F), AirRequirement.output(80)))).containsExactly(true);
        assertThat(input.air).isEqualTo(480);
        assertThat(output.air).isZero();
        assertThat(input.applyCalls).isZero();
        assertThat(input.validateCalls).isPositive();
        assertThat(lane.activeRecipe().inputConsumptionPlan().consumedInputBatches()).containsExactly(0, 0);
        for (int step = 1; step <= duration; step++) {
            runLevelTick(level); endLevelTick(level);
            assertThat(lane.tickCount()).isEqualTo(step);
            assertThat(input.air).isEqualTo(480 - step * 40);
            assertThat(output.air).isEqualTo(step * 80);
        }
        assertThat(lane.finishPending()).isTrue();
        int validations = input.validateCalls;
        runLevelTick(level); endLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(input.validateCalls).isEqualTo(validations);
        assertThat(input.applyCalls).isEqualTo(duration);
        assertThat(output.applyCalls).isEqualTo(duration);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void low_pressure_holds_the_paid_process_until_a_refill_and_never_refunds_an_earlier_fe_debit(boolean withEnergy) {
        var input = new AirCapability(IOType.INPUT, 400);
        var output = new AirCapability(IOType.OUTPUT, 0);
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        energy.energyStorage().setAmount(100);
        form(List.of(energy), input, output);
        var rules = new ArrayList<MachineRequirement>();
        if (withEnergy) rules.add(new EnergyRequirement(2));
        rules.addAll(List.of(AirRequirement.input(40, 4F), AirRequirement.output(80)));
        var prepared = new CraftingContext(owner.componentRuntime().capabilitySnapshot()).planAsync(rules, 1);
        int firstAir = withEnergy ? 1 : 0;
        assertThat(prepared.initialMainThreadRequirements()).containsExactly(firstAir, firstAir + 1);
        assertThat(input.applyCalls).isZero();
        assertThat(submit(owner, recipe("pressure_wait", 3, rules, false, false))).containsExactly(true);
        var paid = lane.activeRecipe();
        runLevelTick(level); runLevelTick(level);
        assertThat(lane.failure().reason()).isEqualTo(AirFailureReasons.INSUFFICIENT_PRESSURE);
        assertThat(lane.tickCount()).isOne();
        assertThat(input.air).isEqualTo(360);
        assertThat(output.air).isEqualTo(80);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(withEnergy ? 96 : 100);
        input.air = 440;
        owner.notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.REDSTONE);
        runLevelTick(level);
        assertThat(lane.tickCount()).isOne();
        assertThat(lane.activeRecipe()).isSameAs(paid);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(withEnergy ? 96 : 100);
        notifyAir(Reason.INPUT_AVAILABLE);
        runLevelTick(level); runLevelTick(level); runLevelTick(level); endLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(input.air).isEqualTo(360);
        assertThat(output.air).isEqualTo(240);
        assertThat(input.applyCalls).isEqualTo(3);
        assertThat(output.applyCalls).isEqualTo(3);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(withEnergy ? 92 : 100);
    }

    @Test void prefetched_energy_cannot_turn_a_stale_zero_rate_pressure_check_into_output() {
        var input = new AirCapability(IOType.INPUT, 400);
        var output = new AirCapability(IOType.OUTPUT, 0);
        var prefetch = new PrefetchCapability(6);
        form(List.of(), prefetch, input, output);
        assertThat(submit(owner, recipe("pressure_only", 3, new EnergyRequirement(2), AirRequirement.input(0, 4F), AirRequirement.output(80))))
                .containsExactly(true);
        runLevelTick(level);
        assertThat(input.air).isEqualTo(400);
        assertThat(output.air).isEqualTo(80);
        prefetch.onConsume = () -> input.air = 399;
        runLevelTick(level); endLevelTick(level);
        assertThat(lane.failure().reason()).isEqualTo(AirFailureReasons.INSUFFICIENT_PRESSURE);
        assertThat(lane.tickCount()).isOne();
        assertThat(output.air).isEqualTo(80);
        prefetch.onConsume = () -> {};
        input.air = 400;
        notifyAir(Reason.INPUT_AVAILABLE);
        runLevelTick(level); runLevelTick(level); runLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(input.air).isEqualTo(400);
        assertThat(output.air).isEqualTo(240);
        assertThat(prefetch.consumed).isEqualTo(6);
    }

    @Test void a_pressure_change_after_material_capture_is_rechecked_before_processing() {
        var input = new AirCapability(IOType.INPUT, 400);
        var output = new AirCapability(IOType.OUTPUT, 0);
        form(List.of(), input, output);
        var source = recipe("live_pressure", 1, AirRequirement.input(0, 4F), AirRequirement.output(80));
        var capture = new CraftingContext(owner.componentRuntime().capabilitySnapshot()).planAsync(source.requirements(), 1);
        assertThat(capture.initialMainThreadRequirements()).containsExactly(0, 1);
        assertThat(submit(owner, source)).containsExactly(true);
        input.air = 399;
        runLevelTick(level);
        assertThat(lane.failure().reason()).isEqualTo(AirFailureReasons.INSUFFICIENT_PRESSURE);
        assertThat(lane.finishPending()).isFalse();
        assertThat(output.air).isZero();
        input.air = 400;
        notifyAir(Reason.INPUT_AVAILABLE);
        runLevelTick(level); runLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(input.air).isEqualTo(400);
        assertThat(output.air).isEqualTo(80);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void ordinary_energy_and_prefetched_pattern_payment_keep_original_item_and_air_indexes(boolean pattern) {
        var input = new AirCapability(IOType.INPUT, 480);
        var output = new AirCapability(IOType.OUTPUT, 0);
        var prefetch = new PrefetchCapability(6);
        var items = iron(BlockPos.ZERO.east(), 2);
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.west());
        energy.energyStorage().setAmount(100);
        if (pattern) form(List.of(items), prefetch, input, output);
        else form(List.of(items, energy), input, output);
        var source = pattern ? recipe("pattern_prefetch", 3, new EnergyRequirement(2), AirRequirement.output(80), item(Items.IRON_INGOT), AirRequirement.input(40, 4F))
                : recipe("mixed_fe", 3, AirRequirement.output(80), item(Items.IRON_INGOT), new EnergyRequirement(2), AirRequirement.input(40, 4F));
        if (pattern) {
            var proposal = reserve(source);
            assertThat(proposal.plan().requirements()).extracting(r -> r.requirementIndex()).containsExactly(2, 3);
            assertThat(items.itemHandler().amount(0)).isEqualTo(2);
            assertThat(input.air).isEqualTo(480);
            assertThat(lane.commitPatternStart(proposal)).isTrue();
            assertThat(prefetch.reserved).isEqualTo(6);
            assertThat(prefetch.consumed).isZero();
        } else assertThat(submit(owner, source)).containsExactly(true);
        assertThat(lane.activeRecipe().inputConsumptionPlan().consumedInputBatches()).isEqualTo(pattern ? List.of(0, 0, 1, 0) : List.of(0, 1, 0, 0));
        assertThat(items.itemHandler().amount(0)).isOne();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(100);
        assertThat(input.air).isEqualTo(480);
        for (int tick = 0; tick < 4; tick++) runLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(items.itemHandler().amount(0)).isOne();
        assertThat(prefetch.reserved).isZero();
        assertThat(prefetch.consumed).isEqualTo(pattern ? 6 : 0);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(pattern ? 100 : 94);
        assertThat(input.air).isEqualTo(360);
        assertThat(output.air).isEqualTo(240);
    }

    @Test void post_prefetch_pressure_check_respects_sparse_original_indexes_before_spending_items() {
        var items = iron(BlockPos.ZERO.east(), 1);
        var air = new AirCapability(IOType.INPUT, 110);
        air.volume = 10;
        var prefetch = new PrefetchCapability(2);
        prefetch.onReserve = () -> air.air = 100;
        form(List.of(items), prefetch, air);
        var rules = new ArrayList<MachineRequirement>(List.of(item(Items.IRON_INGOT), new EnergyRequirement(2), AirRequirement.input(10, 0F)));
        for (int index = 3; index < 17; index++) rules.add(new ItemRequirement(RecipeModifier.IOType.OUTPUT, null, 0, new ItemStack(Items.GOLD_INGOT), 0F, List.of()));
        rules.add(AirRequirement.input(0, 10F));
        assertThat(submit(owner, recipe("sparse_pressure", 1, rules, false, false))).containsExactly(false);
        assertThat(lane.failure().reason()).isEqualTo(AirFailureReasons.INSUFFICIENT_PRESSURE);
        assertThat(items.itemHandler().amount(0)).isOne();
        assertThat(air.air).isEqualTo(100);
        assertThat(air.applyCalls).isZero();
        assertThat(lane.tickCount()).isZero();
    }

    @ParameterizedTest @CsvSource({"0,4,399", "40,4,399", "40,0,39"})
    void prepared_pattern_cannot_pay_after_live_pressure_or_amount_loss(int rate, float pressure, int remaining) {
        var items = iron(BlockPos.ZERO.east(), 2);
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.west());
        energy.energyStorage().setAmount(100);
        var input = new AirCapability(IOType.INPUT, 480);
        var output = new AirCapability(IOType.OUTPUT, 0);
        form(List.of(items, energy), input, output);
        var prepared = reserve(recipe("stale_air", 3, AirRequirement.output(80), item(Items.IRON_INGOT), new EnergyRequirement(2), AirRequirement.input(rate, pressure)));
        input.air = remaining;
        assertThat(lane.commitPatternStart(prepared)).isFalse();
        assertThat(lane.active()).isFalse();
        assertThat(lane.pendingPatternRecipeId()).isNull();
        assertThat(lane.failure().reason()).isEqualTo(pressure == 0 ? AirFailureReasons.INSUFFICIENT_AIR : AirFailureReasons.INSUFFICIENT_PRESSURE);
        assertThat(lane.failure().failure().trace().frames().getFirst().requirementIndex()).isEqualTo(3);
        assertThat(items.itemHandler().amount(0)).isEqualTo(2);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(100);
        assertThat(input.air).isEqualTo(remaining);
        assertThat(input.applyCalls).isZero();
        assertThat(output.air).isZero();
        assertThat(output.applyCalls).isZero();
    }

    @ParameterizedTest @CsvSource({"true,0,4,399", "true,40,0,39", "false,0,4,399", "false,40,0,39"})
    void post_prefetch_live_guard_releases_the_rejected_reservation(boolean pattern, int rate, float pressure, int remaining) {
        var items = iron(BlockPos.ZERO.east(), 2);
        var prefetch = new PrefetchCapability(6);
        var input = new AirCapability(IOType.INPUT, 480);
        form(List.of(items), prefetch, input);
        var source = recipe("air_after_prefetch", 3, new EnergyRequirement(2), item(Items.IRON_INGOT), AirRequirement.input(rate, pressure));
        prefetch.onReserve = () -> input.air = remaining;
        if (pattern) {
            var prepared = reserve(source);
            assertThat(input.air).isEqualTo(480);
            assertThat(lane.commitPatternStart(prepared)).isFalse();
        } else assertThat(submit(owner, source)).containsExactly(false);
        assertThat(lane.failure().reason()).isEqualTo(rate == 0 ? AirFailureReasons.INSUFFICIENT_PRESSURE : AirFailureReasons.INSUFFICIENT_AIR);
        assertThat(lane.failure().failure().trace().frames().getFirst().requirementIndex()).isEqualTo(2);
        assertThat(lane.active()).isFalse();
        assertThat(items.itemHandler().amount(0)).isEqualTo(2);
        assertThat(input.air).isEqualTo(remaining);
        assertThat(input.applyCalls).isZero();
        assertThat(prefetch.reserved).isZero();
        assertThat(prefetch.available).isEqualTo(6);
        assertThat(prefetch.consumed).isZero();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void air_split_checks_each_live_port_before_spending_the_item(boolean duringValidation) {
        var items = iron(BlockPos.ZERO.east(), 2);
        var first = new AirCapability(IOType.INPUT, 450);
        var second = new AirCapability(IOType.INPUT, 450);
        form(List.of(items), first, second);
        var source = recipe("air_split", 3, item(Items.IRON_INGOT), AirRequirement.input(800, 4F));
        if (duringValidation) {
            second.onValidate = () -> second.air = 399;
            assertThat(submit(owner, source)).containsExactly(false);
            assertThat(first.validateCalls).isOne();
            assertThat(second.validateCalls).isOne();
        } else {
            var prepared = reserve(source);
            second.air = 399;
            assertThat(lane.commitPatternStart(prepared)).isFalse();
        }
        assertThat(lane.failure().reason()).isEqualTo(duringValidation ? AirFailureReasons.INSUFFICIENT_PRESSURE : AirFailureReasons.INSUFFICIENT_AIR);
        assertThat(lane.active()).isFalse();
        assertThat(items.itemHandler().amount(0)).isEqualTo(2);
        assertThat(first.air).isEqualTo(450);
        assertThat(second.air).isEqualTo(399);
        assertThat(first.applyCalls + second.applyCalls).isZero();
    }

    @Test void isolation_change_during_air_preflight_rejects_before_the_first_native_payment() {
        var first = iron(BlockPos.ZERO.east(), 1);
        var second = iron(BlockPos.ZERO.west(), 1);
        var air = new AirCapability(IOType.INPUT, 500);
        form(List.of(first, second), air);
        var source = recipe("air_preflight_isolation", 3, item(Items.IRON_INGOT), item(Items.IRON_INGOT), AirRequirement.input(0, 4F));
        air.onValidate = () -> owner.setFullyInputIsolated(true);
        assertThat(submit(owner, source)).containsExactly(false);
        assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.VERSION_INVALIDATED);
        assertThat(lane.active()).isFalse();
        assertThat(lane.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.READY);
        assertThat(first.itemHandler().amount(0)).isOne();
        assertThat(second.itemHandler().amount(0)).isOne();
        assertThat(air.applyCalls).isZero();
    }

    @ParameterizedTest @ValueSource(longs = {0, 20})
    void two_air_rules_on_one_store_preflight_the_virtual_drain_without_applying_either(long laterRate) {
        var items = iron(BlockPos.ZERO.east(), 2);
        var input = new AirCapability(IOType.INPUT, 500);
        form(List.of(items), input);
        var prepared = reserve(recipe("virtual_air", 3, item(Items.IRON_INGOT), AirRequirement.input(100, 4F), AirRequirement.input(laterRate, 4F)));
        input.air = 499;
        assertThat(lane.commitPatternStart(prepared)).isFalse();
        assertThat(lane.failure().reason()).isEqualTo(AirFailureReasons.INSUFFICIENT_PRESSURE);
        assertThat(lane.failure().failure().trace().frames().getFirst().requirementIndex()).isEqualTo(2);
        assertThat(lane.active()).isFalse();
        assertThat(items.itemHandler().amount(0)).isEqualTo(2);
        assertThat(input.air).isEqualTo(499);
        assertThat(input.validateCalls).isOne();
        assertThat(input.applyCalls).isZero();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void continuous_air_output_waits_for_real_space_and_respects_its_partial_policy(boolean partial) {
        var input = new AirCapability(IOType.INPUT, 480);
        var output = new AirCapability(IOType.OUTPUT, 2000);
        form(List.of(), input, output);
        assertThat(submit(owner, recipe("blocked_air", 1, List.of(AirRequirement.output(80), AirRequirement.input(40, 4F)), false, partial))).containsExactly(true);
        runLevelTick(level);
        assertThat(lane.failure().reason()).isEqualTo(AirFailureReasons.OUTPUT_BLOCKED);
        assertThat(lane.tickCount()).isZero();
        assertThat(input.air).isEqualTo(480);
        assertThat(output.air).isEqualTo(2000);
        output.air -= 30;
        notifyAir(Reason.OUTPUT_CAPACITY);
        runLevelTick(level);
        if (!partial) {
            assertThat(lane.finishPending()).isFalse();
            assertThat(input.air).isEqualTo(480);
            assertThat(output.air).isEqualTo(1970);
            output.air -= 50;
            notifyAir(Reason.OUTPUT_CAPACITY);
            runLevelTick(level);
        }
        assertThat(lane.finishPending()).isTrue();
        runLevelTick(level); endLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(input.air).isEqualTo(440);
        assertThat(output.air).isEqualTo(2000);
        assertThat(output.moved).isEqualTo(partial ? 30 : 80);
        assertThat(output.applyCalls).isOne();
    }

    @ParameterizedTest @ValueSource(floats = {0F, 0.5F, 1F})
    void even_a_probabilistic_air_debit_validates_the_remaining_stock_at_its_fifo_turn(float chance) {
        var input = new AirCapability(IOType.INPUT, 40);
        var port = capabilityPort(BlockPos.ZERO.east(), input);
        form(List.of(port));
        var neighbor = RuntimeTestFixtures.formNeighbor(owner, POOL, BlockPos.ZERO.east(2), port);
        var first = submit(owner, recipe("first_air", 2, AirRequirement.input(40, 0F)));
        var second = submit(neighbor, recipe("contested_chance_air", 2, AirRequirement.input(40, 0F, chance, List.of())));
        endLevelTick(level);
        assertThat(first).containsExactly(true);
        assertThat(second).containsExactly(true);
        runLevelTick(level);
        endLevelTick(level);
        assertThat(input.air).isZero();
        assertThat(input.applyCalls).isOne();
        assertThat(lane.tickCount()).isOne();
        var waiting = craftingRuntime(neighbor);
        assertThat(waiting.tickCount()).isZero();
        assertThat(waiting.failure().reason()).isEqualTo(AirFailureReasons.INSUFFICIENT_AIR);
    }

    @Test void controllers_on_the_same_physical_air_port_cannot_spend_the_same_batch() {
        var input = new AirCapability(IOType.INPUT, 40);
        var port = capabilityPort(BlockPos.ZERO.east(), input);
        form(List.of(port));
        var neighbor = RuntimeTestFixtures.formNeighbor(owner, POOL, BlockPos.ZERO.east(2), port);
        var other = craftingRuntime(neighbor);
        var source = recipe("shared_air", 1, AirRequirement.input(40, 0F));
        var a = submit(owner, source);
        var b = submit(neighbor, source);
        endLevelTick(level);
        assertThat(a).containsExactly(true);
        assertThat(b).containsExactly(true);
        assertThat(input.air).isEqualTo(40);
        runLevelTick(level); endLevelTick(level);
        assertThat(lane.finishPending()).isTrue();
        assertThat(other.finishPending()).isFalse();
        assertThat(other.failure().reason()).isEqualTo(AirFailureReasons.INSUFFICIENT_AIR);
        assertThat(input.air).isZero();
        assertThat(input.applyCalls).isOne();
        input.air = 40;
        neighbor.notifyResourceAvailability(Reason.INPUT_AVAILABLE, PneumaticIds.AIR);
        runLevelTick(level); runLevelTick(level); endLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(other.active()).isFalse();
        assertThat(input.air).isZero();
        assertThat(input.applyCalls).isEqualTo(2);
    }

    @Test void restoring_progress_or_the_paid_final_tick_does_not_replay_continuous_air() {
        var input = new AirCapability(IOType.INPUT, 480);
        var output = new AirCapability(IOType.OUTPUT, 0);
        form(List.of(), input, output);
        var source = recipe("stored_air", 3, AirRequirement.input(40, 4F), AirRequirement.output(80));
        var previous = RecipeRegistry.dynamicSnapshot();
        try {
            RecipeRegistry.replaceDynamic(Map.of(source.id(), source));
            assertThat(submit(owner, source)).containsExactly(true);
            runLevelTick(level);
            lane.pause(); runLevelTick(level); endLevelTick(level);
            assertThat(lane.tickCount()).isOne();
            assertThat(input.air).isEqualTo(440);
            assertThat(output.air).isEqualTo(80);
            lane.resume();
            reload(input, output);
            assertThat(lane.tickCount()).isOne();
            assertThat(lane.activeRecipe().inputConsumptionPlan().consumedInputBatches()).containsExactly(0, 0);
            runLevelTick(level); runLevelTick(level);
            assertThat(lane.finishPending()).isTrue();
            assertThat(input.air).isEqualTo(360);
            assertThat(output.air).isEqualTo(240);
            reload(input, output);
            assertThat(lane.finishPending()).isTrue();
            runLevelTick(level); endLevelTick(level);
            assertThat(lane.active()).isFalse();
            assertThat(input.air).isEqualTo(360);
            assertThat(output.air).isEqualTo(240);
            assertThat(input.applyCalls).isEqualTo(3);
            assertThat(output.applyCalls).isEqualTo(3);
        } finally { RecipeRegistry.replaceDynamic(previous); }
    }

    private void reload(AirCapability input, AirCapability output) {
        var saved = new CompoundTag();
        lane.save(saved, level.registryAccess());
        var in = input.save(); var out = output.save();
        lane.invalidate();
        input.air = output.air = 0;
        input.air = in.getInt("air"); output.air = out.getInt("air");
        lane.load(saved, owner.resourceDomain(), level.registryAccess());
        lane.rebindCurrentVersions();
        endLevelTick(level);
        assertThat(lane.active()).isTrue();
        assertThat(lane.failure()).isNull();
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void cancellation_or_unload_cannot_refund_paid_air_or_create_output(boolean cancel) {
        var input = new AirCapability(IOType.INPUT, 400);
        var output = new AirCapability(IOType.OUTPUT, 0);
        form(List.of(), input, output);
        assertThat(submit(owner, recipe("cancel_air", 3, List.of(AirRequirement.input(40, 4F), AirRequirement.output(80)), cancel, false))).containsExactly(true);
        runLevelTick(level); runLevelTick(level);
        assertThat(lane.active()).isEqualTo(!cancel);
        owner.onChunkUnloaded(); owner.setRemoved();
        runLevelTick(level); endLevelTick(level);
        assertThat(input.air).isEqualTo(360);
        assertThat(output.air).isEqualTo(80);
        assertThat(input.applyCalls).isOne();
        assertThat(output.applyCalls).isOne();
    }

    private static ExecutionStatus blocked(FailureReason reason) {
        return ExecutionStatus.blocked(MMCR.id("air_runtime_test"), PneumaticIds.AIR,
                FailureOccurrence.at(reason, PneumaticIds.AIR, FailurePhase.CAPABILITY_COMMIT, null, null, Map.of()));
    }

    /** @author howxu <dev@howxu.cn> */
    private static final class AvailableBridge implements PneumaticCraftBridge {
        @Override public boolean available() { return true; }
        @Override public List<IOPortKind> portKinds() { return List.of(); }
        @Override public void registerPorts(IEventBus modBus) {}
    }

    /** Only storage is emulated; the requirement handler, reservations and lifecycle are production code.
     * @author howxu <dev@howxu.cn>
     */
    private static final class AirCapability implements MachineCapability, CapabilityView, PneumaticAirFacet {
        private final IOType direction;
        private int air;
        private int volume = 100;
        private int applyCalls;
        private int validateCalls;
        private long moved;
        private Runnable onValidate = () -> {};
        private AirCapability(IOType direction, int air) { this.direction = direction; this.air = air; }
        @Override public CapabilityType type() { return new CapabilityType(PneumaticIds.AIR); }
        @Override public CapabilityDirections directions() { return CapabilityDirections.of(direction); }
        @Override public IOType ioType() { return direction; }
        @Override public CapabilityView view() { return this; }
        @Override public Set<Class<? extends CapabilityFacet>> facets() { return Set.of(PneumaticAirFacet.class); }
        @Override public CapabilityOperation prepare(CapabilityRequest request) { throw new UnsupportedOperationException(); }
        @Override public Object queryIdentity() { return this; }
        @Override public AirState state() { return new AirState(BlockPos.ZERO, air, volume, 20F, 25F); }
        @Override public CapabilityResult validate(long amount, boolean insert, float minPressure) {
            validateCalls++;
            onValidate.run();
            if (insert != (direction == IOType.OUTPUT)) return CapabilityResult.failure(blocked(AirFailureReasons.MISSING_INTERFACE));
            if (!insert && state().pressure() < minPressure) return CapabilityResult.failure(blocked(AirFailureReasons.INSUFFICIENT_PRESSURE));
            if (amount > (insert ? state().outputCapacity() : Math.max(0L, air))) {
                return CapabilityResult.failure(blocked(insert ? AirFailureReasons.OUTPUT_BLOCKED : AirFailureReasons.INSUFFICIENT_AIR));
            }
            return CapabilityResult.successful();
        }
        @Override public CapabilityResult apply(long amount, boolean insert, float minPressure) {
            var result = validate(amount, insert, minPressure);
            if (!result.success()) return result;
            air += (int) (insert ? amount : -amount);
            moved += amount;
            applyCalls++;
            return CapabilityResult.successful();
        }
        private CompoundTag save() { var tag = new CompoundTag(); tag.putInt("air", air); return tag; }
    }

    /** Counts actual reserved FE consumption and can change pressure between planning and commit.
     * @author howxu <dev@howxu.cn>
     */
    private static final class PrefetchCapability implements MachineCapability, CapabilityView, RecipeEnergyPrefetchFacet {
        private long available, reserved, consumed;
        private Runnable onReserve = () -> {};
        private Runnable onConsume = () -> {};
        private PrefetchCapability(long available) { this.available = available; }
        @Override public CapabilityType type() { return new CapabilityType(MMCR.id("air_test_prefetch")); }
        @Override public CapabilityDirections directions() { return CapabilityDirections.input(); }
        @Override public IOType ioType() { return IOType.INPUT; }
        @Override public CapabilityView view() { return this; }
        @Override public Set<Class<? extends CapabilityFacet>> facets() { return Set.of(RecipeEnergyPrefetchFacet.class); }
        @Override public CapabilityOperation prepare(CapabilityRequest request) { throw new UnsupportedOperationException(); }
        @Override public String reservationKey() { return "air_test:prefetch"; }
        @Override public Optional<PrefetchPlan> planPrefetch(long amount) {
            if (amount > available) return Optional.empty();
            return Optional.of(new PrefetchPlan(amount, () -> {
                if (amount > available) return CapabilityResult.failure(blocked(BuiltinFailureReasons.MISSING_ENERGY));
                available -= amount;
                reserved += amount;
                onReserve.run();
                return CapabilityResult.successful();
            }));
        }
        @Override public void restoreReservation(long amount) { reserved += amount; }
        @Override public long releaseReservation(long amount) {
            long released = Math.min(amount, reserved);
            reserved -= released;
            available += released;
            return released;
        }
        @Override public CapabilityResult consumeReservation(long amount) {
            if (amount > reserved) return CapabilityResult.failure(blocked(BuiltinFailureReasons.MISSING_ENERGY));
            reserved -= amount;
            consumed += amount;
            onConsume.run();
            return CapabilityResult.successful();
        }
    }
}
