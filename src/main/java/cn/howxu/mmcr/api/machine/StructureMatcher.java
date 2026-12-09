package cn.howxu.mmcr.api.machine;

import cn.howxu.mmcr.api.recipe.modifier.SingleBlockModifierReplacement;
import cn.howxu.mmcr.api.machine.level.LevelMismatch;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.AbstractList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.RandomAccess;

public final class StructureMatcher {

    private StructureMatcher() {}

    public static ScanState beginScan(BlockArray pattern,
                                      Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                      boolean stateSensitive, ScanOptions options) {
        return beginScan(pattern, replacements, stateSensitive, options, null);
    }

    public static ScanState beginScan(BlockArray pattern,
                                      Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                      boolean stateSensitive, ScanOptions options, @Nullable Mismatch previousMismatch) {
        return beginScan(0L, Direction.SOUTH, Direction.SOUTH, 0, pattern, pattern, replacements,
                stateSensitive, options, previousMismatch);
    }

    public static ScanState beginScan(long structureVersion, Direction frontFacing, Direction rollFacing,
                                      int stageNumber, Object patternIdentity, BlockArray pattern,
                                      Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                      boolean stateSensitive, ScanOptions options, @Nullable Mismatch previousMismatch) {
        return beginScan(structureVersion, frontFacing, rollFacing, stageNumber, patternIdentity, pattern,
                replacements, stateSensitive, options, previousMismatch, null, Long.MIN_VALUE);
    }

    public static ScanState beginScan(long structureVersion, Direction frontFacing, Direction rollFacing,
                                      int stageNumber, Object patternIdentity, BlockArray pattern,
                                      Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                      boolean stateSensitive, ScanOptions options, @Nullable Mismatch previousMismatch,
                                      @Nullable CompiledMachinePattern.ScanPlan scanPlan, long chunkStateEpoch) {
        int batchSize = Math.ceilDiv(pattern.pattern().size(), options.batchCount());
        CompiledMachinePattern.ScanPlan effectivePlan = scanPlan == null
                ? CompiledMachinePattern.ScanPlan.forPattern(pattern, Math.min(options.sentinelCount(), batchSize)) : scanPlan;
        return new ScanState(structureVersion, frontFacing, rollFacing, stageNumber, patternIdentity,
                effectivePlan, replacements == null ? Map.of() : replacements, stateSensitive, options, previousMismatch,
                chunkStateEpoch);
    }

    public static Optional<Mismatch> firstSentinelMismatch(long structureVersion, Direction frontFacing,
                                                            Direction rollFacing, int stageNumber,
                                                            Object patternIdentity, CompiledMachinePattern.ScanPlan plan,
                                                            Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                                            boolean stateSensitive, Level level, BlockPos ctrlPos) {
        Map<BlockPos, List<SingleBlockModifierReplacement>> effectiveReplacements = replacements == null
                ? Map.of() : replacements;
        for (int index = 0; index < plan.sentinelCount(); index++) {
            int entryIndex = plan.sentinelAt(index);
            BlockPos relativePos = plan.entryPositions().get(entryIndex);
            BlockPredicate expected = plan.entryPredicates().get(entryIndex);
            BlockPos worldPos = ctrlPos.offset(relativePos);
            BlockState actualState = level.getBlockState(worldPos);
            if (actualState == null || !matchesEntry(expected, actualState, effectiveReplacements.getOrDefault(relativePos, List.of()), stateSensitive)) {
                return Optional.of(new Mismatch(relativePos, worldPos, expected, actualState,
                        structureVersion, frontFacing, rollFacing, stageNumber, patternIdentity));
            }
        }
        return Optional.empty();
    }

    public enum ScanStatus { IN_PROGRESS, VALID, MISMATCH, INVALIDATED }

    public enum InvalidationReason { VERSION, ORIENTATION, ROLL, STAGE, PATTERN, UNLOADED, REMOVED, TIMEOUT, INVALID_SAMPLE }

    public record ScanOptions(int batchCount, boolean sentinelEnabled, int sentinelCount) {
        public ScanOptions {
            if (batchCount < 1) throw new IllegalArgumentException("batchCount must be positive");
            if (sentinelCount < 0) throw new IllegalArgumentException("sentinelCount must not be negative");
        }

