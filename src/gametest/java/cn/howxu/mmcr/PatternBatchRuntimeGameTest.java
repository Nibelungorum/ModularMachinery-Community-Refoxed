package cn.howxu.mmcr;

import cn.howxu.mmcr.compat.appliedenergistics2.loaded.adapter.AE2ResourceFamilies;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.storage.PatternRequestState;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.storage.PatternRequestResourceStorage;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import cn.howxu.mmcr.RecipeGameTestSteps;
import static cn.howxu.mmcr.RecipeGameTestSteps.*;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.KeyCounter;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.machine.MachineStructureDefinition;
import cn.howxu.mmcr.api.machine.MachineStructureRegistry;
import cn.howxu.mmcr.api.machine.StructureMatcher;
import cn.howxu.mmcr.api.machine.level.LevelType;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.api.machine.definition.MachineStructureBuilder;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.definition.RecipeStartContext;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.ParallelTier;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import net.minecraft.world.level.block.Blocks;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.tile.PatternInterfaceBlockEntity;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.recipe.MachineRecipeThread;
import cn.howxu.mmcr.internal.registration.MachineDefinitionConverter;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.runtime.PatternStartReservation;
import cn.howxu.mmcr.internal.sync.RuntimeContentVersion;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerRuntime;
import cn.howxu.mmcr.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static cn.howxu.mmcr.util.IOType.INPUT;
import static cn.howxu.mmcr.api.machine.definition.BlockPredicate.any;
import static cn.howxu.mmcr.api.machine.definition.BlockPredicate.block;

/** Level-driven processing with a single native item/fluid request owner.
 * @author howxu <dev@howxu.cn>
 */
public final class PatternBatchRuntimeGameTest {
    private PatternBatchRuntimeGameTest() { }

    public static void exactNormalBatchRejectsPrefixAndFinishesOnce(GameTestHelper helper) { complete(helper, false, 256, false); }
    public static void exactFactoryBatchRejectsPrefixAndFinishesOnce(GameTestHelper helper) { complete(helper, true, 256, false); }
    public static void paidNormalPatternReloadKeepsSnapshot(GameTestHelper helper) { complete(helper, false, 256, true); }
    public static void paidFactoryPatternReloadKeepsSnapshot(GameTestHelper helper) { complete(helper, true, 256, true); }
    public static void exactLongItemAndFluidBatchFinishesOnce(GameTestHelper helper) { complete(helper, false, Integer.MAX_VALUE, false); }
    public static void rememberedNormalPatternFastStartRequiresNewRequest(GameTestHelper helper) { remembered(helper, false); }
    public static void rememberedFactoryPatternFastStartRequiresNewRequest(GameTestHelper helper) { remembered(helper, true); }

