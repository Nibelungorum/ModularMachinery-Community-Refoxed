package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.recipe.ActiveMachineRecipe.InputConsumptionPlan;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.compat.ars_nouveau.ArsNouveauRecipeTypes;
import cn.howxu.mmcr.compat.ars_nouveau.ArsSourceIds;
import cn.howxu.mmcr.compat.ars_nouveau.SourceFailureReasons;
import cn.howxu.mmcr.compat.ars_nouveau.SourceRequirement;
import cn.howxu.mmcr.compat.ars_nouveau.SourceRequirementHandler;
import cn.howxu.mmcr.compat.ars_nouveau.loaded.SourcePortCapability;
import cn.howxu.mmcr.compat.ars_nouveau.loaded.SourcePortStorage;
import cn.howxu.mmcr.compat.botania.BotaniaManaIds;
import cn.howxu.mmcr.compat.botania.BotaniaRecipeTypes;
import cn.howxu.mmcr.compat.botania.ManaFailureReasons;
import cn.howxu.mmcr.compat.botania.ManaPortCapability;
import cn.howxu.mmcr.compat.botania.ManaRequirement;
import cn.howxu.mmcr.compat.botania.ManaRequirementHandler;
import cn.howxu.mmcr.compat.botania.ManaStorage;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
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
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.LongConsumer;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.capabilityPort;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** One-time material payments and completion batches on the native mana/source stores.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class StartMaterialConsumptionTest {
    private ServerThreadTestScope thread;
    private RequirementHandlerRegistry.TestScope types;
    private OutputRegistry.TestScope outputs;
    private Map<ResourceLocation, MachineRecipe> previous;
    private MachineControllerBlockEntity owner;
    private CraftingRuntime lane;
    private ServerLevel level;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
        BuiltinFailureReasons.register();
        ManaFailureReasons.register();
        SourceFailureReasons.register();
    }
    @BeforeEach void open() throws Exception {
        thread = ServerThreadTestScope.open();
        previous = RecipeRegistry.dynamicSnapshot();
        types = RequirementHandlerRegistry.openTestScope();
        outputs = OutputRegistry.openTestScope();
        BotaniaRecipeTypes.register();
        ArsNouveauRecipeTypes.register();
        ManaRequirement.installHandler(new ManaRequirementHandler());
        SourceRequirement.installHandler(new SourceRequirementHandler());
    }
    @AfterEach void close() throws Exception {
        try {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            RecipeRegistry.replaceDynamic(previous);
            SourceRequirement.installUnavailableHandler();
            ManaRequirement.installUnavailableHandler();
            outputs.close(); types.close();
        } finally { thread.close(); }
    }

    private enum Family {
        MANA, SOURCE;
        MachineRequirement input(long amount, float chance) {
            return this == MANA ? ManaRequirement.input(amount, chance) : SourceRequirement.input(amount, chance);
        }
        MachineRequirement output(long amount) { return this == MANA ? ManaRequirement.output(amount) : SourceRequirement.output(amount); }
        Store store(IOType io, int initial) {
            if (this == MANA) {
                var nativeStore = new ManaStorage(() -> {});
                nativeStore.setAmount(initial);
                return new Store(new ManaPortCapability(null, nativeStore, io), nativeStore::amount, nativeStore::setAmount, nativeStore.capacity());
            }
            var nativeStore = new SourcePortStorage(() -> {});
            nativeStore.setAmount(initial);
            return new Store(new SourcePortCapability(null, nativeStore, io), nativeStore::amount, nativeStore::setAmount, nativeStore.capacity());
        }
    }
    private record Store(MachineCapability port, IntSupplier read, LongConsumer set, int capacity) {
        int amount() { return read.getAsInt(); }
    }

    private void form(String name, int batches, IOPortBlockEntity... ports) {
        var pool = MMCR.id(name);
        owner = batches == 1 ? RuntimeTestFixtures.formedController(new DynamicMachine(pool, name, RuntimeTestFixtures.portPattern(ports)), ports)
                : RuntimeTestFixtures.formedFactory(pool, 1, batches, ports);
        level = (ServerLevel) owner.getLevel();
        lane = RuntimeTestFixtures.craftingRuntime(owner);
    }
    private MachineRecipe recipe(int duration, MachineRequirement... rules) {
        var pool = owner.currentRecipePoolId();
        var recipe = MachineRecipe.fromCanonical(pool.withSuffix("_recipe"), pool, duration, List.of(rules), List.of(), List.of(),
                0, 1, false, true, false, Set.of());
        RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
        return recipe;
    }
    private void pay(MachineRecipe recipe) {
        var receipts = new ArrayList<Boolean>();
        owner.submitRecipeCandidate(materialMatch(owner, recipe), receipts::add);
        assertThat(receipts).containsExactly(true);
        if (owner.hasFactoryController()) lane = RuntimeTestFixtures.controllerRuntime(owner).factoryRuntime().activeRuntimes().getFirst();
        assertThat(lane.recipe()).isSameAs(recipe);
    }
    private List<Double> payWithSample(MachineRecipe recipe, double sample) {
        var candidate = materialMatch(owner, recipe);
        var draws = new ArrayList<Double>();
        var receipts = new ArrayList<Boolean>();
        lane.submitCandidate(recipe, 1, candidate.planningResult().plan().inputScope(), () -> true, receipts::add,
                () -> { draws.add(sample); return sample; });
        assertThat(receipts).containsExactly(true);
        return draws;
    }
    private void reload() {
        var saved = new CompoundTag();
        lane.save(saved, level.registryAccess());
        int progress = lane.tickCount();
        var payment = lane.ledger().state();
        var bits = lane.activeRecipe().inputConsumptionPlan();
        lane.invalidate();
        lane.load(saved, owner.resourceDomain(), level.registryAccess());
        lane.rebindCurrentVersions();
        endLevelTick(level);
        assertThat(lane.active()).isTrue();
        assertThat(lane.tickCount()).isEqualTo(progress);
        // Pure timers do not write intermediate ticks into the live payment ledger.
        assertThat(lane.ledger().state()).isEqualTo(new RecipeCommitLedger.State(payment.phase(), payment.sequence(),
                payment.paidAttempts(), progress, payment.finalTickPaid(), payment.outputPaid()));
        assertThat(lane.activeRecipe().inputConsumptionPlan()).isEqualTo(bits);
    }

    @ParameterizedTest @EnumSource(Family.class)
    void payment_markers_only_identify_start_materials_at_their_original_indexes(Family family) {
        var rules = List.of(family.output(100), family.input(300, 1F), new EnergyRequirement(20));
        var formula = MachineRecipe.fromCanonical(MMCR.id("marker"), MMCR.id("material_markers"), 3,
                rules, List.of(), List.of(), 0, 1, false, true, false, Set.of());
        var valid = InputConsumptionPlan.deserialize(new InputConsumptionPlan(List.of(0, 1, 0)).serialize());
        assertThat(valid.isValidFor(rules)).isTrue();
        assertThat(valid.isValidFor(formula)).isTrue();
        for (var invalid : List.of(List.of(1, 1, 0), List.of(0, 1, 1), List.of(1))) {
            assertThat(new InputConsumptionPlan(invalid).isValidFor(formula)).isFalse();
        }
    }

    @ParameterizedTest @CsvSource({"MANA,1", "MANA,2", "SOURCE,1", "SOURCE,2"})
    void the_whole_start_is_paid_once_and_only_completion_delivers_after_a_marker_round_trip(Family family, int batches) {
        var in = family.store(IOType.INPUT, 900);
        var out = family.store(IOType.OUTPUT, 10);
        var gate = RuntimeTestFixtures.itemInput(BlockPos.ZERO.south());
        gate.itemHandler().setContents(0, new ItemStack(Items.IRON_INGOT), batches);
        form("native_material_batches", batches, capabilityPort(BlockPos.ZERO.west(), in.port), capabilityPort(BlockPos.ZERO.east(), out.port), gate);
        pay(recipe(3, family.input(300, 1F), item(Items.IRON_INGOT), family.output(100)));
        assertThat(lane.parallelism()).isEqualTo(batches);
        assertThat(lane.activeRecipe().inputConsumptionPlan().consumedInputBatches()).containsExactly(1, 1, 0);
        assertThat(gate.itemHandler().amount(0)).isZero();
        int balance = 900 - 300 * batches;
        assertThat(in.amount()).isEqualTo(balance);
        runLevelTick(level);
        assertThat(out.amount()).isEqualTo(10);
        reload();
        assertThat(lane.parallelism()).isEqualTo(batches);
        assertThat(lane.tickCount()).isOne();
        runLevelTick(level); runLevelTick(level);
        assertThat(lane.tickCount()).isEqualTo(3);
        assertThat(in.amount()).isEqualTo(balance);
        assertThat(out.amount()).isEqualTo(10);
        runLevelTick(level); endLevelTick(level); runLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(out.amount()).isEqualTo(10 + 100 * batches);
        assertThat(in.amount()).isEqualTo(balance);
    }

    @ParameterizedTest @CsvSource({"MANA,0.1", "MANA,0.75", "SOURCE,0.1", "SOURCE,0.75"})
    void a_fractional_input_is_priced_once_and_is_not_a_condition_of_the_paid_round(Family family, double sample) {
        var in = family.store(IOType.INPUT, 600);
        var out = family.store(IOType.OUTPUT, 0);
        form("sampled_material", 1, capabilityPort(BlockPos.ZERO.west(), in.port), capabilityPort(BlockPos.ZERO.east(), out.port));
        var source = recipe(2, family.input(300, 0.25F), family.output(100));
        var draws = payWithSample(source, sample);
        boolean hit = sample < 0.25;
        assertThat(in.amount()).isEqualTo(hit ? 300 : 600);
        assertThat(lane.activeRecipe().inputConsumptionPlan().consumedInputBatches()).containsExactly(hit ? 1 : 0, 0);
        assertThat(draws).containsExactly(sample);
        runLevelTick(level);
        assertThat(in.amount()).isEqualTo(hit ? 300 : 600);
        in.set.accept(0);
        reload();
        runLevelTick(level);
        assertThat(lane.tickCount()).isEqualTo(2);
        assertThat(out.amount()).isZero();
        runLevelTick(level); endLevelTick(level); runLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(in.amount()).isZero();
        assertThat(out.amount()).isEqualTo(100);
        assertThat(draws).containsExactly(sample);
    }

    @ParameterizedTest @EnumSource(Family.class)
    void mixed_fe_and_scalar_materials_keep_original_payment_indexes_across_reload(Family family) {
        var in = family.store(IOType.INPUT, 350);
        var out = family.store(IOType.OUTPUT, 0);
        var other = family == Family.MANA ? Family.SOURCE : Family.MANA;
        var second = other.store(IOType.INPUT, 40);
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
        energy.energyStorage().setAmount(100);
        form("mixed_material_indexes", 1, energy, capabilityPort(BlockPos.ZERO.west(), in.port),
                capabilityPort(BlockPos.ZERO.east(), out.port), capabilityPort(BlockPos.ZERO.north(), second.port));
        pay(recipe(2, new EnergyRequirement(20), other.input(40, 1F), family.output(100), family.input(300, 1F), family.input(50, 0F)));
        assertThat(lane.activeRecipe().inputConsumptionPlan().consumedInputBatches()).containsExactly(0, 1, 0, 1, 0);
        assertThat(in.amount()).isEqualTo(50);
        assertThat(second.amount()).isZero();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(100);
        runLevelTick(level); reload();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(80);
        runLevelTick(level);
        assertThat(lane.finishPending()).isTrue();
        assertThat(out.amount()).isZero();
        runLevelTick(level); endLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(in.amount()).isEqualTo(50);
        assertThat(out.amount()).isEqualTo(100);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(60);
    }

    @ParameterizedTest @EnumSource(Family.class)
    void an_uncommitted_retained_input_quote_requires_the_material_but_does_not_extract_it(Family family) {
        var in = family.store(IOType.INPUT, 600);
        var context = new CraftingContext(new CapabilitySnapshot(List.of(in.port)));
        var requirements = List.of(family.input(300, 0.25F));
        var result = context.planInputs(requirements, 1, Set.of(), Set.of(0));
        assertThat(result.successful()).isTrue();
        assertThat(result.plan().hasOperations(0)).isFalse();
        assertThat(result.plan().commitInputs()).isTrue();
        assertThat(in.amount()).isEqualTo(600);
        in.set.accept(0);
        assertThat(context.planInputs(requirements, 1, Set.of(), Set.of(0)).successful()).isFalse();
    }

    @Test void an_unconsumed_fluid_is_not_rerolled_or_required_after_payment_and_reload() {
        var water = RuntimeTestFixtures.fluidInput(BlockPos.ZERO.east());
        var out = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
        form("sampled_water", 1, water, out);
        water.nativeFluidHandler().setFluid(new FluidStack(Fluids.WATER, 500));
        var fluid = new FluidRequirement(RecipeModifier.IOType.INPUT, FluidIngredient.of(Fluids.WATER), 250,
                FluidStack.EMPTY, 1F, List.of(), 0.5F);
        var source = recipe(2, fluid, MachineRequirement.itemOutput(new ItemStack(Items.GOLD_NUGGET)));
        var draws = payWithSample(source, 0.75D);
        assertThat(water.nativeFluidHandler().getFluidInTank(0).getAmount()).isEqualTo(500);
        assertThat(lane.activeRecipe().inputConsumptionPlan().consumedInputBatches()).containsExactly(0, 0);
        runLevelTick(level); reload();
        water.nativeFluidHandler().setFluid(FluidStack.EMPTY);
        runLevelTick(level); runLevelTick(level); endLevelTick(level);
        assertThat(out.itemHandler().amount(0)).isOne();
        assertThat(lane.active()).isFalse();
        assertThat(draws).containsExactly(0.75D);
        assertThat(new CraftingContext(owner.componentRuntime().capabilitySnapshot()).planInputs(List.of(fluid), 1, Set.of(), Set.of(0)).successful()).isFalse();
    }

    @ParameterizedTest @CsvSource({"MANA,false", "MANA,true", "SOURCE,false", "SOURCE,true"})
    void half_a_batch_never_writes_and_one_capacity_wakeup_delivers_the_whole_paid_batch(Family family, boolean restore) {
        var in = family.store(IOType.INPUT, 600);
        var out = family.store(IOType.OUTPUT, 0);
        out.set.accept(out.capacity - 100);
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
        energy.energyStorage().setAmount(100);
        form("native_finish_capacity", 2, capabilityPort(BlockPos.ZERO.west(), in.port), capabilityPort(BlockPos.ZERO.east(), out.port), energy);
        pay(recipe(2, family.input(300, 1F), new EnergyRequirement(7), family.output(100)));
        assertThat(lane.parallelism()).isEqualTo(2);
        assertThat(in.amount()).isZero();
        runLevelTick(level); runLevelTick(level);
        assertThat(lane.finishPending()).isTrue();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(72);
        runLevelTick(level); endLevelTick(level);
        assertThat(lane.finishPending()).isTrue();
        assertThat(out.amount()).isEqualTo(out.capacity - 100);
        var failure = lane.failure();
        assertThat(failure).isNotNull();
        if (restore) reload();
        out.set.accept(out.capacity - 200);
        var resource = family == Family.MANA ? BotaniaManaIds.MANA : ArsSourceIds.SOURCE;
        owner.notifyResourceAvailability(Reason.OUTPUT_CAPACITY, resource);
        owner.notifyResourceAvailability(Reason.OUTPUT_CAPACITY, resource);
        runLevelTick(level); endLevelTick(level); runLevelTick(level);
        assertThat(out.amount()).isEqualTo(out.capacity);
        assertThat(lane.active()).isFalse();
        assertThat(in.amount()).isZero();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(72);
        assertThat(failure.reason()).isEqualTo(family == Family.MANA ? ManaFailureReasons.OUTPUT_BLOCKED : SourceFailureReasons.OUTPUT_BLOCKED);
    }
}
