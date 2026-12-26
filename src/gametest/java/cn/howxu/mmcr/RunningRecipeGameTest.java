package cn.howxu.mmcr;

import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import cn.howxu.mmcr.RecipeGameTestSteps;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import static cn.howxu.mmcr.RecipeGameTestSteps.*;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.KeyCounter;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilityRequest;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;

import cn.howxu.mmcr.internal.storage.LongFluidStorage;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.MachineComponent;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.tile.PatternInterfaceBlockEntity;
import cn.howxu.mmcr.internal.capability.CapabilityFactories;
import cn.howxu.mmcr.internal.capability.ItemBusCapability;
import cn.howxu.mmcr.internal.capability.NativeAsyncResourceValues;
import cn.howxu.mmcr.internal.recipe.CompiledRecipeProgram.Stage;
import cn.howxu.mmcr.internal.recipe.CompiledRecipeProgram.VersionStamp;
import cn.howxu.mmcr.internal.recipe.RecipeProgramCompiler;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet;
import cn.howxu.mmcr.internal.recipe.RequirementPlanner;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.runtime.RecipeCommitLedger;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.FluidInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerRuntime;
import cn.howxu.mmcr.publicapi.runtime.MachineRuntime;
import cn.howxu.mmcr.registry.ModBlocks;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;

import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/** Real registered ports and registry-backed saves driven by explicit operations.
 * @author howxu <dev@howxu.cn>
 */
public final class RunningRecipeGameTest {
    public static void moldIsRequiredOnlyForAdmission(GameTestHelper helper) {
        var controller = retainedInputController(helper);
        afterLoad(helper, controller, () -> checkMoldAdmission(helper, controller));
    }

