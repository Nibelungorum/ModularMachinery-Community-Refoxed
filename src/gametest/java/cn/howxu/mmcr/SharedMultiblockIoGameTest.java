package cn.howxu.mmcr;

import cn.howxu.mmcr.RecipeGameTestSteps;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.recipe.RecipeSearchResult;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet;
import cn.howxu.mmcr.internal.tile.FluidInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.ParallelControllerBlockEntity;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import net.minecraft.world.level.material.Fluids;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.publicapi.runtime.MachineRuntime;
import cn.howxu.mmcr.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

/**
 * End-to-end shared multiblock IO regressions.
 *
 * @author howxu <dev@howxu.cn>
 */
public class SharedMultiblockIoGameTest {

    public void sharedEnergyPortFormsBothControllersAndSurvivesOneTeardown(GameTestHelper helper) {
        BlockPos sharedEnergy = new BlockPos(2, 2, 2);
        MachineControllerBlockEntity first = placeController(helper, new BlockPos(0, 2, 2), sharedEnergy, "shared_energy_first");
        MachineControllerBlockEntity second = placeController(helper, new BlockPos(4, 2, 2), sharedEnergy, "shared_energy_second");
        helper.setBlock(sharedEnergy, ModBlocks.BLOCKS.get("energy_input_hatch").get().defaultBlockState());

        helper.runAtTickTime(4, () -> {
            first.serverTick();
            second.serverTick();
            helper.assertTrue(first.structureSnapshot().formed(), "first controller should form");
            helper.assertTrue(second.structureSnapshot().formed(), "second controller should form through shared energy port");
            var level = helper.getLevel();
            var before = MachineRuntime.queryPorts(level, first.getBlockPos()).orElseThrow();
            var energy = helper.getBlockEntity(sharedEnergy, EnergyInputHatchBlockEntity.class);
            energy.energyStorage().forceInsert(15, false);
            var after = MachineRuntime.queryIo(level, second.getBlockPos()).orElseThrow();
            helper.assertTrue(before.size() == 1 && before.getFirst().position().equals(energy.getBlockPos())
                    && before.getFirst().storages().getFirst().amount() == 0, "Shared port snapshot stays detached");
            helper.assertTrue(after.complete() && after.totals().size() == 1 && after.totals().getFirst().amount() == 15,
                    "Same-tick IO sees the new value exactly once");
            helper.destroyBlock(first.getBlockPos());
        });
        helper.runAtTickTime(8, () -> {
            IOPortBlockEntity port = helper.getBlockEntity(sharedEnergy, IOPortBlockEntity.class);
            helper.assertTrue(second.structureSnapshot().formed(), "second controller remains formed after first teardown");
            helper.assertTrue(port.linkedControllerPositions().contains(second.getBlockPos()), "shared port retains second owner");
            helper.succeed();
        });
    }

    public void sharedInputPartiallyStartsBothControllers(GameTestHelper helper) {
        BlockPos sharedInput = new BlockPos(2, 2, 2);
        MachineControllerBlockEntity first = placeController(helper, new BlockPos(0, 2, 2), sharedInput, "shared_input_first", false, true);
        MachineControllerBlockEntity second = placeController(helper, new BlockPos(4, 2, 2), sharedInput, "shared_input_second", false, true);
        helper.setBlock(sharedInput, ModBlocks.BLOCKS.get("item_input_bus_huge").get().defaultBlockState());

        helper.runAtTickTime(4, () -> {
            first.serverTick();
            second.serverTick();
            ItemInputBusBlockEntity input = helper.getBlockEntity(sharedInput, ItemInputBusBlockEntity.class);
            for (int slot = 0; slot < 10; slot++) {
                RecipeGameTestSteps.setItem(input.itemStorage(), slot, new ItemStack(Items.IRON_INGOT), 1L);
            }
            var receipts = new ArrayList<Boolean>();
            var firstRecipe = itemRecipe(first, "shared_input_first_batch");
            var secondRecipe = itemRecipe(second, "shared_input_second_batch");
            first.submitRecipeCandidate(candidate(first, firstRecipe), receipts::add);
            second.submitRecipeCandidate(candidate(second, secondRecipe), receipts::add);
            helper.assertTrue(receipts.isEmpty() && input.itemStorage().amount(0) == 1,
                    "Both eight-batch quotes wait for actual shared settlement");
            var coordinator = SharedIoCoordinator.get(helper.getLevel());
            coordinator.settle(helper.getLevel());
            helper.assertTrue(receipts.equals(List.of(true, false)) && first.runtimeSnapshot().crafting().parallelism() == 8,
                    "First eight are paid; the already quoted second eight may not overdraw or start unpaid");
            second.submitRecipeCandidate(candidate(second, secondRecipe), receipts::add);
            coordinator.settle(helper.getLevel());
            helper.assertTrue(receipts.equals(List.of(true, false, true)) && second.runtimeSnapshot().crafting().parallelism() == 2,
                    "Fresh pricing consumes the two remaining units for the other controller");
            for (int slot = 0; slot < 10; slot++) helper.assertTrue(input.itemStorage().amount(slot) == 0,
                    "Both paid starts exhaust the ten physical units");
            helper.succeed();
        });
    }

