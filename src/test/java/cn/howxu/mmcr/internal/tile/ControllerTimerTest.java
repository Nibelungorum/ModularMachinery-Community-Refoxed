package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineAppearanceSpec;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.machine.MachineRole;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.PortTierRequirementSpec;
import cn.howxu.mmcr.api.machine.RecipeFailureActions;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.recipe.ActiveMachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.FactorySnapshot;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestReporter;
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
import static org.assertj.core.api.SoftAssertions.assertSoftly;

/** Measures visits to real paid slots separately from reads of their presentation.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class ControllerTimerTest {
    private ServerLevel level;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @AfterEach void cleanUp() {
        if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
        RecipeRegistry.clearForTesting();
    }

    @ParameterizedTest @CsvSource({"1,false,false", "64,false,false", "64,true,false", "64,false,true"})
    void timer_slots_do_not_request_intermediate_execution_but_real_tick_hooks_do(int slots, boolean reader, boolean hook,
                                                                                  TestReporter report) throws Exception {
        try (var thread = ServerThreadTestScope.open()) {
            var callbacks = new AtomicInteger();
            var behavior = hook ? RecipeBehavior.builder().recipeTick(c -> callbacks.incrementAndGet()).build() : RecipeBehavior.defaults();
            var pool = MMCR.id("timed_slots");
            var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
            var output = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
            var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
            var scheduler = new FactorySchedulerBlockEntity(BlockPos.ZERO.above(), ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
            var machine = new DynamicMachine(pool, pool.getPath(), RuntimeTestFixtures.portPattern(input, output, energy, scheduler),
                    MachineControllerSpec.defaultsFor(pool), MachineAppearanceSpec.defaults(), PortRequirementSpec.none(), PortTierRequirementSpec.none(),
                    List.of(), Map.of(), 1, false, true, slots, List.of(), MachineRole.NORMAL, Set.of(), List.of(), RecipeFailureActions.getDefaultAction(), behavior);
            var owner = new CountingController();
            RuntimeTestFixtures.registerRecipePool(pool);
            RuntimeTestFixtures.formStructureWithComponents(owner, machine, input, output, energy, scheduler);
            var cell = new RecipeTestMachine(owner, input, energy, output);
            level = cell.level();
            cell.installWorkers(MachineAsyncCoordinator.forTesting(Runnable::run));
            var sources = new ArrayList<MachineRecipe>();
            for (int i = 0; i < slots; i++) sources.add(cell.recipe("timer_" + i, 200, item(Items.IRON_INGOT)));
            RecipeRegistry.registerStaticBatch(sources);
            cell.stock(Items.IRON_INGOT, slots);
            var receipts = new ArrayList<Boolean>();
            for (var source : sources) owner.submitRecipeCandidate(materialMatch(owner, source), receipts::add);
            assertThat(receipts).hasSize(slots).containsOnly(true);
            assertThat(input.itemStorage().amount(0)).isZero();
            var lanes = List.copyOf(cell.active());
            assertThat(lanes).hasSize(slots);
            var accounts = lanes.stream().map(lane -> lane.ledger().state()).toList();
            var runtime = RuntimeTestFixtures.controllerRuntime(owner);
            int checks = owner.checks;
            int projections = runtime.projectionBuildCountForTesting();
            int safety = owner.structureSafetyCheckCountForTesting();
            long collections = owner.recipeRuntime().collectionsForTesting();
            long inputRevision = input.storageRevision(), outputRevision = output.storageRevision();
            int readerBuilds = 0;
            FactorySnapshot atEighty = null;
            for (int tick = 1; tick <= 200; tick++) {
                runLevelTick(level);
                if (reader && tick == 80) {
                    int before = runtime.projectionBuildCountForTesting();
                    atEighty = owner.runtimeSnapshot().factory();
                    readerBuilds = runtime.projectionBuildCountForTesting() - before;
                }
            }
            int intermediate = owner.checks - checks;
            int unrequested = runtime.projectionBuildCountForTesting() - projections - readerBuilds;
            int structureChecks = owner.structureSafetyCheckCountForTesting() - safety;
            int businessTicks = callbacks.get();
            String observed = "intermediate eligibility=" + intermediate + ", callbacks=" + businessTicks + ", reader builds=" + readerBuilds
                    + ", other builds=" + unrequested + ", structure checks=" + structureChecks;
            report.publishEntry("slots=" + slots + ", reader=" + reader + ", hook=" + hook, observed);
            assertThat(owner.recipeRuntime().collectionsForTesting()).isEqualTo(collections);
            assertThat(input.storageRevision()).isEqualTo(inputRevision);
            assertThat(output.storageRevision()).isEqualTo(outputRevision);
            assertThat(output.itemStorage().amount(0)).isZero();
            assertThat(lanes).allSatisfy(lane -> assertThat(lane.tickCount()).isEqualTo(200));
            if (!hook) assertThat(lanes.stream().map(lane -> lane.ledger().state()).toList()).isEqualTo(accounts);
            if (reader) {
                assertThat(atEighty).isNotNull();
                assertThat(atEighty.presentationLanes()).hasSize(slots).allSatisfy(lane -> assertThat(lane.tick()).isEqualTo(80));
                assertThat(readerBuilds).as("current projection for a real reader").isOne();
            }
            // T+201, not the last working tick. Repeated Post may not deliver twice.
            runLevelTick(level); endLevelTick(level);
            assertThat(owner.checks).isGreaterThan(checks + intermediate);
            assertThat(output.itemStorage().resource(0).is(Items.GOLD_NUGGET)).isTrue();
            assertThat(output.itemStorage().amount(0)).isEqualTo(slots);
            assertThat(cell.active()).isEmpty();
            assertSoftly(soft -> {
                if (hook) soft.assertThat(intermediate).isGreaterThanOrEqualTo(slots * 200);
                else soft.assertThat(intermediate).as("no intermediate processing visit").isZero();
                soft.assertThat(businessTicks).isEqualTo(hook ? slots * 200 : 0);
                soft.assertThat(unrequested).as("projections outside the reader: %s", observed).isZero();
            });
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void restoring_a_paid_timer_counts_only_loaded_game_time_without_repaying_its_start(boolean saveWhileLoaded) throws Exception {
        try (var thread = ServerThreadTestScope.open()) {
            var id = MMCR.id("test_cube"); // The replacement BE must resolve this registered block's machine on load.
            var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
            var output = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
            var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
            var machine = new DynamicMachine(id, id.getPath(), RuntimeTestFixtures.portPattern(input, output, energy));
            MachineRegistry.clearForTesting();
            MachineRegistry.register(machine);
            var owner = RuntimeTestFixtures.formedController(machine, input, output, energy);
            var cell = new RecipeTestMachine(owner, input, energy, output);
            level = cell.level(); cell.installWorkers(MachineAsyncCoordinator.forTesting(Runnable::run));
            owner.onLoad(); runLevelTick(level);
            var recipe = cell.recipe("paused_clock_on_disk", 200, item(Items.IRON_INGOT));
            RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
            cell.stock(Items.IRON_INGOT, 1);
            var receipts = new ArrayList<Boolean>();
            owner.submitRecipeCandidate(materialMatch(owner, recipe), receipts::add);
            assertThat(receipts).containsExactly(true);
            var lane = RuntimeTestFixtures.craftingRuntime(owner);
            var paid = lane.ledger().state();
            for (int tick = 0; tick < 80; tick++) runLevelTick(level);
            assertThat(lane.tickCount()).isEqualTo(80);
            assertThat(lane.ledger().state()).isEqualTo(paid);
            var registries = level.registryAccess();
            CompoundTag saved;
            if (saveWhileLoaded) {
                saved = owner.saveWithFullMetadata(registries);
                owner.onChunkUnloaded();
            } else {
                owner.onChunkUnloaded();
                saved = owner.saveWithFullMetadata(registries);
            }
            var savedInput = input.saveWithFullMetadata(registries);
            var savedOutput = output.saveWithFullMetadata(registries);
            owner.setRemoved();
            for (int tick = 0; tick < 600; tick++) runLevelTick(level);
            var fresh = RuntimeTestFixtures.controllerEntity(id, owner.getBlockPos(), owner.getBlockState());
            var freshInput = RuntimeTestFixtures.itemInput(input.getBlockPos());
            var freshOutput = RuntimeTestFixtures.itemOutput(output.getBlockPos());
            RuntimeTestFixtures.replaceBlockEntity(owner, freshInput); freshInput.loadWithComponents(RuntimeTestFixtures.input(savedInput, registries));
            RuntimeTestFixtures.replaceBlockEntity(owner, freshOutput); freshOutput.loadWithComponents(RuntimeTestFixtures.input(savedOutput, registries));
            RuntimeTestFixtures.replaceBlockEntity(owner, fresh); fresh.loadWithComponents(RuntimeTestFixtures.input(saved, registries));
            fresh.onLoad();
            for (int tick = 0; tick < 32 && !fresh.runtimeRestorationComplete(); tick++) runLevelTick(level);
            endLevelTick(level);
            assertThat(fresh.runtimeRestorationComplete()).isTrue();
            var restored = RuntimeTestFixtures.craftingRuntime(fresh);
            assertThat(restored.recipe()).isNotNull();
            assertThat(ActiveMachineRecipe.sameDefinition(restored.recipe(), recipe, registries)).isTrue();
            assertThat(restored.totalTick()).isEqualTo(200);
            assertThat(restored.tickCount()).isEqualTo(80);
            assertThat(restored.ledger().state().paidAttempts()).isEqualTo(paid.paidAttempts());
            assertThat(restored.ledger().state().sequence()).isEqualTo(paid.sequence());
            assertThat(freshInput.itemStorage().amount(0)).isZero();
            for (int tick = 0; tick < 120; tick++) runLevelTick(level);
            assertThat(restored.tickCount()).isEqualTo(200);
            assertThat(freshOutput.itemStorage().amount(0)).isZero();
            runLevelTick(level); endLevelTick(level);
            assertThat(freshOutput.itemStorage().resource(0).is(Items.GOLD_NUGGET)).isTrue();
            assertThat(freshOutput.itemStorage().amount(0)).isOne();
            assertThat(restored.active()).isFalse();
            assertThat(restored.ledger().state().outputPaid()).isTrue();
        } finally {
            MachineRegistry.clearForTesting();
            MachineRegistry.restoreStartupForTesting();
        }
    }

    /** Counts entry into the real eligibility check, not just successful grants.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private static final class CountingController extends MachineControllerBlockEntity {
        private int checks;
        CountingController() {
            super(BlockPos.ZERO, ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState()
                    .setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        }
        @Override public boolean recipeExecutionEligible(ServerLevel level) {
            checks++;
            return super.recipeExecutionEligible(level);
        }
    }
}