        public static ScanOptions of(int batchCount, boolean sentinelEnabled, int sentinelCount) {
            return new ScanOptions(batchCount, sentinelEnabled, sentinelCount);
        }
    }

    public record ScanResult(ScanStatus status, int checkedEntries, @Nullable Mismatch mismatchValue,
                             @Nullable InvalidationReason invalidation) {
        public boolean inProgress() { return status == ScanStatus.IN_PROGRESS; }
        public Optional<Mismatch> mismatch() { return Optional.ofNullable(mismatchValue); }
    }

    /** Immutable identity captured with one server-thread structure batch. */
    public record ScanIdentity(long structureVersion, Direction frontFacing, Direction rollFacing, int stageNumber,
                               Object patternIdentity, long chunkStateEpoch, int cursor) {
    }

    /** One immutable block-state observation that can be matched without a level. */
    public record ScanEntry(Mismatch mismatch, BlockPredicate matchingExpected,
                            List<BlockPredicate> replacementPredicates) {
        public ScanEntry {
            replacementPredicates = List.copyOf(replacementPredicates);
        }

        private boolean matches(boolean stateSensitive) {
            if (matchingExpected.matches(mismatch.actualState(), stateSensitive)) return true;
            for (BlockPredicate replacement : replacementPredicates) {
                if (replacement.matches(mismatch.actualState(), stateSensitive)) return true;
            }
            return mismatch.expected() instanceof BlockPredicate.Air && mismatch.actualState().isAir();
        }
    }

    /** Owns compact batch observations; public entries and diagnostics are materialized on demand.
     * @author howxu <dev@howxu.cn> */
    private static final class CapturedEntries extends AbstractList<ScanEntry> implements RandomAccess {
        private final ScanIdentity identity;
        private final CompiledMachinePattern.ScanPlan scanPlan;
        private final @Nullable Mismatch previousMismatch;
        private final int[] entryIndexes;
        private final BlockPos controllerPos;
        private final BlockState[] actualStates;
        private final BlockPredicate[] matchingExpected;
        private @Nullable List<BlockPredicate>[] replacementPredicates;
        private int size;
        private @Nullable ScanEntry[] entries;
        private @Nullable List<ScanEntry> view;

        private CapturedEntries(ScanIdentity identity, CompiledMachinePattern.ScanPlan scanPlan,
                                @Nullable Mismatch previousMismatch, BlockPos controllerPos, int capacity) {
            this.identity = identity;
            this.scanPlan = scanPlan;
            this.previousMismatch = previousMismatch;
            entryIndexes = new int[capacity];
            this.controllerPos = controllerPos.immutable();
            actualStates = new BlockState[capacity];
            matchingExpected = new BlockPredicate[capacity];
        }

        @SuppressWarnings("unchecked")
        private void add(int entryIndex, BlockState actualState, BlockPredicate expected,
                         List<BlockPredicate> replacements) {
            int index = size++;
            entryIndexes[index] = entryIndex;
            actualStates[index] = actualState;
            matchingExpected[index] = expected;
            if (!replacements.isEmpty()) {
                if (replacementPredicates == null) {
                    replacementPredicates = (List<BlockPredicate>[]) new List<?>[entryIndexes.length];
                }
                replacementPredicates[index] = replacements;
            }
        }

        private BlockPos relativePosAt(int index) {
            int entryIndex = entryIndexes[index];
            return entryIndex < 0 ? previousMismatch.relativePos() : scanPlan.entryPositions().get(entryIndex);
        }

        private BlockPredicate expectedAt(int index) {
            int entryIndex = entryIndexes[index];
            return entryIndex < 0 ? previousMismatch.expected() : scanPlan.entryPredicates().get(entryIndex);
        }

        private List<BlockPredicate> replacementsAt(int index) {
            List<BlockPredicate> replacements = replacementPredicates == null ? null : replacementPredicates[index];
            return replacements == null ? List.of() : replacements;
        }