    public static void normalStageAndLevelGatesPreserveExactInputs(GameTestHelper helper) {
        var types = MachineLevelRegistry.types();
        var levels = types.stream().flatMap(type -> MachineLevelRegistry.getLevels(type.id()).stream()).toList();
        var typeId = MMCR.id("batch_runtime_gate_coil");
        var low = new MachineLevel(typeId.withSuffix("_low"), typeId, 1, new BlockPredicate.OfBlockState(Blocks.COPPER_BLOCK.defaultBlockState()),
                ItemStack.EMPTY, ModifierDefinition.EMPTY);
        var high = new MachineLevel(typeId.withSuffix("_high"), typeId, 2, new BlockPredicate.OfBlockState(Blocks.GOLD_BLOCK.defaultBlockState()),
                ItemStack.EMPTY, ModifierDefinition.EMPTY);
        var combinedTypes = new ArrayList<>(types);
        combinedTypes.add(new LevelType(typeId, Component.literal("Gate test")));
        var combinedLevels = new ArrayList<>(levels);
        combinedLevels.addAll(List.of(low, high));
        MachineLevelRegistry.installSnapshot(combinedTypes, combinedLevels);
        var fixture = new Fixture(helper, false, 1L, false, "eligibility", true);
        var sequence = new RecipeGameTestSequence(helper, () -> { try { fixture.close(); } finally { MachineLevelRegistry.installSnapshot(types, levels); } });
        sequence.until(fixture::assertBound);
        sequence.after(0, () -> {
            helper.assertTrue(fixture.controller.currentStructureSnapshot().matchedStage() == 1
                            && high.equals(fixture.controller.currentRuntimeSnapshot().foundLevels().get(typeId)),
                    "Real initial structure has sufficient coil level but only stage one; structure="
                            + fixture.controller.currentStructureSnapshot() + ", levels="
                            + fixture.controller.currentRuntimeSnapshot().foundLevels());
            fixture.assertGateDenied();
            helper.setBlock(new BlockPos(2, 1, 1), Blocks.DIAMOND_BLOCK.defaultBlockState());
            helper.setBlock(new BlockPos(1, 1, 1), Blocks.COPPER_BLOCK.defaultBlockState());
            // Direct GameTest block writes do not emit the player block-change notification.
            MachineControllerBlockEntity.markStructureDirty(helper.getLevel(), helper.absolutePos(new BlockPos(1, 1, 1)));
            fixture.checkStructure();
        });
        sequence.after(4, () -> {
            helper.assertTrue(fixture.controller.currentStructureSnapshot().matchedStage() == 2
                            && low.equals(fixture.controller.currentRuntimeSnapshot().foundLevels().get(typeId)),
                    "Physical stage upgrade with a low coil is still level-ineligible; structure="
                            + fixture.controller.currentStructureSnapshot() + ", levels="
                            + fixture.controller.currentRuntimeSnapshot().foundLevels());
            fixture.assertGateDenied();
            helper.setBlock(new BlockPos(1, 1, 1), Blocks.GOLD_BLOCK.defaultBlockState());
            MachineControllerBlockEntity.markStructureDirty(helper.getLevel(), helper.absolutePos(new BlockPos(1, 1, 1)));
            fixture.checkStructure();
        });
        sequence.after(4, () -> {
            helper.assertTrue(fixture.controller.currentStructureSnapshot().matchedStage() == 2
                            && high.equals(fixture.controller.currentRuntimeSnapshot().foundLevels().get(typeId)),
                    "Physical gold coil restores the actual high level at stage two; structure="
                            + fixture.controller.currentStructureSnapshot() + ", levels="
                            + fixture.controller.currentRuntimeSnapshot().foundLevels());
            helper.assertTrue(fixture.controller.supportsPatternRecipe(fixture.recipe), "Real stage two and high coil permit publication");
            var request = fixture.request(1L, false);
            try (var reservation = fixture.reserve(1L, request)) {
                helper.assertTrue(reservation.status() == PatternStartReservation.Status.RESERVED, "Eligible request reserves");
                fixture.controller.componentRuntime().replaceLevels(Map.of());
                helper.assertFalse(reservation.commit(tx -> helper.assertTrue(request.accept(fixture.host, tx), "Accept only eligible request")), "Final live guard rejects loss of eligibility before payment");
                helper.assertTrue(request.holder().get(AEItemKey.of(Items.IRON_INGOT)) == 2L
                                && request.fluids().amount(0) == 250L,
                         "Final-guard refusal preserves the complete mixed request");
            }
            MachineControllerBlockEntity.markStructureDirty(helper.getLevel(), helper.absolutePos(new BlockPos(1, 1, 1)));
            fixture.checkStructure();
        });
        sequence.after(4, () -> {
            fixture.start(1L);
        });
        sequence.after(8, () -> {
            fixture.assertOutputs(1L);
            sequence.succeed();
        });
    }

    public static void conditionalBatchRunsAllNativeCallbacksAtRequestedParallelism(GameTestHelper helper) {
        complete(helper, false, 4L, false, true);
    }

    public static void inspectionDoesNotLoadLinkedControllerChunk(GameTestHelper helper) {
        try (var fixture = new Fixture(helper, false, 256, false, "inspection")) {
            BlockPos unloaded = fixture.controller.getBlockPos().offset(1_000_000, 0, 0);
            helper.assertFalse(helper.getLevel().hasChunkAt(unloaded), "Remote linked controller starts unloaded");
            fixture.host.linkControllerAppearance(unloaded, null);
            helper.assertTrue(fixture.host.hostedControllers().contains(fixture.controller), "Find the loaded controller");
            fixture.host.saveChanges();
            fixture.host.flushStorageChanges();
            helper.assertFalse(helper.getLevel().hasChunkAt(unloaded), "Neither admission nor native storage notifications load remote controllers");
        }
        helper.succeed();
    }

    private static void complete(GameTestHelper helper, boolean factory, long copies, boolean reload) {
        complete(helper, factory, copies, reload, false);
    }

