package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickResult;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.machine.FactoryThreadSpec;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.machine.MachineStructureStage;
import cn.howxu.mmcr.api.recipe.EffectiveRecipeResolver;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipeCatalog;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.internal.recipe.FactorySearchContext;
import cn.howxu.mmcr.internal.recipe.FactoryRecipeThread;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet;
import cn.howxu.mmcr.internal.recipe.RecipeSearchContinuation;
import cn.howxu.mmcr.internal.recipe.RecipeSearchProof;
import cn.howxu.mmcr.internal.recipe.RecipeThread;
import cn.howxu.mmcr.internal.recipe.RecipeThread.StartResult;
import cn.howxu.mmcr.internal.recipe.RecipeSearchContextKey;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.async.MainThreadStep;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.diagnostic.FactorySearchTrace;
import cn.howxu.mmcr.internal.diagnostic.FactoryTickerTimings;
import cn.howxu.mmcr.internal.diagnostic.FactoryTickerTimings.Method;
import cn.howxu.mmcr.internal.diagnostic.FactoryTickerTimings.Phase;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.util.IOType;
import java.util.Collections;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NavigableSet;
import java.util.TreeSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.stream.Collectors;

/**
 * Owns factory lanes, their execution state, and their published snapshots.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class FactoryRuntime {
    public static final int MAX_LANES = 1024;
    private static final Runnable NO_FINISH_CALLBACK = () -> { };
    private final List<FactoryRecipeThread> lanes = new ArrayList<>();
    private final Map<FactoryRecipeThread, Integer> laneIndices = new IdentityHashMap<>();
    private long laneTicksForTesting;
    private long fullSearchContexts;
    long fullSearchContextsForTesting() { return fullSearchContexts; }
    private long laneProjectionsForTesting;
    private long wakeMatcherChecksForTesting;
    private final Map<FactoryRecipeThread, ResourceLocation> startReservations = new IdentityHashMap<>();
    private final Map<FactoryRecipeThread, ResourceLocation> patternPreparations = new IdentityHashMap<>();
    private final Map<ResourceLocation, Integer> activeRecipeCounts = new LinkedHashMap<>();
    private final Map<ResourceLocation, Integer> patternRecipeCounts = new HashMap<>();
    private final Map<FactoryRecipeThread, LaneAccounting> laneAccounting = new IdentityHashMap<>();
    private final Map<CraftingRuntime, FactoryRecipeThread> lanesByRuntime = new IdentityHashMap<>();
    private final Map<FactoryRecipeThread, ExecutionStatus> laneFailures = new IdentityHashMap<>();
    private final Set<FactoryRecipeThread> searchWaitingLanes = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<FactoryRecipeThread> tickingLanes = Collections.newSetFromMap(new IdentityHashMap<>());
    private @Nullable List<FactoryRecipeThread> orderedTickingLanes;
    private final Set<FactoryRecipeThread> activeLanes = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<FactoryRecipeThread> dirtyLaneSchedules = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<FactoryRecipeThread, LaneDeadline> scheduledDeadlines = new IdentityHashMap<>();
    private final NavigableSet<LaneDeadline> laneDeadlines = new TreeSet<>(Comparator
            .comparingLong(LaneDeadline::gameTime).thenComparingLong(LaneDeadline::sequence));
    private long nextDeadlineSequence;
    private boolean allLaneSchedulesDirty = true;
    private long schedulingChecksForTesting;
    private int schedulingIdleTimeout = Integer.MIN_VALUE;
    private int schedulingLaneLimit = Integer.MIN_VALUE;
    private long schedulingMaxParallelism = Long.MIN_VALUE;
    private @Nullable RecipeSearchContextKey schedulingContextKey;
    private @Nullable MachineWorkMode schedulingWorkMode;
    private @Nullable ResourceLocation schedulingRecipePoolId;
    private List<MachineRecipe> schedulingCandidates = List.of();
    private @Nullable List<MachineRecipe> schedulingCandidateSource;
    private final ArrayDeque<LaneTickObservation> availableTickObservations = new ArrayDeque<>();
    private int tickObservationBuildCountForTesting;
    private int accountingUpdatesForTesting;
    private int failureAggregationsForTesting;
    private Runnable currentFinishCallback = NO_FINISH_CALLBACK;
    private List<MachineRecipe> currentFinishCandidates = List.of();
    private final Set<FactoryRecipeThread> patternStartReservations = Collections.newSetFromMap(new IdentityHashMap<>());
    private int laneLimit = 1;
    private boolean laneAdmissionPending;
    private @Nullable ExhaustedAdmission exhaustedAdmission;
    /** Only proves a lack of recipe quota, never a lack of inputs.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private static final class ExhaustedAdmission {
        final MachineRecipeCatalog catalog;
        final List<MachineModifier> modifiers;
        final Map<ResourceLocation, Integer> limits;
        int recipesBelowLimit;

        ExhaustedAdmission(MachineRecipeCatalog catalog, List<MachineModifier> modifiers, Map<ResourceLocation, Integer> limits) {
            this.catalog = catalog;
            this.modifiers = modifiers;
            this.limits = limits;
        }

        void countChanged(ResourceLocation id, int before, int after) {
            Integer limit = limits.get(id);
            if (limit == null) return;
            if (before >= limit && after < limit) recipesBelowLimit++;
            else if (before < limit && after >= limit) recipesBelowLimit--;
        }
    }
    private long perThreadParallelLimit = 1L;
    private @Nullable BaseRetryCapacity checkedRetryCapacity;
    private @Nullable VerifiedBaseWait verifiedBaseWait;
    private boolean paused;
    private long nextFactoryLaneId;
    private long coreCatalogVersion = Long.MIN_VALUE;
    private @Nullable Machine syncedCoreMachine;
    private @Nullable ResourceLocation syncedCoreRecipePoolId;
    private @Nullable MachineControllerBlockEntity controller;
    private @Nullable ExecutionStatus failure;
    private long searchAttemptsForTesting;
    private long asyncSearchScansForTesting;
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
    private final Set<FactoryRecipeThread> readyLanes = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<FactoryRecipeThread, AsyncSearchRequest> pendingAsyncSearches = new IdentityHashMap<>();
    private final Map<SharedSearchKey, SharedSearchState> sharedSearches = new HashMap<>();
    private long nextAsyncSearchId;
    private List<MachineRecipe> cachedOrderedCandidateSource = List.of();
    private long cachedOrderedCandidateCatalogVersion = Long.MIN_VALUE;
    private List<MachineRecipe> cachedOrderedCandidates = List.of();
    private List<MachineRecipe> cachedIndexedCandidateSource = List.of();
    private long cachedIndexedCandidateCatalogVersion = Long.MIN_VALUE;
    private Set<Item> cachedIndexedInputItems = Set.of();
    private List<MachineRecipe> cachedIndexedCandidates = List.of();
    private @Nullable ResourceLocation cachedCandidateRecipePoolId;
    private @Nullable MachineRecipeCatalog cachedMembershipCatalog;
    private Map<ResourceLocation, MachineRecipe> catalogMembersById = Map.of();
    private int catalogMembershipBuildCountForTesting;
    private final EffectiveRecipeSet.Cache effectiveRecipeCache = new EffectiveRecipeSet.Cache();

    public FactoryTickResult tick(List<MachineRecipe> candidates, long maxParallelism) {
        return tick(candidates, maxParallelism, currentGameTime());
    }

    /** Drops deferred lane work when the owning controller changes execution lifecycle. */
    public void cancelAsyncState() {
        verifiedBaseWait = null;
        releaseStressContributions();
        for (FactoryRecipeThread lane : lanes) {
            lane.cancelAsyncState();
            if (patternStartReservations.remove(lane)) lane.runtime().releasePatternStart();
        }
        startReservations.clear();
        readyLanes.clear();
        pendingAsyncSearches.clear();
        sharedSearches.values().removeIf(state -> state.inFlight);
        dirtyLaneSchedules.addAll(lanes);
        for (FactoryRecipeThread lane : lanes) refreshLaneAccounting(lane);
    }

    public void discardForRecipePoolChange() {
        verifiedBaseWait = null;
        boolean changed = !startReservations.isEmpty()
                || !patternStartReservations.isEmpty() || !readyLanes.isEmpty() || !pendingAsyncSearches.isEmpty();
        for (FactoryRecipeThread lane : lanes) {
            LaneObservation before = observe(lane);
            lane.discardForRecipePoolChange();
            changed |= !matchesObservation(lane, before);
        }
        startReservations.clear();
        patternStartReservations.clear();
        readyLanes.clear();
        pendingAsyncSearches.clear();
        sharedSearches.clear();
        dirtyLaneSchedules.addAll(lanes);
        for (FactoryRecipeThread lane : lanes) refreshLaneAccounting(lane);
        clearCandidateCaches();
        failureDirty = true;
        recomputeFailureIfDirty();
        if (changed) markLaneStateChanged();
    }

    public FactoryTickResult tick(List<MachineRecipe> candidates, long maxParallelism, Runnable onFinished) {
        return tick(candidates, maxParallelism, onFinished, currentGameTime());
    }

    public FactoryTickResult tick(List<MachineRecipe> candidates, long maxParallelism, long gameTime) {
        return tick(candidates, maxParallelism, () -> { }, gameTime);
    }

    public FactoryTickResult tick(List<MachineRecipe> candidates, long maxParallelism, long gameTime, Runnable onFinished) {
        return tick(candidates, maxParallelism, onFinished, gameTime);
    }

    public FactoryTickResult tick(List<MachineRecipe> candidates, long maxParallelism, Runnable onFinished, long gameTime) {
        if (controller == null) return currentTickResult(factoryStateEpoch, false);
        return tick(controller.currentRuntimeSnapshot(), candidates, maxParallelism, gameTime, onFinished);
    }

    public FactoryTickResult tick(ControllerRuntimeSnapshot snapshot, List<MachineRecipe> candidates,
                                  long maxParallelism, long gameTime, Runnable onFinished) {
        verifiedBaseWait = null;
        long initialEpoch = factoryStateEpoch;
        if (paused || controller == null) return currentTickResult(initialEpoch, false);
        currentFinishCallback = onFinished == null ? NO_FINISH_CALLBACK : onFinished;
        currentFinishCandidates = candidates == null ? List.of() : candidates;
        var timings = FactorySearchTrace.tickerOf(controller);
        long from = timings == null ? 0 : System.nanoTime();
        reconcileFinishedLanes();
        if (timings != null) timings.elapsed(Phase.FINISH_READY, from);
        refreshLaneSchedules(snapshot, maxParallelism, gameTime);
        from = timings == null ? 0 : System.nanoTime();
        String blocker = installedLaneBlocker(maxParallelism, gameTime);
        if (timings != null) {
            timings.elapsed(Phase.INSTALLED_GATE, from);
            FactorySearchTrace.of(controller).count(blocker == null ? "installed.hit" : blocker, 1);
        }
        if (blocker == null) {
            for (FactoryRecipeThread lane : scheduledLaneSnapshot(Set.of())) {
                tickLane(lane, snapshot, timings);
                lane.tickIdle(gameTime);
                retireTimedOutLane(lane);
            }
            trimLanesToLimit();
            return currentTickResult(initialEpoch, initialEpoch != factoryStateEpoch);
        }
        if (candidates == null || maxParallelism <= 0L) {
            lanes.forEach(this::stopEmptyLanePrefetch);
        }
        if (!requiresFullTick(maxParallelism, gameTime)) return tickIdleBaseRuntime(initialEpoch);
        from = timings == null ? 0 : System.nanoTime();
        FactorySearchContext context = createSearchContext(snapshot, candidates, maxParallelism, gameTime);
        if (timings != null) timings.elapsed(Phase.SEARCH_CONTEXT, from);
        return tick(context, onFinished, candidates == null ? List.of() : candidates);
    }

    public FactoryTickResult tick(FactorySearchContext context, Runnable onFinished) {
        return tick(context, onFinished, context == null ? List.of() : context.orderedCandidates());
    }

    private FactoryTickResult tick(FactorySearchContext context, Runnable onFinished, List<MachineRecipe> allCandidates) {
        verifiedBaseWait = null;
        if (context == null) throw new IllegalArgumentException("context must not be null");
        long initialEpoch = factoryStateEpoch;
        if (paused || controller == null) return currentTickResult(initialEpoch, false);
        currentFinishCallback = onFinished == null ? NO_FINISH_CALLBACK : onFinished;
        currentFinishCandidates = allCandidates;
        List<MachineRecipe> candidates = nonNullCandidates(allCandidates);
        if (schedulingCandidates.isEmpty() != candidates.isEmpty()) dirtyLaneSchedules.addAll(lanes);
        schedulingCandidates = List.copyOf(candidates);
        schedulingCandidateSource = allCandidates;
        refreshLaneSchedules(context.snapshot(), context.maxParallelism(), context.gameTime());
        laneAdmissionPending = false;
        Set<FactoryRecipeThread> dueLanes = Collections.newSetFromMap(new IdentityHashMap<>());
        dueLanes.addAll(readyLanes);
        readyLanes.clear();
        var pending = pendingAsyncSearches.entrySet().iterator();
        while (pending.hasNext()) {
            var entry = pending.next();
            FactoryRecipeThread lane = entry.getKey();
            AsyncSearchRequest request = entry.getValue();
            if (lane.coreRecipeSetVersion() != request.coreRecipeSetVersion()) {
                cancelSharedSearch(request.sharedKey(), lane);
                pending.remove();
            }
        }
        dueLanes.addAll(activateDueLanes(context.gameTime()));

        if (perThreadParallelLimit != context.maxParallelism()) {
            perThreadParallelLimit = context.maxParallelism();
            markLaneStateChanged();
        }
        long structureVersion = context.snapshot().structure().version();
        long capabilityVersion = context.snapshot().capabilityVersion();
        long modifierVersion = context.snapshot().modifierVersion();
        long componentStateVersion = context.snapshot().stateVersion();
        long gameTime = context.gameTime();
        List<FactoryRecipeThread> laneSnapshot = scheduledLaneSnapshot(dueLanes);
        var timings = FactorySearchTrace.tickerOf(controller);
        boolean hasIdleLane = !searchWaitingLanes.isEmpty();
        for (FactoryRecipeThread lane : laneSnapshot) {
            if (!lane.isStartPending() && !lane.runtime().active()) startReservations.remove(lane);
            if (lane.runtime().active()) startReservations.remove(lane);

            lane.setSearchGameTime(gameTime);
            lane.setSearchContextKey(searchContextKey(context, lane));
            if (tickingLanes.contains(lane) || dueLanes.contains(lane) || readyLanes.contains(lane)
                    || pendingAsyncSearches.containsKey(lane) || patternStartReservations.contains(lane)) {
                tickLane(lane, context.snapshot(), timings);
            }
            if (!pendingAsyncSearches.containsKey(lane) && !patternStartReservations.contains(lane) && lane.isIdle()) {
                hasIdleLane = true;
            }
        }
        Map<ResourceLocation, Integer> activeCounts = activeRecipeCounts;
        trimLanesToLimit();
        if (laneSnapshot.stream().anyMatch(lane -> !laneIndices.containsKey(lane))) {
            laneSnapshot = scheduledLaneSnapshot(dueLanes);
            hasIdleLane = laneSnapshot.stream().anyMatch(lane -> !pendingAsyncSearches.containsKey(lane)
                    && !patternStartReservations.contains(lane) && lane.isIdle());
        }

        Set<FactoryRecipeThread> readyThisTick = Collections.newSetFromMap(new IdentityHashMap<>());
        for (FactoryRecipeThread lane : laneSnapshot) {
            if (readyLanes.remove(lane)) readyThisTick.add(lane);
        }

        boolean asyncSearchTick = controller.activeWorkMode() == MachineWorkMode.ASYNC
                && controller.getLevel() instanceof ServerLevel && controller.resourceDomain() != null
                && context.gameTime() == controller.getLevel().getGameTime();
        if (context.orderedCandidates().isEmpty() || context.maxParallelism() <= 0L) {
            laneSnapshot.forEach(this::stopEmptyLanePrefetch);
        }
        if (controller.activeWorkMode() == MachineWorkMode.ASYNC) {
            if (asyncSearchTick && (hasIdleLane || lanes.size() < laneLimit)) {
                scheduleAsyncSearches(context, laneSnapshot, activeCounts, (ServerLevel) controller.getLevel(),
                        readyThisTick, dueLanes);
            }
        } else if (perThreadParallelLimit > 0L) {
            for (FactoryRecipeThread lane : laneSnapshot) {
                if (patternStartReservations.contains(lane) || !lane.isIdle()) continue;
                if (!dueLanes.contains(lane) && !lane.hasFullSearchPending()) continue;
                if (readyThisTick.contains(lane) && !lane.hasFullSearchPending()) continue;
                if (laneIndices.getOrDefault(lane, laneLimit) >= laneLimit) continue;
                List<MachineRecipe> available = fullSearchCandidates(context, lane);
                if (available.isEmpty() && !searchCandidateScope(context, lane).isEmpty()) continue;
                if (available.isEmpty() && !lane.hasFullSearchPending() && lane.lastRecipeId() == null) {
                    stopEmptyLanePrefetch(lane);
                    continue;
                }
                RecipeSearchContextKey key = searchContextKey(context, lane);
                if (!lane.canSearch(gameTime, key)) continue;
                lane.setSearchGameTime(gameTime);
                lane.setSearchContextKey(key);
                StartResult restarted = lane.tryRestartLastRecipe(context, available, perThreadParallelLimit, structureVersion,
                        capabilityVersion, modifierVersion, componentStateVersion);
                if (restarted.ownsStart()) {
                    reserveStart(lane, true);
                    readyThisTick.remove(lane);
                    continue;
                }
                if (restarted == StartResult.DEFERRED || restarted == StartResult.CANCELLED) continue;
                available = fullSearchCandidates(context, lane);
                searchAttemptsForTesting++;
                reserveStart(lane, searchAndStartRecipe(lane, context, available, structureVersion).ownsStart());
                readyThisTick.remove(lane);
            }
            while (lanes.size() < laneLimit && perThreadParallelLimit > 0) {
                List<MachineRecipe> available = fullSearchCandidates(context, null);
                if (available.isEmpty()) break;
                FactoryRecipeThread lane = FactoryRecipeThread.simple(controller, "factory-" + nextFactoryLaneId++);
                addLane(lane);
                RecipeSearchContextKey key = searchContextKey(context, lane);
                if (!lane.canSearch(gameTime, key)) break;
                lane.setSearchGameTime(gameTime);
                lane.setSearchContextKey(key);
                searchAttemptsForTesting++;
                StartResult started = searchAndStartRecipe(lane, context, available, structureVersion);
                reserveStart(lane, started.ownsStart());
                if (!started.ownsStart()) break;
            }
        }

        Set<FactoryRecipeThread> workedLanes = Collections.newSetFromMap(new IdentityHashMap<>());
        workedLanes.addAll(tickingLanes);
        workedLanes.addAll(readyThisTick);
        workedLanes.addAll(dueLanes);
        for (FactoryRecipeThread lane : workedLanes) {
            lane.tickIdle(gameTime);
            retireTimedOutLane(lane);
        }
        if (cachedActiveLaneCount == 0 && startReservations.isEmpty()) {
            tickIdleBaseRuntime(initialEpoch);
        }
        trimLanesToLimit();
        recomputeFailureIfDirty();
        int activeLaneCount = activeLaneCount();
        return new FactoryTickResult(activeLaneCount, failure,
                initialEpoch != factoryStateEpoch, initialEpoch != factoryStateEpoch);
    }

    private StartResult searchAndStartRecipe(FactoryRecipeThread lane, FactorySearchContext context,
                                             List<MachineRecipe> candidates, long structureVersion) {
        SharedSearchKey key = sharedSearchKey(context, lane);
        if (!tryAcquireSharedSearch(key, lane, context.gameTime())) return StartResult.DEFERRED;
        var trace = FactorySearchTrace.of(controller);
        long start = trace == null ? 0 : System.nanoTime();
        FactoryRecipeThread.SearchStartOutcome outcome = lane.searchAndStartRecipeDetailed(context, candidates, structureVersion);
        if (trace != null) {
            trace.searchStarted();
            trace.count("syncSearch", 1);
            trace.count("syncCandidates", candidates.size());
            trace.count("syncResult." + outcome.startResult(), 1);
            trace.timing("syncSearch", start);
        }
        shareEquivalentFailure(key, lane, context, candidates, outcome.searchResult(), outcome.startResult());
        completeSharedSearch(key, lane, outcome.startResult());
        return outcome.startResult();
    }

    private void scheduleAsyncSearches(FactorySearchContext context, List<FactoryRecipeThread> laneSnapshot,
                                        Map<ResourceLocation, Integer> activeCounts, ServerLevel level,
                                        Set<FactoryRecipeThread> finishedThisTick, Set<FactoryRecipeThread> dueLanes) {
        asyncSearchScansForTesting++;
        if (context.maxParallelism() <= 0L) return;
        for (FactoryRecipeThread lane : laneSnapshot) {
            if (!dueLanes.contains(lane) && !lane.hasFullSearchPending()) continue;
            if (finishedThisTick.contains(lane) && !dueLanes.contains(lane)
                    && !lane.hasFullSearchPending()) continue;
            var trace = FactorySearchTrace.of(controller);
            if (trace != null) trace.count(dueLanes.contains(lane) ? "schedule.due" : "schedule.pending", 1);
            scheduleAsyncSearch(context, lane, level);
        }
        if (lanes.size() >= laneLimit || activeCounts.isEmpty() && startReservations.isEmpty()
                && patternStartReservations.isEmpty()) return;
        // One unrestricted idle lane owns discovery (including its failure backoff).
        // Only admit siblings once the worker has returned a usable recipe.
        for (FactoryRecipeThread lane : lanes) {
            if (!lane.isCoreThread() && lane.isIdle() && !patternStartReservations.contains(lane)
                    && (lane.lastRecipeId() == null || pendingAsyncSearches.containsKey(lane))) return;
        }
        var timings = FactorySearchTrace.tickerOf(controller);
        long from = timings == null ? 0 : System.nanoTime();
        boolean noCandidate = !hasAdmissionCandidate(context);
        if (timings != null) timings.elapsed(Phase.ADMISSION_QUOTA_SCAN, from);
        if (noCandidate) return;
        FactoryRecipeThread probe = FactoryRecipeThread.simple(controller, "factory-" + nextFactoryLaneId++);
        addLane(probe);
        var trace = FactorySearchTrace.of(controller);
        if (trace != null) trace.count("schedule.newLane", 1);
        scheduleAsyncSearch(context, probe, level);
    }

    private void stopEmptyLanePrefetch(FactoryRecipeThread lane) {
        if (lane.isIdle() && !pendingAsyncSearches.containsKey(lane) && !patternStartReservations.contains(lane)) {
            lane.runtime().stopEnergyPrefetch();
        }
    }

    private boolean scheduleAsyncSearch(FactorySearchContext context, FactoryRecipeThread lane,
                                        ServerLevel level) {
        int index = laneIndices.getOrDefault(lane, -1);
        if (index < 0 || index >= laneLimit || pendingAsyncSearches.containsKey(lane)
                || patternStartReservations.contains(lane) || !lane.isIdle()) {
            return false;
        }
        RecipeSearchContextKey key = searchContextKey(context, lane);
        SharedSearchKey sharedKey = sharedSearchKey(key, lane);
        if (!lane.canSearch(context.gameTime(), key)) return false;
        if (lane.lastRecipeId() == null && sharedSearchUnavailable(sharedKey, lane, context.gameTime())) return false;
        List<MachineRecipe> candidates = fullSearchCandidates(context, lane);
        if (candidates.isEmpty()) {
            if (!searchCandidateScope(context, lane).isEmpty()) return false;
            StartResult restart = lane.tryRestartLastRecipe(context, candidates, perThreadParallelLimit,
                    context.snapshot().structure().version(), context.snapshot().capabilityVersion(),
                    context.snapshot().modifierVersion(), context.snapshot().stateVersion());
            if (restart == StartResult.DEFERRED || restart == StartResult.CANCELLED) return false;
            if (lane.hasFullSearchPending()) {
                searchAttemptsForTesting++;
                var trace = FactorySearchTrace.of(controller);
                if (trace != null) trace.searchStarted();
                reserveStart(lane, lane.searchAndStartRecipe(context, List.of(), context.snapshot().structure().version()).ownsStart());
            }
            stopEmptyLanePrefetch(lane);
            return false;
        }
        StartResult restart = lane.tryRestartLastRecipe(context, candidates, perThreadParallelLimit,
                context.snapshot().structure().version(), context.snapshot().capabilityVersion(),
                context.snapshot().modifierVersion(), context.snapshot().stateVersion());
        if (restart.ownsStart()) {
            reserveStart(lane, true);
            markLaneStateChanged();
            return false;
        }
        if (restart == StartResult.DEFERRED || restart == StartResult.CANCELLED) return false;
        candidates = fullSearchCandidates(context, lane);
        if (!tryAcquireSharedSearch(sharedKey, lane, context.gameTime())) return false;
        WorkerSearchRequest workerRequest;
        long coreRecipeSetVersion = lane.coreRecipeSetVersion();
        long lifecycleEpoch = controller.lifecycleEpoch();
        long searchId = ++nextAsyncSearchId;
        var trace = FactorySearchTrace.of(controller);
        long start = trace == null ? 0 : System.nanoTime();
        if (trace != null) {
            trace.searchStarted();
            trace.count("asyncPrepare", 1);
            trace.count("restartBeforeSearch." + restart, 1);
            trace.count("asyncCandidates", candidates.size());
            trace.enterPreparation();
        }
        try {
            workerRequest = captureWorkerSearch(context, candidates, lane.laneId(), searchId);
        } catch (RuntimeException exception) {
            if (coreRecipeSetVersion != lane.coreRecipeSetVersion() || lifecycleEpoch != controller.lifecycleEpoch()) {
                cancelSharedSearch(sharedKey, lane);
                return false;
            }
            searchAttemptsForTesting++;
            StartResult started = lane.startSearchResult(context, candidates, context.snapshot().structure().version(),
                    new FactoryRecipeThread.SearchResult(null, exception, false));
            reserveStart(lane, started.ownsStart());
            completeSharedSearch(sharedKey, lane, started);
            return false;
        } finally {
            if (trace != null) {
                trace.leavePreparation();
                var timings = FactorySearchTrace.tickerOf(controller);
                if (timings != null) timings.elapsed(Phase.ASYNC_PREPARE, start);
                trace.timing("mainPrepare", start);
            }
        }
        if (coreRecipeSetVersion != lane.coreRecipeSetVersion() || lifecycleEpoch != controller.lifecycleEpoch()) {
            cancelSharedSearch(sharedKey, lane);
            return false;
        }
        AsyncSearchRequest request = new AsyncSearchRequest(context, candidates, searchId,
                coreRecipeSetVersion, sharedKey, workerRequest);
        MachineAsyncCoordinator.TaskKey taskKey = new MachineAsyncCoordinator.TaskKey(controller.getBlockPos(),
                level.getGameTime(), MachineWorkMode.ASYNC, "factory-search/" + lane.laneId(), lifecycleEpoch);
        verifiedBaseWait = null;
        pendingAsyncSearches.put(lane, request);
        MachineAsyncCoordinator.SubmissionResult submission = MachineAsyncCoordinator.get(level).submitDetailed(taskKey,
                workerRequest.continuation,
                this::executeAsyncSearchStep,
                new MachineAsyncCoordinator.TaskHooks(
                        () -> taskKey.lifecycleEpoch() == controller.lifecycleEpoch()
                                && pendingAsyncSearches.get(lane) == request
                                && lane.coreRecipeSetVersion() == request.coreRecipeSetVersion(),
                        (ignored, outcome) -> {
                            if (!(outcome instanceof MachineAsyncCoordinator.TaskOutcome.Succeeded)
                                    && pendingAsyncSearches.get(lane) == request) {
                                boolean current = taskKey.lifecycleEpoch() == controller.lifecycleEpoch()
                                        && asyncSearchStillValid(lane, request, request.context().catalogVersion());
                                removePendingSearch(lane, request);
                                if (current && outcome instanceof MachineAsyncCoordinator.TaskOutcome.Failed failed) {
                                    StartResult started = lane.startSearchResult(request.context(), request.candidates(),
                                            request.context().snapshot().structure().version(),
                                            new FactoryRecipeThread.SearchResult(null, new RuntimeException(failed.cause()), false));
                                    completeSharedSearch(request.sharedKey(), lane, started);
                                    refreshLaneAccounting(lane);
                                } else {
                                    cancelSharedSearch(request.sharedKey(), lane);
                                }
                            }
                        }));
        if (submission != MachineAsyncCoordinator.SubmissionResult.ACCEPTED) {
            removePendingSearch(lane, request);
            cancelSharedSearch(sharedKey, lane);
            return false;
        }
        if (coreRecipeSetVersion == lane.coreRecipeSetVersion() && lifecycleEpoch == controller.lifecycleEpoch()) {
            lane.onFullSearchResult(StartResult.PENDING);
        }
        searchAttemptsForTesting++;
        return true;
    }

    private MainThreadStep.Result executeAsyncSearchStep(MachineAsyncCoordinator.TaskKey taskKey, MainThreadStep step) {
        String laneId;
        long catalogVersion;
        long searchId;
        if (step instanceof MainThreadStep.FactorySearch completed) {
            laneId = completed.laneId();
            catalogVersion = completed.catalogVersion();
            searchId = completed.searchId();
        } else if (step instanceof MainThreadStep.RecipeSearchProofStep proof) {
            laneId = proof.laneId();
            catalogVersion = proof.catalogVersion();
            searchId = proof.searchId();
        } else return MainThreadStep.Result.failure(new IllegalArgumentException("Unexpected factory async step"));
        FactoryRecipeThread lane = lanes.stream().filter(candidate -> candidate.laneId().equals(laneId))
                .findFirst().orElse(null);
        AsyncSearchRequest request = lane == null ? null : pendingAsyncSearches.get(lane);
        if (lane == null || request == null || request.searchId() != searchId
                || taskKey.lifecycleEpoch() != controller.lifecycleEpoch()
                || !asyncSearchStillValid(lane, request, catalogVersion)) {
            if (lane != null && request != null && request.searchId() == searchId) {
                removePendingSearch(lane, request);
                cancelSharedSearch(request.sharedKey(), lane);
            }
            return MainThreadStep.Result.failure(new IllegalStateException("Factory async search became stale"));
        }
        if (step instanceof MainThreadStep.RecipeSearchProofStep proof) {
            var trace = FactorySearchTrace.of(controller);
            long start = trace == null ? 0 : System.nanoTime();
            RecipeSearchProof.Result evidence = request.workerRequest().request.prove(proof.request(), lane.runtime());
            if (trace != null) {
                trace.count("mainProof", 1);
                trace.timing("proof." + proof.request().reason(), start);
            }
            if (!asyncSearchStillValid(lane, request, catalogVersion)) {
                removePendingSearch(lane, request);
                cancelSharedSearch(request.sharedKey(), lane);
                return MainThreadStep.Result.failure(new IllegalStateException("Factory recipe proof became stale"));
            }
            return MainThreadStep.Result.value(evidence);
        }
        ServerLevel level = (ServerLevel) controller.getLevel();
        var completedTrace = FactorySearchTrace.of(controller);
        if (completedTrace != null) completedTrace.worker(request.workerRequest().continuation.completedCost());
        StructureClaimRegistry.ResourceDomain domain = controller.resourceDomain();
        if (domain == null) {
            removePendingSearch(lane, request);
            cancelSharedSearch(request.sharedKey(), lane);
            return MainThreadStep.Result.failure(new IllegalStateException("Factory search lost its resource domain"));
        }
        SharedIoCoordinator.get(level).enqueue(new SharedIoCoordinator.TickRequest(domain,
                new SharedIoCoordinator.LaneKey(controller.getBlockPos(), lane.laneId()),
                request.context().snapshot().structure().version(), request.context().snapshot().stateVersion(), () -> {
                    if (!removePendingSearch(lane, request)) return false;
                    Map<ResourceLocation, Integer> activeCounts = activeRecipeCounts();
                    if (lane.coreRecipeSetVersion() != request.coreRecipeSetVersion()) {
                        cancelSharedSearch(request.sharedKey(), lane);
                        return false;
                    }
                    List<MachineRecipe> available = filterAvailableCandidates(
                            lane.candidatesFor(request.candidates(), catalogVersion), activeCounts);
                    FactoryRecipeThread.SearchResult result = request.workerRequest().result();
                    if (result == null || result.result() != null && result.result().success()
                            && !available.contains(result.result().recipe())) {
                        cancelSharedSearch(request.sharedKey(), lane);
                        return false;
                    }
                    StartResult started = lane.startSearchResult(request.context(), available,
                            request.context().snapshot().structure().version(), result);
                    var trace = FactorySearchTrace.of(controller);
                    if (trace != null) trace.count("asyncOwnerResult." + started, 1);
                    reserveStart(lane, started.ownsStart());
                    admitEquivalentLanes(lane, request, result, started);
                    // An installed lane can take the tick fast path. Give other recipes a chance
                    // to start even when the matched recipe already filled its own quota.
                    if (started.ownsStart() && lanes.size() < laneLimit
                            && hasAdmissionCandidate(request.context())) laneAdmissionPending = true;
                    shareEquivalentFailure(lane, request, result, started);
                    completeSharedSearch(request.sharedKey(), lane, started);
                    return true;
                }, () -> validateAsyncSearchRequest(lane, request, catalogVersion, taskKey, level),
                () -> controller.currentStructureSnapshot().version(),
                () -> controller.componentRuntime().stateVersion(), catalogVersion,
                this::currentCatalogVersion, () -> MachineAsyncCoordinator.get(level).resume(taskKey)));
        return MainThreadStep.Result.pending();
    }

    private boolean validateAsyncSearchRequest(FactoryRecipeThread lane, AsyncSearchRequest request, long catalogVersion,
                                               MachineAsyncCoordinator.TaskKey taskKey, ServerLevel level) {
        boolean valid = taskKey.lifecycleEpoch() == controller.lifecycleEpoch()
                && asyncSearchStillValid(lane, request, catalogVersion);
        if (!valid) {
            removePendingSearch(lane, request);
            cancelSharedSearch(request.sharedKey(), lane);
            MachineAsyncCoordinator.get(level).resume(taskKey);
        }
        return valid;
    }

    private void admitEquivalentLanes(FactoryRecipeThread owner, AsyncSearchRequest request,
                                      FactoryRecipeThread.SearchResult searchResult, StartResult ownerResult) {
        if (!ownerResult.ownsStart() || searchResult.result() == null || !searchResult.result().success()) return;
        for (FactoryRecipeThread lane : List.copyOf(lanes)) {
            if (lane == owner || lane.lastRecipeId() != null || !equivalentContext(request, lane)) continue;
            if (!startEquivalentLane(lane, request, searchResult)) break;
        }
        // A queued probe may share its verified match once a lane is already running.
        // Do not fan out the very first, still uncommitted base start.
        if (owner.isCoreThread() || ownerResult != StartResult.STARTED && cachedActiveLaneCount == 0) return;
        MachineRecipe recipe = searchResult.result().recipe();
        while (lanes.size() < laneLimit
                && activeRecipeCountFor(recipe.id()) < recipeThreadLimit(recipe)) {
            FactoryRecipeThread lane = FactoryRecipeThread.simple(controller, "factory-" + nextFactoryLaneId++);
            addLane(lane);
            if (startEquivalentLane(lane, request, searchResult)) continue;
            if (lane.isIdle() && !lane.isStartPending()) removeLane(lane);
            break;
        }
    }

    private void shareEquivalentFailure(FactoryRecipeThread owner, AsyncSearchRequest request,
                                        FactoryRecipeThread.SearchResult searchResult, StartResult ownerResult) {
        shareEquivalentFailure(request.sharedKey(), owner, request.context(), request.candidates(), searchResult, ownerResult);
    }

    private void shareEquivalentFailure(SharedSearchKey key, FactoryRecipeThread owner, FactorySearchContext context,
                                        List<MachineRecipe> candidates, @Nullable FactoryRecipeThread.SearchResult searchResult,
                                        StartResult ownerResult) {
        if (searchResult == null || ownerResult != StartResult.FAILED && ownerResult != StartResult.NO_MATCH) return;
        for (FactoryRecipeThread lane : List.copyOf(lanes)) {
            if (lane == owner || lane.lastRecipeId() != null || !key.equals(sharedSearchKey(context, lane))
                    || !lane.isIdle() || lane.isStartPending() || pendingAsyncSearches.containsKey(lane)
                    || patternStartReservations.contains(lane)) continue;
            List<MachineRecipe> available = filterAvailableCandidates(
                    lane.candidatesFor(candidates, context.catalogVersion()), activeRecipeCounts);
            if (available.isEmpty()) continue;
            lane.startSearchResult(context, available, context.snapshot().structure().version(), searchResult);
            refreshLaneAccounting(lane);
        }
    }

    private boolean equivalentContext(AsyncSearchRequest request, FactoryRecipeThread lane) {
        return request.sharedKey().equals(sharedSearchKey(request.context(), lane));
    }

    private boolean startEquivalentLane(FactoryRecipeThread lane, AsyncSearchRequest request,
                                        FactoryRecipeThread.SearchResult searchResult) {
        int index = laneIndices.getOrDefault(lane, -1);
        if (index < 0 || index >= laneLimit || !lane.isIdle() || lane.isStartPending()
                || pendingAsyncSearches.containsKey(lane) || patternStartReservations.contains(lane)
                || !equivalentContext(request, lane)) return false;
        List<MachineRecipe> available = filterAvailableCandidates(
                lane.candidatesFor(request.candidates(), request.context().catalogVersion()), activeRecipeCounts);
        if (!available.contains(searchResult.result().recipe())) return false;
        StartResult started = lane.startSearchResult(request.context(), available,
                request.context().snapshot().structure().version(), searchResult);
        reserveStart(lane, started.ownsStart());
        return started.ownsStart();
    }

    private boolean removePendingSearch(FactoryRecipeThread lane, AsyncSearchRequest request) {
        if (!pendingAsyncSearches.remove(lane, request)) return false;
        if (laneIndices.containsKey(lane)) markLaneScheduleChanged(lane);
        return true;
    }

    private boolean asyncSearchStillValid(FactoryRecipeThread lane, AsyncSearchRequest request, long catalogVersion) {
        if (controller == null || controller.isRedstonePaused() || !laneIndices.containsKey(lane) || !lane.isIdle()
                || pendingAsyncSearches.get(lane) != request || catalogVersion != request.context().catalogVersion()
                || catalogVersion != currentCatalogVersion()
                || lane.coreRecipeSetVersion() != request.coreRecipeSetVersion()) return false;
        ControllerRuntimeSnapshot current = controller.executionRuntimeSnapshot();
        return current.structure().version() == request.context().snapshot().structure().version()
                && current.capabilityVersion() == request.context().snapshot().capabilityVersion()
                && current.modifierVersion() == request.context().snapshot().modifierVersion()
                && current.stateVersion() == request.context().snapshot().stateVersion()
                && current.upgradeContentRevision() == request.context().snapshot().upgradeContentRevision()
                && current.maxParallelism() == request.context().snapshot().maxParallelism()
                && request.workerRequest().request.snapshotValues().stamp().semanticsCurrent()
                && (request.workerRequest().request.snapshotValues().stamp().routing() < 0L
                    || controller.componentRuntime().inputRoutingRevision()
                    == request.workerRequest().request.snapshotValues().stamp().routing());
    }

    private long currentCatalogVersion() {
        return RecipeRegistry.catalogForPool(controller.currentRecipePoolId()).version();
    }

    private WorkerSearchRequest captureWorkerSearch(FactorySearchContext context,
                                                     List<MachineRecipe> candidates, String laneId, long searchId) {
        return new WorkerSearchRequest(AsyncRequirementPlanner.captureRecipeSearch(context.snapshot(), candidates,
                context.maxParallelism(), context.capabilitySnapshot(), context.modifiers(),
                context.catalogVersion(), effectiveRecipeCache), laneId, context.catalogVersion(), searchId);
    }

    private record AsyncSearchRequest(FactorySearchContext context, List<MachineRecipe> candidates,
                                      long searchId, long coreRecipeSetVersion,
                                      SharedSearchKey sharedKey, WorkerSearchRequest workerRequest) {
    }

    /** Keeps source references on the owner side; the shared continuation contains only planner values. */
    private static final class WorkerSearchRequest {
        private final AsyncRequirementPlanner.RecipeSearchRequest request;
        private final RecipeSearchContinuation continuation;

        private WorkerSearchRequest(AsyncRequirementPlanner.RecipeSearchRequest request, String laneId,
                                    long catalogVersion, long searchId) {
            this.request = request;
            continuation = new RecipeSearchContinuation(request.snapshotValues(), laneId, catalogVersion, searchId);
        }

        private @Nullable FactoryRecipeThread.SearchResult result() {
            var outcome = continuation.outcome();
            if (outcome == null) return null;
            AsyncRequirementPlanner.RecipeSearchResult result = request.result(outcome);
            return new FactoryRecipeThread.SearchResult(result.result(), result.failure(), false, request.livePrefetchSearch());
        }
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
            dirtyLaneSchedules.addAll(lanes);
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
        FactorySearchTrace.called(controller, Method.hostedLanesCurrent);
        if (lanes.isEmpty() || syncedCoreMachine != machine) return false;
        ResourceLocation pool = controller.currentRecipePoolId();
        return coreCatalogVersion == RecipeRegistry.catalogForPool(pool).version()
                && Objects.equals(syncedCoreRecipePoolId, pool);
    }

    public boolean ensureBaseLane(MachineControllerBlockEntity controller) {
        FactorySearchTrace.called(controller, Method.ensureBaseLane);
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
        dirtyLaneSchedules.addAll(lanes);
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

    public void wakeSearches(ResourceAvailabilityNotifier.Reason reason, @Nullable Object resource) {
        if (reason == null) return;
        for (FactoryRecipeThread lane : List.copyOf(searchWaitingLanes)) {
            wakeMatcherChecksForTesting++;
            if (!lane.matchesAvailability(reason, resource)) continue;
            // A ready lane need not receive duplicate notifications before its next search.
            searchWaitingLanes.remove(lane);
            lane.wakeSearch();
        }
    }

    long schedulingChecksForTesting() { return schedulingChecksForTesting; }

    long laneTicksForTesting() { return laneTicksForTesting; }

    long laneProjectionsForTesting() { return laneProjectionsForTesting; }

    long wakeMatcherChecksForTesting() { return wakeMatcherChecksForTesting; }

    public long searchAttemptsForTesting() {
        return searchAttemptsForTesting;
    }

    long asyncSearchScansForTesting() {
        return asyncSearchScansForTesting;
    }

    public long stateEpoch() {
        return factoryStateEpoch;
    }

    public int activeLaneCount() {
        return cachedActiveLaneCount;
    }

    public List<MachineRecipe> availableCandidates(List<MachineRecipe> candidates) {
        if (controller == null || candidates == null || candidates.isEmpty()) return List.of();
        ControllerRuntimeSnapshot snapshot = controller.currentRuntimeSnapshot();
        Machine machine = snapshot.structure().machine() == null
                ? snapshot.structure().configuredMachine() : snapshot.structure().machine();
        List<MachineRecipe> machineCandidates = candidatesForPool(nonNullCandidates(candidates),
                controller.currentRecipePoolId());
        return filterAvailableCandidates(machineCandidates, activeRecipeCounts());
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
        cachedSnapshot = new FactorySnapshot(false, cachedActiveLaneCount > 0, snapshotLanes, laneLimit,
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
        pendingAsyncSearches.clear();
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
            if (!lane.isIdle() || lane.isStartPending() || pendingAsyncSearches.containsKey(lane)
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
        return used < recipeThreadLimit(recipe);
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
        if (reservation == null) {
            if (controller.getLevel() instanceof ServerLevel level) {
                SharedIoCoordinator.get(level).forgetExecutionLane(lane.runtime(), lane.laneId());
            }
            return null;
        }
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
        long maxParallelism = controller.currentRuntimeSnapshot().maxParallelism();
        List<PatternLane> reservations = new ArrayList<>();
        long remaining = requestedParallelism;
        while (remaining > 0L) {
            PatternLane reservation = reservePatternStart(recipe, Math.min(remaining, maxParallelism), requestCapabilities, requestSource);
            if (reservation == null) {
                reservations.forEach(this::releasePatternStart);
                return List.of();
            }
            reservations.add(reservation);
            remaining -= reservation.preparedStart().plan().parallelism();
        }
        return List.copyOf(reservations);
    }

    public void releasePatternStart(PatternLane reservation) {
        if (reservation == null) return;
        for (FactoryRecipeThread lane : lanes) {
            if (lane.runtime() != reservation.runtime()) continue;
            if (!lane.runtime().releasePatternStart(reservation.preparedStart())) return;
            patternStartReservations.remove(lane);
            if (!lane.runtime().active() && controller.getLevel() instanceof ServerLevel level) {
                SharedIoCoordinator.get(level).releaseExecutionReservation(lane.runtime(), lane.laneId());
            }
            refreshLaneAccounting(lane);
            markLaneStateChanged();
            return;
        }
    }

    public boolean setLaneLimit(int laneLimit) {
        FactorySearchTrace.called(controller, Method.setLaneLimit);
        int normalized = Math.min(MAX_LANES, Math.max(1, laneLimit));
        if (this.laneLimit == normalized) return false;
        if (normalized > this.laneLimit && lanes.size() < normalized) laneAdmissionPending = true;
        this.laneLimit = normalized;
        dirtyLaneSchedules.addAll(lanes);
        allSnapshotsDirty = true;
        markLaneStateChanged();
        trimLanesToLimit();
        return true;
    }

    private void trimLanesToLimit() {
        while (lanes.size() > this.laneLimit) {
            FactoryRecipeThread removed = lanes.stream()
                    .filter(lane -> !lane.isBaseThread())
                    .filter(lane -> !lane.runtime().active() && !lane.isStartPending()
                            && !patternStartReservations.contains(lane))
                    .min(Comparator.comparingLong(lane -> lane.runtime().parallelism()))
                    .orElse(null);
            if (removed == null) break;
            removeLane(removed);
        }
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
        readyLanes.clear();
        pendingAsyncSearches.clear();
        sharedSearches.clear();
        coreCatalogVersion = Long.MIN_VALUE;
        allLaneSchedulesDirty = true;
        schedulingCandidateSource = null;
        syncedCoreMachine = null;
        checkedRetryCapacity = null;
        verifiedBaseWait = null;
        syncedCoreRecipePoolId = null;
        clearCandidateCaches();
        if (changed && lanes.isEmpty()) markLaneStateChanged();
    }

    private void clearCandidateCaches() {
        exhaustedAdmission = null;
        cachedOrderedCandidateSource = List.of();
        cachedOrderedCandidateCatalogVersion = Long.MIN_VALUE;
        cachedOrderedCandidates = List.of();
        cachedIndexedCandidateSource = List.of();
        cachedIndexedCandidateCatalogVersion = Long.MIN_VALUE;
        cachedIndexedInputItems = Set.of();
        cachedIndexedCandidates = List.of();
        cachedCandidateRecipePoolId = null;
        cachedMembershipCatalog = null;
        catalogMembersById = Map.of();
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
        ControllerRuntimeSnapshot current = controller.currentRuntimeSnapshot();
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
        for (FactoryRecipeThread lane : lanes) {
            RecipeSearchContextKey key = currentSearchContextKey(lane);
            if (lane.searchFailureKey() != null && !lane.searchFailureKey().equals(key)) {
                lane.clearSearchFailure();
            }
        }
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

    public FactorySearchContext createSearchContext(ControllerRuntimeSnapshot snapshot,
                                                    List<MachineRecipe> candidates,
                                                     long maxParallelism, long gameTime) {
        fullSearchContexts++;
        var trace = FactorySearchTrace.of(controller);
        long start = trace == null ? 0 : System.nanoTime();
        ResourceLocation recipePoolId = controller.currentRecipePoolId();
        MachineRecipeCatalog catalog = RecipeRegistry.catalogForPool(recipePoolId);
        if (!Objects.equals(cachedCandidateRecipePoolId, recipePoolId)) {
            clearCandidateCaches();
            cachedCandidateRecipePoolId = recipePoolId;
        }
        List<MachineRecipe> candidateSnapshot = candidates == catalog.recipes() ? candidates
                : candidatesForPool(nonNullCandidates(candidates), recipePoolId);
        List<MachineRecipe> ordered = orderedCandidates(candidateSnapshot, catalog);
        Set<Item> inputItems = null;
        if (!ordered.isEmpty() && catalog.inputIndex().hasExactItemCandidates()) {
            long readStart = trace == null ? 0 : System.nanoTime();
            inputItems = currentInputItems();
            if (trace != null) trace.timing("inputIndexRead", readStart);
            if (inputItems != null) {
                long filterStart = trace == null ? 0 : System.nanoTime();
                if (candidateSnapshot == catalog.recipes() || candidatesBelongToCatalog(candidateSnapshot, catalog)) {
                    ordered = filterIndexedCandidates(ordered, catalog, inputItems);
                }
                if (trace != null) trace.timing("inputIndexFilter", filterStart);
            }
        }
        if (trace != null) {
            trace.count("context", 1);
            trace.count("poolCandidates", candidateSnapshot.size());
            trace.count("indexedCandidates", ordered.size());
            trace.contextShape(maxParallelism, inputItems == null ? -1 : inputItems.size(), candidateSnapshot.size(), ordered.size());
            trace.timing("context", start);
        }
        return new FactorySearchContext(snapshot, ordered, controller.componentRuntime().capabilitySnapshot(),
                controller.componentRuntime().modifierList(), catalog.version(),
                controller.resourceAvailabilityEpoch(), maxParallelism, gameTime);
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

    private List<MachineRecipe> orderedCandidates(List<MachineRecipe> candidates, MachineRecipeCatalog catalog) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        if (candidates.equals(catalog.recipes())) return catalog.orderedRecipes();
        if (cachedOrderedCandidateCatalogVersion == catalog.version()
                && cachedOrderedCandidateSource.equals(candidates)) {
            return cachedOrderedCandidates;
        }
        List<MachineRecipe> ordered;
        if (candidatesBelongToCatalog(candidates, catalog)) {
            Set<ResourceLocation> selected = candidates.stream().map(MachineRecipe::id).collect(Collectors.toSet());
            ordered = catalog.orderedRecipes().stream().filter(recipe -> selected.contains(recipe.id())).toList();
            if (ordered.size() == catalog.orderedRecipes().size()) ordered = catalog.orderedRecipes();
        } else {
            ordered = candidates.stream()
                    .sorted(Comparator.comparingInt(MachineRecipe::priority)
                            .thenComparing(Comparator.comparingInt(MachineRecipe::inputRequirementCount).reversed())
                            .thenComparing(MachineRecipe::id))
                    .toList();
        }
        cachedOrderedCandidateSource = List.copyOf(candidates);
        cachedOrderedCandidateCatalogVersion = catalog.version();
        cachedOrderedCandidates = List.copyOf(ordered);
        return cachedOrderedCandidates;
    }

    private List<MachineRecipe> filterIndexedCandidates(List<MachineRecipe> ordered,
                                                        MachineRecipeCatalog catalog,
                                                        Set<Item> inputItems) {
        if (ordered.isEmpty()) return ordered;
        if (cachedIndexedCandidateCatalogVersion == catalog.version()
                && cachedIndexedCandidateSource.equals(ordered)
                && cachedIndexedInputItems.equals(inputItems)) {
            return cachedIndexedCandidates;
        }
        Set<MachineRecipe> indexed = new LinkedHashSet<>(catalog.inputIndex().candidates(inputItems));
        boolean filteringRequired = false;
        for (MachineRecipe recipe : ordered) {
            if (!indexed.contains(recipe)) {
                filteringRequired = true;
                break;
            }
        }
        List<MachineRecipe> filtered = filteringRequired
                ? ordered.stream().filter(indexed::contains).toList()
                : ordered;
        cachedIndexedCandidateSource = List.copyOf(ordered);
        cachedIndexedCandidateCatalogVersion = catalog.version();
        cachedIndexedInputItems = Set.copyOf(inputItems);
        cachedIndexedCandidates = filtered;
        return filtered;
    }

    private boolean candidatesBelongToCatalog(List<MachineRecipe> candidates, MachineRecipeCatalog catalog) {
        if (candidates == null) return false;
        if (candidates.isEmpty()) return true;
        if (cachedMembershipCatalog != catalog) {
            Map<ResourceLocation, MachineRecipe> members = new HashMap<>();
            for (MachineRecipe recipe : catalog.orderedRecipes()) members.put(recipe.id(), recipe);
            catalogMembersById = Map.copyOf(members);
            cachedMembershipCatalog = catalog;
            catalogMembershipBuildCountForTesting++;
        }
        return candidates.stream().allMatch(candidate -> candidate != null
                && candidate.equals(catalogMembersById.get(candidate.id())));
    }

    int catalogMembershipBuildCountForTesting() { return catalogMembershipBuildCountForTesting; }

    private @Nullable Set<Item> currentInputItems() {
        Set<Item> items = new LinkedHashSet<>();
        boolean supported = false;
        for (MachineCapability capability : controller.componentRuntime().capabilities()) {
            if (capability == null || !capability.directions().supports(IOType.INPUT)) continue;
            IItemHandler handler = capability.facet(cn.howxu.mmcr.api.capability.facet.ItemHandlerFacet.class)
                    .map(cn.howxu.mmcr.api.capability.facet.ItemHandlerFacet::itemHandler).orElse(null);
            if (handler == null) continue;
            supported = true;
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                if (!handler.getStackInSlot(slot).isEmpty()) items.add(handler.getStackInSlot(slot).getItem());
            }
        }
        return supported && !items.isEmpty() ? items : null;
    }

    private RecipeSearchContextKey currentSearchContextKey(FactoryRecipeThread lane) {
        return currentSearchContextKey(controller.currentRuntimeSnapshot(), lane);
    }

    private RecipeSearchContextKey currentSearchContextKey(ControllerRuntimeSnapshot snapshot,
                                                            FactoryRecipeThread lane) {
        return new RecipeSearchContextKey(snapshot.structure().version(), snapshot.capabilityVersion(),
                snapshot.modifierVersion(), snapshot.stateVersion(),
                RecipeRegistry.catalogForPool(controller.currentRecipePoolId()).version(),
                lane.searchResourceEpoch(controller.resourceAvailabilityEpoch()),
                lane.coreRecipeSetVersion());
    }

    /** Reuse an installed retry deadline, never a cached answer about available inputs. */
    public @Nullable FactoryTickResult tryWaitForBaseRetry(long gameTime) {
        verifiedBaseWait = null;
        if (controller == null || paused || laneLimit != 1 || lanes.size() != 1 || failureDirty
                || allLaneSchedulesDirty || !dirtyLaneSchedules.isEmpty() || cachedActiveLaneCount != 0
                || !pendingAsyncSearches.isEmpty() || !patternPreparations.isEmpty() || !patternStartReservations.isEmpty()
                || schedulingWorkMode != controller.activeWorkMode()) return null;
        var timings = FactorySearchTrace.tickerOf(controller);
        long from = timings == null ? 0 : System.nanoTime();
        // Resolving a removed pool may discard work; resolve it before reading the lane.
        ResourceLocation pool = controller.currentRecipePoolId();
        if (timings != null) from = timings.lap(Phase.WAIT_POOL, from);
        if (!Objects.equals(pool, syncedCoreRecipePoolId) || !Objects.equals(pool, schedulingRecipePoolId)
                || lanes.isEmpty()) return null;
        FactoryRecipeThread base = lanes.getFirst();
        RecipeSearchContextKey key = base.searchFailureKey();
        LaneDeadline deadline = scheduledDeadlines.get(base);
        if (!base.isBaseThread() || !base.isIdle() || key == null || base.nextSearchTick() <= gameTime
                || deadline == null || deadline.gameTime() <= gameTime || !base.runtime().idleTickKnownEmpty()
                || laneFailures.get(base) != base.runtime().failure()) return null;

        if (timings != null) from = timings.lap(Phase.WAIT_DEADLINE, from);
        // Use live bindings: a script, a pool reload or a capacity edit can intervene between real ticks.
        Machine machine = syncedCoreMachine;
        if (machine == null || !controller.executionStructureCurrent(machine, key.structureVersion())
                || !machine.hasFactory() || !(machine.behavior() instanceof RecipeBehavior)
                || key.coreRecipeSetVersion() != base.coreRecipeSetVersion()) return null;
        ComponentRuntime components = controller.componentRuntime();
        if (key.capabilityVersion() != components.capabilityVersion() || key.modifierVersion() != components.modifierVersion()
                || key.componentStateVersion() != components.stateVersion()) return null;
        if (timings != null) from = timings.lap(Phase.WAIT_BINDINGS, from);
        // The sole installed deadline was checked above. Reservations and scheduling work are always live.
        boolean fullTick = hasPendingLaneWork() || !baseRetryCapacityMatches(components, machine);
        if (timings != null) from = timings.lap(Phase.WAIT_LIMITS_AND_SCHEDULE, from);
        if (fullTick) return null;
        MachineRecipeCatalog catalog = RecipeRegistry.catalogForPool(pool);
        if (key.catalogVersion() != catalog.version() || coreCatalogVersion != catalog.version()
                || schedulingCandidateSource != catalog.recipes()) return null;

        if (timings != null) from = timings.lap(Phase.WAIT_CATALOG, from);
        long until = Math.min(base.nextSearchTick(), deadline.gameTime());
        if (pool != null && checkedRetryCapacity != null && checkedRetryCapacity.machine == machine) {
            verifiedBaseWait = new VerifiedBaseWait(until, factoryStateEpoch, MachineRegistry.recipePoolMappingVersion(),
                    RecipeRegistry.registryVersion(), pool, base, key, base.runtime().failure(), checkedRetryCapacity);
        }
        if (timings != null) FactorySearchTrace.of(controller).verifiedWait(until);
        FactorySearchTrace.called(controller, Method.waitForBaseRetry);
        FactoryTickResult result = currentTickResult(factoryStateEpoch, false);
        if (timings != null) timings.elapsed(Phase.WAIT_RESULT, from);
        return result;
    }

    /** An installed deadline, not a cached recipe/input answer. Schedule mutations revoke it immediately.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private record VerifiedBaseWait(long until, long factoryEpoch, long poolMapping, long recipes, ResourceLocation pool,
                                    FactoryRecipeThread base, RecipeSearchContextKey key, @Nullable ExecutionStatus failure,
                                    BaseRetryCapacity capacity) {}

    /** Called after mutating pre/idle callbacks, before dispatch. Unversioned port settings stay live. */
    public boolean reuseVerifiedBaseWait(long gameTime, ResourceLocation selectedPool) {
        VerifiedBaseWait w = verifiedBaseWait;
        if (w == null) return false;
        ComponentRuntime components = controller.componentRuntime();
        // Full ticks, pattern preparation, async submission and deadline changes revoke the proof at source.
        // Dirty scheduling also covers external rebinding even when no presentation epoch changed.
        if (gameTime < w.until && factoryStateEpoch == w.factoryEpoch && !failureDirty
                && !allLaneSchedulesDirty && dirtyLaneSchedules.isEmpty()
                && w.pool.equals(selectedPool) && w.poolMapping == MachineRegistry.recipePoolMappingVersion()
                && w.recipes == RecipeRegistry.registryVersion()
                && controller.executionStructureCurrent(w.capacity.machine, w.key.structureVersion())
                && components.capabilityVersion() == w.key.capabilityVersion()
                && components.stateVersion() == w.key.componentStateVersion()
                && components.modifierVersion() == w.key.modifierVersion()
                && components.simpleFactoryCapacitySettings() == w.capacity.portSettings
                && w.base.isIdle() && w.base.runtime().idleTickKnownEmpty() && w.base.runtime().failure() == w.failure) {
            var trace = FactorySearchTrace.of(controller);
            if (trace != null) {
                trace.verifiedWait(w.until);
                FactorySearchTrace.called(controller, Method.reuseVerifiedBaseWait);
            }
            return true;
        }
        verifiedBaseWait = null;
        return false;
    }

    private boolean baseRetryCapacityMatches(ComponentRuntime components, Machine machine) {
        // DynamicMachine's declared limits and each published modifier list are immutable.
        // A custom controller/machine/port may compute its limits dynamically, so never memoize it.
        var timings = FactorySearchTrace.tickerOf(controller);
        long from = timings == null ? 0 : System.nanoTime();
        long settings = controller.getClass() == MachineControllerBlockEntity.class && machine instanceof DynamicMachine
                ? components.simpleFactoryCapacitySettings() : -1L;
        if (timings != null) timings.elapsed(Phase.CAPACITY_SETTINGS, from);
        if (settings != -1L && checkedRetryCapacity != null && checkedRetryCapacity.machine == machine
                && checkedRetryCapacity.portSettings == settings && checkedRetryCapacity.modifiers == components.modifierList()
                && checkedRetryCapacity.parallelism == perThreadParallelLimit) return true;

        checkedRetryCapacity = null;
        if (controller.effectiveFactoryThreadLimit() != laneLimit || components.maxParallelism(machine) != perThreadParallelLimit) return false;
        if (settings != -1L) {
            checkedRetryCapacity = new BaseRetryCapacity(machine, settings, components.modifierList(), perThreadParallelLimit);
        }
        return true;
    }

    /** A successful capacity check for one base lane, not an eligibility or scheduling decision.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private record BaseRetryCapacity(Machine machine, long portSettings, List<MachineModifier> modifiers, long parallelism) {}

    private boolean hasPendingLaneWork() {
        return laneAdmissionPending || !startReservations.isEmpty() || !readyLanes.isEmpty() || !tickingLanes.isEmpty();
    }

    private boolean requiresFullTick(long maxParallelism, long gameTime) {
        return perThreadParallelLimit != maxParallelism || hasPendingLaneWork() || nextLaneDeadline(gameTime);
    }

    private void reconcileFinishedLanes() {
        if (lanes.size() < laneLimit) {
            if (readyLanes.isEmpty() && exhaustedAdmission == null) return;
            boolean previouslyExhausted = exhaustedAdmission != null;
            var catalog = RecipeRegistry.catalogForPool(controller.currentRecipePoolId());
            if (!usesWholeCatalog(catalog) || !catalogQuotaExhausted(catalog)) {
                exhaustedAdmission = null;
                if (previouslyExhausted) laneAdmissionPending = true;
                return; // Preserve the discovery opportunity, even when a restart succeeded.
            }
        }
        // A submitted restart is not a committed restart. Failed, pending and explicitly woken work stays queued.
        if (!readyLanes.isEmpty()) readyLanes.removeIf(lane -> lane.runtime().active()
                && !lane.isStartPending() && !lane.hasFullSearchPending());
    }

    private boolean usesWholeCatalog(MachineRecipeCatalog catalog) {
        return !lanes.isEmpty() && lanes.getFirst().isBaseThread() && currentFinishCandidates == catalog.recipes();
    }

    private boolean catalogQuotaExhausted(MachineRecipeCatalog catalog) {
        if (activeRecipeCounts.size() < catalog.recipes().size()) return false;
        var modifiers = controller.componentRuntime().modifierList();
        var previous = exhaustedAdmission;
        if (previous != null && previous.catalog == catalog && previous.modifiers == modifiers)
            return previous.recipesBelowLimit == 0;
        Map<ResourceLocation, Integer> limits = new HashMap<>();
        for (MachineRecipe recipe : catalog.recipes()) {
            int limit = EffectiveRecipeResolver.recipeThreadLimit(recipe, modifiers);
            if (activeRecipeCounts.getOrDefault(recipe.id(), 0) < limit) return false;
            limits.put(recipe.id(), limit);
        }
        exhaustedAdmission = new ExhaustedAdmission(catalog, modifiers, limits);
        return true;
    }

    private boolean hasAdmissionCandidate(FactorySearchContext context) {
        var catalog = RecipeRegistry.catalogForPool(controller.currentRecipePoolId());
        if (usesWholeCatalog(catalog)) return !catalogQuotaExhausted(catalog);
        return hasQuota(searchCandidateScope(context, null));
    }

    /** Null admits the installed path. Return the first blocker without probing later live guards. */
    private @Nullable String installedLaneBlocker(long maxParallelism, long gameTime) {
        if (laneAdmissionPending) return "installed.miss.admission";
        if (lanes.isEmpty()) return "installed.miss.empty";
        if (cachedActiveLaneCount == 0) return "installed.miss.noActive";
        if (perThreadParallelLimit != maxParallelism) return "installed.miss.parallelism";
        if (!startReservations.isEmpty()) return "installed.miss.reserved";
        if (!readyLanes.isEmpty()) return "installed.miss.ready";
        if (nextLaneDeadline(gameTime)) return "installed.miss.deadline";
        // Nothing to dispatch: the live ASYNC execution round checks each program when its lane
        // actually runs, after any earlier callback. This gate is not authorization to execute or pay.
        if (cachedActiveLaneCount == lanes.size() && tickingLanes.size() == lanes.size()
                && (lanes.size() >= laneLimit || exhaustedAdmission != null && exhaustedAdmission.recipesBelowLimit == 0)
                && pendingAsyncSearches.isEmpty() && patternStartReservations.isEmpty() && patternPreparations.isEmpty()
                && controller.activeWorkMode() == MachineWorkMode.ASYNC && controller.getLevel() instanceof ServerLevel level
                && level.getGameTime() == gameTime && controller.resourceDomain() != null
                && SharedIoCoordinator.get(level).executionRoundId() != 0L) return null;
        // Mixed workloads and ticks outside the coordinator round still use the conservative dispatch path.
        for (FactoryRecipeThread lane : orderedTickingLanes != null ? orderedTickingLanes : tickingLanes) {
            InstalledRecipeProgram execution = lane.runtime().installedProgram();
            if (execution == null) return "installed.miss.noProgram";
            if (!execution.current()) return "installed.miss.staleProgram";
        }
        return null;
    }

    private void refreshLaneSchedules(ControllerRuntimeSnapshot snapshot, long maxParallelism, long gameTime) {
        FactorySearchTrace.called(controller, Method.refreshLaneSchedules);
        MachineWorkMode workMode = controller.activeWorkMode();
        if (schedulingWorkMode != workMode) {
            pendingAsyncSearches.clear();
            sharedSearches.values().removeIf(state -> state.inFlight);
            allLaneSchedulesDirty = true;
            schedulingWorkMode = workMode;
        }
        List<MachineRecipe> candidates = currentFinishCandidates;
        boolean candidatesMayEnableSearch = schedulingCandidateSource != candidates
                && schedulingCandidates.isEmpty() && !candidates.isEmpty();
        RecipeSearchContextKey contextKey = new RecipeSearchContextKey(snapshot.structure().version(),
                snapshot.capabilityVersion(), snapshot.modifierVersion(), snapshot.stateVersion(),
                currentCatalogVersion(), 0L, 0L);
        int idleTimeout = ServerConfig.factoryIdleTimeoutTicks();
        if (allLaneSchedulesDirty || schedulingIdleTimeout != idleTimeout || schedulingLaneLimit != laneLimit
                || schedulingMaxParallelism != maxParallelism || !Objects.equals(schedulingContextKey, contextKey)
                || !Objects.equals(schedulingRecipePoolId, controller.currentRecipePoolId())
                || candidatesMayEnableSearch) {
            dirtyLaneSchedules.addAll(lanes);
            allLaneSchedulesDirty = false;
            schedulingIdleTimeout = idleTimeout;
            schedulingLaneLimit = laneLimit;
            schedulingMaxParallelism = maxParallelism;
            schedulingContextKey = contextKey;
            schedulingRecipePoolId = controller.currentRecipePoolId();
            schedulingCandidates = new ArrayList<>(candidates);
            schedulingCandidateSource = candidates;
        }
        if (dirtyLaneSchedules.isEmpty()) return;
        for (FactoryRecipeThread lane : List.copyOf(dirtyLaneSchedules)) {
            if (laneIndices.containsKey(lane)) refreshLaneSchedule(lane, snapshot, gameTime);
            dirtyLaneSchedules.remove(lane);
        }
    }

    private void refreshLaneSchedule(FactoryRecipeThread lane, ControllerRuntimeSnapshot snapshot, long gameTime) {
        FactorySearchTrace.called(controller, Method.refreshLaneSchedule);
        schedulingChecksForTesting++;
        removeLaneDeadline(lane);
        searchWaitingLanes.remove(lane);
        AsyncSearchRequest pending = pendingAsyncSearches.get(lane);
        if (pending != null && pending.coreRecipeSetVersion() != lane.coreRecipeSetVersion()) {
            pendingAsyncSearches.remove(lane, pending);
            cancelSharedSearch(pending.sharedKey(), lane);
        }
        if (!lane.isIdle() || lane.isStartPending() || lane.runtime().active() || readyLanes.contains(lane)) {
            if (tickingLanes.add(lane)) orderedTickingLanes = null;
            return;
        }
        if (tickingLanes.remove(lane)) orderedTickingLanes = null;
        long idleDeadline = lane.idleTimeoutTick(gameTime);
        SharedSearchKey key = sharedSearchKey(currentSearchContextKey(snapshot, lane), lane);
        SharedSearchState shared = sharedSearches.get(key);
        long sharedRetry = shared == null ? Long.MIN_VALUE : shared.nextSearchTick;
        boolean sharedPending = shared != null && shared.inFlight;
        long retryTick = Math.max(lane.nextSearchTick(), sharedRetry);
        boolean canSearch = lane.canSearch(gameTime, key.context());
        boolean sharedCanSearch = gameTime >= sharedRetry || shared.owner == lane && canSearch;
        long searchDeadline = !sharedPending && !pendingAsyncSearches.containsKey(lane) && !patternStartReservations.contains(lane)
                && schedulingMaxParallelism > 0L && !schedulingCandidates.isEmpty() && !searchQuotaExhausted(lane)
                ? canSearch && sharedCanSearch ? gameTime : retryTick
                : Long.MAX_VALUE;
        scheduleLaneDeadline(lane, Math.min(searchDeadline, idleDeadline));
        searchWaitingLanes.add(lane);
    }

    private void scheduleLaneDeadline(FactoryRecipeThread lane, long gameTime) {
        if (gameTime == Long.MAX_VALUE) return;
        removeLaneDeadline(lane);
        LaneDeadline deadline = new LaneDeadline(lane, gameTime, nextDeadlineSequence++);
        scheduledDeadlines.put(lane, deadline);
        laneDeadlines.add(deadline);
    }

    private boolean nextLaneDeadline(long gameTime) {
        LaneDeadline next = currentLaneDeadline();
        return next != null && next.gameTime() <= gameTime;
    }

    private Set<FactoryRecipeThread> activateDueLanes(long gameTime) {
        Set<FactoryRecipeThread> activated = Collections.newSetFromMap(new IdentityHashMap<>());
        while (true) {
            LaneDeadline next = currentLaneDeadline();
            if (next == null || next.gameTime() > gameTime) return activated;
            laneDeadlines.pollFirst();
            scheduledDeadlines.remove(next.lane());
            activated.add(next.lane());
        }
    }

    private @Nullable LaneDeadline currentLaneDeadline() {
        return laneDeadlines.isEmpty() ? null : laneDeadlines.first();
    }

    private void removeLaneDeadline(FactoryRecipeThread lane) {
        verifiedBaseWait = null;
        LaneDeadline previous = scheduledDeadlines.remove(lane);
        if (previous != null) laneDeadlines.remove(previous);
    }

    private void markLaneScheduleChanged(FactoryRecipeThread lane) {
        verifiedBaseWait = null;
        dirtyLaneSchedules.add(lane);
    }

    private void rebuildLaneIndices() {
        orderedTickingLanes = null;
        laneIndices.clear();
        for (int index = 0; index < lanes.size(); index++) laneIndices.put(lanes.get(index), index);
    }

    private List<FactoryRecipeThread> scheduledLaneSnapshot(Set<FactoryRecipeThread> dueLanes) {
        if (dueLanes.isEmpty() && readyLanes.isEmpty()) {
            if (orderedTickingLanes == null) {
                orderedTickingLanes = tickingLanes.stream().sorted(Comparator.comparingInt(laneIndices::get)).toList();
            }
            return orderedTickingLanes;
        }
        Set<FactoryRecipeThread> selected = Collections.newSetFromMap(new IdentityHashMap<>());
        selected.addAll(tickingLanes);
        selected.addAll(dueLanes);
        selected.addAll(readyLanes);
        return selected.stream().filter(laneIndices::containsKey)
                .sorted(Comparator.comparingInt(laneIndices::get)).toList();
    }

    /** @author howxu <dev@howxu.cn> */
    private record LaneDeadline(FactoryRecipeThread lane, long gameTime, long sequence) {
    }

    private record SharedSearchKey(RecipeSearchContextKey context, String coreRecipeSet) {
    }

    private static final class SharedSearchState {
        private final FactoryRecipeThread owner;
        private boolean inFlight = true;
        private long nextSearchTick = Long.MIN_VALUE;

        private SharedSearchState(FactoryRecipeThread owner) {
            this.owner = owner;
        }
    }

    private void tickLane(FactoryRecipeThread lane, ControllerRuntimeSnapshot snapshot, @Nullable FactoryTickerTimings timings) {
        laneTicksForTesting++;
        LaneTickObservation before = acquireLaneTickObservation();
        try {
            long from = timings == null ? 0 : System.nanoTime();
            LaneAccounting accounted = laneAccounting.get(lane);
            boolean stableActive = lane.runtime().active() && accounted != null && accounted.active()
                    && lane.runtime().recipe().id().equals(accounted.recipeId())
                    && laneFailures.get(lane) == lane.runtime().failure() && !lane.isStartPending()
                    && !startReservations.containsKey(lane) && !patternStartReservations.contains(lane)
                    && accounted.patternRecipeId() == null;
            if (stableActive) dirtySnapshotLanes.add(lane);
            else refreshLaneAccounting(lane);
            before.capture(lane);
            if (timings != null) from = timings.lap(Phase.LANE_ACCOUNT_BEFORE, from);
            lane.tick(snapshot);
            if (timings != null) from = timings.lap(Phase.LANE_EXECUTE, from);
            boolean changed = !before.matches(lane) || before.recipe != lane.runtime().recipe();
            if (!stableActive || changed) refreshLaneAccounting(lane);
            if (changed) markLaneStateChanged();
            if (timings != null) timings.elapsed(Phase.LANE_ACCOUNT_AFTER, from);
        } finally {
            releaseLaneTickObservation(before);
        }
    }

    private FactoryTickResult tickIdleBaseRuntime(long initialEpoch) {
        if (lanes.isEmpty()) return currentTickResult(initialEpoch, false);
        FactoryRecipeThread base = lanes.getFirst();
        LaneTickObservation before = acquireLaneTickObservation();
        try {
            var timings = FactorySearchTrace.tickerOf(controller);
            // Keep the queued retry unless idle work changes the lane. Wakeups dirty the schedule independently.
            boolean keepRetry = base.isIdle() && base.searchFailureKey() != null && scheduledDeadlines.containsKey(base);
            long from = timings == null ? 0 : System.nanoTime();
            refreshLaneAccounting(base, keepRetry);
            if (timings != null) timings.elapsed(Phase.ACCOUNT_BEFORE, from);
            before.capture(base);
            if (timings != null) from = System.nanoTime();
            CapabilityTickResult result = base.runtime().tickIdle();
            if (timings != null) {
                timings.elapsed(Phase.CAPABILITY_IDLE, from);
                from = System.nanoTime();
            }
            refreshLaneAccounting(base, keepRetry);
            if (timings != null) timings.elapsed(Phase.ACCOUNT_AFTER, from);
            boolean changed = result.stateChanged() || !before.matches(base);
            if (changed) {
                if (keepRetry) markLaneScheduleChanged(base);
                markLaneStateChanged();
            }
            return currentTickResult(initialEpoch, changed);
        } finally {
            releaseLaneTickObservation(before);
        }
    }

    private static RecipeSearchContextKey searchContextKey(FactorySearchContext context,
                                                           FactoryRecipeThread lane) {
        return new RecipeSearchContextKey(context.snapshot().structure().version(), context.snapshot().capabilityVersion(),
                context.snapshot().modifierVersion(), context.snapshot().stateVersion(), context.catalogVersion(),
                lane.searchResourceEpoch(context.resourceAvailabilityEpoch()),
                lane.coreRecipeSetVersion());
    }

    private static SharedSearchKey sharedSearchKey(FactorySearchContext context, FactoryRecipeThread lane) {
        return sharedSearchKey(searchContextKey(context, lane), lane);
    }

    private static SharedSearchKey sharedSearchKey(RecipeSearchContextKey context, FactoryRecipeThread lane) {
        return new SharedSearchKey(context, lane.isCoreThread() ? lane.threadName() : "");
    }

    private boolean sharedSearchUnavailable(SharedSearchKey key, FactoryRecipeThread lane, long gameTime) {
        SharedSearchState current = sharedSearches.get(key);
        return current != null && (current.inFlight || gameTime < current.nextSearchTick
                && (current.owner != lane || !lane.canSearch(gameTime, key.context())));
    }

    private boolean tryAcquireSharedSearch(SharedSearchKey key, FactoryRecipeThread lane, long gameTime) {
        if (sharedSearchUnavailable(key, lane, gameTime)) return false;
        sharedSearches.values().removeIf(state -> state.owner == lane);
        sharedSearches.put(key, new SharedSearchState(lane));
        dirtyLaneSchedules.addAll(lanes);
        return true;
    }

    private void completeSharedSearch(SharedSearchKey key, FactoryRecipeThread lane, StartResult result) {
        SharedSearchState state = sharedSearches.get(key);
        if (state == null || state.owner != lane || !state.inFlight) return;
        if (result == StartResult.FAILED || result == StartResult.NO_MATCH) {
            state.inFlight = false;
            state.nextSearchTick = lane.nextSearchTick();
        } else {
            sharedSearches.remove(key);
        }
        dirtyLaneSchedules.addAll(lanes);
        dirtySnapshotLanes.addAll(lanes);
        markLaneStateChanged();
    }

    private void cancelSharedSearch(SharedSearchKey key, FactoryRecipeThread lane) {
        SharedSearchState state = sharedSearches.get(key);
        if (state != null && state.owner == lane && state.inFlight) {
            sharedSearches.remove(key);
            dirtyLaneSchedules.addAll(lanes);
        }
    }

    private long currentGameTime() {
        if (controller == null || controller.getLevel() == null) return 0L;
        return controller.getLevel().getGameTime();
    }

    private Map<ResourceLocation, Integer> activeRecipeCounts() {
        return activeRecipeCounts;
    }

    private void refreshLaneAccounting(FactoryRecipeThread lane) {
        refreshLaneAccounting(lane, false);
    }

    private void refreshLaneAccounting(FactoryRecipeThread lane, boolean keepIdleRetry) {
        FactorySearchTrace.called(controller, Method.refreshLaneAccounting);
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
        // Stable execution stays in the ticking set. Idle and pending starts can still need a new deadline.
        if (!active || previous == null || !previous.active()) {
            if (active) activeLanes.add(lane);
            else activeLanes.remove(lane);
            if (!keepIdleRetry || previous == null || previous.active() != active) markLaneScheduleChanged(lane);
            if (lane.isIdle()) searchWaitingLanes.add(lane);
            else searchWaitingLanes.remove(lane);
        }
        MachineRecipe pending = lane.getPendingStartRecipe();
        if (!lane.isStartPending() || active) startReservations.remove(lane);
        ResourceLocation recipeId = active && lane.runtime().recipe() != null ? lane.runtime().recipe().id()
                : pending != null ? pending.id()
                : lane.getStatus() == RecipeThread.Status.FAILED ? null : startReservations.get(lane);
        ResourceLocation patternId = patternStartReservations.contains(lane) ? lane.runtime().pendingPatternRecipeId() : null;
        dirtySnapshotLanes.add(lane);
        // Only waiting lanes have quota-dependent deadlines. Active lanes keep their ticking membership.
        if (previous != null && !Objects.equals(previous.recipeId(), recipeId)) dirtyLaneSchedules.addAll(searchWaitingLanes);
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
        accountingUpdatesForTesting++;
        markLaneStateChanged();
    }

    private void changeActiveRecipeCount(@Nullable ResourceLocation id, int delta) {
        if (id == null) return;
        int before = activeRecipeCounts.getOrDefault(id, 0);
        int after = before + delta;
        if (after == 0) activeRecipeCounts.remove(id);
        else activeRecipeCounts.put(id, after);
        if (exhaustedAdmission != null) exhaustedAdmission.countChanged(id, before, after);
    }

    private static void decrementCount(Map<ResourceLocation, Integer> counts, ResourceLocation recipeId) {
        if (recipeId != null) counts.computeIfPresent(recipeId, (ignored, count) -> count == 1 ? null : count - 1);
    }

    int accountingUpdatesForTesting() { return accountingUpdatesForTesting; }

    int failureAggregationsForTesting() { return failureAggregationsForTesting; }

    int tickObservationBuildCountForTesting() { return tickObservationBuildCountForTesting; }

    public int activeRecipeCountFor(ResourceLocation recipeId) {
        return activeRecipeCounts().getOrDefault(recipeId, 0);
    }

    private List<MachineRecipe> filterAvailableCandidates(List<MachineRecipe> candidates,
                                                          Map<ResourceLocation, Integer> activeCounts) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        List<MachineRecipe> filtered = null;
        for (int i = 0; i < candidates.size(); i++) {
            MachineRecipe recipe = candidates.get(i);
            if (recipe == null || activeCounts.getOrDefault(recipe.id(), 0) >= recipeThreadLimit(recipe)) {
                if (filtered == null) filtered = new ArrayList<>(candidates.subList(0, i));
            } else if (filtered != null) filtered.add(recipe);
        }
        return filtered == null ? candidates : List.copyOf(filtered);
    }

    private List<MachineRecipe> fullSearchCandidates(FactorySearchContext context, @Nullable FactoryRecipeThread lane) {
        return filterAvailableCandidates(searchCandidateScope(context, lane), activeRecipeCounts);
    }

    private boolean searchQuotaExhausted(FactoryRecipeThread lane) {
        MachineRecipeCatalog catalog = RecipeRegistry.catalogForPool(controller.currentRecipePoolId());
        List<MachineRecipe> ordered = orderedCandidates(lanes.getFirst().candidatesFor(
                nonNullCandidates(schedulingCandidates), catalog.version()), catalog);
        List<MachineRecipe> scope = lane.candidatesFor(ordered, catalog.version());
        return !scope.isEmpty() && !hasQuota(scope);
    }

    private boolean hasQuota(List<MachineRecipe> scope) {
        for (MachineRecipe recipe : scope) {
            if (activeRecipeCounts.getOrDefault(recipe.id(), 0) < recipeThreadLimit(recipe)) return true;
        }
        return false;
    }

    private List<MachineRecipe> searchCandidateScope(FactorySearchContext context, @Nullable FactoryRecipeThread lane) {
        MachineRecipeCatalog catalog = RecipeRegistry.catalogForPool(controller.currentRecipePoolId());
        List<MachineRecipe> ordered = orderedCandidates(lanes.getFirst().candidatesFor(
                nonNullCandidates(currentFinishCandidates), catalog.version()), catalog);
        return lane == null ? ordered : lane.candidatesFor(ordered, context.catalogVersion());
    }

    private int recipeThreadLimit(MachineRecipe recipe) {
        return EffectiveRecipeResolver.recipeThreadLimit(recipe, controller.componentRuntime().modifierList());
    }

    private void reserveStart(FactoryRecipeThread lane, boolean started) {
        startReservations.remove(lane);
        MachineRecipe pending = lane.getPendingStartRecipe();
        if (started && pending != null) startReservations.put(lane, pending.id());
        refreshLaneAccounting(lane);
        if (started) markLaneStateChanged();
    }

    private void finishLane(FactoryRecipeThread lane) {
        if (paused) return;
        try {
            currentFinishCallback.run();
        } finally {
            controller.notifyResourceAvailability(ResourceAvailabilityNotifier.Reason.OUTPUT_CAPACITY, null);
            // A callback may remove this lane or change its pool, candidates or quota.
            if (!paused && laneIndices.containsKey(lane)) restartFinishedLane(lane);
        }
    }

    private void restartFinishedLane(FactoryRecipeThread lane) {
        refreshLaneAccounting(lane);
        ResourceLocation pool = controller.currentRecipePoolId();
        MachineRecipeCatalog catalog = RecipeRegistry.catalogForPool(pool);
        ControllerRuntimeSnapshot current = controller.executionRuntimeSnapshot();
        var context = new FactorySearchContext(current, List.of(), controller.componentRuntime().capabilitySnapshot(),
                controller.componentRuntime().modifierList(), catalog.version(), controller.resourceAvailabilityEpoch(),
                perThreadParallelLimit, currentGameTime());
        MachineRecipe last = RecipeRegistry.getRecipe(lane.lastRecipeId());
        List<MachineRecipe> available;
        boolean quotaBlocked;
        if (last != null && !lane.isCoreThread() && usesWholeCatalog(catalog)
                && last.recipePoolId().equals(pool)
                && activeRecipeCounts.getOrDefault(last.id(), 0) < recipeThreadLimit(last)) {
            // The continuation only restarts its own recipe. The lane still validates definition, inputs and routing.
            available = List.of(last);
            quotaBlocked = false;
        } else {
            var scope = searchCandidateScope(context, lane);
            available = filterAvailableCandidates(scope, activeRecipeCounts);
            quotaBlocked = available.isEmpty() && !scope.isEmpty();
        }
        StartResult restarted = laneIndices.getOrDefault(lane, laneLimit) >= laneLimit
                || patternStartReservations.contains(lane) || quotaBlocked ? StartResult.DEFERRED
                : controller.activeWorkMode() == MachineWorkMode.ASYNC
                ? lane.prepareAsyncFinishRestart(context, available, perThreadParallelLimit, current.structure().version(),
                        current.capabilityVersion(), current.modifierVersion(), current.stateVersion())
                : lane.tryRestartLastRecipe(context, available, perThreadParallelLimit, current.structure().version(),
                        current.capabilityVersion(), current.modifierVersion(), current.stateVersion());
        reserveStart(lane, restarted.ownsStart());
        markFinishedLaneReady(lane);
    }

    private void addLane(FactoryRecipeThread lane) {
        lanes.add(lane);
        laneIndices.put(lane, lanes.size() - 1);
        allSnapshotsDirty = true;
        dirtyLaneSchedules.addAll(lanes);
        bindStartEligibility(lane);
        lanesByRuntime.put(lane.runtime(), lane);
        refreshLaneAccounting(lane);
        markLaneStateChanged();
    }

    private void bindStartEligibility(FactoryRecipeThread lane) {
        lane.setFinishContinuation(() -> finishLane(lane));
        lane.setSearchScheduleChanged(() -> {
            markLaneScheduleChanged(lane);
            LaneAccounting previous = laneAccounting.get(lane);
            if (laneIndices.containsKey(lane) && (previous == null || previous.active() != lane.runtime().active())) {
                refreshLaneAccounting(lane);
            }
        });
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
        return used < recipeThreadLimit(recipe);
    }

    private void retireTimedOutLane(FactoryRecipeThread lane) {
        if (!lane.isTimedOut()) return;
        removeLane(lane);
        // After the last waiting probe expires, installed work alone would bypass discovery.
        if (cachedActiveLaneCount > 0 && controller.activeWorkMode() == MachineWorkMode.ASYNC) {
            laneAdmissionPending = true;
        }
    }

    private void removeLane(FactoryRecipeThread lane) {
        if (!lanes.contains(lane)) return;
        String laneId = lane.laneId();
        if (controller != null && controller.getLevel() instanceof ServerLevel level) {
            SharedIoCoordinator.get(level).forgetExecutionLane(lane.runtime(), laneId);
        }
        lane.setFinishContinuation(null);
        pendingAsyncSearches.remove(lane);
        if (patternStartReservations.remove(lane)) lane.runtime().releasePatternStart();
        lane.invalidate();
        if (controller != null) {
            controller.markRecipeScreenTextRemoved(laneId, controller.recipeScreenText(laneId).revision());
        }
        lanes.remove(lane);
        rebuildLaneIndices();
        lane.setSearchScheduleChanged(() -> { });
        removeLaneState(lane);
        readyLanes.remove(lane);
        allSnapshotsDirty = true;
        dirtyLaneSchedules.addAll(lanes);
        markLaneStateChanged();
    }

    private void removeLaneState(FactoryRecipeThread lane) {
        laneFailures.remove(lane);
        searchWaitingLanes.remove(lane);
        tickingLanes.remove(lane);
        activeLanes.remove(lane);
        dirtyLaneSchedules.remove(lane);
        dirtySnapshotLanes.remove(lane);
        removeLaneDeadline(lane);
        lanesByRuntime.remove(lane.runtime());
        LaneAccounting previous = laneAccounting.remove(lane);
        if (previous != null) {
            changeActiveRecipeCount(previous.recipeId(), -1);
            decrementCount(patternRecipeCounts, previous.patternRecipeId());
            if (previous.active()) cachedActiveLaneCount--;
        }
        startReservations.remove(lane);
        sharedSearches.values().removeIf(state -> state.owner == lane);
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

    private void markFinishedLaneReady(FactoryRecipeThread lane) {
        if (readyLanes.add(lane)) markLaneStateChanged();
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
        SharedIoCoordinator coordinator = controller.getLevel() instanceof ServerLevel level
                ? SharedIoCoordinator.get(level) : null;
        if (coordinator != null && !coordinator.reserveExecution(lane.runtime(), lane.laneId())) return null;
        CraftingRuntime.PreparedStart prepared = null;
        boolean reserved = false;
        boolean installed = lanes.contains(lane);
        verifiedBaseWait = null;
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
                if (coordinator != null) coordinator.releaseExecutionReservation(lane.runtime(), lane.laneId());
            }
        }
    }

    /** Concrete factory lane selected for one admitted pattern start. */
    public record PatternLane(CraftingRuntime runtime, String laneId, CraftingRuntime.PreparedStart preparedStart) {
    }

    private LaneTickObservation acquireLaneTickObservation() {
        LaneTickObservation observation = availableTickObservations.pollFirst();
        if (observation == null) {
            observation = new LaneTickObservation();
            tickObservationBuildCountForTesting++;
        }
        return observation;
    }

    private void releaseLaneTickObservation(LaneTickObservation observation) {
        observation.clear();
        availableTickObservations.addFirst(observation);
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

    private FactoryTickResult currentTickResult(long initialEpoch, boolean laneStateChanged) {
        recomputeFailureIfDirty();
        return new FactoryTickResult(activeLaneCount(), failure, laneStateChanged,
                initialEpoch != factoryStateEpoch);
    }

    /**
     * One exclusively borrowed factory tick baseline.
     *
     * @author howxu <dev@howxu.cn>
     */
    private static final class LaneTickObservation extends CraftingRuntime.ObservationBuffer {
        private RecipeThread.Status laneStatus;
        private boolean startPending;
        private @Nullable MachineRecipe pendingRecipe;
        private @Nullable MachineRecipe recipe;

        void capture(FactoryRecipeThread lane) {
            super.capture(lane.runtime());
            laneStatus = lane.getStatus();
            startPending = lane.isStartPending();
            pendingRecipe = lane.getPendingStartRecipe();
            recipe = lane.runtime().recipe();
        }

        boolean matches(FactoryRecipeThread lane) {
            return super.matches(lane.runtime()) && laneStatus == lane.getStatus()
                    && startPending == lane.isStartPending()
                    && Objects.equals(pendingRecipe, lane.getPendingStartRecipe());
        }

        @Override
        void clear() {
            super.clear();
            pendingRecipe = null;
            recipe = null;
        }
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
