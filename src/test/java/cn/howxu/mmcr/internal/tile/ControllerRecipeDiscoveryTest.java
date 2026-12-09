package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Current stored materials decide specificity, never a delayed conflict probe.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class ControllerRecipeDiscoveryTest {
    private static final Identifier POOL = MMCR.id("discovery_machine");

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void highest_ranked_funded_recipe_starts_now_and_late_redstone_cannot_preempt_it(boolean hasRedstone) throws Exception {
        var previous = RecipeRegistry.dynamicSnapshot();
        ServerLevel level = null;
        try (var server = ServerThreadTestScope.open()) {
            var iron = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
            var redstone = RuntimeTestFixtures.itemInput(BlockPos.ZERO.west());
            var machine = new DynamicMachine(POOL, "discovery", RuntimeTestFixtures.portPattern(iron, redstone));
            var controller = RuntimeTestFixtures.formedController(machine, iron, redstone);
            level = (ServerLevel) controller.getLevel();
            RuntimeTestFixtures.setItem(iron.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 2);
            if (hasRedstone) RuntimeTestFixtures.setItem(redstone.itemStorage(), 0, new ItemStack(Items.REDSTONE), 1);
            var fallback = recipe("iron", List.of(input(Items.IRON_INGOT)));
            var specific = recipe("iron_redstone", List.of(input(Items.IRON_INGOT), input(Items.REDSTONE)));
            var search = AsyncRequirementPlanner.captureRecipeSearch(controller.executionRuntimeSnapshot(), List.of(fallback, specific),
                    1, controller.componentRuntime().capabilitySnapshot(), List.of(), 0, new EffectiveRecipeSet.Cache());
            var candidates = search.search(2).matches();
            assertThat(candidates.stream().map(match -> match.recipe()).toList())
                    .containsExactlyElementsOf(hasRedstone ? List.of(specific, fallback) : List.of(fallback));
            RecipeRegistry.replaceDynamic(Map.of(fallback.id(), fallback, specific.id(), specific));
            RuntimeTestFixtures.beginLevelTick(level, true);
            RuntimeTestFixtures.endLevelTick(level);
            // Let the real worker return its search result without advancing game time or imposing a latency SLA.
            var serverLevel = level;
            MachineAsyncCoordinator.get(level).completeUntilIdleForTesting(() -> SharedIoCoordinator.get(serverLevel).settle(serverLevel));
            var admitted = RuntimeTestFixtures.craftingRuntime(controller).activeRecipe();
            assertThat(admitted).isNotNull();
            assertThat(admitted.getRecipe()).isSameAs(hasRedstone ? specific : fallback);
            assertThat(iron.itemStorage().amount(0)).isEqualTo(1);
            assertThat(redstone.itemStorage().amount(0)).isZero();
            RuntimeTestFixtures.setItem(redstone.itemStorage(), 0, new ItemStack(Items.REDSTONE), 1);
            controller.recipeRuntime().changed(Reason.INPUT_AVAILABLE);
            var refused = new ArrayList<Boolean>();
            controller.submitRecipeCandidate(candidates.getLast(), refused::add);
            assertThat(refused).containsExactly(false);
            assertThat(controller.recipeRuntime().freeSlots()).isZero();
            long collections = controller.recipeRuntime().collectionsForTesting();
            for (int tick = 0; tick < 61; tick++) {
                RuntimeTestFixtures.beginLevelTick(level, true);
                RuntimeTestFixtures.endLevelTick(level);
            }
            assertThat(controller.recipeRuntime().collectionsForTesting()).isEqualTo(collections);
            assertThat(RuntimeTestFixtures.craftingRuntime(controller).activeRecipe()).isSameAs(admitted);
            assertThat(iron.itemStorage().amount(0)).isOne();
            assertThat(redstone.itemStorage().amount(0)).isOne();
        } finally {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            RecipeRegistry.replaceDynamic(previous);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_new_event_supersedes_only_the_old_event_not_the_outstanding_lazy_search(boolean lazyFirst) throws Exception {
        var previous = RecipeRegistry.dynamicSnapshot();
        ServerLevel level = null;
        try (var thread = ServerThreadTestScope.open()) {
            var cell = RecipeTestMachine.form("discovery_return_order", 1, RecipeBehavior.defaults());
            level = cell.level();
            var workers = new ArrayDeque<Runnable>();
            cell.installWorkers(MachineAsyncCoordinator.forTesting(workers::add));
            var iron = cell.recipe("b_iron", 80, input(Items.IRON_INGOT));
            var redstone = cell.recipe("a_redstone", 80, input(Items.REDSTONE));
            RecipeRegistry.replaceDynamic(Map.of(iron.id(), iron, redstone.id(), redstone));
            cell.stock(Items.IRON_INGOT, 1);
            RuntimeTestFixtures.runLevelTick(level);
            assertThat(workers).as("formation Lazy").hasSize(1);
            var lazy = workers.remove();
            cell.owner().notifyResourceAvailability(Reason.INPUT_AVAILABLE, Items.IRON_INGOT);
            RuntimeTestFixtures.runLevelTick(level);
            assertThat(workers).as("first event").hasSize(1);
            var obsolete = workers.remove();
            RuntimeTestFixtures.setItem(cell.input().itemStorage(), 1, new ItemStack(Items.REDSTONE), 1);
            cell.input().flushStorageChanges();
            RuntimeTestFixtures.runLevelTick(level);
            assertThat(workers).as("replacement event").hasSize(1);
            var latest = workers.remove();
            var discovery = cell.owner().recipeRuntime();
            assertThat(discovery.collectionsForTesting()).isEqualTo(3);
            obsolete.run(); cell.drain(workers);
            assertThat(discovery.slotPlacementsForTesting()).isZero();
            assertThat(cell.active()).isEmpty();
            (lazyFirst ? lazy : latest).run(); cell.drain(workers);
            assertThat(cell.active()).singleElement().satisfies(lane -> assertThat(lane.recipe()).isEqualTo(lazyFirst ? iron : redstone));
            (lazyFirst ? latest : lazy).run(); cell.drain(workers);
            assertThat(discovery.slotPlacementsForTesting()).isOne();
            assertThat(cell.input().itemStorage().amount(0)).isEqualTo(lazyFirst ? 0 : 1);
            assertThat(cell.input().itemStorage().amount(1)).isEqualTo(lazyFirst ? 1 : 0);
        } finally {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            RecipeRegistry.replaceDynamic(previous);
        }
    }

    @Test void a_cancelled_factory_search_can_still_start_at_the_original_lazy_without_another_notification() throws Exception {
        var previous = RecipeRegistry.dynamicSnapshot();
        ServerLevel level = null;
        try (var thread = ServerThreadTestScope.open()) {
            var cell = RecipeTestMachine.form("discovery_cancelled_factory", 1, RecipeBehavior.defaults());
            level = cell.level();
            var workers = new ArrayDeque<Runnable>();
            var coordinator = MachineAsyncCoordinator.forTesting(workers::add);
            cell.installWorkers(coordinator);
            var recipe = cell.recipe("retry_on_lazy", 20, input(Items.IRON_INGOT));
            RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
            cell.stock(Items.IRON_INGOT, 1);
            RuntimeTestFixtures.runLevelTick(level);
            long firstLazy = level.getGameTime();
            RuntimeTestFixtures.runLevelTick(level); // Include any event from flushing the initial iron.
            assertThat(workers).isNotEmpty();
            coordinator.cancel(cell.owner().getBlockPos()); cell.drain(workers);
            assertThat(cell.active()).isEmpty();
            assertThat(cell.input().itemStorage().amount(0)).isOne();
            long submissions = cell.owner().recipeRuntime().submissionsForTesting();
            while (level.getGameTime() < firstLazy + 59) RuntimeTestFixtures.runLevelTick(level);
            assertThat(cell.owner().recipeRuntime().submissionsForTesting()).isEqualTo(submissions);
            RuntimeTestFixtures.runLevelTick(level);
            assertThat(cell.owner().recipeRuntime().submissionsForTesting()).isEqualTo(submissions + 1);
            cell.drain(workers);
            assertThat(cell.active()).singleElement().satisfies(lane -> assertThat(lane.recipe()).isEqualTo(recipe));
            assertThat(cell.input().itemStorage().amount(0)).isZero();
        } finally {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            RecipeRegistry.replaceDynamic(previous);
        }
    }

    private static ItemRequirement input(Item item) { return new ItemRequirement(IOType.INPUT, Ingredient.of(item), 1, ItemStack.EMPTY); }
    private static MachineRecipe recipe(String name, List<MachineRequirement> rules) {
        return MachineRecipe.fromCanonical(MMCR.id("discovery_" + name), POOL, 100, rules,
                List.of(), List.of(), 0, 1, false, false, false, Set.of());
    }
}