    private static void complete(GameTestHelper helper, boolean factory, long copies, boolean reload, boolean guarded) {
        var fixture = new Fixture(helper, factory, copies, reload, "execution", false, guarded);
        var incomplete = fixture.request(copies, true);
        try (var denied = fixture.reserve(copies, incomplete)) {
            helper.assertTrue(denied.status() == PatternStartReservation.Status.UNAVAILABLE,
                    "One missing item rejects the entire exact single-lane request, never a prefix");
        }
        helper.assertTrue(incomplete.items().amount(0) == 2L * copies - 1
                        && incomplete.fluids().amount(0) == 250L * copies
                        && incomplete.holder().get(AEItemKey.of(Items.IRON_INGOT)) == 2L * copies - 1,
                "Rejected native admission leaves both material families and the caller holder untouched");
        var sequence = new RecipeGameTestSequence(helper, fixture::close);
        sequence.after(1, () -> {
            fixture.start(copies);
            if (reload) fixture.reloadPaid();
        });
        sequence.after(1, () -> {
            if (reload && !factory) {
                helper.assertTrue(fixture.active() != null, "The restored paid pattern must still be active at T+1");
                int before = fixture.active().tickCount();
                fixture.reloadPaid();
                post(helper);
                helper.assertTrue(before == 1 && fixture.active().tickCount() == before && fixture.tickParallelisms.size() == 1,
                        "Reload and a repeated Post cannot run the previously settled callback twice");
            }
        });
        sequence.after(8, () -> {
            fixture.assertOutputs(copies);
            helper.assertTrue(fixture.active() == null, "Completed source execution has no active runtime");
            helper.assertTrue(!fixture.tickParallelisms.isEmpty() && fixture.tickParallelisms.stream().allMatch(value -> value == copies)
                            && fixture.finishParallelisms.equals(List.of(copies)),
                    "Native tick and finish callbacks observe the whole batch parallelism and finish exactly once");
        });
        sequence.after(3, () -> {
            fixture.assertOutputs(copies);
            sequence.succeed();
        });
    }

    private static void remembered(GameTestHelper helper, boolean factory) {
        var fixture = new Fixture(helper, factory, 256, false, "remembered");
        var sequence = new RecipeGameTestSequence(helper, fixture::close);
        sequence.after(1, () -> fixture.start(256, PatternStartReservation.RecipeSelection.CATALOG));
        sequence.after(8, () -> {
            fixture.assertOutputs(256);
            helper.assertTrue(fixture.cachedRecipe() == fixture.recipe,
                    "Real recipe-thread memory contains the validated exact-start recipe");
        });
        sequence.after(4, () -> {
            helper.assertTrue(fixture.active() == null && fixture.cachedRecipe() == fixture.recipe,
                    "Remembered external recipe stays idle without new request ownership");
            fixture.start(256, PatternStartReservation.RecipeSelection.LAST_RECIPE);
        });
        sequence.after(8, () -> {
            fixture.assertOutputs(512);
            helper.assertTrue(fixture.active() == null && fixture.cachedRecipe() == fixture.recipe,
                    "A fresh exact request uses retained recipe-thread memory and settles only its own batch");
            sequence.succeed();
        });
    }

    /** Scopes the actual server work-mode config, clock and shared registry changes.
     * @author howxu <dev@howxu.cn>
     */
    private static final class Fixture implements AutoCloseable {
        private final GameTestHelper helper;
        private final boolean factory;

        private final Identifier machineId;
        private final Map<Identifier, MachineStructureDefinition> previousStructures;
        private final MachineControllerBlockEntity controller;
        private final MachineControllerRuntime runtime;
        private final PatternInterfaceBlockEntity host;
        private final MachineRecipe recipe;
        private final AtomicInteger hooks = new AtomicInteger();
        private final List<Long> tickParallelisms = new ArrayList<>();
        private final List<Long> finishParallelisms = new ArrayList<>();
        private Consumer<RecipeStartContext> beforeStart = context -> { };
        private boolean registered;
        private boolean declarationRegistered;
        private boolean structuresInstalled;

        Fixture(GameTestHelper helper, boolean factory, long copies, boolean reload, String purpose) {
            this(helper, factory, copies, reload, purpose, false);
        }

        Fixture(GameTestHelper helper, boolean factory, long copies, boolean reload, String purpose, boolean gated) {
            this(helper, factory, copies, reload, purpose, gated, false);
        }

