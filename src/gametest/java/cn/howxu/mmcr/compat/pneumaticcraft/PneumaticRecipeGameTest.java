package cn.howxu.mmcr.compat.pneumaticcraft;

import cn.howxu.mmcr.RecipeGameTestSequence;
import static cn.howxu.mmcr.RecipeGameTestSteps.*;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.machine.definition.BlockPredicate;
import cn.howxu.mmcr.api.machine.definition.MachineBuilder;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineComponent;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import java.util.ArrayList;
import java.util.Set;
import cn.howxu.mmcr.api.recipe.MachineRecipeBuilder;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.registration.MachineDefinitionRegistration;
import cn.howxu.mmcr.api.registration.MachineRecipeRegistration;
import cn.howxu.mmcr.api.registration.StructureRegistration;
import cn.howxu.mmcr.compat.pneumaticcraft.loaded.AirInterfaceKind;
import cn.howxu.mmcr.compat.pneumaticcraft.loaded.AirPortBlockEntity;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerRuntime;
import cn.howxu.mmcr.internal.tile.StructureCheckSchedule;
import cn.howxu.mmcr.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.lang.reflect.Field;
import java.util.List;

/**
 * Assembled native ports exercise production recipe progression, persisted stores and targeted wakeups.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class PneumaticRecipeGameTest {
    public static final ResourceLocation MACHINE_ID = MMCR.id("pneumatic_air_task3");
    public static final ResourceLocation RECIPE_ID = MMCR.id("pneumatic_air_task3_recipe");
    public static final ResourceLocation SINGLE_TICK_ID = MMCR.id("pneumatic_air_task3_single_tick");
    public static final ResourceLocation CONDITION_ID = MMCR.id("pneumatic_air_task3_condition");
    public static final ResourceLocation OUTPUT_WAIT_ID = MMCR.id("pneumatic_air_task3_output_wait");

    /** Startup hooks are called by the main agent's GameTestRegistry wiring. */
    public static void registerMachineDefinitions(MachineDefinitionRegistration event) {
        event.registerMachine(MachineBuilder.machine(MACHINE_ID)
                .recipeBehavior(hooks -> hooks.beforeStart(ctx -> { if (admissionClosed(ctx.machineContext().level(), ctx.machineContext().controllerPos())) ctx.cancel(); }))
                .displayNameKey("block.mmcr.pneumaticcraft_air_input_interface").build());
    }

    public static void registerMachineStructures(StructureRegistration event) {
        event.registerStructure(MACHINE_ID, structure -> {
            structure.fullStructure(stage -> stage.pattern(pattern -> pattern.layer("ICO")
                    .where('I', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get(PneumaticIds.INPUT).get()))
                    .where('C', BlockPredicate.deferredBlock(() -> ModBlocks.controllerFor(MACHINE_ID).get()))
                    .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get(PneumaticIds.OUTPUT).get()))
                    .controller('C')));
            return structure;
        });
    }

    public static void registerRecipes(MachineRecipeRegistration event) {
        event.registerRecipe(MachineRecipeBuilder.recipe(RECIPE_ID).recipePool(MACHINE_ID).duration(3)
                .requirement(AirRequirement.input(40, 4F)).requirement(AirRequirement.output(80)).build());
        event.registerRecipe(MachineRecipeBuilder.recipe(SINGLE_TICK_ID).recipePool(MACHINE_ID).duration(1)
                .requirement(AirRequirement.input(40, 4F)).requirement(AirRequirement.output(80)).build());
        event.registerRecipe(MachineRecipeBuilder.recipe(CONDITION_ID).recipePool(MACHINE_ID).duration(3)
                .requirement(AirRequirement.input(0, 4F)).requirement(AirRequirement.output(80)).build());
        event.registerRecipe(MachineRecipeBuilder.recipe(OUTPUT_WAIT_ID).recipePool(MACHINE_ID).duration(1)
                .requirement(AirRequirement.output(80)).build());
    }

    public void recipeLifecycleRestoreAndNativeRefillWakeSearch(GameTestHelper helper) {
        Fixture fixture = assemble(helper);
        afterLoad(helper, fixture.controller(), () -> checkRestoreAndRefill(helper, fixture));
    }

    private void checkRestoreAndRefill(GameTestHelper helper, Fixture fixture) {
        MachineRecipe recipe = recipe(helper, RECIPE_ID);
        var owner = controllerRuntime(fixture.controller());
        var attempt = owner.craftingRuntime();
        singleBatchCandidate(helper, attempt, recipe, 1, false);
        helper.assertTrue(!attempt.active() && attempt.failure() != null, "Actual startup preflight rejects insufficient pressure");
        setAir(fixture.input(), 40_080);
        IOPortBlockEntity.flushStorageChanges(helper.getLevel());
        helper.assertTrue(fixture.input().airHandler().getAir() == 40_080,
                "Flushed native refill observation wakes the matching input search without waiting world ticks");
        long epoch = fixture.controller().resourceAvailabilityEpoch();
        IOPortBlockEntity.flushStorageChanges(helper.getLevel());
        helper.assertTrue(fixture.controller().resourceAvailabilityEpoch() == epoch,
                "Unchanged air refill flush publishes no duplicate availability fact");

        CraftingRuntime runtime = owner.craftingRuntime();
        singleBatchCandidate(helper, runtime, recipe, 1, true);
        assertAir(helper, fixture, 40_080, 0, "Startup validates air without debit or output");
        var sequence = new RecipeGameTestSequence(helper);
        sequence.after(1, () -> {
            assertAir(helper, fixture, 40_040, 80, "First successful tick debits and produces once");
            runtime.pause();
        });
        sequence.after(1, () -> {
            post(helper);
            assertAir(helper, fixture, 40_040, 80, "Pause neither advances nor replays air IO");
            runtime.resume();

            CompoundTag saved = new CompoundTag();
            runtime.save(saved, helper.getLevel().registryAccess());
            CompoundTag inputSaved = fixture.input().saveWithoutMetadata(helper.getLevel().registryAccess());
            CompoundTag outputSaved = fixture.output().saveWithoutMetadata(helper.getLevel().registryAccess());
            runtime.invalidate();
            // Disturb both stores before loading their actual native-handler NBT.
            setAir(fixture.input(), 0);
            setAir(fixture.output(), 0);
            fixture.input().loadWithComponents(inputSaved, helper.getLevel().registryAccess());
            fixture.output().loadWithComponents(outputSaved, helper.getLevel().registryAccess());
            runtime.load(saved, fixture.controller().resourceDomain(), helper.getLevel().registryAccess());
            runtime.rebindCurrentVersions();
            helper.assertTrue(runtime.active() && runtime.tickCount() == 1
                            && runtime.activeRecipe().inputConsumptionPlan().consumedInputBatches().equals(List.of(0, 0)),
                    "Serialized execution restores progress and zero start-consumption markers for continuous air");
            assertAir(helper, fixture, 40_040, 80, "Loading real native stores does not replay the completed tick");
        });
        sequence.after(2, () -> {
            helper.assertTrue(runtime.finishPending() && fixture.input().airHandler().getPressure() < 4F,
                    "Final successful debit may cross below the required pressure");
            assertAir(helper, fixture, 39_960, 240, "Exactly three progress grants settle exactly three air batches");
        });
        sequence.after(1, () -> {
            post(helper);
            helper.assertTrue(!runtime.active(), "Finish excludes air and succeeds below the prior pressure condition");
            assertAir(helper, fixture, 39_960, 240, "Repeated completion and idle entrypoints cannot duplicate air");

            setAir(fixture.input(), 40_000);
            singleBatchCandidate(helper, runtime, recipe(helper, SINGLE_TICK_ID), 1, true);
        });
        sequence.after(1, () -> {
            helper.assertTrue(runtime.finishPending(), "One explicit grant reaches the duration-one finish boundary");
        });
        sequence.after(1, () -> {
            helper.assertTrue(!runtime.active(), "Duration-one finish does not require another pressure check");
            assertAir(helper, fixture, 39_960, 320, "Duration-one start/tick/finish settles only one batch");
            sequence.succeed();
        });
    }

    public void pressureOnlyFallbackAndFullOutputRecovery(GameTestHelper helper) {
        Fixture fixture = assemble(helper);
        afterLoad(helper, fixture.controller(), () -> checkPressureAndOutput(helper, fixture));
    }

    private void checkPressureAndOutput(GameTestHelper helper, Fixture fixture) {
        setAir(fixture.input(), 40_000);
        CraftingRuntime runtime = controllerRuntime(fixture.controller()).craftingRuntime();
        singleBatchCandidate(helper, runtime, recipe(helper, CONDITION_ID), 1, true);
        class State {
            int capacity;
        }
        var state = new State();
        var sequence = new RecipeGameTestSequence(helper);
        sequence.after(1, () -> {
            assertAir(helper, fixture, 40_000, 80, "Zero rate leaves native air unchanged while producing one tick of output");
            setAir(fixture.input(), 39_999);
        });
        sequence.after(1, () -> {
            helper.assertTrue(runtime.tickCount() == 1 && runtime.failure() != null
                            && runtime.failure().reason().equals(AirFailureReasons.INSUFFICIENT_PRESSURE),
                    "Low-pressure zero-rate condition pauses progress and identifies the real pressure failure");
            assertAir(helper, fixture, 39_999, 80, "Blocked condition creates no additional air");
            setAir(fixture.input(), 40_000);
            IOPortBlockEntity.flushStorageChanges(helper.getLevel());
        });
        sequence.after(2, () -> {
            helper.assertTrue(runtime.tickCount() == 3, "Native refill resumes both remaining grants");
        });
        sequence.after(1, () -> {
            helper.assertTrue(!runtime.active(), "Pressure-only recipe completes after three successful grants");
            assertAir(helper, fixture, 40_000, 240, "Async pressure-only completion never consumes or duplicates air");

            state.capacity = (int) Math.floor((double) fixture.output().airHandler().getDangerPressure()
                    * fixture.output().airHandler().getVolume());
            setAir(fixture.output(), state.capacity);
            IOPortBlockEntity.flushStorageChanges(helper.getLevel());
            MachineRecipe outputOnly = recipe(helper, OUTPUT_WAIT_ID);
            long captures = fixture.controller().recipeRuntime().collectionsForTesting();
            setAir(fixture.output(), state.capacity - 80);
            IOPortBlockEntity.flushStorageChanges(helper.getLevel());
            helper.assertTrue(fixture.output().airHandler().getAir() == state.capacity - 80
                            && fixture.controller().recipeRuntime().collectionsForTesting() == captures,
                    "Output extraction frees real space without collecting new start candidates");
            setAir(fixture.output(), state.capacity);
            singleBatchCandidate(helper, runtime, outputOnly, 1, true);
        });
        sequence.after(1, () -> {
            helper.assertTrue(runtime.active() && !runtime.finishPending() && runtime.tickCount() == 0
                            && runtime.failure() != null
                            && runtime.failure().reason().equals(AirFailureReasons.OUTPUT_BLOCKED),
                    "Full output blocks the tick without progress or partial insertion");
            setAir(fixture.output(), state.capacity - 80);
            IOPortBlockEntity.flushStorageChanges(helper.getLevel());
        });
        sequence.after(2, () -> {
            post(helper);
            helper.assertTrue(!runtime.active() && fixture.output().airHandler().getAir() == state.capacity,
                    "Freed space receives exactly one resumed tick's output, never a finish duplicate");
            helper.assertTrue(fixture.input().airHandler().getAir() == 40_000,
                    "Output-only recipe does not touch input air");
            sequence.succeed();
        });
    }

    public void paidEnergyIsNotRefundedWhenAirDebitFails(GameTestHelper helper) {
        Fixture fixture = assemble(helper);
        afterLoad(helper, fixture.controller(), () -> checkPaidEnergy(helper, fixture));
    }

    private void checkPaidEnergy(GameTestHelper helper, Fixture fixture) {
        var controller = fixture.controller();
        var pos = new BlockPos(2, 1, 2);
        helper.setBlock(pos, ModBlocks.BLOCKS.get("energy_input_hatch").get().defaultBlockState());
        EnergyInputHatchBlockEntity energy = helper.getBlockEntity(pos);
        var components = new ArrayList<>(controller.componentRuntime().components());
        components.add(new ProcessingComponent(new MachineComponent(energy.kind(), energy.ioType()), energy,
                energy.getBlockPos(), energy.getBlockPos(), (String) null));
        controller.componentRuntime().replaceComponents(components);
        energy.energyStorage().setAmount(20);
        setAir(fixture.input(), 20);
        var runtime = controllerRuntime(controller).craftingRuntime();
        var recipe = MachineRecipe.fromCanonical(MMCR.id("separate_tick_debits"), MACHINE_ID, 3,
                List.of(new EnergyRequirement(20), AirRequirement.input(20, 0F)), List.of(), List.of(),
                0, 1, false, false, false, Set.of());
        singleBatchCandidate(helper, runtime, recipe, 1, true);
        setAir(fixture.input(), 19);
        var sequence = new RecipeGameTestSequence(helper);
        sequence.after(1, () -> {
            helper.assertTrue(runtime.tickCount() == 0 && runtime.failure() != null
                            && runtime.failure().reason().equals(AirFailureReasons.INSUFFICIENT_AIR),
                    "air debit rejects this tick without advancing the process");
            helper.assertTrue(energy.energyStorage().getAmountAsLong() == 0 && fixture.input().airHandler().getAir() == 19,
                    "the FE receipt is final; the unsuccessful air request did not partially drain");
            sequence.succeed();
        });
    }

    private static MachineRecipe recipe(GameTestHelper helper, ResourceLocation id) {
        MachineRecipe recipe = RecipeRegistry.getRecipe(id);
        helper.assertTrue(recipe != null, "Test recipe is installed by startup registration: " + id);
        return recipe;
    }

    private static Fixture assemble(GameTestHelper helper) {
        BlockPos pos = new BlockPos(2, 1, 1);
        AirPortBlockEntity input = port(helper, pos.west(), AirInterfaceKind.INPUT);
        AirPortBlockEntity output = port(helper, pos.east(), AirInterfaceKind.OUTPUT);
        helper.setBlock(pos, ModBlocks.controllerFor(MACHINE_ID).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        MachineControllerBlockEntity controller = helper.getBlockEntity(pos);
        controller.setMachine(MachineRegistry.getMachine(MACHINE_ID));
        controller.requestImmediateStructureCheck();
        StructureCheckSchedule.dispatchDue(helper.getLevel());
        setAdmissionClosed(controllerRuntime(controller).craftingRuntime(), true);
        helper.assertTrue(controller.currentStructureSnapshot().formed()
                        && input.linkedControllerPositions().contains(controller.getBlockPos())
                        && output.linkedControllerPositions().contains(controller.getBlockPos()),
                "Actual assembled structure discovers and links both native air ports");
        return new Fixture(controller, input, output);
    }

    private static AirPortBlockEntity port(GameTestHelper helper, BlockPos pos, AirInterfaceKind kind) {
        helper.setBlock(pos, ModBlocks.BLOCKS.get(kind == AirInterfaceKind.INPUT ? PneumaticIds.INPUT : PneumaticIds.OUTPUT)
                .get().defaultBlockState());
        AirPortBlockEntity port = helper.getBlockEntity(pos);
        port.onLoad();
        return port;
    }

    private static void setAir(AirPortBlockEntity port, int amount) {
        port.airHandler().addAir(amount - port.airHandler().getAir());
        port.observeAirChanges();
    }

    private static void assertAir(GameTestHelper helper, Fixture fixture, int input, int output, String message) {
        helper.assertTrue(fixture.input().airHandler().getAir() == input && fixture.output().airHandler().getAir() == output,
                message + ": input=" + fixture.input().airHandler().getAir() + ", output=" + fixture.output().airHandler().getAir());
    }

    private static MachineControllerRuntime controllerRuntime(MachineControllerBlockEntity controller) {
        try {
            Field field = MachineControllerBlockEntity.class.getDeclaredField("runtime");
            field.setAccessible(true);
            return (MachineControllerRuntime) field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to access production controller runtime", exception);
        }
    }

    /** @author howxu <dev@howxu.cn> */
    private record Fixture(MachineControllerBlockEntity controller, AirPortBlockEntity input, AirPortBlockEntity output) { }
}
