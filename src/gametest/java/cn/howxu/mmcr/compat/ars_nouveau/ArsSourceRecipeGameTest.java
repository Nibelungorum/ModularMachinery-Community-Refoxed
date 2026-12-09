package cn.howxu.mmcr.compat.ars_nouveau;

import cn.howxu.mmcr.RecipeGameTestSequence;
import static cn.howxu.mmcr.RecipeGameTestSteps.*;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.helper.CraftingStatus;
import cn.howxu.mmcr.compat.ars_nouveau.loaded.SourcePortBlockEntity;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.ParallelControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.StructureCheckSchedule;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** Real source consumption, restoration, completion, and targeted wakeups in one world. @author howxu <dev@howxu.cn> */
public final class ArsSourceRecipeGameTest {
    public static final ResourceLocation MACHINE_ID = MMCR.id("ars_source_task9");
    public static final ResourceLocation RECIPE_ID = MMCR.id("ars_source_task9_recipe");
    public static final ResourceLocation OUTPUT_WAIT_ID = MMCR.id("ars_source_task9_output_wait");

    public void recipeLifecycleConsumesOnceAndNativeTransfersWakeSearches(GameTestHelper helper) {
        BlockPos controllerPos = new BlockPos(2, 1, 1);
        SourcePortBlockEntity input = ArsSourceGameTestFixtures.port(helper, controllerPos.west(), IOType.INPUT);
        SourcePortBlockEntity output = ArsSourceGameTestFixtures.port(helper, controllerPos.east(), IOType.OUTPUT);
        helper.setBlock(controllerPos.above(), ModBlocks.BLOCKS.get("parallel_controller_normal").get().defaultBlockState());
        ParallelControllerBlockEntity parallel = helper.getBlockEntity(controllerPos.above());
        parallel.setCurrentParallelism(2);
        helper.setBlock(controllerPos, ModBlocks.controllerFor(MACHINE_ID).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        MachineControllerBlockEntity controller = helper.getBlockEntity(controllerPos);
        controller.setMachine(MachineRegistry.getMachine(MACHINE_ID));
        controller.requestImmediateStructureCheck();
        StructureCheckSchedule.dispatchDue(helper.getLevel());
        helper.assertTrue(controller.currentStructureSnapshot().formed()
                        && input.linkedControllerPositions().contains(controller.getBlockPos())
                        && output.linkedControllerPositions().contains(controller.getBlockPos()),
                "Startup-registered test structure forms and links actual source interfaces");
        setAdmissionClosed(ArsSourceGameTestFixtures.runtime(controller).craftingRuntime(), true);
        afterLoad(helper, controller, () -> checkSourceLifecycle(helper, controller, input, output));
    }

    private void checkSourceLifecycle(GameTestHelper helper, MachineControllerBlockEntity controller,
                                      SourcePortBlockEntity input, SourcePortBlockEntity output) {
        MachineRecipe recipe = RecipeRegistry.getRecipe(RECIPE_ID);
        MachineRecipe outputOnly = RecipeRegistry.getRecipe(OUTPUT_WAIT_ID);
        helper.assertTrue(recipe != null && outputOnly != null,
                "Reusable recipe fixtures are registered once by the startup recipe lifecycle");
        var ownerRuntime = ArsSourceGameTestFixtures.runtime(controller);
        var discovery = controller.recipeRuntime();
        long captures = discovery.collectionsForTesting();
        helper.assertTrue(materialCandidate(controller, recipe).isEmpty(), "Insufficient real source yields no material candidate");
        var jar = ArsSourceGameTestFixtures.jar(helper, new BlockPos(1, 1, 3), 900);
        var relay = ArsSourceGameTestFixtures.relay(helper, new BlockPos(2, 1, 3));
        helper.assertTrue(input.externalHandler().receiveSource(900, true) == 900
                        && input.storage().amount() == 0 && discovery.collectionsForTesting() == captures,
                "Native simulation changes neither storage nor source-input search backoff");
        helper.assertTrue(relay.transferSource(jar.getSourceStorage(), input.externalHandler()) == 900,
                "Native relay inserts the actual source into the input interface");
        IOPortBlockEntity.flushStorageChanges(helper.getLevel());
        helper.assertTrue(!materialCandidate(controller, recipe).isEmpty(),
                "Native relay insertion emits matching INPUT_AVAILABLE and wakes the waiting source lane");
        long inputEpoch = controller.resourceAvailabilityEpoch();
        IOPortBlockEntity.flushStorageChanges(helper.getLevel());
        helper.assertTrue(controller.resourceAvailabilityEpoch() == inputEpoch,
                "Repeated clean flush does not republish the source-input availability fact");

        CraftingRuntime runtime = ownerRuntime.craftingRuntime();
        singleBatchCandidate(helper, runtime, recipe, 2, true);
        helper.assertTrue(runtime.active() && runtime.parallelism() == 2 && input.storage().amount() == 300
                        && output.storage().amount() == 0,
                "Parallel start consumes 600 source once and produces nothing before completion");
        var sequence = new RecipeGameTestSequence(helper);
        sequence.after(3, () -> {
            helper.assertTrue(runtime.tickCount() == runtime.totalTick() && input.storage().amount() == 300 && output.storage().amount() == 0,
                    "The whole-duration timer has not delivered or consumed a second batch");
            output.storage().setAmount(output.storage().capacity() - 100);
        });
        sequence.after(1, () -> {
            helper.assertTrue(runtime.active() && runtime.finishPending() && runtime.parallelism() == 2
                            && runtime.failure() != null && runtime.failure().reason().equals(SourceFailureReasons.OUTPUT_BLOCKED)
                            && input.storage().amount() == 300 && output.storage().amount() == output.storage().capacity() - 100,
                    "Only half the committed source batch fits: input=" + input.storage().amount() + ", output=" + output.storage().amount()
                            + ", capacity=" + output.storage().capacity() + ", parallel=" + runtime.parallelism() + ", pending=" + runtime.finishPending()
                            + ", failure=" + runtime.failure());
            output.storage().setAmount(0);
            IOPortBlockEntity.flushStorageChanges(helper.getLevel());
        });
        sequence.after(1, () -> {
            helper.assertTrue(!runtime.active() && input.storage().amount() == 300 && output.storage().amount() == 200,
                    "Normal completion produces exactly the parallel total without consuming input again");

            jar.setSource(600);
            relay.transferSource(jar.getSourceStorage(), input.externalHandler());
            singleBatchCandidate(helper, runtime, recipe, 2, true);
            helper.assertTrue(runtime.active() && input.storage().amount() == 300, "Second start consumes only its own batch");
            runtime.pause();
            helper.assertTrue(runtime.active() && runtime.snapshot().status().getStatus() == CraftingStatus.Status.PAUSED
                            && input.storage().amount() == 300 && output.storage().amount() == 200,
                    "Pausing preserves the active execution and both real stores");
            runtime.resume();
        });
        sequence.after(1, () -> {
            helper.assertTrue(input.storage().amount() == 300 && output.storage().amount() == 200,
                    "Resume and pre-save progress do not repeat source input or produce output early");
            CompoundTag saved = new CompoundTag();
            runtime.save(saved, helper.getLevel().registryAccess());
            runtime.invalidate();
            runtime.load(saved, controller.resourceDomain(), helper.getLevel().registryAccess());
            runtime.rebindCurrentVersions();
            helper.assertTrue(runtime.active() && runtime.parallelism() == 2 && runtime.tickCount() > 0
                            && input.storage().amount() == 300 && output.storage().amount() == 200,
                    "A newly constructed runtime restores the real serialized execution without another start debit");
            output.storage().setAmount(output.storage().capacity() - 100);
        });
        sequence.after(2, () -> {
            helper.assertTrue(runtime.tickCount() == runtime.totalTick() && input.storage().amount() == 300 && output.storage().amount() == output.storage().capacity() - 100,
                    "Restored processing still has its paid input and no partial output");
        });
        sequence.after(1, () -> {
            helper.assertTrue(runtime.active() && runtime.finishPending() && runtime.failure() != null
                            && runtime.parallelism() == 2 && runtime.failure().reason().equals(SourceFailureReasons.OUTPUT_BLOCKED)
                            && input.storage().amount() == 300 && output.storage().amount() == output.storage().capacity() - 100,
                    "One batch of output space blocks the whole restored parallel batch without any insertion");
            CompoundTag finishSaved = new CompoundTag();
            runtime.save(finishSaved, helper.getLevel().registryAccess());
            runtime.invalidate();
            runtime.load(finishSaved, controller.resourceDomain(), helper.getLevel().registryAccess());
            runtime.rebindCurrentVersions();
            helper.assertTrue(runtime.active() && runtime.finishPending() && runtime.parallelism() == 2,
                    "The blocked finish boundary itself survives serialization without losing a batch");
        });
        sequence.after(1, () -> {
            helper.assertTrue(runtime.active() && output.storage().amount() == output.storage().capacity() - 100,
                    "Reloaded finish still refuses a smaller positive-parallelism plan");

            IOPortBlockEntity.flushStorageChanges(helper.getLevel());
            helper.assertTrue(!materialCandidate(controller, outputOnly).isEmpty(),
                    "Insufficient final output capacity does not reject a material candidate");
            helper.assertTrue(output.externalHandler().extractSource(100, true) == 100 && runtime.finishPending(),
                    "A simulated extraction cannot deliver the blocked batch");
            jar.setSource(jar.getMaxSource() - 100);
            helper.assertTrue(relay.transferSource(output.externalHandler(), jar.getSourceStorage()) == 100,
                    "Native relay extracts actual source into the jar");
            IOPortBlockEntity.flushStorageChanges(helper.getLevel());
            helper.assertTrue(runtime.finishPending(),
                    "The real extraction creates room for the existing paid finish");
        });
        sequence.after(1, () -> {
            helper.assertTrue(!runtime.active() && input.storage().amount() == 300
                            && output.storage().amount() == output.storage().capacity() && jar.getSource() == jar.getMaxSource(),
                    "Freed space accepts the restored batch's output exactly once and conserves extracted source");
            post(helper);
            helper.assertTrue(output.storage().amount() == output.storage().capacity() && jar.getSource() == jar.getMaxSource()
                            && input.storage().amount() == 300,
                    "Repeated idle lifecycle entrypoints cannot duplicate finished output or reconsume input");

            CompoundTag portSaved = output.saveWithoutMetadata(helper.getLevel().registryAccess());
            long beforeReload = discovery.collectionsForTesting();
            SourcePortBlockEntity reloaded = new SourcePortBlockEntity(output.getBlockPos(), output.getBlockState(), output.kind());
            reloaded.setLevel(helper.getLevel());
            reloaded.loadWithComponents(portSaved, helper.getLevel().registryAccess());
            helper.assertTrue(discovery.collectionsForTesting() == beforeReload && reloaded.storage().amount() == reloaded.storage().capacity(),
                    "Loading the real full store with saved links silently establishes availability");
            output.setRemoved();
            helper.getLevel().setBlockEntity(reloaded);
            reloaded.onLoad();
            helper.assertTrue(discovery.collectionsForTesting() == beforeReload, "onLoad baseline capture does not wake a blocked lane");
            helper.assertTrue(reloaded.externalHandler().extractSource(200, true) == 200
                            && reloaded.storage().amount() == reloaded.storage().capacity() && discovery.collectionsForTesting() == beforeReload,
                    "First simulated extraction after reload neither warms the baseline nor wakes the lane");
            jar.setSource(jar.getMaxSource() - 200);
            helper.assertTrue(relay.transferSource(reloaded.externalHandler(), jar.getSourceStorage()) == 200
                            && reloaded.storage().amount() == reloaded.storage().capacity() - 200,
                    "First real native extraction after reload mutates the actual store without an inventory prewarm");
            IOPortBlockEntity.flushStorageChanges(helper.getLevel());
            helper.assertTrue(reloaded.storage().amount() == reloaded.storage().capacity() - 200 && discovery.collectionsForTesting() == beforeReload,
                    "Flushed first real extraction after reload emits OUTPUT_CAPACITY without an inventory prewarm");
            sequence.succeed();
        });
    }

    private static List<cn.howxu.mmcr.api.recipe.RecipeSearchResult> materialCandidate(MachineControllerBlockEntity controller, MachineRecipe recipe) {
        var request = cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner.captureRecipeSearch(controller.executionRuntimeSnapshot(),
                List.of(recipe), 1, controller.componentRuntime().capabilitySnapshot(), controller.componentRuntime().modifierList(),
                RecipeRegistry.catalogForPool(controller.currentRecipePoolId()).version(), new cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet.Cache());
        return request.search(1).matches();
    }


}