        @Override public synchronized ScanEntry get(int index) {
            Objects.checkIndex(index, size);
            if (entries == null) entries = new ScanEntry[size];
            ScanEntry entry = entries[index];
            if (entry == null) {
                BlockPos pos = relativePosAt(index);
                Mismatch mismatch = new Mismatch(pos, controllerPos.offset(pos), expectedAt(index),
                        actualStates[index], identity.structureVersion(), identity.frontFacing(), identity.rollFacing(),
                        identity.stageNumber(), identity.patternIdentity());
                entries[index] = entry = new ScanEntry(mismatch, matchingExpected[index], replacementsAt(index));
            }
            return entry;
        }

        @Override public int size() { return size; }

        private synchronized List<ScanEntry> view() {
            if (view == null) view = Collections.unmodifiableList(this);
            return view;
        }

        private ScanResult match(ScanStatus completionStatus, boolean stateSensitive) {
            for (int index = 0; index < size; index++) {
                if (actualStates[index] == null) return new ScanResult(ScanStatus.INVALIDATED, index + 1, null,
                        InvalidationReason.INVALID_SAMPLE);
                if (!matches(index, stateSensitive)) {
                    return new ScanResult(ScanStatus.MISMATCH, index + 1, get(index).mismatch(), null);
                }
            }
            return new ScanResult(completionStatus, size, null, null);
        }

        private boolean matches(int index, boolean stateSensitive) {
            BlockState actualState = actualStates[index];
            if (matchingExpected[index].matches(actualState, stateSensitive)) return true;
            for (BlockPredicate replacement : replacementsAt(index)) {
                if (replacement.matches(actualState, stateSensitive)) return true;
            }
            return expectedAt(index) instanceof BlockPredicate.Air && actualState.isAir();
        }
    }

    /** Immutable server-thread capture of one bounded scan batch. */
    public record ScanBatch(ScanIdentity identity, List<ScanEntry> entries, int nextSentinelCursor,
                            boolean sentinelsChecked, int nextCursor, ScanStatus completionStatus,
                            @Nullable InvalidationReason invalidation, boolean stateSensitive) {
        public ScanBatch {
            if (!(entries instanceof CapturedEntries)) entries = List.copyOf(entries);
        }

        public List<ScanEntry> entries() {
            return entries instanceof CapturedEntries captured ? captured.view() : entries;
        }

        public ScanResult match() {
            if (invalidation != null) {
                return new ScanResult(ScanStatus.INVALIDATED, 0, null, invalidation);
            }
            if (entries instanceof CapturedEntries captured) return captured.match(completionStatus, stateSensitive);
            int checked = 0;
            for (ScanEntry entry : entries) {
                checked++;
                if (!entry.matches(stateSensitive)) {
                    return new ScanResult(ScanStatus.MISMATCH, checked, entry.mismatch(), null);
                }
            }
            return new ScanResult(completionStatus, checked, null, null);
        }
    }

    public static final class ScanState {
        private final long structureVersion;
        private final Direction frontFacing;
        private final Direction rollFacing;
        private final int stageNumber;
        private final Object patternIdentity;
        private final CompiledMachinePattern.ScanPlan scanPlan;
        private final Map<BlockPos, List<SingleBlockModifierReplacement>> replacements;
        private final boolean stateSensitive;
        private final ScanOptions options;
        private final int activeSentinelCount;
        private final CapturePredicates capturePredicates = new CapturePredicates();
        private final PositionCursor<BlockPredicate> lookup;
        private final BlockPos.MutableBlockPos worldPosition = new BlockPos.MutableBlockPos();
        private int sentinelCursor;
        private boolean sentinelsChecked;
        private int scanIndex;
        private @Nullable ScanResult result;
        private @Nullable Mismatch previousMismatch;
        private @Nullable InvalidationReason invalidated;
        private @Nullable ScanBatch pendingBatch;
        private @Nullable Object2LongOpenHashMap<Block> blockCounts;

        /** Formation publishes the actual blocks it sampled. Safety-only scans need no histogram. */
        public void collectBlockCounts() { blockCounts = new Object2LongOpenHashMap<>(); }

