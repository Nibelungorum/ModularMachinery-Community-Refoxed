package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestSupport;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.level.LevelEvent;
import java.util.Map;
import java.util.Set;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Formed input binding and process-specific payments, using the actual bus and hatch stores.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class ControllerRecipeRuntimeTest {
    private ServerThreadTestScope serverThread;
    private ServerLevel level;

    @BeforeAll
    static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @BeforeEach void serverThread() throws Exception { serverThread = ServerThreadTestScope.open(); }
    @AfterEach void cleanup() throws Exception {
        try {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        } finally {
            serverThread.close();
        }
    }

    @Test
    void simulation_never_spends_and_each_slot_receives_only_its_own_real_debit() {
        var port = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), port);
        port.itemHandler().setContents(0, iron(), 20);
        var request = new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 20, ItemStack.EMPTY);
        var debit = controller.componentRuntime().recipeInputPorts().bind(controller, request, 0, 1,
                new InputScope(InputScope.Kind.ISOLATED, List.of(port.getBlockPos())));
        long revision = port.storageRevision();
        assertThat(debit.canPay()).isTrue();
        assertThat(port.itemHandler().amount(0)).isEqualTo(20);
        assertThat(port.storageRevision()).isEqualTo(revision);
        var receipts = new ArrayList<String>();
        for (var slot : List.of("first", "second")) {
            debit.submit(() -> true, () -> {}, response -> receipts.add(slot + ":" + response.success() + ":" + port.itemHandler().amount(0)));
        }
        assertThat(receipts).containsExactly("first:true:0", "second:false:0");
        assertThat(port.storageRevision()).isGreaterThan(revision);
    }

    @Test
    void scoped_payment_cannot_borrow_from_an_identical_item_in_another_bus() {
        var first = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        var second = RuntimeTestFixtures.itemInput(new BlockPos(2, 0, 0));
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), first, second);
        first.itemHandler().setContents(0, iron(), 19);
        second.itemHandler().setContents(0, iron(), 20);
        var request = new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 20, ItemStack.EMPTY);
        var receipts = new ArrayList<Boolean>();
        for (var port : List.of(first, second)) {
            controller.componentRuntime().recipeInputPorts().bind(controller, request, 0, 1,
                    new InputScope(InputScope.Kind.ISOLATED, List.of(port.getBlockPos())))
                    .submit(() -> true, () -> {}, response -> receipts.add(response.success()));
        }
        assertThat(receipts).containsExactly(false, true);
        assertThat(first.itemHandler().amount(0)).isEqualTo(19);
        assertThat(second.itemHandler().amount(0)).isZero();
    }

    @Test
    void hatch_rechecks_current_amount_instead_of_paying_an_earlier_quote() {
        var port = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), port);
        var debit = controller.componentRuntime().recipeInputPorts().bind(controller, new EnergyRequirement(20),
                0, 1, InputScope.legacy());
        port.energyStorage().setAmount(20);
        assertThat(debit.canPay()).isTrue();
        port.energyStorage().setAmount(19);
        var responses = new ArrayList<CapabilityResult>();
        debit.submit(() -> true, () -> {}, responses::add);
        assertThat(responses.getFirst().status().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
        assertThat(port.energyStorage().getAmountAsLong()).isEqualTo(19);
        port.energyStorage().setAmount(20);
        debit.submit(() -> true, () -> {}, responses::add);
        assertThat(responses.getLast().success()).isTrue();
        assertThat(port.energyStorage().getAmountAsLong()).isZero();
    }
    @ParameterizedTest @ValueSource(doubles = {0.25, 0.75})
    void chance_is_priced_before_the_debit_and_the_same_base_output_is_delivered_once(double sample) {
        var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        var output = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
        var machine = new DynamicMachine(MMCR.id("chance_machine"), "chance", RuntimeTestFixtures.portPattern(input, output));
        var controller = RuntimeTestFixtures.formedController(machine, input, output);
        level = (ServerLevel) controller.getLevel();
        input.itemHandler().setContents(0, iron(), 1);
        var recipe = RecipeTestSupport.create(MMCR.id("discovery_chance"), controller.currentRecipePoolId(), 1,
                List.of(new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1,
                        ItemStack.EMPTY, 1F, List.of(), DataComponentPredicateSet.EMPTY, 0.5F)),
                List.of(new MachineOutput.ItemOutput(iron(), 0.5F)));
        var candidate = search(controller, List.of(recipe)).search(1).matches().getFirst();
        var receipts = new ArrayList<Boolean>();
        var runtime = RuntimeTestFixtures.craftingRuntime(controller);
        var draws = new ArrayList<Double>();
        runtime.submitCandidate(candidate.recipe(), 1, candidate.planningResult().plan().inputScope(), () -> true,
                receipts::add, () -> { draws.add(sample); return sample; });
        assertThat(receipts).containsExactly(true);
        assertThat(draws).containsExactly(sample, sample);
        assertThat(input.itemHandler().amount(0)).isEqualTo(sample < 0.5 ? 0 : 1);
        assertThat(runtime.tickCount()).isZero();
        RuntimeTestFixtures.beginLevelTick(level, true);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(runtime.tickCount()).isOne();
        assertThat(output.itemHandler().amount(0)).isZero();
        RuntimeTestFixtures.beginLevelTick(level, true);
        RuntimeTestFixtures.endLevelTick(level);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(runtime.active()).isFalse();
        assertThat(draws).containsExactly(sample, sample);
        assertThat(output.itemHandler().amount(0)).isEqualTo(sample < 0.5 ? 1 : 0);
    }

    @Test
    void unfunded_energy_preserves_iron_and_same_capture_can_pay_the_next_candidate() {
        var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        var id = MMCR.id("parallel_admission_machine");
        var machine = new DynamicMachine(id, id.toString(), RuntimeTestFixtures.portPattern(input),
                MachineControllerSpec.defaultsFor(id), PortRequirementSpec.none(), List.of(), Map.of(), 4, true, false, 1);
        var controller = RuntimeTestFixtures.formedController(machine, input);
        level = (ServerLevel) controller.getLevel();
        input.itemHandler().setContents(0, iron(), 5);
        var iron = new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 2, ItemStack.EMPTY);
        var blocked = RecipeTestSupport.create(MMCR.id("price_first"), controller.currentRecipePoolId(), 20,
                List.of(iron, new EnergyRequirement(10)), List.of());
        var fallback = RecipeTestSupport.create(MMCR.id("price_second"), controller.currentRecipePoolId(), 20,
                List.of(iron), List.of(), List.of(), 0, 1, false, true, List.of(), false, Set.of());
        controller.componentRuntime().setAllowedModifierIds(Set.of(ResourceLocation.parse("parallelism")));
        controller.componentRuntime().replaceModifiers(Map.of("parallelism", List.of(
                MachineModifier.numeric("parallelism", "machine", 3D, "add", false))));
        RuntimeTestFixtures.republish(controller);
        var request = search(controller, List.of(fallback, blocked));
        var cursor = request.newPlanner();
        var receipts = new ArrayList<Boolean>();
        for (var expected : List.of(blocked, fallback)) {
            var candidate = request.result(cursor.advance(1)).matches().getFirst();
            assertThat(candidate.recipe()).isSameAs(expected);
            controller.submitRecipeCandidate(candidate, receipts::add);
            assertThat(input.itemHandler().amount(0)).isEqualTo(expected == blocked ? 5 : 1);
        }
        assertThat(receipts).containsExactly(false, true);
        assertThat(RuntimeTestFixtures.craftingRuntime(controller).parallelism()).isEqualTo(2);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void checking_an_intact_structure_preserves_its_paid_process(boolean requestCheck) throws Exception {
        var previous = RecipeRegistry.dynamicSnapshot();
        try {
            var iron = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
            var hatch = RuntimeTestFixtures.energyInput(BlockPos.ZERO.west());
            var id = MMCR.id("paid_structure_check");
            var machine = new DynamicMachine(id, "structure check", RuntimeTestFixtures.portPattern(iron, hatch));
            var controller = RuntimeTestFixtures.formedController(machine, iron, hatch);
            level = (ServerLevel) controller.getLevel();
            controller.onLoad();
            RuntimeTestFixtures.beginLevelTick(level, true);
            RuntimeTestFixtures.endLevelTick(level);

            var recipe = RecipeTestSupport.create(id, id, 8, List.of(new ItemRequirement(RecipeModifier.IOType.INPUT,
                    Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY), new EnergyRequirement(7)), List.of());
            RecipeRegistry.replaceDynamic(Map.of(id, recipe));
            iron.itemHandler().setContents(0, iron(), 1);
            hatch.energyStorage().setAmount(100);
            var receipts = new ArrayList<Boolean>();
            controller.submitRecipeCandidate(search(controller, List.of(recipe)).search(1).matches().getFirst(), receipts::add);
            var lane = RuntimeTestFixtures.craftingRuntime(controller);
            var paid = lane.activeRecipe();
            assertThat(receipts).containsExactly(true);
            assertThat(iron.itemHandler().amount(0)).isZero();
            RuntimeTestFixtures.beginLevelTick(level, true);
            RuntimeTestFixtures.endLevelTick(level);
            assertThat(lane.tickCount()).isOne();
            assertThat(hatch.energyStorage().getAmountAsLong()).isEqualTo(93L);

            if (requestCheck) controller.requestImmediateStructureCheck();
            RuntimeTestFixtures.beginLevelTick(level, true);
            RuntimeTestFixtures.endLevelTick(level);
            assertThat(controller.currentStructureSnapshot().formed()).isTrue();
            assertThat(lane.activeRecipe()).as("paid process after check: %s", lane.failure()).isSameAs(paid);
            assertThat(lane.tickCount()).isEqualTo(2);
            assertThat(hatch.energyStorage().getAmountAsLong()).isEqualTo(86L);
            assertThat(iron.itemHandler().amount(0)).isZero();
        } finally {
            RecipeRegistry.replaceDynamic(previous);
        }
    }

    private static AsyncRequirementPlanner.RecipeSearchRequest search(MachineControllerBlockEntity controller, List<MachineRecipe> recipes) {
        return AsyncRequirementPlanner.captureRecipeSearch(controller.executionRuntimeSnapshot(), recipes, 1,
                controller.componentRuntime().capabilitySnapshot(), List.of(), 0, new EffectiveRecipeSet.Cache());
    }

    private static ItemStack iron() {
        var stack = new ItemStack(Items.IRON_INGOT);
        stack.set(DataComponents.MAX_STACK_SIZE, 64);
        return stack;
    }

}