    public void queuedMixedStartRechecksBothStores(GameTestHelper helper) {
        var shared = new BlockPos(2, 2, 2);
        var first = placeController(helper, new BlockPos(0, 2, 2), shared, "mixed_queue_first", false, true);
        placeController(helper, new BlockPos(4, 2, 2), shared, "mixed_queue_second");
        helper.setBlock(shared, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState());
        helper.runAtTickTime(4, () -> {
            ItemInputBusBlockEntity iron = helper.getBlockEntity(shared, ItemInputBusBlockEntity.class);
            FluidInputHatchBlockEntity water = helper.getBlockEntity(new BlockPos(0, 2, 3), FluidInputHatchBlockEntity.class);
            RecipeGameTestSteps.setItem(iron.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 1);
            water.fluidStorage().forceInsert(new FluidStack(Fluids.WATER, 250), false);
            var recipe = MachineRecipe.fromCanonical(MMCR.id("shared_mixed_batch"), first.currentRecipePoolId(), 20,
                    List.of(new ItemRequirement(IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY),
                            new FluidRequirement(IOType.INPUT, FluidIngredient.of(Fluids.WATER), 250, FluidStack.EMPTY)),
                    List.of(), List.of(), 0, 1, false, false, false, Set.of());
            var receipts = new ArrayList<Boolean>();
            first.submitRecipeCandidate(candidate(first, recipe), receipts::add);
            helper.assertTrue(receipts.isEmpty() && iron.itemStorage().amount(0) == 1
                    && water.fluidStorage().getAmountAsLong() == 250, "Submission has paid neither resource");
            water.fluidStorage().forceExtract(1, false);
            SharedIoCoordinator.get(helper.getLevel()).settle(helper.getLevel());
            helper.assertTrue(receipts.equals(List.of(false)) && iron.itemStorage().amount(0) == 1
                    && water.fluidStorage().getAmountAsLong() == 249, "Missing local water rejects without spending shared iron");
            water.fluidStorage().forceInsert(new FluidStack(Fluids.WATER, 1), false);
            first.submitRecipeCandidate(candidate(first, recipe), receipts::add);
            SharedIoCoordinator.get(helper.getLevel()).settle(helper.getLevel());
            helper.assertTrue(receipts.equals(List.of(false, true)) && iron.itemStorage().amount(0) == 0
                    && water.fluidStorage().getAmountAsLong() == 0, "Fresh mixed request receives one paid batch");
            helper.succeed();
        });
    }

    public void finiteSharedEnergyFollowsSubmissionOrder(GameTestHelper helper) {
        BlockPos sharedEnergy = new BlockPos(2, 2, 2);
        MachineControllerBlockEntity first = placeController(helper, new BlockPos(0, 2, 2), sharedEnergy, "shared_tick_first");
        MachineControllerBlockEntity second = placeController(helper, new BlockPos(4, 2, 2), sharedEnergy, "shared_tick_second");
        helper.setBlock(sharedEnergy, ModBlocks.BLOCKS.get("energy_input_hatch").get().defaultBlockState());

        SharedIoCoordinator coordinator = SharedIoCoordinator.get(helper.getLevel());
        for (int round = 0; round < 2; round++) {
            int currentRound = round;
            helper.runAtTickTime(4 + round, () -> {
                EnergyInputHatchBlockEntity energy = helper.getBlockEntity(sharedEnergy, EnergyInputHatchBlockEntity.class);
                energy.energyStorage().forceInsert(15, false);
                var receipts = new ArrayList<Boolean>();
                for (var controller : List.of(first, second)) {
                    var debit = controller.componentRuntime().recipeInputPorts().bind(controller,
                            new EnergyRequirement(15), 0, 1, InputScope.legacy());
                    debit.submit(() -> true, result -> receipts.add(result.success()));
                }
                helper.assertTrue(receipts.isEmpty() && energy.energyStorage().getAmountAsLong() == 15,
                        "both controller requests wait for the shared hatch");
                coordinator.settle(helper.getLevel());
                helper.assertTrue(receipts.equals(List.of(true, false)) && energy.energyStorage().getAmountAsLong() == 0,
                        "only the first controller is paid from the physical hatch in round " + currentRound);
                if (currentRound == 1) helper.succeed();
            });
        }
    }