        public Map<Block, Long> blockCounts() { return blockCounts == null ? Map.of() : Map.copyOf(blockCounts); }

        private ScanState(long structureVersion, Direction frontFacing, Direction rollFacing, int stageNumber,
                          Object patternIdentity, CompiledMachinePattern.ScanPlan scanPlan,
                          Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                          boolean stateSensitive, ScanOptions options, @Nullable Mismatch previousMismatch,
                          long chunkStateEpoch) {
            this.structureVersion = structureVersion;
            this.frontFacing = frontFacing;
            this.rollFacing = rollFacing;
            this.stageNumber = stageNumber;
            this.patternIdentity = patternIdentity;
            this.scanPlan = scanPlan;
            this.lookup = scanPlan.cursor();
            this.replacements = Map.copyOf(replacements);
            this.stateSensitive = stateSensitive;
            this.options = options;
            this.activeSentinelCount = Math.min(scanPlan.sentinelCount(), batchSize());
            this.previousMismatch = previousMismatch != null && previousMismatch.matchesIdentity(
                    structureVersion, frontFacing, rollFacing, stageNumber, patternIdentity)
                    ? previousMismatch : null;
            this.chunkStateEpoch = chunkStateEpoch;
        }

        private final long chunkStateEpoch;

        public int batchSize() {
            return Math.ceilDiv(scanPlan.entryCount(), options.batchCount());
        }

        public int cursor() { return scanIndex; }
        public long structureVersion() { return structureVersion; }
        public Direction frontFacing() { return frontFacing; }
        public Direction rollFacing() { return rollFacing; }
        public int stageNumber() { return stageNumber; }
        public Object patternIdentity() { return patternIdentity; }
        public List<Map.Entry<BlockPos, BlockPredicate>> entries() { return scanPlan.entries(); }
        public int entryCount() { return scanPlan.entryCount(); }
        public long chunkStateEpoch() { return chunkStateEpoch; }
        public @Nullable Mismatch previousMismatch() { return previousMismatch; }
        public @Nullable InvalidationReason invalidated() { return invalidated; }

        public void invalidate(InvalidationReason reason) {
            if (invalidated == null) invalidated = reason;
            pendingBatch = null;
        }

        public ScanResult step(Level level, BlockPos ctrlPos) {
            ScanBatch batch = capture(level, ctrlPos);
            ScanResult scanResult = batch.match();
            apply(batch.identity(), scanResult);
            return scanResult;
        }

        /** Captures the next bounded batch on the server thread without evaluating predicates. */
        public ScanBatch capture(Level level, BlockPos ctrlPos) {
            if (pendingBatch != null) throw new IllegalStateException("Structure scan batch is already pending");
            ScanIdentity identity = new ScanIdentity(structureVersion, frontFacing, rollFacing, stageNumber,
                    patternIdentity, chunkStateEpoch, scanIndex);
            if (invalidated != null) {
                return pendingBatch = new ScanBatch(identity, List.of(), sentinelCursor, sentinelsChecked, scanIndex,
                        ScanStatus.INVALIDATED, invalidated, stateSensitive);
            }
            int budget = batchSize();
            CapturedEntries entries = new CapturedEntries(identity, scanPlan, previousMismatch, ctrlPos,
                    Math.max(budget, previousMismatch == null ? 0 : 1));
            CapturePredicates memo = capturePredicates;
            memo.beginBatch();
            int nextSentinelCursor = sentinelCursor;
            boolean nextSentinelsChecked = sentinelsChecked;
            int nextScanIndex = scanIndex;
            if (previousMismatch != null) {
                entryAt(-1, level, ctrlPos, memo, entries);
            }
            if (options.sentinelEnabled() && !nextSentinelsChecked) {
                while (nextSentinelCursor < activeSentinelCount && entries.size() < budget) {
                    int index = scanPlan.sentinelAt(nextSentinelCursor++);
                    entryAt(index, level, ctrlPos, memo, entries);
                }
                nextSentinelsChecked = nextSentinelCursor == activeSentinelCount;
            }
            int sent = nextSentinelCursor == 0 ? 0 : scanPlan.firstSentinelAtOrAfter(nextScanIndex);
            int skip = sent < nextSentinelCursor ? scanPlan.sentinelAt(sent) : -1;
            while (nextScanIndex < scanPlan.entryCount()) {
                if (nextScanIndex == skip) {
                    nextScanIndex++;
                    skip = ++sent < nextSentinelCursor ? scanPlan.sentinelAt(sent) : -1;
                    continue;
                }
                if (entries.size() >= budget) break;
                int index = nextScanIndex++;
                entryAt(index, level, ctrlPos, memo, entries);
            }
            ScanStatus status = nextScanIndex == scanPlan.entryCount() ? ScanStatus.VALID : ScanStatus.IN_PROGRESS;
            return pendingBatch = new ScanBatch(identity, entries, nextSentinelCursor, nextSentinelsChecked,
                    nextScanIndex, status, null, stateSensitive);
        }