        Fixture(GameTestHelper helper, boolean factory, long copies, boolean reload, String purpose, boolean gated, boolean guarded) {
            this(helper, factory, copies, reload, purpose, gated, guarded, 1F, 1F);
        }

        private Fixture(GameTestHelper helper, boolean factory, long copies, boolean reload, String purpose,
                        boolean gated, boolean guarded, float consumeChance, float outputChance) {
            this.helper = helper;
            this.factory = factory;

            previousStructures = MachineStructureRegistry.dynamicSnapshot();
            machineId = MMCR.id("batch_runtime_" + purpose + "_" + factory + "_" + copies + "_" + reload);
            BlockPos controllerPos = new BlockPos(0, 1, 0);
            BlockPos hostPos = new BlockPos(1, 1, 0);
            helper.setBlock(controllerPos, ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState()
                    .setValue(MachineControllerBlock.FACING, Direction.SOUTH).setValue(MachineControllerBlock.ROLL_FACING, Direction.NORTH));
            var hostBlock = ModBlocks.BLOCKS.get("ae2_me_pattern_interface").get();
            helper.setBlock(hostPos, hostBlock.defaultBlockState());
            Map<BlockPos, BlockPredicate> pattern = new LinkedHashMap<>();
            pattern.put(hostPos.subtract(controllerPos), new BlockPredicate.OfBlock(hostBlock));
            var parallel = ModBlocks.BLOCKS.get((copies <= 256 ? ParallelTier.PRO : ParallelTier.ULTIMATE).idSuffix()).get();
            helper.setBlock(controllerPos.offset(0, 0, 1), parallel.defaultBlockState());
            pattern.put(new BlockPos(0, 0, 1), new BlockPredicate.OfBlock(parallel));
            if (factory) {
                var scheduler = ModBlocks.BLOCKS.get("factory_controller").get();
                helper.setBlock(new BlockPos(2, 1, 0), scheduler.defaultBlockState());
                pattern.put(new BlockPos(2, 0, 0), new BlockPredicate.OfBlock(scheduler));
            }
            var coilPos = new BlockPos(1, 0, 1);
            if (gated) {
                helper.setBlock(controllerPos.offset(coilPos), Blocks.GOLD_BLOCK.defaultBlockState());
                pattern.put(coilPos, new BlockPredicate.AnyOf(List.of(new BlockPredicate.OfBlock(Blocks.COPPER_BLOCK),
                        new BlockPredicate.OfBlock(Blocks.GOLD_BLOCK))));
            }
            var stageOne = new BlockArray(pattern, Map.of(), gated ? Map.of(coilPos, 'L') : Map.of());
            Machine machine = new Machine() {
                @Override public Identifier registryName() { return machineId; }
                @Override public BlockArray pattern() { return new BlockArray(pattern); }
                @Override public MachineControllerSpec controller() { return MachineControllerSpec.defaultsFor(machineId); }
                @Override public boolean parallelizable() { return true; }
                @Override public long maxParallelism() { return copies; }
                @Override public boolean hasFactory() { return factory; }
                @Override public int factoryThreadLimit() { return 4; }
                @Override public RecipeBehavior behavior() {
                    return RecipeBehavior.builder().beforeStart(context -> {
                                hooks.incrementAndGet();
                                beforeStart.accept(context);
                            })
                            .recipeTick(context -> tickParallelisms.add(context.parallelism()))
                            .beforeFinish(context -> finishParallelisms.add(context.effectiveParallelism())).build();
                }
            };
            controller = helper.getBlockEntity(controllerPos, MachineControllerBlockEntity.class);
            host = helper.getBlockEntity(hostPos, PatternInterfaceBlockEntity.class);
            try {
                var field = MachineControllerBlockEntity.class.getDeclaredField("runtime");
                field.setAccessible(true);
                runtime = (MachineControllerRuntime) field.get(controller);
            } catch (ReflectiveOperationException exception) { throw new AssertionError("Cannot access attached runtime: " + exception); }
            List<MachineOutput> outputs = List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_INGOT, 3), outputChance),
                    new MachineOutput.FluidOutput(new FluidStack(Fluids.LAVA, 100), outputChance));
            var requirements = new ArrayList<MachineRequirement>(List.of(
                    new ItemRequirement(IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 2, ItemStack.EMPTY,
                            1F, List.of(), DataComponentPredicateSet.EMPTY, consumeChance),
                    new FluidRequirement(IOType.INPUT, FluidIngredient.of(Fluids.WATER), 250, FluidStack.EMPTY,
                            1F, List.of(), consumeChance)));
            outputs.forEach(output -> requirements.add(OutputRegistry.toRequirement(output, List.of())));
            if (gated) requirements.addAll(List.of(new StageRequirement(2),
                    new LevelRequirement(MMCR.id("batch_runtime_gate_coil"), MMCR.id("batch_runtime_gate_coil_high"))));
            if (guarded) requirements.add(new StageRequirement(1));
            recipe = MachineRecipe.fromCanonical(machineId.withSuffix("_recipe"), machineId, 2, requirements,
                    List.of(), List.of(), 0, 1, false, true, false, Set.of());
            try {
                helper.assertFalse(MachineRegistry.containsStatic(machineId), "Fixture machine ID starts clean");
                if (gated) {
                    helper.assertTrue(MachineDefinitions.getRegistration(machineId) == null
                                    && !MachineStructureRegistry.effectiveSnapshot().containsKey(machineId),
                            "Gated fixture declaration and structure IDs start clean");
                    var controllerBlock = controller.getBlockState().getBlock();
                    var typeId = MMCR.id("batch_runtime_gate_coil");
                    var definition = MachineDefinitionConverter.toStructureDefinition(MachineStructureBuilder.structure()
                            .fullStructure(stage -> stage.pattern(builder -> builder.layer("CH ").layer("PL ")
                                            .where('C', block(controllerBlock)).controller('C')
                                            .where('H', block(hostBlock)).where('P', block(parallel))
                                            .where('L', any(block(Blocks.COPPER_BLOCK), block(Blocks.GOLD_BLOCK))))
                                    .requirements(requirementsBuilder -> requirementsBuilder.levelSlot('L', typeId)))
                            .expandStructure(stage -> stage.pattern(builder -> builder.layer("CH ").layer("PLD")
                                            .where('C', block(controllerBlock)).controller('C')
                                            .where('H', block(hostBlock)).where('P', block(parallel))
                                            .where('L', any(block(Blocks.COPPER_BLOCK), block(Blocks.GOLD_BLOCK)))
                                            .where('D', block(Blocks.DIAMOND_BLOCK)))
                                    .requirements(requirementsBuilder -> requirementsBuilder.levelSlot('L', typeId)))
                            .build(machineId));
                    boolean phaseOpen = MachineDefinitions.isRegistryPhaseOpen();
                    MachineDefinitions.beginRegistryPhase();
                    try {
                        MachineDefinitions.register(MachineRegistration.builder(machineId).expandableStructure()
                                .allowParallelism(true).maxParallelAmount(copies).factoryThreadLimit(4).build());
                        declarationRegistered = true;
                    } finally { if (!phaseOpen) MachineDefinitions.freezeRegistryPhase(); }
                    var structures = new LinkedHashMap<>(previousStructures);
                    structures.put(machineId, definition);
                    structuresInstalled = true;
                    MachineStructureRegistry.replaceDynamic(structures);
                    machine = MachineRegistry.getMachine(machineId);
                    helper.assertTrue(definition.levelSlots().equals(Map.of(coilPos, typeId))
                                    && MachineRegistry.getCompiledStages(machineId).size() == 2,
                            "Registered canonical structure compiles both stages and the actual L level slot");
                } else {
                    MachineRegistry.register(machine);
                    registered = true;
                }
                var recipes = new LinkedHashMap<>(RecipeRegistry.dynamicSnapshot());
                if (recipes.putIfAbsent(recipe.id(), recipe) != null) throw new AssertionError("Duplicate fixture recipe: " + recipe.id());
                RecipeRegistry.replaceDynamic(recipes);
                controller.setMachine(machine);
                controller.setStructureCheckIntervalForTesting(1);
                var mismatch = StructureMatcher.firstMismatch(stageOne, helper.getLevel(), controller.getBlockPos(), Map.of(), false);
                helper.assertTrue(mismatch.isEmpty(), "Real fixture layout matches the SOUTH-facing base stage: " + mismatch);
                checkStructure();
                controller.serverTick();
                if (!gated) assertBound(); // The staged fixture awaits its lower candidate on the next Level turn.
            } catch (RuntimeException | Error failure) { close(); throw failure; }
        }

        void assertBound() {
            var structure = controller.currentStructureSnapshot();
            helper.assertTrue(structure.formed() && controller.resourceDomain() != null,
                    "The real structure and hardware must be bound before admission; pos="
                            + controller.getBlockPos() + ", block=" + controller.getBlockState()
                            + ", formed=" + structure.formed() + ", stage=" + structure.matchedStage()
                            + ", loaded=" + structure.structureAreaLoaded() + ", mismatch=" + structure.structureMismatchDiagnostic()
                            + ", formationFailure=" + structure.lastFormationFailure()
                            + ", domain=" + controller.resourceDomain() + ", scanCursor=" + controller.structureScanCursorForTesting());
        }

        Request request(long copies, boolean incomplete) {
            var holder = new KeyCounter();
            holder.add(AEItemKey.of(Items.IRON_INGOT), Math.multiplyExact(2L, copies) - (incomplete ? 1L : 0L));
            holder.add(AEFluidKey.of(Fluids.WATER), Math.multiplyExact(250L, copies));
            var state = new PatternRequestState(new KeyCounter[]{holder}, 2);
            return new Request(holder, AE2ResourceFamilies.ITEM.patternRequestView(state), AE2ResourceFamilies.FLUID.patternRequestView(state));
        }

        void assertGateDenied() {
            var request = request(1L, false);
            helper.assertFalse(controller.supportsPatternRecipe(recipe), "Unsatisfied captured eligibility is not published");
            try (var denied = reserve(1L, request)) {
                helper.assertTrue(denied.status() == PatternStartReservation.Status.UNAVAILABLE,
                        "Unsatisfied stage/level rejects exact admission");
            }
            helper.assertTrue(request.holder().get(AEItemKey.of(Items.IRON_INGOT)) == 2L
                            && request.holder().get(AEFluidKey.of(Fluids.WATER)) == 250L
                            && request.items().amount(0) == 2L
                            && request.fluids().amount(0) == 250L && active() == null,
                    "Rejected eligibility leaves CPU holders and native mixed inventory wholly unpaid");
        }

        PatternStartReservation reserve(long copies, Request request) {
            List<MachineCapability> inputs = List.of(AE2ResourceFamilies.ITEM.capabilityView(host, request.items(), INPUT, false),
                    AE2ResourceFamilies.FLUID.capabilityView(host, request.fluids(), INPUT, false));
            return controller.reserveExactPatternStart(host.getBlockPos(), recipe.id(), recipe.runtimeMachineOutputs(), copies, inputs);
        }

        void start(long copies) {
            start(copies, PatternStartReservation.RecipeSelection.CATALOG);
        }

        void start(long copies, PatternStartReservation.RecipeSelection selection) {
            var request = request(copies, false);
            try (var reservation = reserve(copies, request)) {
                helper.assertTrue(reservation.status() == PatternStartReservation.Status.RESERVED && reservation.parallelism() == copies,
                        "Complete mixed request reserves precisely one runtime at the requested long parallelism");
                helper.assertTrue(reservation.recipeSelection() == selection,
                        "Exact admission reports the real catalog or lastRecipe fast-start selection");
                helper.assertTrue(reservation.commit(tx -> helper.assertTrue(request.accept(host, tx), "Accept the paid request")),
                        "Native payment clears caller ownership only after the complete request is accepted");
            }
            var active = active();
            helper.assertTrue(active != null && active.parallelism() == copies && active.requiresPatternRequest()
                            && request.holder().get(AEItemKey.of(Items.IRON_INGOT)) == 0L
                    && request.holder().get(AEFluidKey.of(Fluids.WATER)) == 0L,
                    "One active request-only runtime owns the entire mixed batch, not duplicated family inventories");
        }

        CraftingRuntime active() {
            return factory ? runtime.factoryRuntime().activeRuntimes().stream().findFirst().orElse(null)
                    : runtime.craftingRuntime().active() ? runtime.craftingRuntime() : null;
        }

        MachineRecipe cachedRecipe() {
            if (factory) return runtime.factoryRuntime().cachedPatternRecipe(recipe.id());
            try {
                var field = MachineControllerBlockEntity.class.getDeclaredField("normalRecipeThread");
                field.setAccessible(true);
                return ((MachineRecipeThread) field.get(controller)).cachedPatternRecipe(recipe.id());
            } catch (ReflectiveOperationException exception) { throw new AssertionError("Cannot inspect actual recipe-thread memory: " + exception); }
        }

        long returnedItems() {
            return host.getLogic().getReturnInv().getAvailableStacks().get(AEItemKey.of(Items.GOLD_INGOT));
        }

        long returnedFluids() {
            return host.getLogic().getReturnInv().getAvailableStacks().get(AEFluidKey.of(Fluids.LAVA));
        }

        void assertOutputs(long copies) {
            var returns = host.getLogic().getReturnInv().getAvailableStacks();
            helper.assertTrue(returns.get(AEItemKey.of(Items.GOLD_INGOT)) == Math.multiplyExact(3L, copies)
                            && returns.get(AEFluidKey.of(Fluids.LAVA)) == Math.multiplyExact(100L, copies),
                    "Native mixed return for " + copies + " copies: gold=" + returnedItems() + ", lava=" + returnedFluids()
                            + ", tick callbacks=" + tickParallelisms + ", finish callbacks=" + finishParallelisms);
        }

        void reloadPaid() {
            var registries = helper.getLevel().registryAccess();
            var saved = new CompoundTag();
            if (factory) RecipeGameTestSteps.save(runtime.factoryRuntime(), saved, registries); else RecipeGameTestSteps.save(runtime.craftingRuntime(), saved, registries);
            controller.componentRuntime().setAllowedModifierIds(Set.of(Identifier.parse("changed")));
            controller.componentRuntime().replaceModifiers(Map.of("changed", List.of(
                    MachineModifier.numeric("output", "output", 2D, "multiply", false))));
            if (factory) {
                runtime.factoryRuntime().load(RecipeGameTestSteps.input(saved.copy(), registries), controller);
                runtime.factoryRuntime().rebindCurrentVersions();
            } else {
                // Match a real unload: release the old paid execution before restoring its ledger.
                runtime.craftingRuntime().invalidate();
                runtime.craftingRuntime().load(RecipeGameTestSteps.input(saved.copy(), registries), controller.resourceDomain());
                runtime.craftingRuntime().rebindCurrentVersions();
            }
            helper.assertTrue(active() != null && active().requiresPatternRequest(), "Paid reload retains request-only provenance");
        }

        void checkStructure() {
            controller.requestImmediateStructureCheck();
            StructureGameTestFixture.dispatch(controller);
        }

        @Override public void close() {
            try {
                runtime.craftingRuntime().invalidate();
                runtime.factoryRuntime().clear();
                controller.releaseStructureClaims();
            } finally {
                try {
                    var recipes = new LinkedHashMap<>(RecipeRegistry.dynamicSnapshot());
                    if (recipes.remove(recipe.id(), recipe)) RecipeRegistry.replaceDynamic(recipes);
                }
                finally {
                    try { if (structuresInstalled) MachineStructureRegistry.replaceDynamic(previousStructures); }
                    finally { if (registered || declarationRegistered) removeMachine(); }
                }
            }
        }

        @SuppressWarnings("unchecked")
        private void removeMachine() {
            synchronized (RuntimeContentVersion.lock()) {
                try {
                    if (declarationRegistered) {
                        var declarations = MachineDefinitions.class.getDeclaredField("STATIC_REGISTRATIONS");
                        declarations.setAccessible(true);
                        ((Map<Identifier, MachineRegistration>) declarations.get(null)).remove(machineId);
                    }
                    for (String name : List.of("STATIC_MACHINES", "COMPILED", "EFFECTIVE_MACHINES")) {
                        var field = MachineRegistry.class.getDeclaredField(name);
                        field.setAccessible(true);
                        var current = (Map<Identifier, Object>) field.get(null);
                        if (name.equals("STATIC_MACHINES")) current.remove(machineId);
                        else {
                            var copy = new LinkedHashMap<>(current);
                            copy.remove(machineId);
                            field.set(null, Map.copyOf(copy));
                        }
                    }
                } catch (ReflectiveOperationException exception) { throw new AssertionError("Cannot remove fixture machine: " + exception); }
            }
        }
    }

    /** One shared native inventory for both families, with separate unaccepted caller counters.
     * @author howxu <dev@howxu.cn>
     */
    private record Request(KeyCounter holder, PatternRequestResourceStorage<ItemResource> items,
                           PatternRequestResourceStorage<FluidResource> fluids) {
        boolean accept(PatternInterfaceBlockEntity host, TransactionContext tx) {
            return items.accept(host.itemReturnStorage(), tx) && fluids.accept(host.fluidReturnStorage(), tx);
        }
    }
}
