package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.internal.storage.LongResourceStorage;
import net.neoforged.neoforge.transfer.item.ItemResource;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.FactoryThreadSpec;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.recipe.FactoryRecipeThread;

import cn.howxu.mmcr.internal.tile.FactorySchedulerBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason.INPUT_AVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;

/** Counts visits to real lane objects and native item storage, not just successful allocations.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class FactoryDiscoveryCostTest {
    private final List<ServerLevel> levels = new ArrayList<>();

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @AfterEach void cleanup() {
        for (var level : levels) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        RecipeRegistry.clearForTesting();
    }

    @Test void one_wakeup_costs_the_same_with_one_or_ten_thousand_real_idle_slots(TestReporter report) throws Exception {
        try (var thread = ServerThreadTestScope.open()) {
            // The production limit is 1,024 per factory. All ten large factories share one Level;
            // every core slot below is actually allocated and eligible for the same missing recipe.
            var one = measureIdle(1, 1, report);
            var many = measureIdle(10, 1_000, report);
            assertThat(many).isEqualTo(one);
        }
    }

    @Test void one_factory_collects_the_same_input_at_its_lane_limit_and_at_ten_thousand_logical_slots() throws Exception {
        try (var thread = ServerThreadTestScope.open()) {
            var small = wake(formIdle(1, 1));
            var atLimit = formIdle(1, FactoryRuntime.MAX_LANES);
            var owner = atLimit.owners().getFirst();
            assertThat(wake(atLimit)).isEqualTo(small);
            // Stress the collector's free-slot argument only. This is not 10,000 player-installable lanes.
            owner.recipeRuntime().setCapacity(10_000);
            assertThat(owner.recipeRuntime().freeSlots()).isEqualTo(10_000);
            assertThat(wake(atLimit)).isEqualTo(small);
            assertThat(small).isEqualTo(new Work(1, 1, 0, 0, 1, 0));
        }
    }

    private Farm formIdle(int machines, int slots) throws Exception {
        var pool = MMCR.id("empty_factory_" + slots);
        var recipe = ironRecipe(pool, "target");
        var counters = new Counters();
        var owners = new ArrayList<MachineControllerBlockEntity>();
        var spec = new FactoryThreadSpec("idle", List.of(recipe.id()));
        var cores = Collections.nCopies(slots - 1, spec);
        RuntimeTestFixtures.registerRecipePool(pool);
        RecipeRegistry.registerStatic(recipe);
        for (int i = 0; i < machines; i++) {
            var pos = BlockPos.ZERO.east(i * 4);
            var input = bus(pos.east(), counters);
            var owner = i == 0 ? RuntimeTestFixtures.formedFactory(pool, slots, 1, cores, input)
                    : RuntimeTestFixtures.formNeighbor(owners.getFirst(), owners.getFirst().currentStructureSnapshot().machine(),
                            pos, input, scheduler(pos.above()));
            if (i == 0) levels.add((ServerLevel) owner.getLevel());
            owners.add(owner);
            var factory = RuntimeTestFixtures.controllerRuntime(owner).factoryRuntime();
            owner.factoryScheduler().setThreadLimit(owner.effectiveFactoryThreadLimit());
            factory.syncCoreLanesIfNeeded(owner, owner.currentStructureSnapshot().machine(), owner.recipesForMachine());
            assertThat(factory.laneCount()).isEqualTo(slots);
            assertThat(owner.recipeRuntime().freeSlots()).isEqualTo(slots);
            counters.watch(factory);
        }
        var level = (ServerLevel) owners.getFirst().getLevel();
        // Pay the initial formation Lazy before measuring a quiet interval or a targeted wakeup.
        RuntimeTestFixtures.runLevelTick(level);
        drain(level);
        return new Farm(level, counters, owners);
    }

    private static Work wake(Farm farm) {
        var before = farm.sample();
        farm.owners().getLast().notifyResourceAvailability(INPUT_AVAILABLE, Items.IRON_INGOT);
        RuntimeTestFixtures.runLevelTick(farm.level());
        drain(farm.level());
        return farm.sample().minus(before);
    }

    private Work measureIdle(int machines, int slots, TestReporter report) throws Exception {
        var farm = formIdle(machines, slots);
        var level = farm.level();
        var work = wake(farm);
        report.publishEntry("idle slots=" + (machines * slots), work.toString());
        assertThat(work.collections()).isOne();
        assertThat(work.submissions()).isOne();
        assertThat(work.placements()).isZero();
        assertThat(work.slotReads()).isPositive(); // a real capture of the empty physical input
        assertThat(work.laneVisits()).isZero();
        assertThat(work.writes()).isZero();
        var afterWake = farm.sample();
        for (int tick = 0; tick < 58; tick++) RuntimeTestFixtures.runLevelTick(level);
        var after = farm.sample();
        assertThat(after.collections()).isEqualTo(afterWake.collections());
        assertThat(after.submissions()).isEqualTo(afterWake.submissions());
        RuntimeTestFixtures.runLevelTick(level);
        drain(level);
        var lazy = farm.sample().minus(after);
        assertThat(lazy.collections()).as("wake did not reset the original Lazy deadline").isEqualTo(machines);
        assertThat(lazy.submissions()).isEqualTo(machines);
        assertThat(lazy.slotReads()).isEqualTo(work.slotReads() * machines);
        assertThat(lazy.laneVisits()).isZero();
        return work;
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_due_structure_check_cannot_become_an_unrequested_reader_of_a_thousand_empty_slots(boolean readFirst) throws Exception {
        try (var thread = ServerThreadTestScope.open()) {
            var farm = formIdle(1, 1_000);
            var owner = farm.owners().getFirst();
            var factory = RuntimeTestFixtures.controllerRuntime(owner).factoryRuntime();
            long initial = factory.laneProjectionsForTesting();
            if (readFirst) {
                assertThat(owner.runtimeSnapshot().factory().presentationLanes()).hasSize(1_000);
                assertThat(factory.laneProjectionsForTesting() - initial).isEqualTo(1_000);
            }
            var before = farm.sample();
            long projections = factory.laneProjectionsForTesting();
            int checks = owner.structureSafetyCheckCountForTesting();
            for (int tick = 0; tick <= ServerConfig.structureSafetyCheckIntervalTicks()
                    && checks == owner.structureSafetyCheckCountForTesting(); tick++) RuntimeTestFixtures.runLevelTick(farm.level());
            drain(farm.level());
            assertThat(owner.structureSafetyCheckCountForTesting()).isEqualTo(checks + 1);
            assertThat(owner.currentStructureSnapshot().formed()).isTrue();
            var work = farm.sample().minus(before);
            assertThat(factory.laneProjectionsForTesting() - projections)
                    .as("new lane projections on the way to an intact safety check; %s", work).isZero();
            assertThat(work.laneVisits()).isZero();
        }
    }

    @ParameterizedTest @ValueSource(ints = {1, 8})
    void a_full_machine_rejects_even_a_different_funded_candidate_before_reading_the_first_bus(int slots) throws Exception {
        try (var thread = ServerThreadTestScope.open()) {
            var counters = new Counters();
            var input = bus(BlockPos.ZERO.east(), counters);
            var pool = MMCR.id("full_cost_" + slots);
            var owner = slots == 1 ? RuntimeTestFixtures.formedController(new DynamicMachine(pool, pool.getPath(),
                    RuntimeTestFixtures.portPattern(input)), input) : RuntimeTestFixtures.formedFactory(pool, slots, 1, input);
            var level = (ServerLevel) owner.getLevel();
            levels.add(level);
            var recipes = new ArrayList<MachineRecipe>();
            for (int i = 0; i <= slots; i++) {
                var recipe = ironRecipe(pool, "funded_" + i);
                RecipeRegistry.registerStatic(recipe);
                recipes.add(recipe);
            }
            RuntimeTestFixtures.setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), slots + 1);
            var spare = RuntimeTestFixtures.materialMatch(owner, recipes.getLast());
            owner.notifyResourceAvailability(INPUT_AVAILABLE, Items.IRON_INGOT);
            var receipts = new ArrayList<Boolean>();
            for (int i = 0; i < slots; i++) owner.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(owner, recipes.get(i)), receipts::add);
            assertThat(receipts).containsExactlyElementsOf(Collections.nCopies(slots, true));
            assertThat(owner.recipeRuntime().freeSlots()).isZero();
            assertThat(input.itemStorage().amount(0)).isOne();
            assertThat(owner.recipeRuntime().occupied(spare.recipe().id())).isFalse();
            if (slots > 1) counters.watch(RuntimeTestFixtures.controllerRuntime(owner).factoryRuntime());
            var owners = List.of(owner);
            var before = counters.sample(owners);
            owner.submitRecipeCandidate(spare, receipts::add);
            assertThat(receipts.getLast()).isFalse();
            for (int tick = 0; tick < 61; tick++) {
                owner.notifyResourceAvailability(INPUT_AVAILABLE, Items.IRON_INGOT);
                RuntimeTestFixtures.runLevelTick(level);
            }
            drain(level);
            assertThat(counters.sample(owners).minus(before)).isEqualTo(new Work(0, 0, 0, 0, 0, 0));
            assertThat(input.itemStorage().amount(0)).isOne();
        }
    }

    private static MachineRecipe ironRecipe(Identifier pool, String name) {
        return MachineRecipe.fromCanonical(pool.withSuffix("_" + name), pool, 200, List.of(new ItemRequirement(IOType.INPUT,
                Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY)), List.of(), List.of(), 0, 1, false, false, false, Set.of());
    }

    private static FactorySchedulerBlockEntity scheduler(BlockPos pos) {
        return new FactorySchedulerBlockEntity(pos, ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
    }

    private static ItemInputBusBlockEntity bus(BlockPos pos, Counters counters) {
        var storage = new LongResourceStorage<>(ItemResource.class, 1, 64L, ItemResource::isEmpty, () -> counters.writes++) {
            @Override public ItemResource resource(int slot) { counters.slotReads++; return super.resource(slot); }
            @Override public long amount(int slot) { counters.slotReads++; return super.amount(slot); }
        };
        return new ItemInputBusBlockEntity(pos, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState()) {
            @Override public ResourceStorage<ItemResource> itemStorage() { return storage; }
        };
    }

    private static void drain(ServerLevel level) {
        MachineAsyncCoordinator.get(level).completeUntilIdleForTesting(() -> SharedIoCoordinator.get(level).settle(level));
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private static final class Counters {
        long laneVisits, slotReads, writes;

        @SuppressWarnings("unchecked")
        void watch(FactoryRuntime factory) throws ReflectiveOperationException {
            var field = FactoryRuntime.class.getDeclaredField("lanes");
            field.setAccessible(true);
            var lanes = (List<FactoryRecipeThread>) field.get(factory);
            field.set(factory, new AbstractList<FactoryRecipeThread>() {
                @Override public FactoryRecipeThread get(int index) { laneVisits++; return lanes.get(index); }
                @Override public int size() { return lanes.size(); }
                @Override public void add(int index, FactoryRecipeThread lane) { lanes.add(index, lane); }
                @Override public FactoryRecipeThread remove(int index) { return lanes.remove(index); }
                @Override public FactoryRecipeThread set(int index, FactoryRecipeThread lane) { return lanes.set(index, lane); }
            });
        }

        Work sample(List<MachineControllerBlockEntity> owners) {
            long collections = 0, submissions = 0, placements = 0;
            for (var owner : owners) {
                var discovery = owner.recipeRuntime();
                collections += discovery.collectionsForTesting();
                submissions += discovery.submissionsForTesting();
                placements += discovery.slotPlacementsForTesting();
            }
            return new Work(collections, submissions, placements, laneVisits, slotReads, writes);
        }
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private record Farm(ServerLevel level, Counters counters, List<MachineControllerBlockEntity> owners) {
        Work sample() { return counters.sample(owners); }
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private record Work(long collections, long submissions, long placements, long laneVisits, long slotReads, long writes) {
        Work minus(Work old) {
            return new Work(collections - old.collections, submissions - old.submissions, placements - old.placements,
                    laneVisits - old.laneVisits, slotReads - old.slotReads, writes - old.writes);
        }
    }
}