        /** Publishes a completed batch after its result has been accepted on the server thread. */
        public void apply(ScanIdentity identity, ScanResult scanResult) {
            if (pendingBatch == null || pendingBatch.identity() != identity) {
                throw new IllegalStateException("Structure scan result does not match the pending batch");
            }
            ScanBatch batch = pendingBatch;
            pendingBatch = null;
            result = scanResult;
            if (scanResult.status() == ScanStatus.INVALIDATED) return;
            if (scanResult.status() == ScanStatus.MISMATCH) {
                previousMismatch = scanResult.mismatchValue();
                return;
            }
            sentinelCursor = batch.nextSentinelCursor();
            sentinelsChecked = batch.sentinelsChecked();
            scanIndex = batch.nextCursor();
            previousMismatch = null;
        }

        private void entryAt(int entryIndex, Level level, BlockPos ctrlPos,
                             CapturePredicates memo, CapturedEntries entries) {
            if (entryIndex >= 0) lookup.seek(entryIndex);
            BlockPos relativePos = entryIndex < 0 ? previousMismatch.relativePos() : lookup.position();
            BlockPredicate expected = entryIndex < 0 ? previousMismatch.expected() : lookup.value();
            BlockState actualState = level.getBlockState(worldPosition.setWithOffset(ctrlPos, relativePos));
            // A previous mismatch is an extra probe; its ordinary scan entry is counted instead.
            if (blockCounts != null && entryIndex >= 0 && actualState != null) blockCounts.addTo(actualState.getBlock(), 1L);
            List<SingleBlockModifierReplacement> entryReplacements = replacements.isEmpty() ? List.of()
                    : replacements.getOrDefault(relativePos, List.of());
            List<BlockPredicate> replacementPredicates = entryReplacements.isEmpty() ? List.of() : entryReplacements.stream()
                    .map(SingleBlockModifierReplacement::getReplacement)
                    .map(predicate -> snapshotPredicate(predicate, memo))
                    .toList();
            entries.add(entryIndex, actualState, snapshotPredicate(expected, memo), replacementPredicates);
        }