    public void exclusiveReplacementInvalidatesOneSharedController(GameTestHelper helper) {
        BlockPos sharedComponent = new BlockPos(2, 2, 2);
        MachineControllerBlockEntity first = placeController(helper, new BlockPos(0, 2, 2), sharedComponent,
                "exclusive_replacement_first", true);
        MachineControllerBlockEntity second = placeController(helper, new BlockPos(4, 2, 2), sharedComponent,
                "exclusive_replacement_second", true);
        helper.setBlock(sharedComponent, ModBlocks.BLOCKS.get("energy_input_hatch").get().defaultBlockState());

        helper.runAtTickTime(4, () -> {
            helper.assertTrue(first.structureSnapshot().formed(), "first controller should form before replacement");
            helper.assertTrue(second.structureSnapshot().formed(), "second controller should form before replacement");

            helper.getLevel().removeBlock(helper.absolutePos(sharedComponent), false);
            helper.setBlock(sharedComponent,
                    ModBlocks.BLOCKS.get("parallel_controller_normal").get().defaultBlockState());
            BlockPos absoluteSharedComponent = helper.absolutePos(sharedComponent);
            first.onStructureBlockChanged(absoluteSharedComponent);
            second.onStructureBlockChanged(absoluteSharedComponent);
            helper.assertTrue(first.structureSnapshot().dirty() && second.structureSnapshot().dirty(),
                    "both formed controllers are marked dirty after the shared component replacement");
        });
        helper.runAtTickTime(12, () -> {
            boolean firstFormed = first.structureSnapshot().formed();
            boolean secondFormed = second.structureSnapshot().formed();
            helper.assertTrue(firstFormed != secondFormed,
                    "an exclusive replacement must belong to exactly one controller: first=" + firstFormed
                            + " second=" + secondFormed + " firstFailure=" + first.structureSnapshot().lastFormationFailure()
                            + " secondFailure=" + second.structureSnapshot().lastFormationFailure());
            MachineControllerBlockEntity rejected = firstFormed ? second : first;
            var failure = rejected.structureSnapshot().lastFormationFailure();
            helper.assertTrue(failure != null && failure.portId().startsWith("shared_component_conflict"),
                    "the rejected controller records a shared component conflict");
            helper.assertTrue(failure.portId().contains("component=") && failure.portId().contains("owner="),
                    "the diagnostic identifies the invalid shared component");
            helper.succeed();
        });
    }

    private static MachineControllerBlockEntity placeController(GameTestHelper helper, BlockPos controllerPos,
                                                                 BlockPos sharedPort, String path) {
        return placeController(helper, controllerPos, sharedPort, path, false);
    }

    private static MachineControllerBlockEntity placeController(GameTestHelper helper, BlockPos controllerPos,
                                                                 BlockPos sharedPort, String path,
                                                                 boolean allowParallelReplacement) {
        return placeController(helper, controllerPos, sharedPort, path, allowParallelReplacement, false);
    }

    private static MachineControllerBlockEntity placeController(GameTestHelper helper, BlockPos controllerPos,
            BlockPos sharedPort, String path, boolean allowParallelReplacement, boolean withLocalPorts) {
        Identifier machineId = MMCR.id("test_cube");
        helper.setBlock(controllerPos, ModBlocks.controllerFor(machineId).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        List<BlockPredicate> sharedChoices = allowParallelReplacement
                ? List.of(
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("item_input_bus").get()),
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("item_input_bus_huge").get()),
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("energy_input_hatch").get()),
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("parallel_controller_normal").get()))
                : List.of(
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("item_input_bus").get()),
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("item_input_bus_huge").get()),
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("energy_input_hatch").get()));
        var pattern = new java.util.LinkedHashMap<BlockPos, BlockPredicate>();
        pattern.put(sharedPort.subtract(controllerPos), new BlockPredicate.AnyOf(sharedChoices));
        if (withLocalPorts) {
            var parallelBlock = ModBlocks.BLOCKS.get("parallel_controller_pro").get();
            helper.setBlock(controllerPos.above(), parallelBlock.defaultBlockState());
            ParallelControllerBlockEntity parallel = helper.getBlockEntity(controllerPos.above(), ParallelControllerBlockEntity.class);
            parallel.setCurrentParallelism(8);
            pattern.put(BlockPos.ZERO.above(), new BlockPredicate.OfBlock(parallelBlock));
            var hatch = ModBlocks.BLOCKS.get("fluid_input_hatch").get();
            helper.setBlock(controllerPos.south(), hatch.defaultBlockState());
            pattern.put(BlockPos.ZERO.south(), new BlockPredicate.OfBlock(hatch));
        }
        DynamicMachine machine = new DynamicMachine(MMCR.id(path), path, new BlockArray(pattern),
                MachineControllerSpec.defaultsFor(machineId), PortRequirementSpec.none(), List.of(), Map.of(), 8, true, false, 1);
        MachineControllerBlockEntity controller = helper.getBlockEntity(controllerPos, MachineControllerBlockEntity.class);
        controller.setMachine(machine);
        return controller;
    }

    private static RecipeSearchResult candidate(MachineControllerBlockEntity controller, MachineRecipe recipe) {
        var search = AsyncRequirementPlanner.captureRecipeSearch(controller.executionRuntimeSnapshot(), List.of(recipe),
                1, controller.componentRuntime().capabilitySnapshot(), List.of(), 0, new EffectiveRecipeSet.Cache());
        return search.search(1).matches().getFirst();
    }

    private static MachineRecipe itemRecipe(MachineControllerBlockEntity controller, String path) {
        return MachineRecipe.fromCanonical(MMCR.id(path), controller.currentRecipePoolId(), 20,
                List.of(new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1,
                        ItemStack.EMPTY)), List.of(), List.of(), 0, 1, false, true, false, Set.of());
    }

}
