package cn.howxu.mmcr.internal.assembly;

import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.MachineStructureStage;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.block.StructureInterfaceBlocks;
import cn.howxu.mmcr.internal.preview.MultiblockPreviewBuilder;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.function.Predicate;

/**
 * Shared synchronous executor for multiblock build and demolish operations.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class MultiblockAssemblyService {

    public static final int MAX_BLOCKS_PER_OPERATION = 163_840;

    private static final Comparator<BlockState> MATERIAL_PRIORITY = Comparator
            .comparing((BlockState state) -> StructureInterfaceBlocks.isInterfaceBlock(state.getBlock()))
            .thenComparing(Comparator.comparingInt(MultiblockAssemblyService::levelPriority).reversed());

    private MultiblockAssemblyService() {}

    public record Placement(BlockPos pos, BlockState state, ItemStack requirement, BlockPredicate predicate) {
        public Placement(BlockPos pos, BlockState state, ItemStack requirement) {
            this(pos, state, requirement, new BlockPredicate.OfBlockState(state));
        }

        public boolean matches(BlockState current) {
            return predicate.matches(current);
        }

        public boolean matches(BlockState current, boolean stateSensitive) {
            return predicate.matches(current, stateSensitive);
        }
    }

    public record Removal(BlockPos pos, BlockState state, ItemStack drop) {}

    public record Result(InteractionResult interactionResult, int changedBlocks, ComponentKey message) {}

    private static final String MISSING_BLOCKS = "message.mmcr.terminal.build.missing";
    private static final String MISSING_DETAIL = MISSING_BLOCKS + ".detail";

    public record ComponentKey(String key, Object... args) {
        public String statusKey() {
            return MISSING_DETAIL.equals(key) ? MISSING_BLOCKS : key;
        }
    }

    /** Placements covered by the available materials and the first shortage, if any.
     * @author howxu <dev@howxu.cn> */
    record MaterialCheck(List<Placement> placements, ComponentKey missing) {}

    public static final class BuildTask {
        private final BlockPos controllerKey;
        private final int stage;
        private final List<Placement> placements;
        private final int budget;
        private final boolean reservedMaterial;
        private final StructureItemSource materialSource;
        private final List<Placement> skippedPlacements = new ArrayList<>();
        private int nextIndex;
        private int placedCount;
        private boolean completionReported;

        private BuildTask(BlockPos controllerKey, int stage, List<Placement> placements, int budget,
                          boolean reservedMaterial, StructureItemSource materialSource) {
            this.controllerKey = controllerKey.immutable();
            this.stage = stage;
            this.placements = placements.stream()
                    .map(placement -> new Placement(placement.pos(), placement.state(), placement.requirement().copy(), placement.predicate()))
                    .toList();
            this.budget = budget;
            this.reservedMaterial = reservedMaterial;
            this.materialSource = materialSource;
        }

        public static BuildTask create(BlockPos controllerKey, int stage, List<Placement> placements, int budget,
                                       boolean reservedMaterial) {
            return create(controllerKey, stage, placements, budget, reservedMaterial, null);
        }

        public static BuildTask create(BlockPos controllerKey, int stage, List<Placement> placements, int budget,
                                       boolean reservedMaterial, StructureItemSource materialSource) {
            if (budget < 1) throw new IllegalArgumentException("budget must be positive");
            return new BuildTask(controllerKey, stage, placements, budget, reservedMaterial, materialSource);
        }

        public static BuildTask create(BlockPos controllerKey, List<Placement> placements, int budget,
                                       boolean reservedMaterial) {
            return create(controllerKey, 1, placements, budget, reservedMaterial);
        }

        public static BuildTask create(BlockPos controllerKey, List<Placement> placements, int budget) {
            return create(controllerKey, 1, placements, budget, true);
        }

        public BlockPos controllerKey() {
            return controllerKey;
        }

        public int stage() {
            return stage;
        }

        public int advance(Predicate<Placement> placementAction) {
            int end = Math.min(nextIndex + budget, placements.size());
            int advanced = end - nextIndex;
            while (nextIndex < end) {
                Placement placement = placements.get(nextIndex++);
                boolean placed = reservedMaterial && isFluidSource(placement.state())
                        ? materialSource != null && materialSource.placeFluidSource(placement.state().getFluidState().getType(),
                                () -> placementAction.test(placement))
                        : placementAction.test(placement);
                if (placed) placedCount++;
                else skippedPlacements.add(placement);
            }
            return advanced;
        }

        public boolean isComplete() {
            return nextIndex >= placements.size();
        }

        public List<Placement> unconsumedPlacements() {
            return placements.subList(nextIndex, placements.size());
        }

        public List<ItemStack> unconsumedRequirements() {
            return unconsumedPlacements().stream().map(Placement::requirement)
                    .filter(stack -> !stack.isEmpty()).map(ItemStack::copy).toList();
        }

        public List<ItemStack> refundRequirements() {
            if (!reservedMaterial) return List.of();
            return Stream.concat(skippedPlacements.stream(), unconsumedPlacements().stream())
                    .map(Placement::requirement)
                    .filter(stack -> !stack.isEmpty()).map(ItemStack::copy)
                    .toList();
        }

        public int placedCount() {
            return placedCount;
        }

        public Optional<Component> takeCompletionReport() {
            if (!isComplete() || completionReported) return Optional.empty();
            completionReported = true;
            return Optional.of(Component.translatable("message.mmcr.terminal.build.completed", placedCount));
        }
    }

    public static final class BuildTaskRegistry {
        private final Map<BlockPos, BuildTask> tasks = new HashMap<>();

        public boolean submit(BuildTask task) {
            return tasks.putIfAbsent(task.controllerKey(), task) == null;
        }

        public int advance(BlockPos controllerKey, Predicate<Placement> placementAction) {
            BuildTask task = tasks.get(controllerKey);
            return task == null ? 0 : task.advance(placementAction);
        }

        public int placedCount(BlockPos controllerKey) {
            BuildTask task = tasks.get(controllerKey);
            return task == null ? 0 : task.placedCount();
        }

        public BuildTask cancel(BlockPos controllerKey) {
            return tasks.remove(controllerKey);
        }

        public boolean hasActiveTask(BlockPos controllerKey) {
            return tasks.containsKey(controllerKey);
        }
    }

    public static List<Placement> createTemplatePlacements(BlockPos controllerPos, BlockArray rotatedPattern) {
        return createTemplatePlacements(controllerPos, rotatedPattern.pattern().entrySet(), false);
    }

    public static List<Placement> createTemplatePlacements(BlockPos controllerPos, BlockArray rotatedPattern,
                                                           Map<BlockPos, BlockPredicate> levelOverrides) {
        return createTemplatePlacements(controllerPos, rotatedPattern.entriesWithOverrides(levelOverrides), false);
    }

    private static List<Placement> createTemplatePlacements(BlockPos controllerPos,
            Iterable<Map.Entry<BlockPos, BlockPredicate>> entries, boolean includeFlowingFluids) {
        List<Placement> placements = new ArrayList<>();
        for (var entry : entries) {
            if (entry.getKey().equals(BlockPos.ZERO)) continue;
            BlockPredicate predicate = entry.getValue();
            preferredState(predicate).ifPresent(state -> addPlacement(placements, controllerPos.offset(entry.getKey()),
                    state, predicate, includeFlowingFluids));
        }
        return placements;
    }

    public static <T> List<T> limitOperation(List<T> entries) {
        int maxBlocks = ServerConfig.assemblyMaxBlocksPerOperation();
        return entries.size() > maxBlocks
                ? entries.subList(0, maxBlocks)
                : entries;
    }

    public static List<ItemStack> aggregateRequirements(List<Placement> placements) {
        List<ItemStack> requirements = new ArrayList<>();
        for (Placement placement : placements) {
            merge(requirements, placement.requirement());
        }
        return requirements;
    }

    public static Result build(ServerPlayer player, MachineControllerBlockEntity controller, boolean creative) {
        int stage = controller.structureSnapshot().formed() ? controller.structureSnapshot().matchedStage() : 1;
        return build(player, controller, stage, new PlayerInventoryStructureItemSource(player), creative);
    }

    public static Result build(ServerPlayer player, MachineControllerBlockEntity controller, int stage,
                               StructureItemSource source, boolean freeBuild) {
        return build(player, controller, stage, source, freeBuild, Map.of());
    }

    public static Result build(ServerPlayer player, MachineControllerBlockEntity controller, int stage,
                               StructureItemSource source, boolean freeBuild,
                               Map<ResourceLocation, ResourceLocation> selectedLevels) {
        var machine = controller.boundMachine();
        if (machine.isEmpty()) {
            return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.no_machine"));
        }
        BlockArray pattern = controller.assemblyPattern(machine.get(), stage);
        List<Placement> placements = applySelectedLevels(machine.get(), stage, pattern, controller.getBlockPos(),
                createTemplatePlacements(controller.getBlockPos(), pattern), selectedLevels).stream()
                .filter(placement -> isBuildableState(placement.state()))
                .filter(placement -> canReplace(player.level().getBlockState(placement.pos())))
                .toList();
        placements = limitOperation(placements);
        if (placements.isEmpty()) {
            int matchedStage = controller.structureSnapshot().formed() ? controller.structureSnapshot().matchedStage() : 0;
            List<Integer> availableStages = controller.availableStructureStages();
            if (availableStages.size() > 1 && matchedStage == stage) {
                return new Result(InteractionResult.SUCCESS, 0,
                        new ComponentKey("message.mmcr.terminal.build.none.staged", stage));
            }
            return new Result(InteractionResult.SUCCESS, 0, new ComponentKey("message.mmcr.terminal.build.none"));
        }
        if (controller.hasActiveBuildTask()) {
            return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.build.busy"));
        }
        if (!freeBuild) {
            MaterialCheck check = checkMaterials(placements, source);
            if (check.missing() != null && (check.placements().isEmpty() || !ServerConfig.ASSEMBLY_ALLOW_PARTIAL_BUILD.get())) {
                return new Result(InteractionResult.FAIL, 0, check.missing());
            }
            if (!source.extractAll(aggregateRequirements(check.placements()))) {
                ComponentKey missing = checkMaterials(check.placements(), source).missing();
                return new Result(InteractionResult.FAIL, 0, missing != null ? missing : new ComponentKey(MISSING_BLOCKS));
            }
            placements = check.placements();
        }
        BuildTask task = BuildTask.create(controller.getBlockPos(), stage, placements,
                controller.buildBlocksPerTick(), !freeBuild, source);
        if (!controller.startBuildTask(task, player)) {
            return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.build.busy"));
        }
        return new Result(InteractionResult.SUCCESS, placements.size(),
                new ComponentKey("message.mmcr.terminal.build.accepted", placements.size()));
    }

    public static Result replaceLevel(ServerPlayer player, MachineControllerBlockEntity controller, int stage,
            ResourceLocation typeId, ResourceLocation levelId, StructureItemStorage storage, boolean freeInventoryBuild) {
        Machine machine = controller.boundMachine().orElse(null);
        if (machine == null) return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.no_machine"));
        if (controller.hasActiveBuildTask()) {
            return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.build.busy"));
        }
        MachineStructureStage selected = machine.structureStages().stream().filter(s -> s.number() == stage)
                .findFirst().orElse(null);
        MachineLevel target = MachineLevelRegistry.getLevel(levelId);
        if (selected == null || target == null || !target.typeId().equals(typeId) || !selected.levelSlots().containsValue(typeId)) {
            return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.invalid_level"));
        }
        BlockState replacement = target.statePredicate().preferredState().orElseThrow();
        ItemStack material = requirementFor(replacement);
        if (material.isEmpty() || StructureInterfaceBlocks.isInterfaceBlock(replacement.getBlock())) {
            return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.replace.unsafe"));
        }
        var world = player.level();
        List<Removal> changes = new ArrayList<>();
        int limit = Math.min(ServerConfig.assemblyMaxBlocksPerOperation(), ServerConfig.TERMINAL_MAX_DEMOLISH_BLOCKS.get());
        for (BlockPos pos : controller.assemblyLevelSlots(machine, selected, typeId)) {
            if (!world.hasChunkAt(pos)) {
                return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.replace.unsafe"));
            }
            BlockState current = world.getBlockState(pos);
            if (current.isAir() || current == replacement || StructureInterfaceBlocks.isInterfaceBlock(current.getBlock())
                    || MachineLevelRegistry.findLevel(typeId, current).isEmpty()) continue;
            ItemStack oldItem = requirementFor(current);
            if (oldItem.isEmpty() || current.hasBlockEntity()) {
                return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.replace.unsafe"));
            }
            if (changes.size() == limit) {
                return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.replace.limit"));
            }
            changes.add(new Removal(pos, current, oldItem));
        }
        if (changes.isEmpty()) return new Result(InteractionResult.SUCCESS, 0, new ComponentKey("message.mmcr.terminal.replace.none"));
        if (!freeInventoryBuild && !storage.source().extractAll(List.of(material.copyWithCount(changes.size())))) {
            return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.replace.missing"));
        }

        List<ItemStack> returns = new ArrayList<>();
        int changed = 0;
        for (Removal change : changes) {
            if (world.getBlockState(change.pos()) != change.state() || !world.setBlock(change.pos(), replacement, 3)) break;
            changed++;
            if (!freeInventoryBuild) merge(returns, change.drop());
        }
        if (!freeInventoryBuild) {
            if (changed < changes.size()) merge(returns, material.copyWithCount(changes.size() - changed));
            for (ItemStack batch : returns) {
                while (!batch.isEmpty()) {
                    ItemStack stack = batch.split(batch.getMaxStackSize());
                    if (!storage.sink().accept(stack)) player.getInventory().placeItemBackInInventory(stack);
                }
            }
        }
        if (changed != changes.size()) {
            return new Result(InteractionResult.FAIL, changed, new ComponentKey("message.mmcr.terminal.replace.stopped", changed));
        }
        return new Result(InteractionResult.SUCCESS, changed, new ComponentKey("message.mmcr.terminal.replace.success", changed));
    }

    private static List<Placement> applySelectedLevels(Machine machine, int stage, BlockArray pattern,
            BlockPos controllerPos, List<Placement> placements, Map<ResourceLocation, ResourceLocation> selectedLevels) {
        Map<Character, ResourceLocation> levelTypes = machine.structureStages().stream()
                .filter(structureStage -> structureStage.number() == stage)
                .findFirst().map(structureStage -> structureStage.requirements().levelSlots()).orElse(Map.of());
        if (levelTypes.isEmpty() || selectedLevels.isEmpty()) return placements;
        return placements.stream().map(placement -> {
            Character symbol = pattern.symbolsByPosition().get(placement.pos().subtract(controllerPos));
            ResourceLocation levelId = symbol == null ? null : selectedLevels.get(levelTypes.get(symbol));
            MachineLevel level = levelId == null ? null : MachineLevelRegistry.getLevel(levelId);
            BlockState state = level == null ? null : level.statePredicate().preferredState().orElse(null);
            return state == null ? placement
                    : new Placement(placement.pos(), state, requirementFor(state), level.statePredicate());
        }).toList();
    }

    public static Result demolish(ServerPlayer player, MachineControllerBlockEntity controller,
                                  int maxBlocks, StructureItemSink sink) {
        int stage = controller.structureSnapshot().formed() ? controller.structureSnapshot().matchedStage() : 1;
        return demolish(player, controller, stage, maxBlocks, sink);
    }

    public static Result demolish(ServerPlayer player, MachineControllerBlockEntity controller, int stage,
                                  int maxBlocks, StructureItemSink sink) {
        return demolish(player, controller, stage, maxBlocks, sink, false);
    }

    public static Result demolish(ServerPlayer player, MachineControllerBlockEntity controller, int stage,
                                  int maxBlocks, StructureItemSink sink, boolean freeRemoval) {
        var machine = controller.boundMachine();
        if (machine.isEmpty()) {
            return new Result(InteractionResult.FAIL, 0, new ComponentKey("message.mmcr.terminal.no_machine"));
        }
        BlockArray pattern = controller.assemblyPattern(machine.get(), stage);
        boolean stateSensitive = controller.assemblyStateSensitive(machine.get());
        List<Placement> template = createTemplatePlacements(controller.getBlockPos(), pattern.pattern().entrySet(), true);
        maxBlocks = Math.min(maxBlocks, ServerConfig.assemblyMaxBlocksPerOperation());
        List<Removal> removals = new ArrayList<>();
        for (Placement placement : template) {
            if (removals.size() >= maxBlocks) break;
            BlockState current = player.level().getBlockState(placement.pos());
            if (current.isAir()) continue;
            if (current.getBlock() instanceof LiquidBlock) {
                if (!freeRemoval && (!isFluidSource(current) || !sink.supportsFluidSources())) continue;
                if (!placement.matches(current, false)) continue;
            } else if (!placement.matches(current, stateSensitive)) continue;
            removals.add(new Removal(placement.pos(), current, current.getBlock().asItem().getDefaultInstance()));
        }
        int removed = removeAcceptedDrops(removals, sink, removal -> {
            // removeBlock preserves the old fluid state, so liquids must explicitly become air.
            return removal.state().getBlock() instanceof LiquidBlock
                    ? player.level().setBlock(removal.pos(), Blocks.AIR.defaultBlockState(), 3)
                    : player.level().removeBlock(removal.pos(), false);
        }, freeRemoval);
        if (removed == 0) {
            return new Result(InteractionResult.SUCCESS, 0, new ComponentKey("message.mmcr.terminal.demolish.none"));
        }
        if (removed >= maxBlocks) {
            return new Result(InteractionResult.SUCCESS, removed, new ComponentKey("message.mmcr.terminal.demolish.limit", removed, maxBlocks));
        }
        return new Result(InteractionResult.SUCCESS, removed, new ComponentKey("message.mmcr.terminal.demolish.success", removed));
    }

    static int removeAcceptedDrops(List<Removal> removals, StructureItemSink sink, Predicate<Removal> remove) {
        return removeAcceptedDrops(removals, sink, remove, false);
    }

    private static int removeAcceptedDrops(List<Removal> removals, StructureItemSink sink, Predicate<Removal> remove,
                                           boolean freeRemoval) {
        int removed = 0;
        for (Removal removal : removals) {
            if (!freeRemoval && removal.state().getBlock() instanceof LiquidBlock) {
                if (!isFluidSource(removal.state()) || !sink.supportsFluidSources()) continue;
                if (!sink.recoverFluidSource(removal.state().getFluidState().getType(), () -> remove.test(removal))) break;
            } else {
                if (!freeRemoval && !removal.drop().isEmpty() && !sink.accept(removal.drop().copy())) break;
                if (!remove.test(removal)) break;
            }
            removed++;
        }
        return removed;
    }

    public static List<Placement> extractAvailablePlacements(List<Placement> placements, StructureItemSource source) {
        MaterialCheck check = checkMaterials(placements, source);
        return check.missing() == null ? check.placements() : List.of();
    }

    static MaterialCheck checkMaterials(List<Placement> placements, StructureItemSource source) {
        List<ItemStack> available = source.copyStacks();
        Map<Fluid, Long> availableFluids = new HashMap<>(source.copyFluidSources());
        List<Placement> selected = new ArrayList<>();
        BlockState firstMissing = null;
        int missingCount = 0;
        boolean unsupported = false;
        placementLoop: for (Placement placement : placements) {
            List<BlockState> candidates = candidateStates(placement.predicate());
            candidates.sort(MATERIAL_PRIORITY);
            BlockState preferred = null;
            int count = Math.max(1, placement.requirement().getCount());
            for (BlockState state : candidates) {
                if (!isBuildableState(state)) continue;
                if (preferred == null) preferred = state;
                boolean fluid = isFluidSource(state);
                ItemStack requirement = fluid ? ItemStack.EMPTY : requirementFor(state).copyWithCount(count);
                if (fluid ? reserveFluidSource(availableFluids, state.getFluidState().getType()) : reserve(available, requirement)) {
                    selected.add(new Placement(placement.pos(), state, requirement, placement.predicate()));
                    continue placementLoop;
                }
            }
            if (preferred == null) {
                unsupported = true;
                continue;
            }
            if (firstMissing == null) firstMissing = preferred;
            if (preferred.is(firstMissing.getBlock())) missingCount += isFluidSource(preferred) ? 1 : count;
        }
        if (unsupported) return new MaterialCheck(selected, new ComponentKey(MISSING_BLOCKS));
        if (firstMissing == null) return new MaterialCheck(selected, null);
        if (!isFluidSource(firstMissing)) {
            ItemStack requirement = requirementFor(firstMissing);
            for (ItemStack stack : available) {
                if (ItemStack.isSameItemSameComponents(stack, requirement)) missingCount -= stack.getCount();
            }
        }
        return new MaterialCheck(selected, new ComponentKey(MISSING_DETAIL, firstMissing.getBlock().getName(), missingCount));
    }

    public static boolean canReplace(BlockState state) {
        return state.isAir() || state.getBlock() instanceof LiquidBlock && !state.getFluidState().isSource();
    }

    public static boolean isFluidSource(BlockState state) {
        return state.getBlock() instanceof LiquidBlock && state.getFluidState().isSource();
    }

    private static boolean isBuildableState(BlockState state) {
        return state.getBlock() instanceof LiquidBlock ? isFluidSource(state) : !requirementFor(state).isEmpty();
    }

    private static boolean reserveFluidSource(Map<Fluid, Long> available, Fluid fluid) {
        long sources = available.getOrDefault(fluid, 0L);
        if (sources < 1L) return false;
        available.put(fluid, sources - 1L);
        return true;
    }

    private static ItemStack requirementFor(BlockState state) {
        try {
            return state.getBlock().asItem().getDefaultInstance();
        } catch (NullPointerException ignored) {
            return new ItemStack(Holder.direct(state.getBlock().asItem()));
        }
    }

    private static boolean reserve(List<ItemStack> stacks, ItemStack requirement) {
        int remaining = requirement.getCount();
        for (ItemStack stack : stacks) {
            if (!ItemStack.isSameItemSameComponents(stack, requirement)) continue;
            remaining -= stack.getCount();
            if (remaining <= 0) break;
        }
        if (remaining > 0) return false;
        remaining = requirement.getCount();
        for (ItemStack stack : stacks) {
            if (!ItemStack.isSameItemSameComponents(stack, requirement)) continue;
            int reserved = Math.min(remaining, stack.getCount());
            stack.shrink(reserved);
            remaining -= reserved;
            if (remaining <= 0) return true;
        }
        return false;
    }

    private static Optional<BlockState> preferredState(BlockPredicate predicate) {
        return predicate.preferredState().or(() -> MultiblockPreviewBuilder.previewState(predicate));
    }

    private static List<BlockState> candidateStates(BlockPredicate predicate) {
        List<BlockState> states = new ArrayList<>();
        collectCandidateStates(predicate, states);
        return states;
    }

    private static void collectCandidateStates(BlockPredicate predicate, List<BlockState> states) {
        switch (predicate) {
            case BlockPredicate.OfBlockState ofState -> states.add(ofState.state());
            case BlockPredicate.OfBlock ofBlock -> states.add(ofBlock.block().defaultBlockState());
            case BlockPredicate.DeferredBlock deferredBlock -> states.add(deferredBlock.supplier().get().defaultBlockState());
            case BlockPredicate.OfTag ofTag -> BlockPredicate.blocksInTag(ofTag.tag()).stream()
                    .map(Block::defaultBlockState)
                    .forEach(states::add);
            case BlockPredicate.AnyOf anyOf -> anyOf.children().forEach(child -> collectCandidateStates(child, states));
            default -> {}
        }
    }

    private static int levelPriority(BlockState state) {
        return MachineLevelRegistry.findLevel(state).map(level -> level.priority()).orElse(Integer.MIN_VALUE);
    }

    private static void addPlacement(List<Placement> placements, BlockPos pos, BlockState state, BlockPredicate predicate,
                                     boolean includeFlowingFluids) {
        if (!(includeFlowingFluids && state.getBlock() instanceof LiquidBlock) && !isBuildableState(state)) return;
        ItemStack requirement = state.getBlock() instanceof LiquidBlock ? ItemStack.EMPTY : requirementFor(state);
        placements.add(new Placement(pos, state, requirement, predicate));
    }

    private static void merge(List<ItemStack> requirements, ItemStack stack) {
        if (stack.isEmpty()) return;
        for (ItemStack existing : requirements) {
            if (ItemStack.isSameItemSameComponents(existing, stack)) {
                existing.grow(stack.getCount());
                return;
            }
        }
        requirements.add(stack.copy());
    }
}