        private static BlockPredicate snapshotPredicate(BlockPredicate predicate,
                                                        CapturePredicates memo) {
            if (!(predicate instanceof BlockPredicate.AnyOf)
                    && !(predicate instanceof BlockPredicate.DeferredBlock deferred && !deferred.networkInterface())) {
                return predicate;
            }
            CapturedPredicate cached = memo.get(predicate);
            if (cached != null && cached.batch == memo.batch) return cached.snapshot;
            BlockPredicate snapshot = switch (predicate) {
                case BlockPredicate.DeferredBlock deferred when !deferred.networkInterface() -> {
                    Block block = deferred.supplier().get();
                    yield cached != null && cached.snapshot instanceof BlockPredicate.OfBlock previous
                            && previous.block() == block ? previous : new BlockPredicate.OfBlock(block);
                }
                case BlockPredicate.AnyOf anyOf -> {
                    List<BlockPredicate> children = anyOf.children();
                    BlockPredicate.AnyOf previous = cached != null && cached.snapshot instanceof BlockPredicate.AnyOf value
                            ? value : anyOf;
                    List<BlockPredicate> previousChildren = previous.children();
                    List<BlockPredicate> snapshots = children.size() == previousChildren.size()
                            ? null : new ArrayList<>(children.size());
                    for (int index = 0; index < children.size(); index++) {
                        BlockPredicate childSnapshot = snapshotPredicate(children.get(index), memo);
                        if (snapshots == null && childSnapshot != previousChildren.get(index)) {
                            snapshots = new ArrayList<>(children.size());
                            for (int previousIndex = 0; previousIndex < index; previousIndex++) {
                                snapshots.add(Objects.requireNonNull(previousChildren.get(previousIndex)));
                            }
                        }
                        if (snapshots != null) snapshots.add(Objects.requireNonNull(childSnapshot));
                    }
                    if (snapshots != null) yield new BlockPredicate.AnyOf(Collections.unmodifiableList(snapshots));
                    if (cached != null) yield previous;
                    List<BlockPredicate> immutableChildren = List.copyOf(previousChildren);
                    yield immutableChildren == previousChildren ? previous : new BlockPredicate.AnyOf(immutableChildren);
                }
                default -> predicate;
            };
            memo.put(predicate, snapshot, cached);
            return snapshot;
        }

        /** @author howxu <dev@howxu.cn> */
        private static final class CapturePredicates {
            private @Nullable IdentityHashMap<BlockPredicate, CapturedPredicate> captured;
            private @Nullable BlockPredicate lastPredicate;
            private @Nullable CapturedPredicate lastCaptured;
            private long batch;

            void beginBatch() { batch++; }

            @Nullable CapturedPredicate get(BlockPredicate predicate) {
                if (predicate == lastPredicate) return lastCaptured;
                CapturedPredicate entry = captured == null ? null : captured.get(predicate);
                if (entry != null) {
                    lastPredicate = predicate;
                    lastCaptured = entry;
                }
                return entry;
            }

            void put(BlockPredicate predicate, BlockPredicate snapshot, @Nullable CapturedPredicate entry) {
                if (entry == null) {
                    if (captured == null) captured = new IdentityHashMap<>();
                    entry = new CapturedPredicate(batch, snapshot);
                    captured.put(predicate, entry);
                } else {
                    entry.batch = batch;
                    entry.snapshot = snapshot;
                }
                lastPredicate = predicate;
                lastCaptured = entry;
            }
        }

        /** Server-thread memo entry; only its immutable predicate snapshot reaches the worker.
         * @author howxu <dev@howxu.cn> */
        private static final class CapturedPredicate {
            private long batch;
            private BlockPredicate snapshot;

            private CapturedPredicate(long batch, BlockPredicate snapshot) {
                this.batch = batch;
                this.snapshot = snapshot;
            }
        }

    }


    public static boolean matches(BlockArray pattern, Level level, BlockPos ctrlPos, Direction ctrlFacing) {
        return matches(pattern, level, ctrlPos, ctrlFacing, Map.of());
    }

    public static boolean matches(BlockArray pattern, Level level, BlockPos ctrlPos, Direction ctrlFacing,
                                   Map<BlockPos, List<SingleBlockModifierReplacement>> replacements) {
        return matchesRotated(BlockArrayCache.get(pattern, ctrlFacing), level, ctrlPos,
                rotateReplacements(replacements, ctrlFacing));
    }

    private static Map<BlockPos, List<SingleBlockModifierReplacement>> rotateReplacements(
            Map<BlockPos, List<SingleBlockModifierReplacement>> replacements, Direction facing) {
        if (replacements == null || replacements.isEmpty()) return Map.of();
        Map<BlockPos, List<SingleBlockModifierReplacement>> rotated = new LinkedHashMap<>();
        for (var entry : replacements.entrySet()) {
            BlockPos rotatedPos = BlockRotator.rotateSouthTo(entry.getKey(), facing);
            rotated.put(rotatedPos, List.copyOf(entry.getValue()));
        }
        return Map.copyOf(rotated);
    }

    public static boolean matchesCompiled(CompiledMachinePattern compiled, Direction facing, Level level, BlockPos ctrlPos) {
        return matchesCompiled(compiled, facing, Direction.SOUTH, level, ctrlPos);
    }

