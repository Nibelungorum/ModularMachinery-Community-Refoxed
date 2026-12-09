package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.definition.RecipeStartContext;
import cn.howxu.mmcr.api.recipe.ActiveMachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineOutputAmount;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.OutputType;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.compat.ars_nouveau.ArsNouveauRecipeTypes;
import cn.howxu.mmcr.compat.ars_nouveau.SourceOutput;
import cn.howxu.mmcr.compat.botania.BotaniaRecipeTypes;
import cn.howxu.mmcr.compat.botania.ManaOutput;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedHeatOutput;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.network.PktMachineStatePayload;
import cn.howxu.mmcr.internal.runtime.ControllerRecipePresentation;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.runtime.FactoryRuntime;
import cn.howxu.mmcr.internal.runtime.FactorySnapshot;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that {@link MachineControllerBlockEntity#recipeOutputs()} falls back to the
 * controller's {@code CraftingRuntime.activeOutputs()} when no factory lane is active and
 * aggregates per-lane outputs when factory lanes are present.
 *
 * @author howxu <dev@howxu.cn>
 */
class MachineControllerRecipeOutputsTest {

    private ServerLevel level;
    private ItemInputBusBlockEntity input;
    private ServerThreadTestScope thread;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }
    @BeforeEach void setup() throws Exception { thread = ServerThreadTestScope.open(); }
    @AfterEach void cleanup() throws Exception {
        try { if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level)); }
        finally { thread.close(); }
    }

    private MachineControllerBlockEntity form(boolean factory) {
        var pool = MMCR.id("output_presentation_" + (factory ? "factory" : "ordinary"));
        input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.west());
        var output = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.east());
        var controller = factory ? RuntimeTestFixtures.formedFactory(pool, 2, 3, input, output) : RuntimeTestFixtures.formedController(
                new DynamicMachine(pool, pool.getPath(), RuntimeTestFixtures.portPattern(input, output)), input, output);
        level = (ServerLevel) controller.getLevel();
        return controller;
    }

    private MachineRecipe startOutput(MachineControllerBlockEntity controller, Item item, int count) {
        return startOutputs(controller, "_recipe", 1, new MachineOutput.ItemOutput(new ItemStack(item, count), 1F));
    }

    private MachineRecipe startOutputs(MachineControllerBlockEntity controller, String suffix, int batches, MachineOutput... outputs) {
        var pool = controller.currentRecipePoolId();
        input.itemHandler().setContents(0, new ItemStack(Items.IRON_INGOT), batches);
        var requirements = new ArrayList<MachineRequirement>();
        requirements.add(RecipeTestMachine.item(Items.IRON_INGOT));
        for (var output : outputs) requirements.add(OutputRegistry.toRequirement(output, List.of()));
        var recipe = MachineRecipe.fromCanonical(pool.withSuffix(suffix), pool, 20, requirements, List.of(outputs),
                List.of(), 0, 1, false, batches > 1, false, Set.of());
        var receipts = new ArrayList<Boolean>();
        controller.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(controller, recipe), receipts::add);
        assertThat(receipts).containsExactly(true);
        assertThat(input.itemHandler().amount(0)).isZero();
        return recipe;
    }

    @Test
    void emptyControllerReturnsEmptyOutputs() {
        MachineControllerBlockEntity controller = TestBootstrap.newController();
        assertThat(controller.recipeOutputs()).isEmpty();
    }

    @Test
    void factoryAggregationMergesIdenticalItems() {
        var controller = form(true);
        startOutputs(controller, "_stone", 1, new MachineOutput.ItemOutput(new ItemStack(Items.STONE, 4), 1F),
                new MachineOutput.ItemOutput(new ItemStack(Items.STONE, 6), 1F));
        List<MachineOutputAmount> merged = controller.recipeOutputs();
        assertThat(merged).hasSize(1);
        assertThat(merged.get(0).amount()).isEqualTo(10L);
        assertThat(((MachineOutput.ItemOutput) merged.get(0).output()).stack().getCount()).isEqualTo(4);
    }

    @Test
    void factoryDoesNotCombineDifferentScalarResources() {
        try (var types = RequirementHandlerRegistry.openTestScope(); var scope = OutputRegistry.openTestScope()) {
            ArsNouveauRecipeTypes.register();
            BotaniaRecipeTypes.register();
            var controller = form(true);
            startOutputs(controller, "_scalar", 1, new SourceOutput(10, 1F), new ManaOutput(20, 1F));
            assertThat(controller.recipeOutputs()).extracting(MachineOutputAmount::amount).containsExactly(10L, 20L);
        }
    }

    @Test
    void factoryAggregationReusesOneOwnedCopyPerInput() {
        try (var scope = OutputRegistry.openTestScope()) {
            OutputRegistry.register(CountingOutput.TYPE);
            var controller = form(true);
            startOutputs(controller, "_two", 2, new CountingOutput(4L, 0.8F), new CountingOutput(6L, 0.5F));
            startOutputs(controller, "_three", 3, new CountingOutput(3L, 0.7F));
            CountingOutput.COPIES.set(0);

            List<MachineOutputAmount> merged = controller.recipeOutputs();

            int copiesDuringAggregation = CountingOutput.COPIES.get();
            assertThat(merged).singleElement().satisfies(output -> {
                assertThat(output.amount()).isEqualTo(29L);
                CountingOutput owned = (CountingOutput) output.output();
                assertThat(owned.amount()).isEqualTo(4L);
                assertThat(owned.chance()).isEqualTo(0.5F);
            });
            // Three amount owners, three consumer reads, one materialized owner. No key/chance rereads.
            assertThat(copiesDuringAggregation).isEqualTo(7);
        }
    }

    @Test
    void factoryAggregationRetainsChanceAndOwnedItemStacks() {
        var controller = form(true);
        MachineOutput.ItemOutput first = new MachineOutput.ItemOutput(new ItemStack(Items.STONE, 4), 0.8F);
        MachineOutput.ItemOutput second = new MachineOutput.ItemOutput(new ItemStack(Items.STONE, 6), 0.5F);
        startOutputs(controller, "_chance", 1, first, second);
        MachineOutputAmount merged = controller.recipeOutputs().getFirst();
        MachineOutput.ItemOutput owned = (MachineOutput.ItemOutput) merged.output();
        assertThat(merged.amount()).isEqualTo(10L);
        assertThat(owned.chance()).isEqualTo(0.5F);
        owned.stack().setCount(64);
        assertThat(((MachineOutput.ItemOutput) merged.output()).stack().getCount()).isEqualTo(4);
        assertThat(first.stack().getCount()).isEqualTo(4);
        assertThat(second.stack().getCount()).isEqualTo(6);
        assertThat(controller.recipeOutputs().getFirst().amount()).isEqualTo(10L);
    }

    @Test
    void ordinaryMachineParallelismKeepsLongOutputAmount() {
        MachineControllerBlockEntity controller = TestBootstrap.newController();
        TestBootstrap.bindCraftingWithOutputs(controller,
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.STONE, Integer.MAX_VALUE), 1F)), 2L);

        assertThat(controller.recipeOutputs()).singleElement()
                .satisfies(output -> assertThat(output.amount()).isEqualTo((long) Integer.MAX_VALUE * 2L));
    }

    @Test
    void ordinaryMachineWithoutParallelismKeepsTheStackAmount() {
        MachineControllerBlockEntity controller = TestBootstrap.newController();
        TestBootstrap.bindCraftingWithOutputs(controller,
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.STONE, 4), 1F)), 1L);

        assertThat(controller.recipeOutputs()).singleElement()
                .satisfies(output -> assertThat(output.amount()).isEqualTo(4L));
    }

    @Test
    void factoryThreadsAggregateLongOutputAmounts() {
        var controller = form(true);
        var output = new MachineOutput.ItemOutput(new ItemStack(Items.STONE, Integer.MAX_VALUE), 1F);
        startOutputs(controller, "_first", 2, output);
        startOutputs(controller, "_second", 2, output);

        assertThat(controller.recipeOutputs()).singleElement()
                .satisfies(value -> assertThat(value.amount()).isEqualTo((long) Integer.MAX_VALUE * 4L));
    }

    @Test
    void outputAmountSaturatesAtLongMaximumAfterParallelScaling() {
        MachineControllerBlockEntity controller = TestBootstrap.newController();
        TestBootstrap.bindCraftingWithOutputs(controller,
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.STONE, Integer.MAX_VALUE), 1F)),
                Long.MAX_VALUE);

        assertThat(controller.recipeOutputs()).singleElement()
                .satisfies(output -> assertThat(output.amount()).isEqualTo(Long.MAX_VALUE));
    }

    @Test
    void runtimePresentationScalesOutputsEnergyAndHeatByParallelism() {
        CraftingRuntime runtime = TestBootstrap.newCraftingRuntime();
        TestBootstrap.configureCraftingWithPresentation(runtime,
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.DIAMOND, 3), 1F),
                        new LoadedHeatOutput(2.5D)),
                List.of(new EnergyRequirement(IOType.INPUT, 100L), new EnergyRequirement(IOType.OUTPUT, 50L)), 4L);

        ControllerRecipePresentation presentation = runtime.recipePresentation();

        assertThat(presentation.outputs()).extracting(MachineOutputAmount::amount).containsExactly(12L);
        assertThat(presentation.energyInputPerTick()).isEqualTo(400L);
        assertThat(presentation.energyOutputPerTick()).isEqualTo(200L);
        assertThat(presentation.heatOutputPerTick()).isEqualTo(10D);
        assertThat(presentation.parallelism()).isEqualTo(4L);
        assertThat(runtime.recipePresentation()).isSameAs(presentation);

        runtime.activeRecipe().setParallelism(2L);
        ControllerRecipePresentation scaled = runtime.recipePresentation();
        assertThat(scaled).isNotSameAs(presentation);
        assertThat(scaled.outputs()).extracting(MachineOutputAmount::amount).containsExactly(6L);
        assertThat(scaled.energyInputPerTick()).isEqualTo(200L);
        assertThat(scaled.energyOutputPerTick()).isEqualTo(100L);
        assertThat(scaled.heatOutputPerTick()).isEqualTo(5D);
    }

    @Test
    void ordinaryPresentationSurvivesProgressOnlyUpdates() {
        CraftingRuntime runtime = TestBootstrap.newCraftingRuntime();
        TestBootstrap.configureCraftingWithPresentation(runtime,
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.DIAMOND, 3), 1F)),
                List.of(new EnergyRequirement(IOType.INPUT, 100L)), 4L);
        runtime.activeRecipe().setTotalTick(20);
        ControllerRecipePresentation first = runtime.recipePresentation();

        runtime.activeRecipe().setTick(1);
        assertThat(runtime.recipePresentation()).isSameAs(first);
        runtime.pause();
        assertThat(runtime.recipePresentation()).isSameAs(first);
        runtime.resume();
        assertThat(runtime.recipePresentation()).isSameAs(first);

        runtime.activeRecipe().setParallelism(2L);
        ControllerRecipePresentation parallel = runtime.recipePresentation();
        assertThat(parallel).isNotSameAs(first);
        assertThat(parallel.outputs()).extracting(MachineOutputAmount::amount).containsExactly(6L);
        assertThat(parallel.energyInputPerTick()).isEqualTo(200L);
        runtime.activeRecipe().setTotalTick(40);
        ControllerRecipePresentation duration = runtime.recipePresentation();
        assertThat(duration).isNotSameAs(parallel);
        assertThat(duration.durationTicks()).isEqualTo(40);
        assertThat(runtime.recipePresentation()).isSameAs(duration);
    }

    @Test
    void ordinaryPresentationTracksExecutionRevisionWithoutRecipeReplacement() {
        CraftingRuntime runtime = TestBootstrap.newCraftingRuntime();
        TestBootstrap.configureCraftingWithPresentation(runtime,
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.DIAMOND, 3), 1F)),
                List.of(new EnergyRequirement(IOType.INPUT, 100L)), 2L);
        ActiveMachineRecipe active = runtime.activeRecipe();
        active.setTotalTick(20);
        ControllerRecipePresentation first = runtime.recipePresentation();
        long revision = active.effectiveExecutionRevision();

        active.setEffectiveExecutionSnapshot(new RecipeStartContext.ExecutionSnapshot(20,
                List.of(new EnergyRequirement(IOType.INPUT, 100L)),
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_INGOT, 5), 1F))));
        ControllerRecipePresentation outputs = runtime.recipePresentation();
        assertThat(runtime.activeRecipe()).isSameAs(active);
        assertThat(active.effectiveExecutionRevision()).isGreaterThan(revision);
        assertThat(outputs).isNotSameAs(first);
        assertThat(outputs.outputs()).extracting(MachineOutputAmount::amount).containsExactly(10L);
        assertThat(((MachineOutput.ItemOutput) outputs.outputs().getFirst().output()).stack().getItem())
                .isEqualTo(Items.GOLD_INGOT);

        active.setEffectiveExecutionSnapshot(new RecipeStartContext.ExecutionSnapshot(20,
                List.of(new EnergyRequirement(IOType.INPUT, 7L), new EnergyRequirement(IOType.OUTPUT, 11L)),
                active.effectiveOutputs()));
        ControllerRecipePresentation requirements = runtime.recipePresentation();
        assertThat(requirements).isNotSameAs(outputs);
        assertThat(requirements.energyInputPerTick()).isEqualTo(14L);
        assertThat(requirements.energyOutputPerTick()).isEqualTo(22L);
        long currentRevision = active.effectiveExecutionRevision();
        active.setTick(4);
        assertThat(active.effectiveExecutionRevision()).isEqualTo(currentRevision);
        assertThat(runtime.recipePresentation()).isSameAs(requirements);
        active.reset();
        assertThat(active.effectiveExecutionRevision()).isEqualTo(currentRevision);
        assertThat(runtime.recipePresentation()).isNotSameAs(requirements);
        assertThat(runtime.recipePresentation().energyInputPerTick()).isEqualTo(7L);
    }

    @Test
    void ordinaryPresentationTracksRecipeIdentityAndStop() {
        CraftingRuntime runtime = TestBootstrap.newCraftingRuntime();
        List<MachineOutput> outputs = List.of(new MachineOutput.ItemOutput(new ItemStack(Items.STONE, 4), 1F));
        TestBootstrap.configureCraftingWithPresentation(runtime, outputs, List.of(), 1L);
        ControllerRecipePresentation first = runtime.recipePresentation();
        ActiveMachineRecipe active = runtime.activeRecipe();

        TestBootstrap.configureCraftingWithPresentation(runtime, outputs, List.of(), 1L);
        assertThat(runtime.activeRecipe()).isNotSameAs(active);
        assertThat(runtime.recipePresentation()).isNotSameAs(first);
        runtime.invalidate();
        ControllerRecipePresentation empty = runtime.recipePresentation();
        assertThat(empty.outputs()).isEmpty();
        assertThat(empty.durationTicks()).isZero();
        assertThat(empty.parallelism()).isZero();
        assertThat(empty.energyInputPerTick()).isZero();
        assertThat(empty.energyOutputPerTick()).isZero();
        assertThat(empty.heatOutputPerTick()).isZero();
        assertThat(runtime.recipePresentation()).isSameAs(empty);
    }

    @Test
    void restoringSameRecipeInvalidatesRuntimePresentationEpoch() {
        CraftingRuntime runtime = TestBootstrap.newCraftingRuntime();
        MachineRecipe recipe = MachineRecipe.fromCanonical(MMCR.id("presentation_restore"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 1, false, false, false, Set.of());
        ActiveMachineRecipe active = new ActiveMachineRecipe(recipe);
        runtime.restore(active, null, 0L, 0L, 0L, 0L);
        assertThat(runtime.activeRecipe()).isSameAs(active);
        assertThat(active.hasEffectiveExecutionSnapshot()).isTrue();
        ControllerRecipePresentation first = runtime.recipePresentation();
        long revision = active.effectiveExecutionRevision();

        runtime.restore(active, null, 0L, 0L, 0L, 0L);
        assertThat(active.effectiveExecutionRevision()).isEqualTo(revision);
        assertThat(runtime.recipePresentation()).isNotSameAs(first);
        assertThat(runtime.recipePresentation().durationTicks()).isEqualTo(20);
    }

    @Test
    void outputCopiesCannotMutateCachedPresentationOrEffectiveExecution() {
        CraftingRuntime runtime = TestBootstrap.newCraftingRuntime();
        TestBootstrap.configureCraftingWithPresentation(runtime, List.of(), List.of(), 2L);
        MachineOutput.ItemOutput output = new MachineOutput.ItemOutput(new ItemStack(Items.DIAMOND, 3), 1F);
        RecipeStartContext.ExecutionSnapshot execution = new RecipeStartContext.ExecutionSnapshot(20, List.of(),
                List.of(output));
        runtime.activeRecipe().setEffectiveExecutionSnapshot(execution);
        ControllerRecipePresentation presentation = runtime.recipePresentation();

        output.stack().setCount(64);
        ((MachineOutput.ItemOutput) execution.outputs().getFirst()).stack().setCount(64);
        ((MachineOutput.ItemOutput) runtime.activeRecipe().effectiveOutputs().getFirst()).stack().setCount(64);
        ((MachineOutput.ItemOutput) runtime.activeOutputs().getFirst()).stack().setCount(64);
        ((MachineOutput.ItemOutput) presentation.outputs().getFirst().output()).stack().setCount(64);

        assertThat(runtime.recipePresentation()).isSameAs(presentation);
        assertThat(presentation.outputs()).extracting(MachineOutputAmount::amount).containsExactly(6L);
        assertThat(((MachineOutput.ItemOutput) presentation.outputs().getFirst().output()).stack().getCount())
                .isEqualTo(3);
        assertThat(((MachineOutput.ItemOutput) runtime.activeOutputs().getFirst()).stack().getCount()).isEqualTo(3);
    }

    @Test
    void cachedPresentationPreservesLongAmountsAndSaturatingParallelism() {
        CraftingRuntime runtime = TestBootstrap.newCraftingRuntime();
        TestBootstrap.configureCraftingWithPresentation(runtime,
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.STONE, Integer.MAX_VALUE), 1F)),
                List.of(), Long.MAX_VALUE);
        runtime.activeRecipe().setParallelism(2L);
        ControllerRecipePresentation first = runtime.recipePresentation();
        assertThat(first.outputs()).extracting(MachineOutputAmount::amount)
                .containsExactly((long) Integer.MAX_VALUE * 2L);

        runtime.activeRecipe().setParallelism(Long.MAX_VALUE);
        ControllerRecipePresentation saturated = runtime.recipePresentation();
        assertThat(saturated).isNotSameAs(first);
        assertThat(saturated.outputs()).extracting(MachineOutputAmount::amount).containsExactly(Long.MAX_VALUE);
        assertThat(runtime.recipePresentation()).isSameAs(saturated);
    }

    @Test
    void controllerSnapshotsReusePresentationWhileProgressChanges() {
        var controller = form(false);
        startOutput(controller, Items.DIAMOND, 3);
        var runtime = RuntimeTestFixtures.craftingRuntime(controller);
        var first = controller.currentRuntimeSnapshot();
        RuntimeTestFixtures.runLevelTick(level);
        var next = controller.currentRuntimeSnapshot();

        assertThat(next).isNotSameAs(first);
        assertThat(next.recipePresentation()).isSameAs(first.recipePresentation()).isSameAs(runtime.recipePresentation());
        assertThat(next.crafting().tick()).isEqualTo(1);
    }

    @Test
    void controllerSnapshotsPublishExecutionChangesWithoutProgressChanges() {
        var controller = form(false);
        startOutput(controller, Items.DIAMOND, 3);
        var controllerRuntime = RuntimeTestFixtures.controllerRuntime(controller);
        var runtime = controllerRuntime.craftingRuntime();
        ActiveMachineRecipe active = runtime.activeRecipe();
        var first = controllerRuntime.snapshot();
        var firstPayload = PktMachineStatePayload.from(BlockPos.ZERO, first);
        assertThat(controllerRuntime.currentSnapshot()).isSameAs(first);

        active.setEffectiveExecutionSnapshot(new RecipeStartContext.ExecutionSnapshot(20, List.of(),
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_INGOT, 5), 1F))));
        var outputs = controllerRuntime.snapshot();
        var outputsPayload = PktMachineStatePayload.from(BlockPos.ZERO, outputs);

        assertThat(runtime.activeRecipe()).isSameAs(active);
        assertThat(outputs).isNotSameAs(first).isSameAs(controllerRuntime.currentSnapshot());
        assertThat(outputs.crafting()).isEqualTo(first.crafting());
        assertThat(outputs.recipePresentation()).isNotSameAs(first.recipePresentation());
        assertThat(outputs.recipePresentation().outputs()).extracting(MachineOutputAmount::amount).containsExactly(5L);
        assertThat(((MachineOutput.ItemOutput) outputs.recipePresentation().outputs().getFirst().output()).stack().getItem())
                .isEqualTo(Items.GOLD_INGOT);
        assertThat(outputsPayload.recipeName()).isEqualTo(firstPayload.recipeName());
        assertThat(PktMachineStatePayload.nextUpdate(outputsPayload, firstPayload)).isSameAs(outputsPayload);

        active.setEffectiveExecutionSnapshot(new RecipeStartContext.ExecutionSnapshot(20,
                List.of(new EnergyRequirement(IOType.INPUT, 7L), new EnergyRequirement(IOType.OUTPUT, 11L)),
                active.effectiveOutputs()));
        var requirements = controllerRuntime.snapshot();
        var requirementsPayload = PktMachineStatePayload.from(BlockPos.ZERO, requirements);

        assertThat(runtime.activeRecipe()).isSameAs(active);
        assertThat(requirements).isNotSameAs(outputs).isSameAs(controllerRuntime.currentSnapshot());
        assertThat(requirements.crafting()).isEqualTo(first.crafting());
        assertThat(requirements.recipePresentation().energyInputPerTick()).isEqualTo(7L);
        assertThat(requirements.recipePresentation().energyOutputPerTick()).isEqualTo(11L);
        assertThat(requirementsPayload.recipeName()).isEqualTo(firstPayload.recipeName());
        assertThat(PktMachineStatePayload.nextUpdate(requirementsPayload, outputsPayload)).isSameAs(requirementsPayload);
        controllerRuntime.publishSnapshot();
        assertThat(controllerRuntime.snapshot()).isSameAs(requirements);
    }

    @Test
    void controllerSnapshotsPublishSameRecipeRestoreEpochWithoutProgressChanges() {
        MachineControllerRuntime controllerRuntime = new MachineControllerRuntime(TestBootstrap.newController());
        CraftingRuntime runtime = controllerRuntime.craftingRuntime();
        MachineRecipe recipe = MachineRecipe.fromCanonical(MMCR.id("presentation_restore_snapshot"), MMCR.id("test_cube"),
                20, List.of(), List.of(), List.of(), 0, 1, false, false, false, Set.of());
        ActiveMachineRecipe active = new ActiveMachineRecipe(recipe);
        runtime.restore(active, null, 0L, 0L, 0L, 0L);
        controllerRuntime.publishSnapshot();
        var first = controllerRuntime.snapshot();
        long revision = active.effectiveExecutionRevision();

        runtime.restore(active, null, 0L, 0L, 0L, 0L);
        var working = controllerRuntime.currentSnapshot();
        assertThat(working).isNotSameAs(first);
        assertThat(working.recipePresentation()).isNotSameAs(first.recipePresentation());
        assertThat(controllerRuntime.snapshot()).isSameAs(working);
        controllerRuntime.publishSnapshot();

        assertThat(runtime.activeRecipe()).isSameAs(active);
        assertThat(active.effectiveExecutionRevision()).isEqualTo(revision);
        assertThat(controllerRuntime.snapshot()).isSameAs(working);
        assertThat(working.crafting()).isEqualTo(first.crafting());
    }

    @Test
    void factoryThreadSnapshotRefreshesForSameIdRecipeReplacementWithoutScalarChanges() {
        var controller = form(true);
        var factory = RuntimeTestFixtures.controllerRuntime(controller).factoryRuntime();
        var recipe = startOutput(controller, Items.DIAMOND, 3);
        var lane = factory.activeRuntimes().getFirst();
        var before = factory.snapshot();
        for (int i = 0; i <= 20; i++) RuntimeTestFixtures.runLevelTick(level);
        assertThat(factory.activeRuntimes()).isEmpty();
        var replacement = startOutput(controller, Items.GOLD_INGOT, 5);
        assertThat(factory.activeRuntimes()).containsExactly(lane);
        FactorySnapshot after = factory.snapshot();

        assertThat(lane.recipe()).isSameAs(replacement).isNotSameAs(recipe);
        assertThat(after.lanes().getFirst()).isSameAs(before.lanes().getFirst());
        FactoryRuntime.ThreadSnapshot oldThread = before.presentationLanes().getFirst();
        FactoryRuntime.ThreadSnapshot newThread = after.presentationLanes().getFirst();
        assertThat(newThread).isNotSameAs(oldThread);
        assertThat(newThread.recipeId()).isEqualTo(oldThread.recipeId());
        assertThat(newThread.presentation()).isNotSameAs(oldThread.presentation());
        assertThat(newThread.presentation().outputs()).extracting(MachineOutputAmount::amount).containsExactly(5L);
        assertThat(((MachineOutput.ItemOutput) newThread.presentation().outputs().getFirst().output()).stack().getItem())
                .isEqualTo(Items.GOLD_INGOT);
        assertThat(oldThread.presentation().outputs()).extracting(MachineOutputAmount::amount).containsExactly(3L);
        assertThat(((MachineOutput.ItemOutput) oldThread.presentation().outputs().getFirst().output()).stack().getItem())
                .isEqualTo(Items.DIAMOND);
        ((MachineOutput.ItemOutput) newThread.presentation().outputs().getFirst().output()).stack().setCount(64);
        assertThat(factory.threadSnapshots().getFirst()).isSameAs(newThread);
        assertThat(newThread.presentation().outputs()).extracting(MachineOutputAmount::amount).containsExactly(5L);
    }

    @Test
    void factoryThreadPresentationContainsOnlyItsOwnOutputs() {
        var controller = form(true);
        var first = startOutputs(controller, "_iron", 3, new MachineOutput.ItemOutput(new ItemStack(Items.IRON_INGOT), 1F));
        var second = startOutputs(controller, "_gold", 1, new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_INGOT, 5), 1F));
        var threads = controller.factoryThreadSnapshots();
        assertThat(threads).extracting(FactoryRuntime.ThreadSnapshot::recipeId).containsExactly(first.id().toString(), second.id().toString());
        assertThat(threads.getFirst().presentation().outputs()).singleElement().satisfies(row -> {
            assertThat(((MachineOutput.ItemOutput) row.output()).stack().getItem()).isEqualTo(Items.IRON_INGOT);
            assertThat(row.amount()).isEqualTo(3);
        });
        assertThat(threads.getLast().presentation().outputs()).singleElement().satisfies(row -> {
            assertThat(((MachineOutput.ItemOutput) row.output()).stack().getItem()).isEqualTo(Items.GOLD_INGOT);
            assertThat(row.amount()).isEqualTo(5);
        });
    }
    /** @author howxu <dev@howxu.cn> */
    private record CountingOutput(long amount, float chance) implements MachineOutput {
        private static final ResourceLocation ID = MMCR.id("factory_counting_output_test");
        private static final AtomicInteger COPIES = new AtomicInteger();
        private static final OutputType<CountingOutput> TYPE = new OutputType.Definition<>(ID,
                RecordCodecBuilder.mapCodec(instance -> instance.group(
                        Codec.LONG.fieldOf("amount").forGetter(CountingOutput::amount),
                        Codec.FLOAT.fieldOf("chance").forGetter(CountingOutput::chance)
                ).apply(instance, CountingOutput::new)),
                (output, chance) -> new CountingOutput(output.amount(), chance),
                (output, modifiers) -> output,
                output -> {
                    COPIES.incrementAndGet();
                    return new CountingOutput(output.amount(), output.chance());
                }, OutputType.Presentation.defaults(ID), ID.toString(),
                (output, tags) -> new EnergyRequirement(IOType.OUTPUT, output.amount(), tags),
                requirement -> requirement instanceof EnergyRequirement energy && energy.io() == IOType.OUTPUT);

        @Override
        public Object aggregationIdentity() { return ID; }

        @Override
        public OutputType<CountingOutput> outputType() {
            return TYPE;
        }
    }
}