    private static void checkMoldAdmission(GameTestHelper helper, MachineControllerBlockEntity controller) {
        ItemInputBusBlockEntity iron = helper.getBlockEntity(new BlockPos(1, 2, 0), ItemInputBusBlockEntity.class);
        ItemOutputBusBlockEntity output = helper.getBlockEntity(new BlockPos(1, 2, 2), ItemOutputBusBlockEntity.class);
        var runtime = attachedRuntime(controller);
        var recipe = MachineRecipe.fromCanonical(MMCR.id("discovery_removable_mold"), controller.currentRecipePoolId(), 1,
                List.of(itemInput(1, 1F), new ItemRequirement(IOType.INPUT, Ingredient.of(Items.DIAMOND), 1,
                        ItemStack.EMPTY, 1F, DataComponentPredicateSet.EMPTY, 0F),
                        MachineRequirement.itemOutput(new ItemStack(Items.GOLD_NUGGET))),
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_NUGGET), 1F)),
                List.of(), 0, 1, false, false, false, Set.of());
        insert(iron.itemStorage(), 0, ItemResource.of(new ItemStack(Items.IRON_INGOT)), 2);
        java.util.function.Supplier<AsyncRequirementPlanner.SearchBatch> discover = () -> AsyncRequirementPlanner.captureRecipeSearch(
                controller.executionRuntimeSnapshot(), List.of(recipe), 1, controller.componentRuntime().capabilitySnapshot(),
                List.of(), 0, new EffectiveRecipeSet.Cache()).search(1);
        helper.assertTrue(discover.get().matches().isEmpty(), "Iron without the mold cannot match");
        insert(iron.itemStorage(), 1, ItemResource.of(new ItemStack(Items.DIAMOND)), 1);
        var match = discover.get().matches().getFirst();
        runtime.submitCandidate(match.recipe(), 1, match.planningResult().plan().inputScope(), () -> true,
                paid -> helper.assertTrue(paid, "Admission receives the actual iron debit: " + runtime.failure()));
        helper.assertTrue(runtime.active() && iron.itemStorage().amount(0) == 1 && iron.itemStorage().amount(1) == 1,
                "Only the iron was consumed");
        RecipeGameTestSteps.forceExtract(iron.itemStorage(), 1, 1, false);
        var sequence = new RecipeGameTestSequence(helper);
        sequence.after(2, () -> {
            post(helper);
            helper.assertTrue(!runtime.active() && output.itemStorage().amount(0) == 1
                    && RecipeGameTestSteps.stack(output.itemStorage(), 0).is(Items.GOLD_NUGGET), "A paid batch produces exactly once without the mold");
            helper.assertTrue(discover.get().matches().isEmpty(), "Remaining iron cannot fund a new batch without the mold");
            sequence.succeed();
        });
    }

    public static void scriptFinishSurvivesBlockedDelivery(GameTestHelper helper) {
        var id = Identifier.parse("mmcr_test:finish_callback");
        var pos = new BlockPos(1, 1, 1);
        var input = place(helper, pos.west(), "item_input_bus", ItemInputBusBlockEntity.class);
        var output = place(helper, pos.east(), "item_output_bus", ItemOutputBusBlockEntity.class);
        helper.setBlock(pos.east(2), ModBlocks.DATA_STORAGE.get().defaultBlockState());
        helper.setBlock(pos, ModBlocks.controllerFor(id).get().defaultBlockState().setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        MachineControllerBlockEntity controller = helper.getBlockEntity(pos, MachineControllerBlockEntity.class);
        controller.setMachine(MachineRegistry.getMachine(id));
        controller.requestImmediateStructureCheck();
        StructureGameTestFixture.dispatch(controller);
        helper.assertTrue(controller.structureSnapshot().formed(), "The registered script fixture binds its own storage and buses");
        afterLoad(helper, controller, () -> checkScriptFinish(helper, id, controller, input, output));
    }

    private static void checkScriptFinish(GameTestHelper helper, Identifier id, MachineControllerBlockEntity controller,
                                          ItemInputBusBlockEntity input, ItemOutputBusBlockEntity output) {
        var runtime = attachedRuntime(controller);
        var store = controller.behaviorContext().dataStorage();
        var recipe = MachineRecipe.fromCanonical(id.withSuffix("_recipe"), controller.currentRecipePoolId(), 1,
                List.of(itemInput(1, 1F), MachineRequirement.itemOutput(new ItemStack(Items.GOLD_NUGGET))),
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_NUGGET), 1F)), List.of(), 0, 1, false, false, false, Set.of());
        RecipeRegistry.registerStatic(recipe);
        fill(output.itemStorage());
        insert(input.itemStorage(), 0, ItemResource.of(new ItemStack(Items.IRON_INGOT)), 1);
        expectCandidate(helper, runtime, recipe, 1, true);
        var sequence = new RecipeGameTestSequence(helper);
        sequence.after(1, () -> {
            helper.assertTrue(runtime.tickCount() == 1 && !store.contains("finish_marker") && input.itemStorage().amount(0) == 0,
                    "Paid final processing tick does not run the script early");
        });
        sequence.after(1, () -> {
            var marker = store.get("finish_marker").map(value -> value.stringValue()).orElse("absent");
            var blocked = MachineRuntime.query(helper.getLevel(), controller.getBlockPos()).orElseThrow().lanes().getFirst();
            helper.assertTrue(blocked.failure() != null && BuiltinFailureReasons.MISSING_OUTPUT.id().equals(blocked.failure().reasonId()),
                    "Inspection reports blocked delivery on the correct lane");
            helper.assertTrue(runtime.finishPending() && runtime.failure() != null && runtime.failure().reason().equals(BuiltinFailureReasons.MISSING_OUTPUT)
                    && marker.equals("once"), "Blocked script delivery: finish_marker=" + marker + ", pending=" + runtime.finishPending() + ", failure=" + runtime.failure());
            var saved = new CompoundTag();
            RecipeGameTestSteps.save(runtime, saved, helper.getLevel().registryAccess());
            runtime.invalidate();
            runtime.load(RecipeGameTestSteps.input(saved, helper.getLevel().registryAccess()), controller.resourceDomain());
            runtime.rebindCurrentVersions();
            RecipeGameTestSteps.forceExtract(output.itemStorage(), 0, output.itemStorage().amount(0), false);
            output.flushStorageChanges();
        });
        sequence.after(1, () -> {
            post(helper);
            helper.assertTrue(!runtime.active() && output.itemStorage().resource(0).is(Items.GOLD_NUGGET)
                    && output.itemStorage().amount(0) == 3 && store.get("finish_marker").orElseThrow().stringValue().equals("once"),
                    "Reload must deliver the in-place script edit once: amount=" + output.itemStorage().amount(0)
                            + ", marker=" + store.get("finish_marker") + ", active=" + runtime.active() + ", failure=" + runtime.failure());
            sequence.succeed();
        });
    }

    public static void ordinaryEnergyChargesOnlyRecipeTicks(GameTestHelper helper) {
        var controller = retainedInputController(helper);
        checkPaidEnergy(helper, controller);
    }

    public static void loadedEnergyChargesOnlyRecipeTicks(GameTestHelper helper) {
        var controller = retainedInputController(helper);
        afterLoad(helper, controller, () -> checkPaidEnergy(helper, controller));
    }

    private static void checkPaidEnergy(GameTestHelper helper, MachineControllerBlockEntity controller) {
        var energy = helper.getBlockEntity(new BlockPos(2, 2, 1), EnergyInputHatchBlockEntity.class);
        energy.energyStorage().setAmount(100L);
        var runtime = attachedRuntime(controller);
        var recipe = MachineRecipe.fromCanonical(MMCR.id("running_energy_admission"), controller.currentRecipePoolId(),
                10, List.of(new EnergyRequirement(10L)), List.of(), List.of(), 0, 1,
                false, false, false, Set.of());
        expectCandidate(helper, runtime, recipe, 1, true);
        String admission = energyObservation(helper, runtime, energy);
        helper.assertTrue(energy.energyStorage().getAmountAsLong() == 100L && runtime.tickCount() == 0,
                "Admission checks ordinary energy without charging an extra tick");
        var sequence = new RecipeGameTestSequence(helper, runtime::invalidate);
        for (int tick = 1; tick <= 10; tick++) {
            int expectedTick = tick;
            sequence.after(1, () -> {
                String observed = energyObservation(helper, runtime, energy);
                post(helper);
                var lane = MachineRuntime.query(helper.getLevel(), controller.getBlockPos()).orElseThrow().lanes().getFirst();
                helper.assertTrue(lane.tick() == expectedTick && lane.totalTick() == 10 && recipe.id().equals(lane.recipeId()),
                        "Inspection tracks actual progress without a viewer");
                helper.assertTrue(energy.energyStorage().getAmountAsLong() == 100L - expectedTick * 10L,
                        "The actual hatch pays exactly once per recipe tick: T=" + admission + ", after=" + observed);
            });
        }
        sequence.after(0, () -> {
        helper.assertTrue(runtime.active() && runtime.tickCount() == 10,
                "Ten paid installed recipe ticks complete the execution");
        });
        sequence.after(1, () -> {
        helper.assertTrue(!runtime.active() && runtime.ledger().state().outputPaid() && energy.energyStorage().getAmountAsLong() == 0L,
                "Completion needs no extra energy payment");

            sequence.succeed();
        });
    }

    private static String energyObservation(GameTestHelper helper, CraftingRuntime runtime, EnergyInputHatchBlockEntity energy) {
        var owner = runtime.controller();
        var snapshot = owner.executionRuntimeSnapshot();
        return "time=" + helper.getLevel().getGameTime() + ", owner=" + owner.getBlockPos() + "/" + owner.isLoadedRecipeOwner(helper.getLevel())
                + ", formed=" + snapshot.structure().formed() + ", versions=" + snapshot.structure().version() + "/" + snapshot.capabilityVersion()
                + "/" + snapshot.modifierVersion() + "/" + snapshot.stateVersion() + ", epoch=" + owner.lifecycleEpoch()
                + ", current=" + runtime.versionsCurrent() + ", active=" + runtime.active() + ", progress=" + runtime.tickCount()
                + ", FE=" + energy.energyStorage().getAmountAsLong() + ", ledger=" + runtime.ledger().state() + ", failure=" + runtime.failure();
    }

    public static void installedFluidProbabilityAttempts(GameTestHelper helper) {
        var fluid = place(helper, new BlockPos(1, 1, 1), "fluid_input_hatch", FluidInputHatchBlockEntity.class);
        var energy = place(helper, new BlockPos(2, 1, 1), "energy_input_hatch", EnergyInputHatchBlockEntity.class);
        var controller = portController(helper, List.of(energy, fluid));
        afterLoad(helper, controller, () -> checkFluidAttempts(helper, controller, energy, fluid));
    }

    private static void checkFluidAttempts(GameTestHelper helper, MachineControllerBlockEntity controller,
                                           EnergyInputHatchBlockEntity energy, FluidInputHatchBlockEntity fluid) {
        var runtime = attachedRuntime(controller);
        var type = fluidProbabilityType();
        var handler = (FluidProbabilityHandler) type.handler();
        var sequence = new RecipeGameTestSequence(helper, () -> {
            handler.fault = 0;
            runtime.invalidate();
        });
        for (float chance : new float[]{0.5F, 1F}) {
            var wrapped = new ProbabilityFluidRequirement(type, new FluidRequirement(IOType.INPUT,
                    FluidIngredient.of(Fluids.WATER), 100, FluidStack.EMPTY, 1F, chance));
            var recipe = MachineRecipe.fromCanonical(MMCR.id("running_fluid_attempt"), controller.currentRecipePoolId(),
                    20, List.of(new EnergyRequirement(7), wrapped), List.of(), List.of(), 0, 1, false, false, false, Set.of());
            for (int fault : List.of(0, 1, 2)) {
                class Paid { long water, fe, attempts; RecipeCommitLedger.State ledger; }
                var observed = new Paid();
                sequence.after(0, () -> {
                    runtime.invalidate();
                    handler.fault = 0;
                    energy.energyStorage().setAmount(1_000);
                    fluid.fluidStorage().clearContent();
                    helper.assertTrue(fluid.fluidStorage().forceInsert(new FluidStack(Fluids.WATER, 2_000), false) == 2_000,
                            "Real registered fluid hatch accepts the fixture water");
                    expectCandidate(helper, runtime, recipe, 1, true);
                    handler.attempts.clear();
                    handler.fault = fault;
                    observed.attempts = runtime.ledger().state().paidAttempts();
                });
                for (int iteration = 1; iteration <= (fault == 0 ? 2 : 1); iteration++) {
                    int attempt = iteration;
                    sequence.after(0, () -> {
                        observed.water = fluid.fluidStorage().getAmountAsLong();
                        observed.fe = energy.energyStorage().getAmountAsLong();
                    });
                    sequence.after(1, () -> {
                        assertFluidDecision(helper, handler, attempt);
                        long consumed = handler.attempts.getLast().committed.getFirst();
                        if (chance == 1F) helper.assertTrue(consumed == 100, "Certain fluid operation really wrote the native hatch");
                        if (fault == 0) {
                            helper.assertTrue(runtime.tickCount() == attempt && runtime.ledger().state().paidAttempts() == observed.attempts + attempt,
                                    "Exactly one confirmed payment and progress per successful attempt");
                        } else {
                            helper.assertTrue(runtime.tickCount() == 0 && runtime.failure() != null
                                            && runtime.ledger().state().phase() == RecipeCommitLedger.Phase.READY,
                                    "Rejected transactional write: chance=" + chance + ", fault=" + fault + ", fluid paid=" + consumed
                                            + ", FE=" + energy.energyStorage().getAmountAsLong() + ", progress=" + runtime.tickCount()
                                            + ", ledger=" + runtime.ledger().state() + ", failure=" + runtime.failure());
                            if (fault == 1) helper.assertTrue(runtime.failure().reason().equals(BuiltinFailureReasons.COMMIT_LOST_INPUT),
                                    "Controlled rejection preserves its structured native failure");
                        }
                        observed.ledger = runtime.ledger().state();
                        post(helper);
                    });
                    sequence.after(fault == 0 ? 0 : 1, () -> helper.assertTrue(handler.attempts.size() == attempt
                                    && runtime.ledger().state().equals(observed.ledger)
                                    && fluid.fluidStorage().getAmountAsLong() == observed.water - (fault == 0 ? handler.attempts.getLast().committed.getFirst() : 0)
                                    && energy.energyStorage().getAmountAsLong() == observed.fe - (fault == 0 ? 7 : 0),
                            "Duplicate Post and uncertain retries cannot replay FE, sampled fluid or progress"));
                }
            }
        }
        sequence.after(0, sequence::succeed);
    }

    private static void assertFluidDecision(GameTestHelper helper, FluidProbabilityHandler handler, int count) {
        helper.assertTrue(handler.attempts.size() == count, "Real fluid handler plans once per formal attempt");
        var attempt = handler.attempts.getLast();
        helper.assertTrue(attempt.reserved.size() == 1 && attempt.materialized.equals(attempt.reserved)
                        && attempt.committed.equals(attempt.reserved),
                "Reservation, materialization and actual fluid commit reuse one probability decision");
    }

    private static CraftingRuntime attachedRuntime(MachineControllerBlockEntity controller) {
        try {
            var field = MachineControllerBlockEntity.class.getDeclaredField("runtime");
            field.setAccessible(true);
            return ((MachineControllerRuntime) field.get(controller)).craftingRuntime();
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Cannot inspect the real attached runtime", exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static RequirementType<ProbabilityFluidRequirement> fluidProbabilityType() {
        Identifier id = MMCR.id("gametest_installed_fluid_probability");
        var registered = RequirementHandlerRegistry.typeFor(id);
        if (registered != null) return (RequirementType<ProbabilityFluidRequirement>) registered;
        var handler = new FluidProbabilityHandler();
        RequirementType<ProbabilityFluidRequirement> type = new RequirementType<>() {
            @Override public Identifier id() { return id; }
            @Override public Set<Identifier> capabilityIds() { return FluidRequirement.TYPE.capabilityIds(); }
            @Override public MapCodec<ProbabilityFluidRequirement> codec() {
                return RecordCodecBuilder.mapCodec(instance -> instance.group(
                        Codec.STRING.fieldOf("type").forGetter(value -> id.toString()),
                        FluidRequirement.CODEC.codec().fieldOf("requirement").forGetter(ProbabilityFluidRequirement::requirement)
                ).apply(instance, (ignored, value) -> new ProbabilityFluidRequirement(this, value)));
            }
            @Override public RequirementHandler<ProbabilityFluidRequirement> handler() { return handler; }
            @Override public ProbabilityFluidRequirement copy(ProbabilityFluidRequirement value) {
                return new ProbabilityFluidRequirement(this, FluidRequirement.TYPE.copy(value.requirement()));
            }
        };
        RequirementHandlerRegistry.register(type);
        return type;
    }

    /** Retains actual fluid probability in the installed compatibility stage. @author howxu <dev@howxu.cn> */
    private record ProbabilityFluidRequirement(RequirementType<ProbabilityFluidRequirement> type,
                                               FluidRequirement requirement) implements MachineRequirement {
        @Override public IOType io() { return IOType.INPUT; }
    }

    /** One real fluid plan's observed reservation, materialization and mutation. @author howxu <dev@howxu.cn> */
    private static final class FluidAttempt {
        private final List<Long> reserved = new ArrayList<>();
        private final List<Long> materialized = new ArrayList<>();
        private final List<Long> committed = new ArrayList<>();
    }

    /** Delegates probability and resource operations, controlling only the final rejection. @author howxu <dev@howxu.cn> */
    private static final class FluidProbabilityHandler implements RequirementHandler<ProbabilityFluidRequirement> {
        private final FluidRequirementHandler delegate = new FluidRequirementHandler();
        private final List<FluidAttempt> attempts = new ArrayList<>();
        private int fault;

        @Override
        public RequirementPlan plan(ProbabilityFluidRequirement value, List<MachineCapability> capabilities, PlanningContext context) {
            var attempt = new FluidAttempt();
            attempts.add(attempt);
            var real = delegate.plan(value.requirement(), capabilities, context);
            if (!real.successful()) return real;
            var storage = (LongFluidStorage) CapabilityFactories.resourceStorage(capabilities.getFirst(), FluidResource.class);
            return new RequirementPlan(real.requirementIndex(), real.maxParallelism(), real.operations(), real.failure(),
                    real.outputSimulation(), (parallelism, reservations) -> {
                        long before = reservations.amount(storage, 0);
                        var result = real.operationFactory().create(parallelism, reservations);
                        attempt.materialized.add(before - reservations.amount(storage, 0));
                        long initial = storage.getAmountAsLong();
                        List<CapabilityOperation> operations = new ArrayList<>(result.operations());
                        operations.add(tx -> {
                            attempt.committed.add(initial - storage.getAmountAsLong());
                            if (fault == 2) throw new IllegalStateException("controlled failure after native fluid write");
                            return fault == 1 ? CapabilityResult.failure(RequirementHandlerSupport.blocked(
                                    value.requirement(), context, BuiltinFailureReasons.COMMIT_LOST_INPUT)) : CapabilityResult.successful();
                        });
                        return new RequirementPlan.OperationPlan(operations, result.failure(), result.outputSimulation());
                    }, (parallelism, reservations) -> {
                        long before = reservations.amount(storage, 0);
                        var failure = real.reservationFactory().reserve(parallelism, reservations);
                        attempt.reserved.add(before - reservations.amount(storage, 0));
                        return failure;
                    }, real.preparedParallelism());
        }
    }

    public static void mixedInputCommitRollsBackAfterEnergyChanges(GameTestHelper helper) {
        // Native matching/component encoding is main-thread preparation; workers only compile/read the stage.
        var nestedName = Component.literal("captured nested name");
        var source = new ItemStack(Items.GOLD_NUGGET, 2);
        source.set(DataComponents.CUSTOM_NAME, Component.literal("root: ").append(nestedName));
        var requirement = new ItemRequirement(IOType.OUTPUT, null, 0, source);
        Stage captured = CraftingContext.prepareCompiledStage(List.of(requirement), 1L, List.of(), Map.of());
        helper.assertTrue(captured.fallbackIndices().isEmpty() && captured.requirements().size() == 1,
                "Non-empty component-bearing native item is captured as a resource rule, not fallback");
        var request = (AsyncCapabilityRequest.Resource) captured.requirements().getFirst().requests().getFirst();
        var oldValue = request.actions().getFirst().resource();
        String oldName = source.get(DataComponents.CUSTOM_NAME).getString();
        nestedName.append(Component.literal(" changed after capture"));
        source.setCount(9);
        helper.assertTrue(!NativeAsyncResourceValues.item(ItemResource.of(requirement.stack())).equals(oldValue),
                "Mutating the shared nested component really changes the native requirement after capture");
        var recipeId = MMCR.id("captured_mutable_item_rule");
        var versions = new VersionStamp(1L, 2L, 3L, 4L, 5L, 6L);
        var worker = CompletableFuture.supplyAsync(() -> new RecipeProgramCompiler().compile(recipeId, 1, 1L,
                versions, Stage.empty(), Stage.empty(), captured, false));
        var otherReader = CompletableFuture.supplyAsync(() -> {
            var program = new RecipeProgramCompiler().compile(recipeId, 1, 1L, versions,
                    Stage.empty(), Stage.empty(), captured, false);
            return ((AsyncCapabilityRequest.Resource) program.finish().requirements().getFirst()
                    .requests().getFirst()).actions().getFirst();
        });
        var compiledRequest = (AsyncCapabilityRequest.Resource) worker.join().finish().requirements().getFirst()
                .requests().getFirst();
        var action = compiledRequest.actions().getFirst();
        helper.assertTrue(action.resource().equals(oldValue) && action.amount() == 2L && action.insert()
                        && otherReader.join().equals(action),
                "Independent worker readers preserve the old encoded component and captured amount");
        var readerStack = NativeAsyncResourceValues.item(action.resource()).toStack(2);
        helper.assertTrue(readerStack.get(DataComponents.CUSTOM_NAME).getString().equals(oldName),
                "Registry-backed decode of the compiled value retains the pre-mutation nested component");
        ((MutableComponent) readerStack.get(DataComponents.CUSTOM_NAME)).withColor(0xFF0000);
        helper.assertTrue(!NativeAsyncResourceValues.item(ItemResource.of(readerStack)).equals(oldValue)
                        && NativeAsyncResourceValues.item(ItemResource.of(NativeAsyncResourceValues.item(
                                otherReader.join().resource()).toStack(2))).equals(oldValue),
                "Mutating one decoded reader's component cannot affect the other reader's captured value");
        var input = place(helper, new BlockPos(1, 1, 1), "item_input_bus", ItemInputBusBlockEntity.class);
        var fluid = place(helper, new BlockPos(2, 1, 1), "fluid_input_hatch", FluidInputHatchBlockEntity.class);
        var energy = place(helper, new BlockPos(3, 1, 1), "energy_input_hatch", EnergyInputHatchBlockEntity.class);
        try (Transaction transaction = Transaction.openRoot()) {
            helper.assertTrue(input.itemStorage().insert(0, ItemResource.of(Items.IRON_INGOT), 2, transaction) == 2,
                    "Registered input bus accepts fixture ingredients");
            helper.assertTrue(fluid.fluidStorage().insert(0, FluidResource.of(Fluids.WATER), 250, transaction) == 250,
                    "Registered fluid hatch accepts fixture water");
            helper.assertTrue(energy.getEnergyStorage().insert(20, transaction) == 20,
                    "Registered energy hatch accepts fixture energy");
            transaction.commit();
        }
        var context = context(List.of(input, fluid, energy));
        var planned = context.planRequirements(List.of(itemInput(2, 1F),
                new FluidRequirement(IOType.INPUT, FluidIngredient.of(Fluids.WATER), 250, FluidStack.EMPTY),
                new EnergyRequirement(7)), 1, Map.of());
        helper.assertTrue(planned.successful() && planned.plan() != null, "Mixed plan is initially feasible");
        helper.assertTrue(input.itemStorage().amount(0) == 2 && fluid.fluidStorage().amount(0) == 250
                        && energy.getEnergyStorage().amount() == 20,
                "Planning does not consume any resource family");
        try (Transaction transaction = Transaction.openRoot()) {
            energy.getEnergyStorage().extract(16, transaction);
            transaction.commit();
        }
        var ledger = new RecipeCommitLedger();
        var before = ledger.state();
        try (Transaction transaction = Transaction.openRoot()) {
            ledger.markResourcePaid(0, false, transaction);
            helper.assertFalse(planned.plan().commit(transaction), "Later energy failure rejects the mixed commit");
            helper.assertTrue(input.itemStorage().amount(0) == 0 && fluid.fluidStorage().amount(0) == 0,
                    "Earlier item and fluid operations really ran before the failing energy operation");
        }
        helper.assertTrue(planned.plan().failure() != null
                        && planned.plan().failure().reason().id().equals(BuiltinFailureReasons.MISSING_INPUT.id()),
                "Stale energy commit reports the registered missing-input reason");
        helper.assertTrue(input.itemStorage().amount(0) == 2 && fluid.fluidStorage().amount(0) == 250
                        && energy.getEnergyStorage().amount() == 4 && ledger.state().equals(before),
                "Root rollback restores all recipe mutations and payment facts, preserving the independent energy removal");
        var retry = context.planRequirements(List.of(itemInput(2, 1F),
                new FluidRequirement(IOType.INPUT, FluidIngredient.of(Fluids.WATER), 250, FluidStack.EMPTY),
                new EnergyRequirement(4)), 1, Map.of());
        helper.assertTrue(retry.successful() && retry.plan() != null && retry.plan().commit(),
                "A fresh mixed plan can consume the conserved resources exactly once");
        helper.assertTrue(input.itemStorage().amount(0) == 0 && fluid.fluidStorage().amount(0) == 0
                        && energy.getEnergyStorage().amount() == 0,
                "Successful retry consumes each actual resource family");
        helper.succeed();
    }

    public static void removedStartMoldDoesNotStopContinuousPayment(GameTestHelper helper) {
        var controller = retainedInputController(helper);
        afterLoad(helper, controller, () -> checkContinuousPayment(helper, controller));
    }

    private static void checkContinuousPayment(GameTestHelper helper, MachineControllerBlockEntity controller) {
        ItemInputBusBlockEntity input = helper.getBlockEntity(new BlockPos(1, 2, 0), ItemInputBusBlockEntity.class);
        EnergyInputHatchBlockEntity energy = helper.getBlockEntity(new BlockPos(2, 2, 1), EnergyInputHatchBlockEntity.class);
        var runtime = attachedRuntime(controller);
        var retained = itemInput(1, 0F);
        var recipe = MachineRecipe.fromCanonical(MMCR.id("running_retained_input"), controller.currentRecipePoolId(),
                3, List.of(retained, new EnergyRequirement(5)), List.of(), List.of(), 0, 1,
                false, false, false, Set.of());
        helper.assertTrue(RecipeGameTestSteps.insertItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), false).isEmpty(),
                "Retained fixture inserts its actual ingredient");
        helper.assertTrue(energy.energyStorage().forceInsert(40L, false) == 40L,
                "Retained fixture inserts its actual FE");
        var capabilities = RequirementPlanner.matchingCapabilities(retained, controller.componentRuntime().capabilities());
        helper.assertTrue(RequirementHandlerRegistry.handlerFor(retained.type()) == ItemRequirement.TYPE.handler()
                        && capabilities.size() == 1
                        && CapabilityFactories.resourceStorage(capabilities.getFirst(), ItemResource.class) == input.itemStorage(),
                "Registered retained handler resolves the real typed input capability with its source, direction and tags");
        var planned = context(List.of(input, energy)).planInputs(recipe, 1);
        helper.assertTrue(planned.successful() && planned.plan() != null && !planned.plan().hasOperations(0),
                "Available retained input is checked without extraction; planning failure=" + planned.failure());
        expectCandidate(helper, runtime, recipe, 1, true);
        long afterStart = energy.energyStorage().getAmountAsLong();
        helper.assertTrue(input.itemStorage().amount(0) == 1, "Start leaves the retained ingredient in its actual bus");
        class State {
            int paidProgress;
            long beforeBlocked;
        }
        var state = new State();
        var sequence = new RecipeGameTestSequence(helper, runtime::invalidate);
        sequence.after(1, () -> {
            helper.assertTrue(energy.energyStorage().getAmountAsLong() == afterStart - 5 && runtime.tickCount() == 1,
                    "First explicit continuous operation pays its energy and advances once");
            state.paidProgress = runtime.tickCount();
            helper.assertTrue(RecipeGameTestSteps.extractItem(input.itemStorage(), 0, 1, false).getCount() == 1,
                    "External native operation really removes the retained ingredient");
            state.beforeBlocked = energy.energyStorage().getAmountAsLong();
        });
        sequence.after(1, () -> {
            helper.assertTrue(runtime.active() && runtime.tickCount() == state.paidProgress + 1
                            && energy.energyStorage().getAmountAsLong() == state.beforeBlocked - 5 && input.itemStorage().amount(0) == 0,
                    "Continuous energy is debited once independently of the missing mold");
        });
        sequence.after(2, () -> {
            helper.assertTrue(!runtime.active() && energy.energyStorage().getAmountAsLong() == afterStart - 15,
                    "The last real tick pays its 5 FE before completion");
            var next = context(List.of(input, energy)).planInputs(recipe, 1);
            helper.assertFalse(next.successful(), "The next admission still requires the mold");

            sequence.succeed();
        });
    }

    public static MachineControllerBlockEntity retainedInputController(GameTestHelper helper) {
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) {
            helper.setBlock(new BlockPos(x, 1, z), ModBlocks.CASING.get().defaultBlockState());
        }
        var machineId = MMCR.id("iron_compressor");
        var pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, ModBlocks.controllerFor(machineId).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH)
                .setValue(MachineControllerBlock.ROLL_FACING, Direction.NORTH));
        place(helper, new BlockPos(1, 2, 0), "item_input_bus", ItemInputBusBlockEntity.class);
        place(helper, new BlockPos(1, 2, 2), "item_output_bus", ItemOutputBusBlockEntity.class);
        place(helper, new BlockPos(2, 2, 1), "energy_input_hatch", EnergyInputHatchBlockEntity.class);
        MachineControllerBlockEntity controller = helper.getBlockEntity(pos, MachineControllerBlockEntity.class);
        controller.setMachine(MachineRegistry.getMachine(machineId));
        controller.requestImmediateStructureCheck();
        StructureGameTestFixture.dispatch(controller);
        helper.assertTrue(controller.currentStructureSnapshot().formed()
                        && controller.currentStructureSnapshot().structureAreaLoaded() && controller.resourceDomain() != null,
                "Registered compressor forms and binds actual ports before admission");
        return controller;
    }

    public static void finalPaidTickSurvivesBlockedOutputReload(GameTestHelper helper) {
        var controller = retainedInputController(helper);
        afterLoad(helper, controller, () -> checkBlockedOutputReload(helper, controller));
    }

    private static void checkBlockedOutputReload(GameTestHelper helper, MachineControllerBlockEntity controller) {
        EnergyInputHatchBlockEntity energy = helper.getBlockEntity(new BlockPos(2, 2, 1), EnergyInputHatchBlockEntity.class);
        ItemOutputBusBlockEntity output = helper.getBlockEntity(new BlockPos(1, 2, 2), ItemOutputBusBlockEntity.class);
        energy.energyStorage().setAmount(40);
        var runtime = attachedRuntime(controller);
        var recipe = MachineRecipe.fromCanonical(MMCR.id("running_final_paid_reload"), controller.currentRecipePoolId(),
                1, List.of(itemInput(1, 1F), new EnergyRequirement(7),
                        new ItemRequirement(IOType.OUTPUT, null, 0, new ItemStack(Items.GOLD_NUGGET, 2))),
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_NUGGET, 2), 1F)),
                List.of(), 0, 1, false, false, false, Set.of());
        ItemInputBusBlockEntity input = helper.getBlockEntity(new BlockPos(1, 2, 0), ItemInputBusBlockEntity.class);
        insert(input.itemStorage(), 0, ItemResource.of(new ItemStack(Items.IRON_INGOT)), 1);
        RecipeRegistry.registerStatic(recipe);
        expectCandidate(helper, runtime, recipe, 1, true);
        long afterStart = energy.energyStorage().getAmountAsLong();
        long startPayments = runtime.ledger().state().paidAttempts();
        fill(output.itemStorage());
        class State {
            RecipeCommitLedger.State finalPayment;
            CraftingRuntime restored;
            long paidBalance;
        }
        var state = new State();
        var sequence = new RecipeGameTestSequence(helper, runtime::invalidate);
        sequence.after(1, () -> {
            helper.assertTrue(runtime.finishPending() && energy.energyStorage().getAmountAsLong() == afterStart - 7,
                    "Final continuous operation pays once and enters finish-pending");
            state.finalPayment = runtime.ledger().state();
            helper.assertTrue(state.finalPayment.phase() == RecipeCommitLedger.Phase.WAITING_FINISH
                            && state.finalPayment.finalTickPaid() && state.finalPayment.paidAttempts() == startPayments + 1,
                    "Runtime ledger records the committed final continuous operation");
        });
        sequence.after(1, () -> {
            helper.assertTrue(runtime.failure() != null
                            && runtime.failure().reason().id().equals(BuiltinFailureReasons.MISSING_OUTPUT.id()),
                    "Full actual output bus reports the registered missing-output reason");
            state.paidBalance = energy.energyStorage().getAmountAsLong();
            var saved = new CompoundTag();
            RecipeGameTestSteps.save(runtime, saved, helper.getLevel().registryAccess());
            runtime.invalidate();
            state.restored = attachedRuntime(controller);
            state.restored.load(RecipeGameTestSteps.input(saved, helper.getLevel().registryAccess()), controller.resourceDomain());
            state.restored.rebindCurrentVersions();
            helper.assertTrue(state.restored.active() && state.restored.finishPending() && state.restored.ledger().state().equals(state.finalPayment)
                            && energy.energyStorage().getAmountAsLong() == state.paidBalance,
                    "Real lookup restores the blocked finish phase and its actual payment facts");
            // A still-full bus cannot discharge the saved batch, even at a Lazy retry.
        });
        sequence.after(61, () -> {
            helper.assertTrue(state.restored.failure() != null
                            && state.restored.failure().reason().id().equals(BuiltinFailureReasons.MISSING_OUTPUT.id()),
                    "Due restored finish really retries the full output and reports missing output");
            helper.assertTrue(state.restored.active() && state.restored.finishPending()
                            && energy.energyStorage().getAmountAsLong() == state.paidBalance
                            && state.restored.ledger().state().equals(state.finalPayment),
                    "Failed due retry preserves the final paid tick and paid-attempt count");
            for (int slot = 0; slot < output.itemStorage().size(); slot++) {
                var resource = output.itemStorage().resource(slot);
                helper.assertTrue(resource.is(Items.COBBLESTONE)
                                && output.itemStorage().amount(slot) == output.itemStorage().capacity(slot, output.itemStorage().resource(slot)),
                        "Failed due retry leaves each actual output slot full and unchanged");
            }
            RecipeGameTestSteps.forceExtract(output.itemStorage(), 0, output.itemStorage().amount(0), false);
            output.flushStorageChanges();
        });
        sequence.after(1, () -> {
            helper.assertTrue(!state.restored.active() && output.itemStorage().resource(0).is(Items.GOLD_NUGGET)
                            && output.itemStorage().amount(0) == 2 && energy.energyStorage().getAmountAsLong() == state.paidBalance,
                    "Restored finish after capacity notification: amount=" + output.itemStorage().amount(0)
                            + ", FE=" + energy.energyStorage().getAmountAsLong() + ", active=" + state.restored.active() + ", failure=" + state.restored.failure());
            helper.assertTrue(state.restored.ledger().state().outputPaid()
                            && state.restored.ledger().state().paidAttempts() == state.finalPayment.paidAttempts(),
                    "Terminal ledger records output payment without another continuous attempt");
            post(helper);
            var terminalSave = new CompoundTag();
            RecipeGameTestSteps.save(state.restored, terminalSave, helper.getLevel().registryAccess());
            var terminal = attachedRuntime(controller);
            terminal.load(RecipeGameTestSteps.input(terminalSave, helper.getLevel().registryAccess()), controller.resourceDomain());
            post(helper);
            helper.assertTrue(!terminal.active() && output.itemStorage().amount(0) == 2
                            && energy.energyStorage().getAmountAsLong() == state.paidBalance,
                    "Repeated terminal operations and terminal reload do not duplicate output or energy payment");

            sequence.succeed();
        });
    }

    public static void resourcePaidSaveReentranceRestoresPausedLedger(GameTestHelper helper) {
        var controller = retainedInputController(helper);
        var energy = helper.getBlockEntity(new BlockPos(2, 2, 1), EnergyInputHatchBlockEntity.class);
        energy.getEnergyStorage().setAmount(40);
        var runtime = attachedRuntime(controller);
        MachineControllerBlockEntity restoredController = null;
        try {
            var recipe = MachineRecipe.fromCanonical(MMCR.id("running_resource_paid_reentrant_save"), controller.currentRecipePoolId(),
                    2, List.of(new EnergyRequirement(7)), List.of(), List.of(), 0, 1,
                    false, false, false, Set.of());
            RecipeRegistry.registerStatic(recipe);
            var savedRuntime = new AtomicReference<CompoundTag>();
            var savedPort = new AtomicReference<CompoundTag>();
            var notification = new SaveNotification(() -> {
                var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
                runtime.save(output);
                savedRuntime.set(output.buildResult());
                savedPort.set(energy.saveWithoutMetadata(helper.getLevel().registryAccess()));
            });
            var planned = context(List.of(energy)).planInputs(recipe, 1);
            helper.assertTrue(planned.successful() && planned.plan() != null,
                    "Actual hatch payment is feasible: failure=" + planned.failure());
            var prepared = runtime.preparePatternStart(recipe, 1, List.of());
            helper.assertTrue(prepared != null, "Attached runtime prepares actual hatch payment: failure=" + runtime.failure()
                    + " pool=" + controller.currentRecipePoolId() + " module=" + controller.currentRuntimeSnapshot().moduleConnectionStatus());
            helper.assertTrue(runtime.reservePatternStart(), "Formed, ticker-qualified attached runtime reserves hatch payment");
            helper.assertTrue(runtime.commitPatternStart(prepared, transaction -> {
                notification.enlist(transaction);
                helper.assertTrue(savedRuntime.get() == null, "Save notification cannot run before root commit");
            }), "Runtime commits resources and ledger through its production start path");
            helper.assertTrue(savedRuntime.get() != null && savedPort.get() != null, "Root notification saved real port and runtime NBT");
            helper.assertTrue(savedRuntime.get().getCompoundOrEmpty("execution_commit").getStringOr("phase", "")
                            .equals(RecipeCommitLedger.Phase.RESOURCE_PAID.name()),
                    "Reentrant runtime save records unsettled RESOURCE_PAID rather than inventing progress");
            runtime.invalidate();

            controller.releaseStructureClaims();
            helper.setBlock(new BlockPos(1, 1, 1), Blocks.AIR.defaultBlockState());
            helper.setBlock(new BlockPos(2, 2, 1), Blocks.AIR.defaultBlockState());
            restoredController = retainedInputController(helper);
            var restoredEnergy = helper.getBlockEntity(new BlockPos(2, 2, 1), EnergyInputHatchBlockEntity.class);
            helper.assertTrue(restoredController != controller && restoredEnergy != energy,
                    "Reload uses fresh registered controller and hatch instances at the same positions");
            restoredEnergy.loadWithComponents(input(helper, savedPort.get()));
            var restored = attachedRuntime(restoredController);
            restored.load(input(helper, savedRuntime.get()), restoredController.resourceDomain());
            restored.rebindCurrentVersions();
            helper.assertTrue(restored.active() && restored.ledger().state().phase() == RecipeCommitLedger.Phase.ERROR_PAUSED
                            && restored.ledger().state().paidAttempts() == 1
                            && restoredEnergy.getEnergyStorage().amount() == energy.getEnergyStorage().amount()
                            && restoredEnergy.getEnergyStorage().amount() == 40,
                    "Unsettled payment restores paused with its committed actual hatch balance");
            var paused = restored.ledger().state();
            post(helper);
            restored.finish();
            helper.assertTrue(restored.active() && restored.ledger().state().equals(paused)
                            && restored.tickCount() == 0 && restoredEnergy.getEnergyStorage().amount() == 40,
                    "Restored ERROR_PAUSED runtime cannot silently resume or replay payment through either execution path");
        } finally {
            runtime.invalidate();
            var currentController = restoredController == null ? controller : restoredController;
            attachedRuntime(currentController).invalidate();

            currentController.releaseStructureClaims();
        }
        helper.succeed();
    }

    public static void patternAdmissionRollsBackRequestAndOrdinaryInput(GameTestHelper helper) {
        var controller = retainedInputController(helper);
        var port = place(helper, new BlockPos(3, 1, 3), "ae2_me_pattern_interface", PatternInterfaceBlockEntity.class);
        var ordinary = helper.getBlockEntity(new BlockPos(1, 2, 0), ItemInputBusBlockEntity.class);
        insert(ordinary.itemStorage(), 0, ItemResource.of(Items.COAL), 1);
        port.linkControllerAppearance(controller.getBlockPos(), null);
        var components = new ArrayList<>(controller.componentRuntime().components());
        components.add(new ProcessingComponent(new MachineComponent(port.kind(), port.ioType()), port, port.getBlockPos(),
                port.getBlockPos().subtract(controller.getBlockPos()), List.of()));
        controller.componentRuntime().replaceComponents(components);
        var linkedPorts = new HashSet<>(controller.componentRuntime().linkedPortPositions());
        linkedPorts.add(port.getBlockPos());
        controller.componentRuntime().replaceLinkedPortPositions(linkedPorts);
        var runtime = attachedRuntime(controller);
        try {
            helper.assertTrue(runtime.controller() == controller && runtime == attachedRuntime(controller)
                            && helper.getLevel().getBlockEntity(port.getBlockPos()) == port
                            && port.linkedControllerPositions().contains(controller.getBlockPos())
                            && controller.currentRuntimeSnapshot().linkedPortPositions().contains(port.getBlockPos()),
                    "Attached runtime and current registered host have matching bidirectional fixture links");
            var recipe = MachineRecipe.fromCanonical(MMCR.id("running_pattern_atomic_start"), controller.currentRecipePoolId(),
                    1, List.of(itemInput(1, 1F),
                            new ItemRequirement(IOType.INPUT, Ingredient.of(Items.COAL), 1, ItemStack.EMPTY),
                            new ItemRequirement(IOType.OUTPUT, null, 0, new ItemStack(Items.GOLD_INGOT))),
                    List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_INGOT), 1F)),
                    List.of(), 0, 1, false, false, false, Set.of());
            helper.assertTrue(helper.getLevel().getBlockEntity(controller.getBlockPos()) == controller
                            && recipe.recipePoolId().equals(controller.currentRecipePoolId())
                            && controller.currentRuntimeSnapshot().moduleConnectionStatus().canRunRecipe(recipe.requiredHostIds()),
                    "Current BE, recipe pool and module gate qualify the actual pattern fixture");
            var withoutRequest = context(List.of(ordinary)).planInputs(recipe, 1);
            helper.assertTrue(!withoutRequest.successful() && withoutRequest.failure() != null
                            && withoutRequest.failure().reason().id().equals(BuiltinFailureReasons.MISSING_INPUT.id()),
                    "Ordinary coal alone cannot supply the pattern iron: failure=" + withoutRequest.failure());
            var holder = new KeyCounter();
            var iron = AEItemKey.of(Items.IRON_INGOT);
            holder.add(iron, 3);
            var request = port.itemRequestStorage(new KeyCounter[]{holder});
            List<MachineCapability> requestCapabilities = List.of(new ItemBusCapability(port, request, cn.howxu.mmcr.util.IOType.INPUT));
            helper.assertTrue(CapabilityFactories.resourceStorage(requestCapabilities.getFirst(), ItemResource.class) == request
                            && request.amount(0) == 3 && holder.get(iron) == 3,
                    "Typed INPUT capability binds the real provider request holder, not the ordinary bus");
            var patternContext = new CraftingContext(controller.componentRuntime().capabilitySnapshot())
                    .forPatternStart(requestCapabilities, port.getBlockPos());
            helper.assertTrue(patternContext.inputRouting().inputPorts().stream()
                            .anyMatch(source -> source.position().equals(port.getBlockPos()) && !source.isolated()),
                    "Actual registered pattern host participates in the controller's ordinary input routing");
            var planned = patternContext.planInputs(recipe, 1);
            helper.assertTrue(planned.successful() && planned.plan() != null,
                    "Actual request plus ordinary input is feasible: failure=" + planned.failure());
            var prepared = runtime.preparePatternStart(recipe, 1, requestCapabilities, port.getBlockPos());
            helper.assertTrue(prepared != null, "Attached runtime prepares actual pattern request storage: failure=" + runtime.failure()
                    + " pool=" + controller.currentRecipePoolId() + " module=" + controller.currentRuntimeSnapshot().moduleConnectionStatus());
            helper.assertTrue(prepared.plan().hasOperations(0) && prepared.plan().hasOperations(1),
                    "Pattern preparation includes actual iron request extraction and ordinary coal extraction");
            helper.assertTrue(runtime.reservePatternStart(), "Formed, ticker-qualified runtime reserves the actual request start");
            try (Transaction transaction = Transaction.openRoot()) {
                ordinary.itemStorage().extract(0, ItemResource.of(Items.COAL), 1, transaction);
                transaction.commit();
            }
            helper.assertFalse(runtime.commitPatternStart(prepared, transaction -> {
                throw new AssertionError("Request acceptance cannot run after ordinary input failure");
            }), "Lost ordinary ingredient rejects pattern admission");
            helper.assertTrue(runtime.failure() != null && runtime.failure().reason().id().equals(BuiltinFailureReasons.MISSING_INPUT.id()),
                    "Rejected admission reports the actual input failure");
            helper.assertTrue(!runtime.active() && request.amount(0) == 3 && holder.get(iron) == 3
                            && port.getLogic().getReturnInv().isEmpty() && ordinary.itemStorage().amount(0) == 0,
                    "Failed admission restores request extraction and native return inventory, preserving external coal removal");
            insert(ordinary.itemStorage(), 0, ItemResource.of(Items.COAL), 1);
            prepared = runtime.preparePatternStart(recipe, 1, requestCapabilities, port.getBlockPos());
            helper.assertTrue(prepared != null && runtime.reservePatternStart(), "Rejected start releases its reservation for retry");
            helper.assertTrue(runtime.commitPatternStart(prepared, transaction -> helper.assertTrue(
                            request.accept(port.itemReturnStorage(), transaction), "Native return inventory accepts unconsumed request remainder")),
                    "Pattern request and ordinary input commit in one real start transaction");
            helper.assertTrue(runtime.active() && ordinary.itemStorage().amount(0) == 0 && holder.get(iron) == 0
                            && port.itemReturnStorage().amount(0) == 2,
                    "Committed start consumes one iron and coal and returns the remaining two iron exactly once");
        } finally {
            runtime.invalidate();

            controller.releaseStructureClaims();
        }
        helper.succeed();
    }

    public static void sameGameTimeRoundsRequireFreshBlockEntityEligibility(GameTestHelper helper) {
        var controller = retainedInputController(helper);
        afterLoad(helper, controller, () -> checkDuplicatePostAndRemoval(helper, controller));
    }

    private static void checkDuplicatePostAndRemoval(GameTestHelper helper, MachineControllerBlockEntity controller) {
        var runtime = attachedRuntime(controller);
        var level = helper.getLevel();
        EnergyInputHatchBlockEntity energy = helper.getBlockEntity(new BlockPos(2, 2, 1), EnergyInputHatchBlockEntity.class);
        energy.energyStorage().setAmount(30);
        var recipe = MachineRecipe.fromCanonical(MMCR.id("frozen_fe"), controller.currentRecipePoolId(), 5,
                List.of(new EnergyRequirement(7)), List.of(), List.of(), 0, 1, false, false, false, Set.of());
        expectCandidate(helper, runtime, recipe, 1, true);
        post(helper);
        helper.assertTrue(runtime.tickCount() == 0 && energy.energyStorage().getAmountAsLong() == 30,
                "Duplicate Post in the admission tick cannot consume a processing tick");
        var sequence = new RecipeGameTestSequence(helper);
        sequence.after(1, () -> {
            post(helper);
            helper.assertTrue(runtime.tickCount() == 1 && energy.energyStorage().getAmountAsLong() == 23,
                    "Real Level progression pays once despite a duplicate Post");
            level.removeBlockEntity(controller.getBlockPos());
        });
        sequence.after(1, () -> {
            helper.assertTrue(energy.energyStorage().getAmountAsLong() == 23, "Removed owner cannot debit from a late deadline");
            sequence.succeed();
        });
    }

    private static MachineControllerBlockEntity portController(GameTestHelper helper, List<? extends IOPortBlockEntity> ports) {
        BlockPos pos = new BlockPos(3, 2, 3);
        helper.setBlock(pos, ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        MachineControllerBlockEntity controller = helper.getBlockEntity(pos, MachineControllerBlockEntity.class);
        var pattern = new java.util.LinkedHashMap<BlockPos, cn.howxu.mmcr.api.machine.BlockPredicate>();
        for (var port : ports) pattern.put(port.getBlockPos().subtract(controller.getBlockPos()),
                new cn.howxu.mmcr.api.machine.BlockPredicate.OfBlock(port.getBlockState().getBlock()));
        controller.setMachine(new cn.howxu.mmcr.api.machine.DynamicMachine(MMCR.id("fluid_probability_fixture"), "fluid_probability_fixture",
                new cn.howxu.mmcr.api.machine.BlockArray(pattern)));
        controller.requestImmediateStructureCheck();
        StructureGameTestFixture.dispatch(controller);
        helper.assertTrue(controller.structureSnapshot().formed(), "Fluid probability controller binds its real hatches");
        return controller;
    }

    private static CraftingContext context(List<? extends IOPortBlockEntity> ports) {
        return new CraftingContext(new CapabilitySnapshot(ports.stream()
                .flatMap(port -> port.capabilitySnapshot().capabilities().stream()).toList()));
    }

    private static ItemRequirement itemInput(int count, float consumeChance) {
        return new ItemRequirement(IOType.INPUT, Ingredient.of(Items.IRON_INGOT), count, ItemStack.EMPTY,
                1F, DataComponentPredicateSet.EMPTY, consumeChance);
    }

    private static MachineRecipe recipe(String name, int duration, List<MachineRequirement> requirements, List<MachineOutput> outputs) {
        return MachineRecipe.fromCanonical(MMCR.id(name), MMCR.id("test_cube"), duration, requirements,
                outputs, List.of(), 0, 1, false, false, false, Set.of());
    }

    private static <T extends IOPortBlockEntity> T place(GameTestHelper helper, BlockPos pos, String id, Class<T> type) {
        helper.setBlock(pos, ModBlocks.BLOCKS.get(id).get().defaultBlockState());
        return helper.getBlockEntity(pos, type);
    }

    private static void insert(ResourceStorage<ItemResource> storage, int slot, ItemResource resource, long amount) {
        try (Transaction transaction = Transaction.openRoot()) {
            storage.insert(slot, resource, amount, transaction);
            transaction.commit();
        }
    }

    private static void fill(ResourceStorage<ItemResource> storage) {
        try (Transaction transaction = Transaction.openRoot()) {
            var resource = ItemResource.of(Items.COBBLESTONE);
            for (int slot = 0; slot < storage.size(); slot++) {
                storage.insert(slot, resource, storage.capacity(slot, resource), transaction);
            }
            transaction.commit();
        }
    }

    private static final class SaveNotification extends SnapshotJournal<Integer> {
        private final Runnable save;
        private SaveNotification(Runnable save) { this.save = save; }
        private void enlist(TransactionContext transaction) { updateSnapshots(transaction); }
        @Override protected Integer createSnapshot() { return 0; }
        @Override protected void revertToSnapshot(Integer snapshot) { }
        @Override protected void onRootCommit(Integer originalState) { save.run(); }
    }

    private static ValueInput input(GameTestHelper helper, CompoundTag tag) {
        return TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), tag);
    }

}
