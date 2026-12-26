package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.machine.FactoryThreadSpec;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.MachineStructureStage;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipeCatalog;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.RecipeSearchResult;
import cn.howxu.mmcr.internal.recipe.FactoryRecipeThread;
import cn.howxu.mmcr.internal.recipe.RecipeThread;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import java.util.Collections;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Owns factory lanes, their execution state, and their published snapshots.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class FactoryRuntime {
    public static final int MAX_LANES = 1024;
    private final List<FactoryRecipeThread> lanes = new ArrayList<>();
    private final Map<FactoryRecipeThread, Integer> laneIndices = new IdentityHashMap<>();
    private long laneProjectionsForTesting;
    private final Map<FactoryRecipeThread, ResourceLocation> startReservations = new IdentityHashMap<>();
    private final Map<FactoryRecipeThread, ResourceLocation> patternPreparations = new IdentityHashMap<>();
    private final Map<ResourceLocation, Integer> activeRecipeCounts = new LinkedHashMap<>();
    private final Map<ResourceLocation, Integer> patternRecipeCounts = new HashMap<>();
    private final Map<FactoryRecipeThread, LaneAccounting> laneAccounting = new IdentityHashMap<>();
    private final Map<CraftingRuntime, FactoryRecipeThread> lanesByRuntime = new IdentityHashMap<>();
    private final Map<FactoryRecipeThread, ExecutionStatus> laneFailures = new IdentityHashMap<>();
    private final Set<FactoryRecipeThread> activeLanes = Collections.newSetFromMap(new IdentityHashMap<>());
    private int accountingUpdatesForTesting;
    private int failureAggregationsForTesting;
    private final Set<FactoryRecipeThread> patternStartReservations = Collections.newSetFromMap(new IdentityHashMap<>());
    private int laneLimit = 1;
    private long perThreadParallelLimit = 1L;
    private boolean paused;
    private long nextFactoryLaneId;
    private long coreCatalogVersion = Long.MIN_VALUE;
    private @Nullable Machine syncedCoreMachine;
    private @Nullable ResourceLocation syncedCoreRecipePoolId;
    private @Nullable MachineControllerBlockEntity controller;
    private @Nullable ExecutionStatus failure;
    private boolean failureDirty = true;
    private long factoryStateEpoch;
    private int cachedActiveLaneCount;
    private long cachedSnapshotEpoch = Long.MIN_VALUE;
    private long cachedSnapshotStructureVersion = Long.MIN_VALUE;
    private @Nullable FactorySnapshot cachedSnapshot;
    private final Map<FactoryRecipeThread, ControllerRecipePresentation> lanePresentationCaches = new IdentityHashMap<>();
    private final Map<FactoryRecipeThread, ThreadSnapshot> laneThreadSnapshots = new IdentityHashMap<>();
    private int presentationBuildCountForTesting;
    private FactorySnapshotList<CraftingStateSnapshot> snapshotLanes = new FactorySnapshotList<>();
    private FactorySnapshotList<ThreadSnapshot> snapshotPresentationLanes = new FactorySnapshotList<>();
    private final Set<FactoryRecipeThread> dirtySnapshotLanes = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean allSnapshotsDirty = true;


    /** Drops deferred lane work when the owning controller changes execution lifecycle. */
    public void cancelAsyncState() {
        releaseStressContributions();
        for (FactoryRecipeThread lane : lanes) {
            lane.cancelAsyncState();
            if (patternStartReservations.remove(lane)) lane.runtime().releasePatternStart();
        }
        startReservations.clear();
        for (FactoryRecipeThread lane : lanes) refreshLaneAccounting(lane);
    }

    public void discardForRecipePoolChange() {
        boolean changed = !startReservations.isEmpty()
                || !patternStartReservations.isEmpty();
        for (FactoryRecipeThread lane : lanes) {
            LaneObservation before = observe(lane);
            lane.discardForRecipePoolChange();
            changed |= !matchesObservation(lane, before);
        }
        startReservations.clear();
        patternStartReservations.clear();
        for (FactoryRecipeThread lane : lanes) refreshLaneAccounting(lane);
        failureDirty = true;
        recomputeFailureIfDirty();
        if (changed) markLaneStateChanged();
    }


    public void submitCandidate(RecipeSearchResult candidate, long maximum,
                                Consumer<Boolean> completion) {
        perThreadParallelLimit = maximum;
        MachineRecipe recipe = candidate.recipe();
        if (paused || !patternQuotaAvailable(recipe)) { completion.accept(false); return; }
        FactoryRecipeThread slot = availablePatternLane(recipe, false);
        if (slot == null && lanes.size() < laneLimit) {
            slot = FactoryRecipeThread.simple(controller, "factory-" + nextFactoryLaneId++);
            addLane(slot);
        }
        if (slot == null) { completion.accept(false); return; }
        var lane = slot;
        lane.submitCandidate(candidate, maximum, paid -> {
            if (lanesByRuntime.get(lane.runtime()) == lane) refreshLaneAccounting(lane);
            completion.accept(paid);
        });
        if (lanesByRuntime.get(lane.runtime()) == lane) refreshLaneAccounting(lane);
    }

    public boolean syncCoreLanes(MachineControllerBlockEntity controller, Machine machine,
                                 List<MachineRecipe> candidates) {
        long initialEpoch = factoryStateEpoch;
        ensureBaseLane(controller);
        ResourceLocation recipePoolId = controller.currentRecipePoolId();
        long catalogVersion = RecipeRegistry.catalogForPool(recipePoolId).version();
        Map<ResourceLocation, MachineRecipe> byId = new LinkedHashMap<>();
        for (MachineRecipe recipe : candidates == null ? List.<MachineRecipe>of() : candidates) {
            if (recipe != null && recipePoolId != null && recipePoolId.equals(recipe.recipePoolId())) {
                byId.putIfAbsent(recipe.id(), recipe);
            }
        }
        Map<String, List<FactoryRecipeThread>> existingCoreLanes = new LinkedHashMap<>();
        List<FactoryRecipeThread> dynamicLanes = new ArrayList<>();
        for (FactoryRecipeThread lane : lanes) {
            if (lane.isBaseThread()) continue;
            if (lane.isCoreThread()) existingCoreLanes
                    .computeIfAbsent(lane.threadName(), ignored -> new ArrayList<>()).add(lane);
            else dynamicLanes.add(lane);
        }

        List<FactoryRecipeThread> reconciled = new ArrayList<>();
        reconciled.add(lanes.getFirst());
        if (machine != null) {
            Map<String, Integer> coreOccurrences = new LinkedHashMap<>();
            for (FactoryThreadSpec spec : machine.factoryThreads()) {
                Set<MachineRecipe> recipes = new LinkedHashSet<>();
                for (ResourceLocation id : spec.recipeIds()) {
                    MachineRecipe recipe = byId.get(id);
                    if (recipe != null) recipes.add(recipe);
                }
                int occurrence = coreOccurrences.merge(spec.name(), 1, Integer::sum) - 1;
                List<FactoryRecipeThread> matchingLanes = existingCoreLanes.get(spec.name());
                FactoryRecipeThread lane = matchingLanes == null || matchingLanes.isEmpty()
                        ? null : matchingLanes.removeFirst();
                if (lane == null) {
                    String laneId = "core-" + spec.name() + (occurrence == 0 ? "" : "-" + occurrence);
                    lane = FactoryRecipeThread.core(controller, spec.name(), recipes, laneId);
                    addLane(lane);
                } else {
                    if (coreCatalogVersion != catalogVersion || !lane.recipeSet().equals(recipes)) {
                        lane.replaceRecipeSet(recipes);
                        refreshLaneAccounting(lane);
                        markLaneStateChanged();
                    }
                }
                reconciled.add(lane);
            }
        }
        for (List<FactoryRecipeThread> removed : existingCoreLanes.values()) {
            for (FactoryRecipeThread lane : removed) removeLane(lane);
        }
        reconciled.addAll(dynamicLanes);
        if (!lanes.equals(reconciled)) {
            lanes.clear();
            lanes.addAll(reconciled);
            rebuildLaneIndices();
            allSnapshotsDirty = true;
            markLaneStateChanged();
        }
        setLaneLimit(laneLimit);
        trimLanesToLimit();
        coreCatalogVersion = catalogVersion;
        syncedCoreMachine = machine;
        syncedCoreRecipePoolId = recipePoolId;
        return initialEpoch != factoryStateEpoch;
    }

    public boolean syncCoreLanesIfNeeded(MachineControllerBlockEntity controller, Machine machine,
                                         List<MachineRecipe> candidates) {
        return !hostedLanesCurrent(controller, machine) && syncCoreLanes(controller, machine, candidates);
    }

    public boolean hostedLanesCurrent(MachineControllerBlockEntity controller, Machine machine) {
        if (lanes.isEmpty() || syncedCoreMachine != machine) return false;
        ResourceLocation pool = controller.currentRecipePoolId();
        return coreCatalogVersion == RecipeRegistry.catalogForPool(pool).version()
                && Objects.equals(syncedCoreRecipePoolId, pool);
    }

    public boolean ensureBaseLane(MachineControllerBlockEntity controller) {
        if (controller == null) throw new IllegalArgumentException("controller must not be null");
        this.controller = controller;
        if (!lanes.isEmpty() && lanes.getFirst().isBaseThread()) return false;
        for (FactoryRecipeThread lane : List.copyOf(lanes)) {
            if (lane.isBaseThread()) removeLane(lane);
        }
        FactoryRecipeThread base = FactoryRecipeThread.base(controller);
        lanes.addFirst(base);
        rebuildLaneIndices();
        allSnapshotsDirty = true;
        bindStartEligibility(base);
        lanesByRuntime.put(base.runtime(), base);
        refreshLaneAccounting(base);
        markLaneStateChanged();
        return true;
    }

    public List<CraftingRuntime> activeRuntimes() {
        // A native pattern owner may commit its reserved runtime directly.
        for (FactoryRecipeThread lane : patternStartReservations) refreshLaneAccounting(lane);
        return activeLanes.stream().sorted(Comparator.comparingInt(laneIndices::get))
                .map(FactoryRecipeThread::runtime).filter(CraftingRuntime::active).toList();
    }

    /** Releases contributions from every lane before controller unload or component replacement. */
    public void releaseStressContributions() {
        for (FactoryRecipeThread lane : lanes) lane.runtime().releaseStressContributions();
    }

    public void invalidateForSmartInterfaceChange() {
        Map<FactoryRecipeThread, LaneObservation> observations = new IdentityHashMap<>();
        for (FactoryRecipeThread lane : List.copyOf(lanes)) {
            observations.put(lane, observe(lane));
            lane.invalidateForSmartInterfaceChange();
        }
        for (Map.Entry<FactoryRecipeThread, LaneObservation> entry : observations.entrySet()) {
            if (!matchesObservation(entry.getKey(), entry.getValue())) markLaneStateChanged();
        }
        recomputeFailureIfDirty();
    }


    long laneProjectionsForTesting() { return laneProjectionsForTesting; }



    public long stateEpoch() {
        return factoryStateEpoch;
    }

    public int activeLaneCount() {
        return cachedActiveLaneCount;
    }

    public List<MachineRecipe> availableCandidates(List<MachineRecipe> candidates) {
        if (controller == null || candidates == null || candidates.isEmpty()) return List.of();
        ControllerRuntimeSnapshot snapshot = controller.executionRuntimeSnapshot();
        Machine machine = snapshot.structure().machine() == null
                ? snapshot.structure().configuredMachine() : snapshot.structure().machine();
        List<MachineRecipe> machineCandidates = candidatesForPool(nonNullCandidates(candidates),
                controller.currentRecipePoolId());
        return filterAvailableCandidates(machineCandidates, activeRecipeCounts());
    }

    /** Reads actual lanes without building recipe presentations or refreshing controller state. */
    public void inspectLanes(BiConsumer<String, CraftingStateSnapshot> reader) {
        for (var lane : lanes) reader.accept(lane.laneId(), lane.runtime().snapshot());
    }

    public List<ThreadSnapshot> threadSnapshots() {
        List<ThreadSnapshot> snapshots = new ArrayList<>(laneLimit);
        for (int index = 0; index < lanes.size(); index++) {
            FactoryRecipeThread lane = lanes.get(index);
            snapshots.add(threadSnapshot(index, lane));
        }
        return completeThreadSnapshots(snapshots);
    }

    private ThreadSnapshot threadSnapshot(int index, FactoryRecipeThread lane) {
        CraftingRuntime runtime = lane.runtime();
        ControllerRecipePresentation presentation = presentationFor(lane);
        String recipeId = runtime.recipeIdText();
        long parallelism = runtime.active() ? runtime.parallelism() : 1;
        ThreadSnapshot previous = laneThreadSnapshots.get(lane);
        if (previous != null && previous.index() == index && previous.laneId().equals(lane.laneId())
                && previous.baseThread() == lane.isBaseThread() && previous.coreThread() == lane.isCoreThread()
                && previous.active() == runtime.active() && previous.recipeId().equals(recipeId)
                && previous.tick() == runtime.tickCount() && previous.totalTick() == runtime.totalTick()
                && previous.parallelism() == parallelism && Objects.equals(previous.failure(), runtime.failure())
                && previous.presentation() == presentation) return previous;
        ThreadSnapshot next = new ThreadSnapshot(index, lane.laneId(), lane.isBaseThread(), lane.isCoreThread(),
                runtime.active(), recipeId, runtime.tickCount(), runtime.totalTick(), parallelism,
                runtime.failure(), presentation);
        laneThreadSnapshots.put(lane, next);
        return next;
    }

    private List<ThreadSnapshot> completeThreadSnapshots(List<ThreadSnapshot> snapshots) {
        while (snapshots.size() < laneLimit) {
            int index = snapshots.size();
            snapshots.add(new ThreadSnapshot(index, "idle-" + index, false, false, false,
                    "", 0, 0, 1, null, ControllerRecipePresentation.empty()));
        }
        return List.copyOf(snapshots);
    }

    int presentationBuildCountForTesting() {
        return presentationBuildCountForTesting;
    }

    int laneSnapshotBuildCountForTesting() {
        int count = 0;
        for (FactoryRecipeThread lane : lanes) count += lane.runtime().snapshotBuildCountForTesting();
        return count;
    }

    public Map<String, ControllerScreenTextSnapshot> screenTextSnapshots() {
        if (controller == null) return Map.of();
        Map<String, ControllerScreenTextSnapshot> snapshots = new LinkedHashMap<>();
        for (FactoryRecipeThread lane : lanes) {
            snapshots.put(lane.laneId(), controller.recipeScreenText(lane.laneId()).snapshot());
        }
        return Map.copyOf(snapshots);
    }

    /** A pure timer has no per-tick writer. Mark only visible changes when a reader asks. */
    public void refreshTimerPresentation() {
        for (var lane : activeLanes) {
            var previous = laneThreadSnapshots.get(lane);
            if (previous != null && lane.runtime().tickCount() != previous.tick()
                    && dirtySnapshotLanes.add(lane)) factoryStateEpoch++;
        }
    }

    public FactorySnapshot snapshot() {
        recomputeFailureIfDirty();
        StructureSnapshot structure = controller == null ? null : controller.currentStructureSnapshot();
        long structureVersion = structure == null ? Long.MIN_VALUE : structure.version();
        if (cachedSnapshot != null && cachedSnapshotEpoch == factoryStateEpoch
                && cachedSnapshotStructureVersion == structureVersion) return cachedSnapshot;
        refreshSnapshotLanes();
        FactorySnapshotList<ThreadSnapshot> presentations = snapshotPresentationLanes;
        while (presentations.size() < laneLimit) {
            int index = presentations.size();
            presentations = presentations.with(index, new ThreadSnapshot(index, "idle-" + index,
                    false, false, false, "", 0, 0, 1, null, ControllerRecipePresentation.empty()));
        }
        int matchedStage = 0;
        int stageCount = 1;
        if (structure != null) {
            matchedStage = structure.matchedStage();
            Machine machine = structure.machine() == null ? structure.configuredMachine() : structure.machine();
            if (machine != null) {
                List<MachineStructureStage> stages = machine.structureStages();
                stageCount = stages == null || stages.isEmpty() ? 1 : stages.size();
            }
        }
        snapshotPresentationLanes = presentations;
        cachedSnapshot = new FactorySnapshot(false, controller != null && controller.recipeRuntime().working(), snapshotLanes, laneLimit,
                cachedActiveLaneCount, Math.max(1L, perThreadParallelLimit), paused, presentations, "", 0, failure,
                List.of(), matchedStage, stageCount);
        cachedSnapshotEpoch = factoryStateEpoch;
        cachedSnapshotStructureVersion = structureVersion;
        return cachedSnapshot;
    }

    private void refreshSnapshotLanes() {
        if (allSnapshotsDirty) {
            snapshotLanes = new FactorySnapshotList<>();
            snapshotPresentationLanes = new FactorySnapshotList<>();
            dirtySnapshotLanes.addAll(lanes);
            allSnapshotsDirty = false;
        }
        for (FactoryRecipeThread lane : List.copyOf(dirtySnapshotLanes)) {
            if (!laneIndices.containsKey(lane)) {
                dirtySnapshotLanes.remove(lane);
                continue;
            }
            int index = laneIndices.get(lane);
            laneProjectionsForTesting++;
            CraftingStateSnapshot state = lane.runtime().snapshot();
            snapshotLanes = snapshotLanes.with(index,
                    state.recipeId() != null || state.failure() != null ? state : null);
            snapshotPresentationLanes = snapshotPresentationLanes.with(index, threadSnapshot(index, lane));
            dirtySnapshotLanes.remove(lane);
        }
    }

    public void pause() {
        if (paused) return;
        paused = true;
        for (FactoryRecipeThread lane : List.copyOf(lanes)) {
            lane.runtime().pause();
            dirtySnapshotLanes.add(lane);
        }
        markLaneStateChanged();
    }

    public void resume() {
        if (!paused) return;
        paused = false;
        for (FactoryRecipeThread lane : lanes) {
            lane.runtime().resume();
            dirtySnapshotLanes.add(lane);
        }
        markLaneStateChanged();
    }

    public boolean isPaused() {
        return paused;
    }

    public int laneCount() {
        return lanes.size();
    }

    public boolean contains(CraftingRuntime runtime) {
        return lanesByRuntime.containsKey(runtime);
    }

    /** Static lane/core eligibility deliberately ignores temporary occupancy. */
    public boolean supportsPatternRecipe(MachineRecipe recipe) {
        return controller != null && supportsPatternRecipe(controller, recipe, laneLimit);
    }

    public boolean supportsPatternRecipe(MachineControllerBlockEntity owner, MachineRecipe recipe, int limit) {
        if (recipe == null || !Objects.equals(recipe.recipePoolId(), owner.currentRecipePoolId())) return false;
        for (int index = 0; index < Math.min(limit, lanes.size()); index++) {
            if (lanes.get(index).candidatesFor(List.of(recipe)).contains(recipe)) return true;
        }
        return lanes.size() < limit;
    }

    public @Nullable MachineRecipe cachedPatternRecipe(ResourceLocation recipeId) {
        for (int index = 0; index < Math.min(laneLimit, lanes.size()); index++) {
            FactoryRecipeThread lane = lanes.get(index);
            if (!lane.isIdle() || patternPreparations.containsKey(lane)) continue;
            MachineRecipe recipe = lane.cachedPatternRecipe(recipeId);
            if (recipe != null) return recipe;
        }
        return null;
    }

    public void rememberPatternStartedRecipe(PatternLane reservation) {
        FactoryRecipeThread lane = lanesByRuntime.get(reservation.runtime());
        if (lane != null && lane.runtime().active()) {
            lane.rememberPatternStartedRecipe();
            refreshLaneAccounting(lane);
            markLaneStateChanged();
        }
    }

    public boolean patternStartCurrent(PatternLane reservation) {
        FactoryRecipeThread lane = lanesByRuntime.get(reservation.runtime());
        MachineRecipe recipe = reservation.preparedStart().recipe().source();
        return lane != null && patternStartReservations.contains(lane)
                && lane.acceptsPatternRecipe(recipe) && startEligible(lane, recipe, true);
    }

    /** Selects exactly one actual lane; failure never falls back to a prefix or a second lane. */
    public @Nullable PatternLane reserveExactPatternStart(MachineRecipe recipe, long parallelism,
                                                           List<MachineCapability> requestCapabilities,
                                                           @Nullable BlockPos requestSource) {
        return reserveSelectedPatternStart(recipe, parallelism, requestCapabilities, requestSource, true);
    }

    private @Nullable FactoryRecipeThread availablePatternLane(MachineRecipe recipe, boolean preferCached) {
        FactoryRecipeThread selected = null;
        for (int index = 0; index < Math.min(laneLimit, lanes.size()); index++) {
            FactoryRecipeThread lane = lanes.get(index);
            if (!lane.isIdle() || lane.isStartPending()
                    || patternStartReservations.contains(lane) || patternPreparations.containsKey(lane)
                    || !lane.canStartPatternRecipe(recipe)) continue;
            if (!preferCached) return lane; // An availability query must not refresh or clear last-recipe memory.
            if (selected == null) selected = lane;
            if (lane.cachedPatternRecipe(recipe.id()) != null) { selected = lane; break; }
        }
        return selected;
    }

    public boolean hasHostedPatternLane(MachineRecipe recipe) {
        return controller != null && !paused && patternQuotaAvailable(recipe)
                && (lanes.size() < laneLimit || availablePatternLane(recipe, false) != null);
    }

    public @Nullable PatternLane reserveSelectedPatternStart(MachineRecipe recipe, long parallelism,
            List<MachineCapability> requestCapabilities, @Nullable BlockPos requestSource, boolean exact) {
        if (recipe == null || controller == null || paused || parallelism <= 0L || !patternQuotaAvailable(recipe)) return null;
        FactoryRecipeThread selected = availablePatternLane(recipe, true);
        if (selected != null) return reservePatternStart(selected, recipe, parallelism,
                requestCapabilities, requestSource, null, exact, !exact);
        if (lanes.size() >= laneLimit) return null;
        FactoryRecipeThread lane = FactoryRecipeThread.simple(controller, "factory-" + nextFactoryLaneId++);
        addLane(lane);
        PatternLane reservation = reservePatternStart(lane, recipe, parallelism, requestCapabilities, requestSource, null, exact, !exact);
        if (reservation == null) removeLane(lane);
        return reservation;
    }

    private boolean patternQuotaAvailable(MachineRecipe recipe) {
        int used = activeRecipeCountFor(recipe.id()) + patternRecipeCounts.getOrDefault(recipe.id(), 0);
        used += (int) patternPreparations.values().stream().filter(recipe.id()::equals).count();
        return used == 0 && !controller.recipeRuntime().occupied(recipe.id());
    }

    /** Reserves an idle lane after its runtime has successfully planned the requested pattern inputs. */
    public @Nullable PatternLane reservePatternStart(MachineRecipe recipe, long requestedParallelism,
                                                     List<MachineCapability> requestCapabilities) {
        return reservePatternStart(recipe, requestedParallelism, requestCapabilities, null);
    }

    public @Nullable PatternLane reservePatternStart(MachineRecipe recipe, long requestedParallelism,
                                                     List<MachineCapability> requestCapabilities,
                                                     @Nullable BlockPos requestSource) {
        return reservePatternStart(recipe, requestedParallelism, requestCapabilities, requestSource, null);
    }

    /** Reserves at most one lane with inputs rebuilt to the actual admitted copy count. */
    public @Nullable PatternLane reservePendingPatternStart(MachineRecipe recipe, long requestedParallelism,
                                                            LongFunction<List<MachineCapability>> capabilitiesForParallelism,
                                                            @Nullable BlockPos requestSource) {
        if (requestedParallelism <= 0L || capabilitiesForParallelism == null) return null;
        return reservePatternStart(recipe, requestedParallelism, null, requestSource, capabilitiesForParallelism);
    }

    private @Nullable PatternLane reservePatternStart(MachineRecipe recipe, long requestedParallelism,
                                                      List<MachineCapability> requestCapabilities,
                                                      @Nullable BlockPos requestSource,
                                                      @Nullable LongFunction<List<MachineCapability>> capabilitiesForParallelism) {
        if (recipe == null || controller == null || paused) return null;
        if (!patternQuotaAvailable(recipe)) return null;
        for (FactoryRecipeThread lane : lanes) {
            if (capabilitiesForParallelism != null) {
                if (patternStartReservations.contains(lane) || !lane.isIdle()
                        || !lane.candidatesFor(List.of(recipe)).contains(recipe)) continue;
                return reservePatternStart(lane, recipe, requestedParallelism, requestCapabilities,
                        requestSource, capabilitiesForParallelism);
            }
            PatternLane reservation = reservePatternStart(lane, recipe, requestedParallelism, requestCapabilities,
                    requestSource, capabilitiesForParallelism);
            if (reservation != null) return reservation;
        }
        if (lanes.size() >= laneLimit) return null;
        FactoryRecipeThread lane = FactoryRecipeThread.simple(controller, "factory-" + nextFactoryLaneId++);
        PatternLane reservation = reservePatternStart(lane, recipe, requestedParallelism, requestCapabilities,
                requestSource, capabilitiesForParallelism);
        if (reservation == null) return null;
        addLane(lane);
        return reservation;
    }

    /** Reserves enough idle lanes to cover one pattern batch, or releases every partial reservation. */
    public List<PatternLane> reservePatternStarts(MachineRecipe recipe, long requestedParallelism,
                                                  List<MachineCapability> requestCapabilities) {
        return reservePatternStarts(recipe, requestedParallelism, requestCapabilities, null);
    }

    public List<PatternLane> reservePatternStarts(MachineRecipe recipe, long requestedParallelism,
                                                  List<MachineCapability> requestCapabilities,
                                                  @Nullable BlockPos requestSource) {
        if (requestedParallelism <= 0L) return List.of();
        long maxParallelism = controller.executionRuntimeSnapshot().maxParallelism();
        if (requestedParallelism > maxParallelism) return List.of();
        PatternLane lane = reservePatternStart(recipe, requestedParallelism, requestCapabilities, requestSource);
        if (lane == null) return List.of();
        if (lane.preparedStart().plan().parallelism() == requestedParallelism) return List.of(lane);
        releasePatternStart(lane);
        return List.of();
    }

    public void releasePatternStart(PatternLane reservation) {
        if (reservation == null) return;
        for (FactoryRecipeThread lane : lanes) {
            if (lane.runtime() != reservation.runtime()) continue;
            if (!lane.runtime().releasePatternStart(reservation.preparedStart())) return;
            patternStartReservations.remove(lane);
            refreshLaneAccounting(lane);
            markLaneStateChanged();
            return;
        }
    }

    public boolean setLaneLimit(int laneLimit) {
        int normalized = Math.min(MAX_LANES, Math.max(1, laneLimit));
        if (this.laneLimit == normalized) return false;
        this.laneLimit = normalized;
        if (controller != null) controller.recipeRuntime().setCapacity(normalized);
        allSnapshotsDirty = true;
        markLaneStateChanged();
        trimLanesToLimit();
        return true;
    }

    private void trimLanesToLimit() {
        while (lanes.size() > laneLimit) removeLane(lanes.getLast());
    }

    public int laneLimit() {
        return laneLimit;
    }

    public void clear() {
        boolean changed = !lanes.isEmpty()
                || !startReservations.isEmpty() || !patternStartReservations.isEmpty()
                || coreCatalogVersion != Long.MIN_VALUE || failure != null;
        for (FactoryRecipeThread lane : List.copyOf(lanes)) removeLane(lane);
        startReservations.clear();
        patternStartReservations.clear();
        coreCatalogVersion = Long.MIN_VALUE;
        syncedCoreMachine = null;
        syncedCoreRecipePoolId = null;
        if (changed && lanes.isEmpty()) markLaneStateChanged();
    }

    public void save(CompoundTag output, HolderLookup.Provider registries) {
        output.putInt("lane_limit", laneLimit);
        output.putBoolean("paused", paused);
        output.putInt("lane_count", lanes.size());
        for (int index = 0; index < lanes.size(); index++) {
            FactoryRecipeThread lane = lanes.get(index);
            CompoundTag laneOutput = new CompoundTag();
            lane.save(laneOutput, registries);
            output.put("lane_" + index, laneOutput);
        }
    }

    public void load(CompoundTag input, MachineControllerBlockEntity controller, HolderLookup.Provider registries) {
        this.controller = controller;
        clear();
        setLaneLimit(input.contains("lane_limit") ? input.getInt("lane_limit") : laneLimit);
        boolean restoredPaused = input.getBoolean("paused");
        if (paused != restoredPaused) {
            paused = restoredPaused;
            markLaneStateChanged();
        }
        int count = Math.min(MAX_LANES, Math.max(0, input.getInt("lane_count")));
        ControllerRuntimeSnapshot current = controller.executionRuntimeSnapshot();
        Machine machine = current.structure().machine() == null
                ? current.structure().configuredMachine() : current.structure().machine();
        MachineRecipeCatalog catalog = RecipeRegistry.catalogForPool(controller.currentRecipePoolId());
        Map<String, List<MachineRecipe>> coreCandidates = new LinkedHashMap<>();
        if (machine != null) {
            for (FactoryThreadSpec spec : machine.factoryThreads()) {
                coreCandidates.put(spec.name(), catalog.recipes().stream()
                        .filter(recipe -> spec.recipeIds().contains(recipe.id())).toList());
            }
        }
        Map<String, Integer> restoredCoreOccurrences = new LinkedHashMap<>();
        for (int index = 0; index < count; index++) {
            CompoundTag laneInput = input.getCompound("lane_" + index);
            List<MachineRecipe> candidates = laneInput.getBoolean("core")
                    ? coreCandidates.getOrDefault(laneInput.getString("name"), List.of())
                    : catalog.recipes();
            String fallbackLaneId = null;
            if (laneInput.getBoolean("core")) {
                String name = laneInput.getString("name");
                int occurrence = restoredCoreOccurrences.merge(name, 1, Integer::sum) - 1;
                fallbackLaneId = "core-" + name + (occurrence == 0 ? "" : "-" + occurrence);
            }
            FactoryRecipeThread lane = FactoryRecipeThread.load(laneInput, controller, registries, candidates,
                    fallbackLaneId);
            addLane(lane);
            if (lane.laneId().startsWith("factory-")) {
                try {
                    nextFactoryLaneId = Math.max(nextFactoryLaneId,
                            Long.parseLong(lane.laneId().substring("factory-".length())) + 1);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        ensureBaseLane(controller);
        trimLanesToLimit();
    }

    public void rebindCurrentVersions() {
        Map<FactoryRecipeThread, LaneObservation> observations = new IdentityHashMap<>();
        for (FactoryRecipeThread lane : lanes) {
            observations.put(lane, observe(lane));
            lane.rebindCurrentVersions();
        }
        for (Map.Entry<FactoryRecipeThread, LaneObservation> entry : observations.entrySet()) {
            if (!matchesObservation(entry.getKey(), entry.getValue())) markLaneStateChanged();
        }
    }

    private static List<MachineRecipe> nonNullCandidates(List<MachineRecipe> candidates) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        for (MachineRecipe candidate : candidates) {
            if (candidate == null) return candidates.stream().filter(Objects::nonNull).toList();
        }
        return candidates;
    }

    private static List<MachineRecipe> candidatesForPool(List<MachineRecipe> candidates,
                                                         @Nullable ResourceLocation recipePoolId) {
        if (candidates == null || candidates.isEmpty() || recipePoolId == null) return List.of();
        return candidates.stream().filter(recipe -> recipePoolId.equals(recipe.recipePoolId())).toList();
    }

    private void rebuildLaneIndices() {
        laneIndices.clear();
        for (int index = 0; index < lanes.size(); index++) laneIndices.put(lanes.get(index), index);
    }


    private long currentGameTime() {
        if (controller == null || controller.getLevel() == null) return 0L;
        return controller.getLevel().getGameTime();
    }

    private Map<ResourceLocation, Integer> activeRecipeCounts() {
        return activeRecipeCounts;
    }

    private void refreshLaneAccounting(FactoryRecipeThread lane) {
        ExecutionStatus failure = lane.runtime().failure();
        ExecutionStatus previousFailure = laneFailures.get(lane);
        if (previousFailure != failure) {
            if (failure == null) laneFailures.remove(lane);
            else laneFailures.put(lane, failure);
            // An equivalent new failure only changes the identity used by the idle fast path.
            if (!Objects.equals(previousFailure, failure)) markLaneStateChanged();
        }
        boolean active = lane.runtime().active();
        LaneAccounting previous = laneAccounting.get(lane);
        if (!active || previous == null || !previous.active()) {
            if (active) activeLanes.add(lane);
            else activeLanes.remove(lane);
        }
        MachineRecipe pending = lane.getPendingStartRecipe();
        if (!lane.isStartPending() || active) startReservations.remove(lane);
        ResourceLocation recipeId = active && lane.runtime().recipe() != null ? lane.runtime().recipe().id()
                : pending != null ? pending.id()
                : lane.getStatus() == RecipeThread.Status.FAILED ? null : startReservations.get(lane);
        ResourceLocation patternId = patternStartReservations.contains(lane) ? lane.runtime().pendingPatternRecipeId() : null;
        dirtySnapshotLanes.add(lane);
        if (previous != null && previous.active() == active && Objects.equals(previous.recipeId(), recipeId)
                && Objects.equals(previous.patternRecipeId(), patternId)) return;
        ResourceLocation previousId = previous == null ? null : previous.recipeId();
        if (!Objects.equals(previousId, recipeId)) {
            changeActiveRecipeCount(previousId, -1);
            changeActiveRecipeCount(recipeId, 1);
        }
        if (previous != null) {
            decrementCount(patternRecipeCounts, previous.patternRecipeId());
            if (previous.active()) cachedActiveLaneCount--;
        }
        if (patternId != null) patternRecipeCounts.merge(patternId, 1, Integer::sum);
        if (active) cachedActiveLaneCount++;
        laneAccounting.put(lane, new LaneAccounting(recipeId, patternId, active));
        controller.recipeRuntime().updateSlot(lane.runtime(), recipeId == null ? patternId : recipeId);
        accountingUpdatesForTesting++;
        markLaneStateChanged();
    }

    private void changeActiveRecipeCount(@Nullable ResourceLocation id, int delta) {
        if (id == null) return;
        int before = activeRecipeCounts.getOrDefault(id, 0);
        int after = before + delta;
        if (after == 0) activeRecipeCounts.remove(id);
        else activeRecipeCounts.put(id, after);
    }

    private static void decrementCount(Map<ResourceLocation, Integer> counts, ResourceLocation recipeId) {
        if (recipeId != null) counts.computeIfPresent(recipeId, (ignored, count) -> count == 1 ? null : count - 1);
    }

    int accountingUpdatesForTesting() { return accountingUpdatesForTesting; }

    int failureAggregationsForTesting() { return failureAggregationsForTesting; }


    public int activeRecipeCountFor(ResourceLocation recipeId) {
        return activeRecipeCounts().getOrDefault(recipeId, 0);
    }

    private List<MachineRecipe> filterAvailableCandidates(List<MachineRecipe> candidates,
                                                          Map<ResourceLocation, Integer> activeCounts) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        List<MachineRecipe> filtered = null;
        for (int i = 0; i < candidates.size(); i++) {
            MachineRecipe recipe = candidates.get(i);
            if (recipe == null || activeCounts.containsKey(recipe.id())) {
                if (filtered == null) filtered = new ArrayList<>(candidates.subList(0, i));
            } else if (filtered != null) filtered.add(recipe);
        }
        return filtered == null ? candidates : List.copyOf(filtered);
    }

    private void addLane(FactoryRecipeThread lane) {
        lanes.add(lane);
        laneIndices.put(lane, lanes.size() - 1);
        allSnapshotsDirty = true;
        bindStartEligibility(lane);
        lanesByRuntime.put(lane.runtime(), lane);
        refreshLaneAccounting(lane);
        markLaneStateChanged();
    }

    private void bindStartEligibility(FactoryRecipeThread lane) {
        lane.setStartEligibility(recipe -> startEligible(lane, recipe, false));
    }

    private boolean startEligible(FactoryRecipeThread lane, MachineRecipe recipe, boolean patternOwner) {
        int index = laneIndices.getOrDefault(lane, -1);
        if (index < 0 || index >= laneLimit || patternStartReservations.contains(lane) && !patternOwner) return false;
        refreshLaneAccounting(lane);
        int used = activeRecipeCounts.getOrDefault(recipe.id(), 0) + patternRecipeCounts.getOrDefault(recipe.id(), 0);
        used += (int) patternPreparations.entrySet().stream()
                .filter(entry -> entry.getKey() != lane && recipe.id().equals(entry.getValue())).count();
        LaneAccounting own = laneAccounting.get(lane);
        if (own != null && recipe.id().equals(own.recipeId())) used--;
        if (patternOwner && own != null && recipe.id().equals(own.patternRecipeId())) used--;
        return used == 0;
    }

    private void removeLane(FactoryRecipeThread lane) {
        if (!lanes.contains(lane)) return;
        String laneId = lane.laneId();
        if (patternStartReservations.remove(lane)) lane.runtime().releasePatternStart();
        lane.invalidate();
        if (controller != null) {
            controller.markRecipeScreenTextRemoved(laneId, controller.recipeScreenText(laneId).revision());
        }
        lanes.remove(lane);
        rebuildLaneIndices();
        removeLaneState(lane);
        allSnapshotsDirty = true;
        markLaneStateChanged();
    }

    private void removeLaneState(FactoryRecipeThread lane) {
        laneFailures.remove(lane);
        activeLanes.remove(lane);
        dirtySnapshotLanes.remove(lane);
        lanesByRuntime.remove(lane.runtime());
        controller.recipeRuntime().updateSlot(lane.runtime(), null);
        LaneAccounting previous = laneAccounting.remove(lane);
        if (previous != null) {
            changeActiveRecipeCount(previous.recipeId(), -1);
            decrementCount(patternRecipeCounts, previous.patternRecipeId());
            if (previous.active()) cachedActiveLaneCount--;
        }
        startReservations.remove(lane);
        lanePresentationCaches.remove(lane);
        laneThreadSnapshots.remove(lane);
    }

    /** Progress is immediately visible without changing lane membership, quotas or failure aggregation. */
    public boolean markLaneProgressChanged(CraftingRuntime runtime) {
        FactoryRecipeThread lane = lanesByRuntime.get(runtime);
        if (lane == null) return false;
        dirtySnapshotLanes.add(lane);
        factoryStateEpoch++;
        return true;
    }

    public void markLaneRuntimeChanged(CraftingRuntime runtime) {
        if (runtime == null) return;
        FactoryRecipeThread lane = lanesByRuntime.get(runtime);
        if (lane != null) {
            refreshLaneAccounting(lane);
            dirtySnapshotLanes.add(lane);
            markLaneStateChanged();
        }
    }

    public void recomputeFailure() {
        failureDirty = true;
        recomputeFailureIfDirty();
    }

    /** Current aggregated failure without capturing lane or recipe presentation snapshots. */
    public @Nullable ExecutionStatus failure() {
        recomputeFailureIfDirty();
        return failure;
    }

    public void recomputeFailureIfDirty() {
        if (!failureDirty) return;
        failureDirty = false;
        failureAggregationsForTesting++;
        ExecutionStatus next = null;
        if (!laneFailures.isEmpty()) {
            for (FactoryRecipeThread lane : lanes) {
                ExecutionStatus laneFailure = laneFailures.get(lane);
                if (laneFailure != null) {
                    next = laneFailure;
                    break;
                }
            }
        }
        if (!Objects.equals(failure, next)) {
            failure = next;
            factoryStateEpoch++;
            if (controller != null) controller.syncFactoryFailure(failure);
        }
    }

    private void markLaneStateChanged() {
        failureDirty = true;
        factoryStateEpoch++;
    }

    private ControllerRecipePresentation presentationFor(FactoryRecipeThread lane) {
        ControllerRecipePresentation presentation = lane.runtime().recipePresentation();
        if (lanePresentationCaches.put(lane, presentation) != presentation) presentationBuildCountForTesting++;
        return presentation;
    }

    private @Nullable PatternLane reservePatternStart(FactoryRecipeThread lane, MachineRecipe recipe,
                                                        long requestedParallelism,
                                                        List<MachineCapability> requestCapabilities,
                                                        @Nullable BlockPos requestSource,
                                                        @Nullable LongFunction<List<MachineCapability>> capabilitiesForParallelism) {
        return reservePatternStart(lane, recipe, requestedParallelism, requestCapabilities, requestSource,
                capabilitiesForParallelism, false, false);
    }

    private @Nullable PatternLane reservePatternStart(FactoryRecipeThread lane, MachineRecipe recipe,
                                                        long requestedParallelism,
                                                        List<MachineCapability> requestCapabilities,
                                                        @Nullable BlockPos requestSource,
                                                        @Nullable LongFunction<List<MachineCapability>> capabilitiesForParallelism,
                                                        boolean exact, boolean hosted) {
        if (patternStartReservations.contains(lane) || patternPreparations.containsKey(lane) || !lane.isIdle()
                || !lane.canStartPatternRecipe(recipe)) return null;
        CraftingRuntime.PreparedStart prepared = null;
        boolean reserved = false;
        boolean installed = lanes.contains(lane);
        patternPreparations.put(lane, recipe.id());
        try {
            prepared = exact ? lane.runtime().prepareExactPatternStart(recipe, requestedParallelism, requestCapabilities, requestSource)
                    : hosted ? lane.runtime().prepareHostedPatternStart(recipe, requestedParallelism, requestCapabilities, requestSource)
                    : capabilitiesForParallelism == null
                    ? lane.runtime().preparePatternStart(recipe, requestedParallelism, requestCapabilities, requestSource)
                    : lane.runtime().preparePendingPatternStart(recipe, requestedParallelism, capabilitiesForParallelism, requestSource);
            if (prepared == null || installed && (!lanes.contains(lane) || !lane.canStartPatternRecipe(recipe))
                    || !lane.runtime().reservePatternStart()) return null;
            reserved = true;
            patternStartReservations.add(lane);
            refreshLaneAccounting(lane);
            markLaneStateChanged();
            return new PatternLane(lane.runtime(), lane.laneId(), prepared);
        } finally {
            patternPreparations.remove(lane);
            if (!reserved) {
                if (prepared != null) lane.runtime().releasePatternStart(prepared);
            }
        }
    }

    /** Concrete factory lane selected for one admitted pattern start. */
    public record PatternLane(CraftingRuntime runtime, String laneId, CraftingRuntime.PreparedStart preparedStart) {
    }

    private LaneObservation observe(FactoryRecipeThread lane) {
        refreshLaneAccounting(lane);
        return new LaneObservation(lane.runtime().observation(), lane.getStatus(), lane.isStartPending(),
                lane.getPendingStartRecipe());
    }

    private boolean matchesObservation(FactoryRecipeThread lane, LaneObservation before) {
        refreshLaneAccounting(lane);
        return before.runtime().matches(lane.runtime()) && before.status() == lane.getStatus()
                && before.startPending() == lane.isStartPending()
                && Objects.equals(before.pendingRecipe(), lane.getPendingStartRecipe());
    }

    private record LaneObservation(CraftingRuntime.StateObservation runtime, RecipeThread.Status status,
                                   boolean startPending, @Nullable MachineRecipe pendingRecipe) {
    }

    /**
     * One lane's contribution to the incremental factory counters.
     * @author howxu <dev@howxu.cn>
     */
    private record LaneAccounting(@Nullable ResourceLocation recipeId, @Nullable ResourceLocation patternRecipeId, boolean active) { }

    /** Immutable runtime-owned lane snapshot. */
    public record ThreadSnapshot(int index, String laneId, boolean baseThread, boolean coreThread, boolean active,
                                 String recipeId, int tick, int totalTick, long parallelism,
                                 @Nullable ExecutionStatus failure, ControllerRecipePresentation presentation) {
        public ThreadSnapshot(int index, boolean baseThread, boolean coreThread, boolean active,
                              String recipeId, int tick, int totalTick, long parallelism,
                              String lastFailureUnloc) {
            this(index, index == 0 ? "base" : "factory-" + index, baseThread, coreThread, active,
                    recipeId, tick, totalTick, parallelism, legacyFailure(lastFailureUnloc),
                    ControllerRecipePresentation.empty());
        }

        public ThreadSnapshot(int index, String laneId, boolean baseThread, boolean coreThread, boolean active,
                              String recipeId, int tick, int totalTick, long parallelism,
                              String lastFailureUnloc) {
            this(index, laneId, baseThread, coreThread, active, recipeId, tick, totalTick, parallelism,
                    legacyFailure(lastFailureUnloc), ControllerRecipePresentation.empty());
        }

        public ThreadSnapshot(int index, String laneId, boolean baseThread, boolean coreThread, boolean active,
                              String recipeId, int tick, int totalTick, long parallelism,
                              @Nullable ExecutionStatus failure) {
            this(index, laneId, baseThread, coreThread, active, recipeId, tick, totalTick, parallelism,
                    failure, ControllerRecipePresentation.empty());
        }

        public ThreadSnapshot {
            laneId = laneId == null ? "" : laneId;
            recipeId = recipeId == null ? "" : recipeId;
            presentation = presentation == null ? ControllerRecipePresentation.empty() : presentation;
        }

        /**
         * Temporary string presentation boundary for unchanged Task 7 packet/menu callers.
         * Remove this accessor and the string constructors when Task 7 migrates those callers.
         */
        public String lastFailureUnloc() {
            if (failure == null) return "";
            String legacyMessage = failure.details().get("legacy_message");
            if (legacyMessage != null) return legacyMessage;
            FailureReason reason = failure.reason();
            return (reason == null ? BuiltinFailureReasons.UNKNOWN : reason).translationKey();
        }

        private static @Nullable ExecutionStatus legacyFailure(@Nullable String message) {
            if (message == null || message.isEmpty()) return null;
            ResourceLocation source = MMCR.id("factory_runtime");
            return ExecutionStatus.blocked(source, source,
                    FailureOccurrence.at(BuiltinFailureReasons.UNKNOWN, source, FailurePhase.UNKNOWN,
                            null, null, Map.of("legacy_message", message)));
        }

        public static ThreadSnapshot idleBase() {
            return new ThreadSnapshot(0, "base", true, false, false, "", 0, 0, 1L,
                    null, ControllerRecipePresentation.empty());
        }
    }
}
