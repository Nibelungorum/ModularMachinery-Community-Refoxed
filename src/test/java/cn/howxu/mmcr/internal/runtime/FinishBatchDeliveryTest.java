package cn.howxu.mmcr.internal.runtime;

import net.neoforged.neoforge.transfer.fluid.FluidResource;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import net.neoforged.neoforge.transfer.item.ItemResource;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineAppearanceSpec;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.MachineRole;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.PortTierRequirementSpec;
import cn.howxu.mmcr.api.machine.RecipeFailureActions;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.ParallelTier;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.internal.api.facade.behavior.BehaviorAdapters;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.internal.storage.LongFluidStorage;

import cn.howxu.mmcr.internal.tile.ParallelControllerBlockEntity;
import cn.howxu.mmcr.publicapi.recipe.Outputs;
import cn.howxu.mmcr.publicapi.runtime.ItemOutputView;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** The per-copy definition given to a script is distinct from the frozen batch owed to the output ports.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class FinishBatchDeliveryTest {
    private ServerThreadTestScope thread;
    private Map<Identifier, MachineRecipe> previous;
    private RecipeTestMachine cell;
    private ResourceStorage<ItemResource> items;
    private LongFluidStorage fluids;
    private CraftingRuntime lane;
    private int draws;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
        BuiltinFailureReasons.register();
    }
    @BeforeEach void setup() throws Exception {
        previous = RecipeRegistry.dynamicSnapshot();
        thread = ServerThreadTestScope.open();
    }
    @AfterEach void cleanup() throws Exception {
        try {
            if (cell != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(cell.level()));
            RecipeRegistry.replaceDynamic(previous);
        } finally { thread.close(); }
    }

    private void form(RecipeBehavior behavior, int batches, boolean waterPort) {
        var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
        var out = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
        var ports = new ArrayList<BlockEntity>(List.of(input, energy, out));
        if (waterPort) {
            var hatch = RuntimeTestFixtures.fluidOutput(BlockPos.ZERO.north());
            fluids = hatch.fluidStorage();
            ports.add(hatch);
        }
        if (batches > 1) {
            var parallel = new ParallelControllerBlockEntity(ParallelTier.NORMAL, BlockPos.ZERO.above(),
                    ModBlocks.BLOCKS.get("parallel_controller_normal").get().defaultBlockState());
            parallel.setCurrentParallelism(batches);
            ports.add(parallel);
        }
        var blocks = ports.toArray(BlockEntity[]::new);
        var pool = MMCR.id("finish_batch");
        var machine = new DynamicMachine(pool, pool.getPath(), RuntimeTestFixtures.portPattern(blocks),
                MachineControllerSpec.defaultsFor(pool), MachineAppearanceSpec.defaults(), PortRequirementSpec.none(),
                PortTierRequirementSpec.none(), List.of(), Map.of(), batches, batches > 1, false, 1, List.of(),
                MachineRole.NORMAL, Set.of(), List.of(), RecipeFailureActions.getDefaultAction(), behavior);
        var owner = RuntimeTestFixtures.formedController(machine, blocks);
        cell = new RecipeTestMachine(owner, input, energy, out);
        items = out.itemStorage();
        lane = RuntimeTestFixtures.craftingRuntime(owner);
        cell.stock(Items.COPPER_INGOT, batches);
        energy.energyStorage().setAmount(100);
    }

    private void start(int batches, boolean partial, double roll, MachineRequirement... outputs) {
        var rules = new ArrayList<MachineRequirement>(List.of(item(Items.COPPER_INGOT), new EnergyRequirement(7)));
        rules.addAll(List.of(outputs));
        var pool = cell.owner().currentRecipePoolId();
        var recipe = MachineRecipe.fromCanonical(pool.withSuffix("_recipe"), pool, 1, rules, List.of(), List.of(),
                0, 1, false, batches > 1, partial, Set.of());
        RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
        var match = materialMatch(cell.owner(), recipe);
        var receipts = new ArrayList<Boolean>();
        lane.submitCandidate(match.recipe(), cell.owner().getMaxParallelism(), match.planningResult().plan().inputScope(),
                () -> true, receipts::add, () -> { draws++; return roll; });
        assertThat(receipts).containsExactly(true);
        assertThat(lane.parallelism()).isEqualTo(batches);
        assertThat(cell.input().itemStorage().amount(0)).isZero();
        assertThat(energy()).isEqualTo(100);
        assertThat(lane.tickCount()).isZero();
    }
    private long energy() { return cell.energy().energyStorage().getAmountAsLong(); }
    private void tick() { runLevelTick(cell.level()); endLevelTick(cell.level()); }
    private void fillOtherSlots(int first) {
        for (int i = first; i < items.size(); i++) RuntimeTestFixtures.setItem(items, i, new ItemStack(Items.COBBLESTONE), 64);
    }
    private void assertBlocked() {
        assertThat(lane.active()).isTrue();
        assertThat(lane.finishPending()).isTrue();
        assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_OUTPUT);
        assertThat(lane.ledger().state().finalTickPaid()).isTrue();
        assertThat(lane.ledger().state().outputPaid()).isFalse();
    }
    private void reloadBlocked() {
        var paid = lane.ledger().state();
        var input = lane.activeRecipe().inputConsumptionPlan();
        var saved = new CompoundTag();
        RuntimeTestFixtures.save(lane, saved, cell.level().registryAccess());
        lane.invalidate();
        lane.load(RuntimeTestFixtures.input(saved, cell.level().registryAccess()), cell.owner().resourceDomain());
        lane.rebindCurrentVersions();
        assertBlocked();
        assertThat(lane.ledger().state()).isEqualTo(paid);
        assertThat(lane.activeRecipe().inputConsumptionPlan()).isEqualTo(input);
    }
    @ParameterizedTest @ValueSource(strings = {"missing_quantity", "wrong_length", "bad_rules", "bad_outputs"})
    void damaged_pending_delivery_is_not_requoted_or_partially_replayed(String damage) {
        var hooks = new AtomicInteger();
        form(RecipeBehavior.builder().beforeFinish(ctx -> hooks.incrementAndGet()).build(), 1, false);
        fillOtherSlots(0);
        start(1, false, 0.1, MachineRequirement.itemOutput(new ItemStack(Items.GOLD_NUGGET), 0.5F));
        tick(); tick();
        assertBlocked();
        var saved = new CompoundTag();
        RuntimeTestFixtures.save(lane, saved, cell.level().registryAccess());
        switch (damage) {
            case "missing_quantity" -> saved.remove("frozen_finish_amounts");
            case "wrong_length" -> saved.putLongArray("frozen_finish_amounts", new long[] {});
            case "bad_rules" -> saved.putString("delivery_requirements", "invalid");
            case "bad_outputs" -> saved.putString("delivery_outputs", "invalid");
        }
        lane.invalidate();
        lane.load(RuntimeTestFixtures.input(saved, cell.level().registryAccess()), cell.owner().resourceDomain());
        assertThat(lane.active()).isFalse();
        assertThat(lane.failure().reason()).isEqualTo(BuiltinFailureReasons.RECIPE_LOAD);
        tick();
        assertThat(hooks).hasValue(1);
        assertThat(energy()).isEqualTo(93);
        assertThat(items.resource(0).is(Items.COBBLESTONE)).isTrue();
    }

    private void wake() {
        cell.owner().notifyResourceAvailability(Reason.OUTPUT_CAPACITY, null);
        cell.owner().notifyResourceAvailability(Reason.OUTPUT_CAPACITY, null);
        endLevelTick(cell.level());
        assertThat(lane.ledger().state().outputPaid()).isFalse();
        tick();
    }
    private static ItemStack named(Item item, String label) {
        var stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(label));
        return stack;
    }

    @ParameterizedTest @CsvSource({"false,open", "true,open", "false,blocked", "true,blocked", "false,reload", "true,reload"})
    void java_finish_reads_per_copy_and_delivers_the_frozen_or_replaced_batch_once(boolean replace, String capacity) {
        var original = named(Items.IRON_NUGGET, "original");
        var replacement = named(Items.GOLD_NUGGET, "replacement");
        var hooks = new AtomicInteger();
        var blocked = !capacity.equals("open");
        var behavior = BehaviorAdapters.configureRecipe(RecipeBehavior.builder(), spec -> spec.beforeFinish(ctx -> {
            hooks.incrementAndGet();
            assertThat(ctx.effectiveParallelism()).isEqualTo(3);
            var view = (ItemOutputView) ctx.outputs().getFirst();
            assertThat(ItemStack.isSameItemSameComponents(view.stack(), original)).isTrue();
            assertThat(view.amount()).isOne();
            assertThat(view.chance()).isEqualTo(0.5F);
            view.stack().setCount(64);
            assertThat(view.stack().getCount()).isOne();
            assertThat(energy()).isEqualTo(79);
            assertThat(items.amount(0)).isEqualTo(blocked ? 64 : 0);
            if (replace) ctx.setOutputs(List.of(Outputs.item(replacement)));
        })).build();
        form(behavior, 3, false);
        if (blocked) fillOtherSlots(0);
        start(3, false, 0.25, MachineRequirement.itemOutput(original, 0.5F));
        assertThat(draws).isOne();
        tick();
        assertThat(lane.finishPending()).isTrue();
        assertThat(energy()).isEqualTo(79);
        assertThat(hooks).hasValue(0);
        tick();
        assertThat(hooks).hasValue(1);
        if (blocked) {
            assertBlocked();
            assertThat(items.resource(0).is(Items.COBBLESTONE)).isTrue();
            if (capacity.equals("reload")) reloadBlocked();
            RuntimeTestFixtures.setItem(items, 0, ItemStack.EMPTY, 0);
            wake();
        }
        assertThat(lane.active()).isFalse();
        assertThat(lane.ledger().state().outputPaid()).isTrue();
        tick();
        assertThat(hooks).hasValue(1);
        assertThat(draws).isOne();
        assertThat(energy()).isEqualTo(79);
        assertThat(ItemStack.isSameItemSameComponents(RuntimeTestFixtures.stack(items, 0), replace ? replacement : original)).isTrue();
        assertThat(items.amount(0)).isEqualTo(replace ? 3 : 2);
    }

    @ParameterizedTest @CsvSource({"0,0.25,false", "0.5,0.75,false", "0.5,0.25,true", "1,0.75,true"})
    void only_a_selected_byproduct_requires_space_and_no_part_of_that_batch_is_visible_early(float chance, double roll, boolean hit) {
        form(RecipeBehavior.defaults(), 1, false);
        fillOtherSlots(1);
        var primary = new ItemStack(Items.GOLD_NUGGET);
        var secondary = named(Items.IRON_NUGGET, "byproduct");
        start(1, false, roll, MachineRequirement.itemOutput(primary), MachineRequirement.itemOutput(secondary, chance));
        tick(); tick();
        if (hit) {
            assertBlocked();
            assertThat(items.amount(0)).isZero();
            reloadBlocked();
            RuntimeTestFixtures.setItem(items, 1, ItemStack.EMPTY, 0);
            wake();
            assertThat(ItemStack.isSameItemSameComponents(RuntimeTestFixtures.stack(items, 1), secondary)).isTrue();
            assertThat(items.amount(1)).isOne();
        } else {
            assertThat(items.resource(1).is(Items.COBBLESTONE)).isTrue();
            assertThat(items.amount(1)).isEqualTo(64);
        }
        tick();
        assertThat(lane.active()).isFalse();
        assertThat(lane.ledger().state().outputPaid()).isTrue();
        assertThat(energy()).isEqualTo(93);
        assertThat(items.resource(0).is(Items.GOLD_NUGGET)).isTrue();
        assertThat(items.amount(0)).isOne();
        assertThat(draws).isEqualTo(chance == 0F || chance == 1F ? 0 : 1);
    }

    @ParameterizedTest @CsvSource({"water600,false", "water600,true", "iron44,true", "empty,true", "absent,true", "absent,false"})
    void partial_policy_can_omit_a_missing_water_receiver_but_cannot_truncate_a_present_one(String layout, boolean partial) {
        boolean hasWater = !layout.equals("absent");
        form(RecipeBehavior.defaults(), 1, hasWater);
        fillOtherSlots(1);
        var water = new FluidStack(Fluids.WATER, 1000);
        var iron = new ItemStack(Items.IRON_INGOT, 64);
        long oldIron = layout.equals("iron44") ? 44 : 0;
        RuntimeTestFixtures.setItem(items, 0, iron, oldIron);
        long oldWater = layout.equals("water600") ? fluids.capacity(0, FluidResource.of(water)) - 600 : 0;
        if (hasWater) {
            fluids.setContents(0, FluidResource.of(water), oldWater);
            for (int i = 1; i < fluids.size(); i++) fluids.setContents(i, FluidResource.of(new FluidStack(Fluids.LAVA, 1)), fluids.capacity(i, FluidResource.of(Fluids.LAVA)));
        }
        start(1, partial, 0, MachineRequirement.itemOutput(iron), MachineRequirement.fluidOutput(water));
        tick(); tick();
        if (oldIron != 0 || oldWater != 0 || !hasWater && !partial) {
            assertBlocked();
            assertThat(items.amount(0)).isEqualTo(oldIron);
            if (hasWater) assertThat(fluids.amount(0)).isEqualTo(oldWater);
            assertThat(energy()).isEqualTo(93);
            if (!hasWater) return;
            if (oldIron > 0) RuntimeTestFixtures.setItem(items, 1, ItemStack.EMPTY, 0);
            if (oldWater > 0) {
                oldWater = fluids.capacity(0, FluidResource.of(water)) - 1000;
                fluids.setContents(0, FluidResource.of(water), oldWater);
            }
            wake();
        }
        tick();
        assertThat(lane.active()).isFalse();
        assertThat(lane.ledger().state().outputPaid()).isTrue();
        assertThat(items.resource(0).is(Items.IRON_INGOT)).isTrue();
        assertThat(items.amount(0)).isEqualTo(64);
        if (oldIron > 0) {
            assertThat(items.resource(1).is(Items.IRON_INGOT)).isTrue();
            assertThat(items.amount(1)).isEqualTo(44);
        }
        if (hasWater) {
            assertThat(fluids.getFluidStack().is(Fluids.WATER)).isTrue();
            assertThat(fluids.amount(0)).isEqualTo(oldWater + 1000);
        }
        assertThat(energy()).isEqualTo(93);
    }
}