    public static boolean matchesCompiled(CompiledMachinePattern compiled, Direction facing, Level level,
                                          BlockPos ctrlPos, boolean stateSensitive) {
        return matchesCompiled(compiled, facing, Direction.SOUTH, level, ctrlPos, stateSensitive);
    }

    public static boolean matchesCompiled(CompiledMachinePattern compiled, Direction facing, Direction rollFacing, Level level, BlockPos ctrlPos) {
        return matchesCompiled(compiled, facing, rollFacing, level, ctrlPos, true);
    }

    public static boolean matchesCompiled(CompiledMachinePattern compiled, Direction facing, Direction rollFacing,
                                          Level level, BlockPos ctrlPos, boolean stateSensitive) {
        return matchesCompiledLoaded(compiled, facing, rollFacing, level, ctrlPos, Map.of(), stateSensitive);
    }

    public static boolean matchesCompiled(CompiledMachinePattern compiled, Direction facing, Direction rollFacing,
                                          Level level, BlockPos ctrlPos,
                                          Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                          boolean stateSensitive) {
        return matchesCompiledLoaded(compiled, facing, rollFacing, level, ctrlPos, replacements, stateSensitive);
    }

    public static boolean matchesCompiledLoaded(CompiledMachinePattern compiled, Direction facing, Direction rollFacing,
                                                Level level, BlockPos ctrlPos,
                                                Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                                boolean stateSensitive) {
        if (compiled.rotatedPattern(facing) == null) return false;
        Map<BlockPos, List<SingleBlockModifierReplacement>> effectiveReplacements =
                replacements.isEmpty() ? compiled.modifierReplacements(facing, rollFacing) : replacements;
        return matchesRotated(compiled.rotatedPattern(facing), level, ctrlPos,
                effectiveReplacements, stateSensitive);
    }

    public static boolean matchesRotated(BlockArray pattern, Level level, BlockPos ctrlPos) {
        return matchesRotated(pattern, level, ctrlPos, Map.of());
    }

    public static boolean matchesRotated(BlockArray pattern, Level level, BlockPos ctrlPos,
                                         Map<BlockPos, List<SingleBlockModifierReplacement>> replacements) {
        return matchesRotated(pattern, level, ctrlPos, replacements, true);
    }

    public static boolean matchesRotated(BlockArray pattern, Level level, BlockPos ctrlPos,
                                         Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                         boolean stateSensitive) {
        if (pattern.isEmpty()) return false;

        return firstMismatch(pattern, level, ctrlPos, replacements, stateSensitive).isEmpty();
    }

    public static Optional<Mismatch> firstMismatch(BlockArray pattern, Level level, BlockPos ctrlPos) {
        return firstMismatch(pattern, level, ctrlPos, Map.of());
    }

    public static Optional<Mismatch> firstMismatch(BlockArray pattern, Level level, BlockPos ctrlPos,
                                                   Map<BlockPos, List<SingleBlockModifierReplacement>> replacements) {
        return firstMismatch(pattern, level, ctrlPos, replacements, true);
    }

    public static Optional<Mismatch> firstMismatch(BlockArray pattern, Level level, BlockPos ctrlPos,
                                                   Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                                   boolean stateSensitive) {
        var cursor = pattern.positions().cursor();
        var worldPos = new BlockPos.MutableBlockPos();
        for (int i = 0, size = pattern.pattern().size(); i < size;) {
            cursor.seek(i);
            worldPos.setWithOffset(ctrlPos, cursor.position());
            int end = cursor.runEnd(i);
            while (true) {
                BlockState actual = level.getBlockState(worldPos);
                if (actual == null || !cursor.value().matches(actual, stateSensitive)) {
                    BlockPos relative = worldPos.subtract(ctrlPos).immutable();
                    if (actual == null || !matchesAlternative(cursor.value(), actual, replacements.getOrDefault(relative, List.of()), stateSensitive)) {
                        return Optional.of(new Mismatch(relative, worldPos.immutable(), cursor.value(), actual,
                                0L, Direction.SOUTH, Direction.SOUTH, 0, pattern));
                    }
                }
                if (++i == end) break;
                worldPos.move(cursor.step());
            }
        }
        return Optional.empty();
    }

