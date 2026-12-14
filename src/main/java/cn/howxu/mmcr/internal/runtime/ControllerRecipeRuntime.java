package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.recipe.ActiveMachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.requirement.EnvironmentCondition;
import cn.howxu.mmcr.api.recipe.requirement.EnvironmentSnapshot;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.async.MainThreadStep;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet;
import cn.howxu.mmcr.internal.recipe.RecipeSearchContinuation;
import cn.howxu.mmcr.internal.recipe.RecipeSearchPlanner;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.runtime.LevelRecipeSchedule.Deadline;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static cn.howxu.mmcr.internal.runtime.LevelRecipeSchedule.at;

/** Controller-wide discovery. A round only owns its capture while its cursor or a payment can still need it.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class ControllerRecipeRuntime {
    private final MachineControllerBlockEntity controller;
    private final EffectiveRecipeSet.Cache effective = new EffectiveRecipeSet.Cache();
    private final Map<CraftingRuntime, ResourceLocation> occupied = new IdentityHashMap<>();
    private final Map<ResourceLocation, Integer> occupiedCounts = new HashMap<>();
    private int capacity = 1;

    public void setCapacity(int capacity) { this.capacity = capacity; }
    public int freeSlots() { return Math.max(0, capacity - occupied.size()); }
    public boolean occupied(ResourceLocation recipe) { return occupiedCounts.containsKey(recipe); }

    public void updateSlot(CraftingRuntime slot, @Nullable ResourceLocation recipe) {
        ResourceLocation previous = occupied.get(slot);
        if (Objects.equals(previous, recipe)) return;
        if (previous != null) occupiedCounts.computeIfPresent(previous, (id, count) -> count == 1 ? null : count - 1);
        if (recipe == null) occupied.remove(slot);
        else {
            occupiedCounts.merge(recipe, 1, Integer::sum);
            occupied.put(slot, recipe);
        }
    }
    private @Nullable Deadline lazy;
    private @Nullable Deadline event;
    private @Nullable Round eventRound;
    private long sequence;
    private long collections;
    private long slotPlacements;

    public long collectionsForTesting() { return collections; }
    public long submissionsForTesting() { return sequence; }
    public long slotPlacementsForTesting() { return slotPlacements; }
    private long lastEnergyEvent = Long.MIN_VALUE;

    public ControllerRecipeRuntime(MachineControllerBlockEntity controller) { this.controller = controller; }

    public static void dispatch(ServerLevel level) { LevelRecipeSchedule.dispatch(level); }
    public static void discard(ServerLevel level) { LevelRecipeSchedule.discard(level); }
    public static void settlePost(ServerLevel level, Runnable settle) { LevelRecipeSchedule.settlePost(level, settle); }
    public void afterRecipeTick(ServerLevel level, Runnable action) { LevelRecipeSchedule.afterRecipeTick(level, action); }

    public void formed(ServerLevel level) {
        if (lazy == null) scheduleLazy(level, level.getGameTime() + 1);
    }

    private void scheduleLazy(ServerLevel level, long tick) {
        lazy = at(level, tick, () -> {
            if (!loaded(level)) { lazy = null; return; }
            scheduleLazy(level, level.getGameTime() + 60);
            for (var process : List.copyOf(blocked)) process.retry(level.getGameTime());
            collect(level, false);
        });
    }

    public void unformed() {
        if (lazy != null) lazy.cancel();
        lazy = null;
        if (event != null) event.cancel();
        event = null;
        if (eventRound != null) eventRound.cancelled = true;
        eventRound = null;
        if (recovery != null) recovery.cancel();
        recovery = null;
        for (var process : List.copyOf(processes.values())) process.detach();
        occupied.clear();
        occupiedCounts.clear();
        lastEnergyEvent = Long.MIN_VALUE;
    }

    public void changed(ResourceAvailabilityNotifier.Reason reason) {
        if (lazy == null || reason == ResourceAvailabilityNotifier.Reason.OUTPUT_CAPACITY || freeSlots() == 0) return;
        var level = lazy.level;
        long now = level.getGameTime();
        if (reason == ResourceAvailabilityNotifier.Reason.ENERGY_AVAILABLE) {
            if (lastEnergyEvent != Long.MIN_VALUE && now - lastEnergyEvent < 30) return;
            lastEnergyEvent = now;
        }
        if (eventRound != null) eventRound.cancelled = true;
        if (event == null) event = at(level, now + 1, () -> {
            event = null;
            collect(level, true);
        });
    }

    private boolean loaded(ServerLevel level) {
        return controller.isLoadedRecipeOwner(level);
    }

    private boolean available(ServerLevel level) {
        return lazy != null && level.tickRateManager().runsNormally() && loaded(level) && !controller.isRedstonePaused()
                && controller.currentStructureSnapshot().formed() && controller.currentStructureSnapshot().structureAreaLoaded();
    }

    private void collect(ServerLevel level, boolean fromEvent) {
        int free = freeSlots();
        if (free == 0 || !loaded(level)) return;
        controller.refreshDirectSignal();
        if (!available(level)) return;
        collections++;
        var snapshot = controller.executionRuntimeSnapshot();
        var pool = controller.currentRecipePoolId();
        List<MachineRecipe> candidates = controller.recipesForMachine().stream()
                .filter(recipe -> recipe.recipePoolId().equals(pool) && !occupied(recipe.id())).toList();
        AsyncRequirementPlanner.RecipeSearchRequest request;
        try {
            var environment = EnvironmentSnapshot.capture(level, controller.getBlockPos(), candidates.stream()
                    .<EnvironmentCondition>mapMulti((recipe, sink) -> recipe.environmentRequirements().forEach(sink)));
            request = AsyncRequirementPlanner.captureRecipeSearch(snapshot, candidates, 1L,
                    controller.componentRuntime().capabilitySnapshot(), controller.componentRuntime().modifierList(),
                    RecipeRegistry.catalogForPool(pool).version(), effective, environment);
        } catch (RuntimeException exception) {
            MMCR.LOG.warn("Recipe input capture failed at {}", controller.getBlockPos(), exception);
            return;
        }
        var round = new Round(level, request);
        if (fromEvent) eventRound = round;
        round.next(free);
    }

    private final class Round {
        final ServerLevel level;
        final AsyncRequirementPlanner.RecipeSearchRequest request;
        final RecipeSearchPlanner planner;
        final long lifecycle = controller.lifecycleEpoch();
        volatile boolean cancelled;
        boolean exhausted;
        boolean searching;
        boolean applying;
        int pending;
        Round(ServerLevel level, AsyncRequirementPlanner.RecipeSearchRequest request) {
            this.level = level;
            this.request = request;
            this.planner = request.newPlanner();
        }
        boolean current() {
            return !cancelled && lifecycle == controller.lifecycleEpoch() && available(level)
                    && validStamp(request.snapshotValues().stamp());
        }
        void next(int free) {
            if (free == 0 || searching || exhausted || !current()) { release(); return; }
            long id = ++sequence;
            var key = new MachineAsyncCoordinator.TaskKey(controller.getBlockPos(), level.getGameTime(),
                    "controller-search/" + id, lifecycle);
            long catalog = request.snapshotValues().stamp().catalog();
            var continuation = new RecipeSearchContinuation(planner, free, key.laneId(), catalog, id);
            searching = true;
            var submitted = MachineAsyncCoordinator.get(level).submitDetailed(key, continuation, (ignored, step) -> {
                if (freeSlots() == 0 || !current()) {
                    cancelled = true;
                    searching = false;
                    exhausted = true;
                    release();
                    return MainThreadStep.Result.value(false);
                }
                if (step instanceof MainThreadStep.RecipeSearchProofStep proof) return MainThreadStep.Result.value(request.prove(proof.request()));
                var outcome = continuation.outcome();
                searching = false;
                var batch = request.result(outcome);
                exhausted = !(outcome instanceof RecipeSearchPlanner.Batch found) || found.exhausted();
                if (batch.failure() != null) MMCR.LOG.warn("Recipe discovery failed at {}", controller.getBlockPos(), batch.failure());
                if (batch.missed() != null) controller.recordDiscoveryFailure(batch.missed());
                applying = true;
                try {
                    for (var candidate : batch.matches()) {
                        if (freeSlots() == 0 || !current()) break;
                        if (occupied(candidate.recipe().id())) continue;
                        pending++;
                        slotPlacements++;
                        controller.submitRecipeCandidate(candidate, started -> {
                            pending--;
                            if (!applying && !started) next(freeSlots());
                            release();
                        });
                    }
                } finally { applying = false; }
                if (!exhausted && freeSlots() > 0) next(freeSlots());
                release();
                return MainThreadStep.Result.value(true);
            }, new MachineAsyncCoordinator.TaskHooks(() -> !cancelled && controller.lifecycleEpoch() == lifecycle,
                    (ignored, outcome) -> {
                        if (!(outcome instanceof MachineAsyncCoordinator.TaskOutcome.Succeeded)) { exhausted = true; searching = false; }
                        release();
                    }));
            if (submitted != MachineAsyncCoordinator.SubmissionResult.ACCEPTED) { searching = false; exhausted = true; release(); }
        }
        void release() {
            if (eventRound == this && !applying && !searching && pending == 0) eventRound = null;
        }
    }

    private final Map<CraftingRuntime, Process> processes = new IdentityHashMap<>();
    private final Set<Process> blocked = new LinkedHashSet<>();
    private final Set<Process> notified = new LinkedHashSet<>();
    private @Nullable Deadline recovery;
    private int working;

    public boolean working() { return working > 0; }

    /** Admission and restored bindings share one identity; repeated structure publications do not re-arm it. */
    public void track(CraftingRuntime lane) {
        if (!(controller.getLevel() instanceof ServerLevel level) || !lane.active()) return;
        var previous = processes.get(lane);
        if (previous != null && previous.recipe == lane.activeRecipe()) return;
        if (previous != null) previous.detach();
        var process = new Process(level, lane);
        processes.put(lane, process);
        updateSlot(lane, process.recipe.getRecipe().id());
        if (!controller.isRedstonePaused()) process.arm(level.getGameTime());
        controller.recipeWorkingChanged();
    }

    void stop(CraftingRuntime lane) {
        var process = processes.get(lane);
        if (process != null) process.detach();
        updateSlot(lane, null);
    }

    void pause(CraftingRuntime lane) {
        var process = processes.get(lane);
        if (process != null) {
            process.freezeClock(LevelRecipeSchedule.earnedThrough(process.level));
            process.cancelDeadline();
            process.setWorking(false);
        }
    }

    void resume(CraftingRuntime lane) {
        var process = processes.get(lane);
        if (process == null) track(lane);
        else process.arm(process.level.getGameTime());
    }

    public void notifyProcesses(ResourceAvailabilityNotifier.Reason reason, @Nullable Object resource) {
        if (lazy == null || blocked.isEmpty()) return;
        for (var process : blocked) {
            if (process.lane.wakesFor(reason, resource)) notified.add(process);
        }
        if (!notified.isEmpty() && recovery == null) {
            var level = lazy.level;
            recovery = at(level, level.getGameTime() + 1, () -> {
                recovery = null;
                var ready = List.copyOf(notified);
                notified.clear();
                for (var process : ready) process.retry(level.getGameTime());
            });
        }
    }

    private final class Process {
        final ServerLevel level;
        final CraftingRuntime lane;
        final ActiveMachineRecipe recipe;
        @Nullable Deadline deadline;
        boolean running;
        boolean paying;
        long lastAttempt = Long.MIN_VALUE;

        Process(ServerLevel level, CraftingRuntime lane) {
            this.level = level;
            this.lane = lane;
            this.recipe = lane.activeRecipe();
        }

        boolean current() { return processes.get(lane) == this && lane.activeRecipe() == recipe; }

        void setWorking(boolean value) {
            if (running == value) return;
            running = value;
            working += value ? 1 : -1;
        }

        void arm(long now) {
            if (!current() || controller.isRedstonePaused()) return;
            if (lane.failure() != null || lane.errorPaused()) { waitForChange(); return; }
            blocked.remove(this);
            setWorking(true);
            boolean timer = !lane.finishPending() && lane.timerOnly();
            if (timer) lane.startClock(now, this::conditionChanged);
            schedule(timer ? now + (lane.totalTick() - lane.tickCount()) + 1 : now + 1);
        }

        void schedule(long tick) {
            cancelDeadline();
            deadline = at(level, tick, () -> {
                deadline = null;
                attempt(level.getGameTime());
            });
        }

        void cancelDeadline() {
            if (deadline != null) deadline.cancel();
            deadline = null;
        }

        void freezeClock(long now) { lane.stopClock(now); }

        void conditionChanged() {
            if (!current() || controller.isRedstonePaused() || !controller.recipeExecutionEligible(level)) return;
            // The port signals only a crossing for a contribution owned by this process.
            if (blocked.contains(this)) {
                if (deadline == null) schedule(level.getGameTime() + 1);
            } else if (!paying && !lane.finishPending()) {
                freezeClock(LevelRecipeSchedule.earnedThrough(level));
                cancelDeadline();
                if (!lane.refreshWatchedConditions()) {
                    waitForChange();
                    controller.syncRecipeRuntimeFailure(lane);
                } else arm(level.getGameTime());
                controller.recipeWorkingChanged();
            }
        }

        void waitForChange() {
            setWorking(false);
            if (!lane.errorPaused()) blocked.add(this);
        }

        void retry(long now) {
            if (blocked.contains(this)) attempt(now);
        }

        void attempt(long now) {
            if (!current() || paying || lastAttempt == now || !loaded(level)) return;
            controller.refreshDirectSignal();
            if (!controller.recipeExecutionEligible(level)) return;
            lastAttempt = now;
            paying = true;
            freezeClock(now);
            blocked.remove(this);
            if (!lane.versionsCurrent()) {
                lane.invalidateForCatalogChange();
                ended(false);
            } else if (lane.finishPending() || lane.tickCount() == lane.totalTick()) {
                lane.markProcessingComplete();
                lane.finish();
                if (!current() && !lane.active()) ended(lane.ledger().state().outputPaid());
                else afterAttempt();
            } else if (lane.timerOnly()) {
                // A stopped clock resumes only after its network contribution is actually valid again.
                lane.refreshWatchedConditions();
                afterAttempt();
            } else lane.processTick(this::afterAttempt);
        }

        void afterAttempt() {
            paying = false;
            if (!current()) {
                if (!lane.active() && processes.get(lane) == this) ended(false);
                return;
            }
            boolean wasWorking = running;
            arm(level.getGameTime());
            if (wasWorking != running || lane.failure() != null || lane.finishPending()) {
                controller.recipeWorkingChanged();
                controller.syncRecipeRuntimeFailure(lane);
            } else controller.syncRecipeRuntimeProgress(lane);
        }

        void ended(boolean delivered) {
            if (processes.get(lane) != this) return;
            detach();
            updateSlot(lane, null);
            if (delivered) controller.playFinishSound();
            var last = delivered && !lane.requiresPatternRequest() ? RecipeRegistry.getRecipe(recipe.getRecipe().id()) : null;
            if (last != null && last.recipePoolId().equals(controller.currentRecipePoolId())
                    && controller.recipeExecutionEligible(level) && lane.slot() != null && freeSlots() > 0 && !occupied(last.id())
                    && AsyncRequirementPlanner.capturedRequirementFailure(controller, controller.executionRuntimeSnapshot(), last.requirements()) == null) {
                // Re-price the remembered ID only. Scope selection is a fresh admission, not yesterday's routing proof.
                lane.slot().submit(last, controller.getMaxParallelism(), null, paid -> {
                    if (!paid) changed(ResourceAvailabilityNotifier.Reason.INPUT_AVAILABLE);
                    controller.recipeWorkingChanged();
                    controller.syncRecipeRuntimeFailure(lane);
                });
            } else {
                changed(ResourceAvailabilityNotifier.Reason.INPUT_AVAILABLE);
                controller.recipeWorkingChanged();
                controller.syncRecipeRuntimeFailure(lane);
            }
        }

        void detach() {
            cancelDeadline();
            freezeClock(level.getGameTime());
            processes.remove(lane, this);
            blocked.remove(this);
            notified.remove(this);
            setWorking(false);
        }
    }

    private boolean validStamp(RecipeSearchSnapshot.Stamp stamp) {
        var current = controller.executionRuntimeSnapshot();
        return current.structure().version() == stamp.structure() && current.capabilityVersion() == stamp.capability()
                && current.upgradeContentRevision() == stamp.upgrade()
                && current.modifierVersion() == stamp.modifier() && current.stateVersion() == stamp.state()
                && stamp.semanticsCurrent() && stamp.catalog() == RecipeRegistry.catalogForPool(controller.currentRecipePoolId()).version()
                && (stamp.routing() < 0 || stamp.routing() == controller.componentRuntime().inputRoutingRevision());
    }

}