    public static LevelResolution resolveLevels(Map<BlockPos, ResourceLocation> levelSlots, Level level, BlockPos ctrlPos) {
        Map<ResourceLocation, MachineLevel> foundLevels = new LinkedHashMap<>();
        for (var entry : levelSlots.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<BlockPos, ResourceLocation> entry) -> entry.getKey().getX())
                        .thenComparingInt(entry -> entry.getKey().getY())
                        .thenComparingInt(entry -> entry.getKey().getZ()))
                .toList()) {
            BlockPos worldPos = ctrlPos.offset(entry.getKey());
            Optional<MachineLevel> actualLevel = MachineLevelRegistry.findLevel(entry.getValue(), level.getBlockState(worldPos));
            if (actualLevel.isEmpty()) {
                return new LevelResolution(Map.of(), new LevelMismatch(entry.getValue(), foundLevels.get(entry.getValue()), null, worldPos));
            }
            MachineLevel actual = actualLevel.get();
            MachineLevel expected = foundLevels.putIfAbsent(entry.getValue(), actual);
            if (expected != null && !expected.equals(actual)) {
                return new LevelResolution(Map.of(), new LevelMismatch(entry.getValue(), expected, actual, worldPos));
            }
        }
        return new LevelResolution(Map.copyOf(foundLevels), null);
    }

    private static boolean matchesEntry(
            BlockPredicate expected,
            BlockState actual,
            List<SingleBlockModifierReplacement> replacements,
            boolean stateSensitive) {
        return expected.matches(actual, stateSensitive) || matchesAlternative(expected, actual, replacements, stateSensitive);
    }

    private static boolean matchesAlternative(BlockPredicate expected, BlockState actual,
            List<SingleBlockModifierReplacement> replacements, boolean stateSensitive) {
        for (SingleBlockModifierReplacement replacement : replacements) {
            if (replacement.getReplacement() instanceof BlockPredicate.Air && actual.isAir()) return true;
            if (replacement.getReplacement().matches(actual, stateSensitive)) return true;
        }
        return expected instanceof BlockPredicate.Air && actual.isAir();
    }

    public static boolean isAreaLoaded(CompiledMachinePattern compiled, Direction facing, Level level, BlockPos ctrlPos) {
        BoundingBox box = compiled.boundingBox(facing);
        if (box == null) return false;
        int minChunkX = (ctrlPos.getX() + box.minX()) >> 4;
        int maxChunkX = (ctrlPos.getX() + box.maxX()) >> 4;
        int minChunkZ = (ctrlPos.getZ() + box.minZ()) >> 4;
        int maxChunkZ = (ctrlPos.getZ() + box.maxZ()) >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                if (!level.hasChunk(chunkX, chunkZ)) return false;
            }
        }
        return true;
    }

    public record Mismatch(BlockPos relativePos, BlockPos worldPos, BlockPredicate expected, BlockState actualState,
                           long structureVersion, Direction frontFacing, Direction rollFacing, int stageNumber,
                           Object patternIdentity) {
        public Mismatch(BlockPos relativePos, BlockPos worldPos, BlockPredicate expected, BlockState actualState) {
            this(relativePos, worldPos, expected, actualState, 0L, Direction.SOUTH, Direction.SOUTH, 0, null);
        }

        private boolean matchesIdentity(long structureVersion, Direction frontFacing, Direction rollFacing,
                                        int stageNumber, Object patternIdentity) {
            return this.structureVersion == structureVersion
                    && this.frontFacing == frontFacing
                    && this.rollFacing == rollFacing
                    && this.stageNumber == stageNumber
                    && Objects.equals(this.patternIdentity, patternIdentity);
        }
    }

    public record LevelResolution(Map<ResourceLocation, MachineLevel> foundLevels, LevelMismatch mismatch) {
        public LevelResolution {
            foundLevels = Map.copyOf(foundLevels);
        }
    }
}
