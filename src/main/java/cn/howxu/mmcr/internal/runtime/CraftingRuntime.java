package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickContext;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickPhase;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickResult;
import cn.howxu.mmcr.api.capability.plan.CraftingPlan;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.OutputPolicy;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.PlanningResult;
import cn.howxu.mmcr.api.capability.storage.LongValueStorage;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.recipe.ActiveMachineRecipe;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.internal.recipe.RequirementPlanner;
import cn.howxu.mmcr.internal.recipe.RecipeInputPorts;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.recipe.IntegrationTypeHelper;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.EffectiveRecipe;
import cn.howxu.mmcr.api.recipe.EffectiveRecipeResolver;
import cn.howxu.mmcr.api.recipe.helper.CraftingStatus;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.RecipeEnergyRate;
import cn.howxu.mmcr.api.recipe.requirement.StructureCondition;
import cn.howxu.mmcr.api.recipe.requirement.EnvironmentCondition;
import cn.howxu.mmcr.api.recipe.requirement.WatchedCondition;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementExecutionPolicy;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.machine.definition.MachineBehavior;
import cn.howxu.mmcr.api.machine.definition.MachineBehaviorContext;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.definition.RecipeFinishContext;
import cn.howxu.mmcr.api.machine.definition.RecipeStartContext;
import cn.howxu.mmcr.api.machine.definition.RecipeTickContext;
import cn.howxu.mmcr.api.controller.ControllerScreenText;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.capability.CapabilityFactories;
import cn.howxu.mmcr.api.capability.plan.LaneReservations;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport.Sampling;
import cn.howxu.mmcr.internal.recipe.RecipeThread;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.sync.FailureStatusCodec;
import cn.howxu.mmcr.internal.sync.FailureStatusMigration;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.util.SaturatingLong;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import com.mojang.serialization.JsonOps;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.Consumer;
import cn.howxu.mmcr.internal.recipe.FrozenFinishBatch;
import java.util.stream.IntStream;

/**
 * Owns one recipe lifecycle. Capability plans are the only mutable-resource boundary.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class CraftingRuntime {
    private final MachineControllerBlockEntity controller;
    private final ComponentRuntime components;
    private LaneReservations laneReservations = new LaneReservations();
    private RecipeCommitLedger ledger = new RecipeCommitLedger();
    private @Nullable ActiveMachineRecipe acceptedRecipe;
    private @Nullable EffectiveRecipe cachedEffectiveRecipe;
    private long cachedEffectiveStructure = Long.MIN_VALUE;
    private long cachedEffectiveCapability = Long.MIN_VALUE;
    private long cachedEffectiveModifier = Long.MIN_VALUE;
    private long cachedEffectiveState = Long.MIN_VALUE;
    private long cachedEffectiveUpgrade = Long.MIN_VALUE;
    private long cachedEffectiveCatalog = Long.MIN_VALUE;
    private long cachedEffectiveMaxParallelism = Long.MIN_VALUE;
    private int cachedEffectiveLaneLimit;
    private @Nullable ControllerScreenText screenText;
    private @Nullable ActiveMachineRecipe activeRecipe;
    private @Nullable InputScope activeInputScope;
    private @Nullable InputScope checkedInputScope;
    private @Nullable InputRoutingFacet checkedInputRouting;
    private boolean inputScopeSourcesValid;
    private int inputScopeValidationCountForTesting;
    private @Nullable CraftingPlan finishPlan;
    private List<MachineRequirement> effectiveRequirements = List.of();
    private List<MachineOutput> effectiveOutputs = List.of();
    private @Nullable ControllerRecipePresentation cachedRecipePresentation;
    private @Nullable ActiveMachineRecipe cachedPresentationRecipe;
    private long presentationEpoch;
    private int snapshotBuildCountForTesting;
    private int recipeTickContextBuildCountForTesting;
    private int capabilityTickContextBuildCountForTesting;
    private @Nullable CraftingStateSnapshot cachedStateSnapshot;
    private @Nullable CraftingStatus.Status cachedSnapshotStatus;
    private @Nullable String cachedSnapshotStatusMessage;
    private @Nullable ExecutionStatus cachedSnapshotFailure;
    private @Nullable ResourceLocation cachedRecipeId;
    private String cachedRecipeIdText = "";
    private long cachedPresentationEpoch = Long.MIN_VALUE;
    private long cachedActiveExecutionRevision = Long.MIN_VALUE;
    private long cachedPresentationParallelism;
    private int cachedPresentationDuration;
    private @Nullable List<MachineRequirement> cachedPerTickSource;
    private @Nullable Set<Integer> cachedPerTickConsumed;
    private @Nullable Set<Integer> cachedPerTickRetained;
    private boolean cachedPerTickHasPrefetches;
    private List<MachineRequirement> cachedPerTickRequirements = List.of();
    private List<Integer> cachedPerTickRequirementIndexes = List.of();
    private @Nullable List<MachineRequirement> cachedPublicRequirementSource;
    private List<MachineRequirement> cachedPublicRequirements = List.of();
    private List<MachineOutput> cachedPublicOutputs = List.of();
    private Set<Integer> consumedAtStart = Set.of();
    private Set<Integer> retainedInputs = Set.of();
    private @Nullable ExecutionStatus failure;
    private long structureVersion = Long.MIN_VALUE;
    private long capabilityVersion = Long.MIN_VALUE;
    private long modifierVersion = Long.MIN_VALUE;
    private long componentStateVersion = Long.MIN_VALUE;
    private long upgradeContentRevision = Long.MIN_VALUE;
    private @Nullable StructureClaimRegistry.ResourceDomain resourceDomain;
    private CraftingStatus status = CraftingStatus.IDLE;
    private boolean patternStartReserved;
    private @Nullable PreparedStart pendingPatternStart;
    private boolean pendingExactPatternStart;
    private @Nullable BlockEntity pendingPatternSourceOwner;
    private boolean requiresPatternRequest;
    private @Nullable BlockPos pendingPatternSource;
    private @Nullable StructureClaimRegistry.ResourceDomain pendingPatternDomain;
    private long pendingPatternLifecycle;
    private @Nullable PreparedStart pendingPaymentStart;
    private @Nullable PendingPrefetchStart pendingPrefetchStart;
    private @Nullable ExecutionStatus capabilityTickFailure;
    private @Nullable TickAttempt tickAttempt;
    private boolean finishExecuting;
    private @Nullable ControllerScreenText lastBehaviorScreenText;
    private @Nullable FrozenFinishBatch frozenFinish;
    private List<ActivePrefetch> activePrefetches = List.of();
    private long prefetchedEnergyPerTick;
    private long prefetchedEnergyRemaining;
    private long prefetchedEnergyTickConsumed;
    private int prefetchedEnergyConsumedTick = -1;
    private static final String PREFETCH_RESERVATION_KEY = "prefetched_energy_reservation";
    private static final String PREFETCH_ALLOCATIONS_KEY = "prefetched_energy_allocations";
    private static final String PREFETCH_ALLOCATION_KEY = "key";
    private static final String PREFETCH_ALLOCATION_AMOUNT = "amount";
    private static final String PREFETCH_BATCH_AMOUNT = "batch_amount";
    private static final String PREFETCH_UNCERTAIN_AMOUNT = "uncertain_amount";
    private static final String PREFETCH_TICK_CONSUMED_KEY = "prefetched_energy_tick_consumed";

    public CraftingRuntime(MachineControllerBlockEntity controller, ComponentRuntime components) {
        if (controller == null) throw new IllegalArgumentException("controller must not be null");
        if (components == null) throw new IllegalArgumentException("components must not be null");
        this.controller = controller;
        this.components = components;
    }

    public MachineControllerBlockEntity controller() { return controller; }

    public RecipeCommitLedger ledger() { return ledger; }

    private @Nullable RecipeThread slot;
    private long clockStart = Long.MIN_VALUE;
    private @Nullable List<MachineRequirement> deliveryRequirements;
    private @Nullable List<MachineOutput> deliveryOutputs;

    public void bindSlot(RecipeThread slot) { this.slot = slot; }
    @Nullable RecipeThread slot() { return slot; }

    boolean timerOnly() {
        var behavior = recipeBehavior(controller.executionRuntimeSnapshot());
        return behavior != null && !behavior.hasRecipeTick() && !components.hasTickFacets() && activePrefetches.isEmpty()
                && perTickRequirements().stream().allMatch(r -> r.io().isInput() && r instanceof WatchedCondition);
    }

    void startClock(long now, Runnable conditionChanged) {
        clockStart = now;
        for (var requirement : perTickRequirements()) {
            if (requirement instanceof WatchedCondition condition) condition.watch(laneReservations, conditionChanged);
        }
    }

    void stopClock(long now) {
        if (clockStart == Long.MIN_VALUE) return;
        if (active()) activeRecipe.setTick(clockProgress(now));
        clockStart = Long.MIN_VALUE;
    }

    private int clockProgress(long now) {
        return (int) Math.min(totalTick(), activeRecipe.getTick() + Math.max(0L, now - clockStart));
    }

    boolean refreshWatchedConditions() {
        if (perTickRequirements().isEmpty()) return true;
        var recipe = activeRecipe;
        var plan = planPerTick(context(controller.executionRuntimeSnapshot()));
        if (activeRecipe != recipe) return false;
        if (!plan.successful() || !plan.plan().commitRuntime(() -> {}, () -> activeRecipe == recipe && patternOwnerCurrent())) {
            waiting(plan.successful() ? plan.plan().failure() : plan.failure());
            return false;
        }
        failure = null;
        status = CraftingStatus.working();
        return true;
    }

    void markProcessingComplete() {
        activeRecipe.beginFinishCommit();
        ledger.settleTick(totalTick(), true);
    }

    boolean wakesFor(ResourceAvailabilityNotifier.Reason reason, @Nullable Object resource) {
        if (finishPending()) return reason == ResourceAvailabilityNotifier.Reason.OUTPUT_CAPACITY;
        if (failure == null || failure.reason() == null) return false;
        // A retained clock condition has its own threshold-specific notification.
        if (timerOnly() && isPowerWait(failure) && !perTickRequirements().isEmpty()) return false;
        for (var requirement : effectiveRequirements) {
            for (var wake : RequirementHandlerRegistry.resourceWakeupsFor(requirement)) {
                if (wake.reason().name().equals(reason.name()) && wake.failureReasonIds().contains(failure.reason().id())
                        && (resource == null || wake.matcher().test(resource))) return true;
            }
        }
        return false;
    }

    /** One Level-granted business tick. A submitted shared debit may complete later in this Post. */
    void processTick(Runnable completed) {
        if (!beginTickAttempt()) { completed.run(); return; }
        var attempt = tickAttempt;
        var snapshot = controller.executionRuntimeSnapshot();
        var behavior = recipeBehavior(snapshot);
        if (behavior == null) {
            waiting(failure(BuiltinFailureReasons.RECIPE_BEHAVIOR, FailurePhase.PER_TICK, Map.of()));
            finishAttempt(attempt, completed);
            return;
        }
        var preparation = prepareTick(snapshot, behavior);
        try {
            if (!executeTickPhase(CapabilityTickPhase.BEFORE_RECIPE, preparation)) { finishAttempt(attempt, completed); return; }
            if (behavior.hasRecipeTick()) {
                var tick = recipeTickContext(preparation);
                try { behavior.recipeTick().accept(tick); }
                catch (RuntimeException exception) { logCallbackFailure("recipeTick", snapshot, recipe(), exception); }
                finally { flushScreenTextReplacements(tick.machineContext().screenText()); }
            }
            if (!attemptCurrent(attempt) || !consumePaidPrefetch(ledger)) { finishAttempt(attempt, completed); return; }
            payTickRequirements(preparation, 0, completed);
        } catch (RuntimeException exception) {
            paymentException(attempt, exception);
            finishAttempt(attempt, completed);
        }
    }

    private void paymentException(TickAttempt attempt, RuntimeException exception) {
        if (attempt.payment().state().phase() == RecipeCommitLedger.Phase.UNCERTAIN) {
            pausePaymentFailure(attempt.payment(), -1L, exception);
        } else if (attemptCurrent(attempt)) {
            logTickFailure("payment", controller.executionRuntimeSnapshot(), recipe(), exception);
            waiting(failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()));
        }
    }

    private void payTickRequirements(ProcessingTick preparation, int index, Runnable completed) {
        var attempt = preparation.attempt;
        var requirements = perTickRequirements();
        while (index < requirements.size()) {
            var requirement = requirements.get(index);
            int original = cachedPerTickRequirementIndexes.get(index++);
            if (isAfterPaymentOutput(requirement)) continue;
            if (!attemptCurrent(attempt)) { finishAttempt(attempt, completed); return; }
            var admission = ledger.state();
            if (RecipeInputPorts.accepts(requirement)) {
                var debit = components.recipeInputPorts().bind(controller, requirement, original, parallelism(),
                        activeInputScope == null ? InputScope.legacy() : activeInputScope);
                int next = index;
                debit.submit(() -> attemptCurrent(attempt), ledger::beginNativeExecution, receipt -> {
                    try {
                        if (attemptCurrent(attempt) && receipt.success()) {
                            ledger.completePrefetchDebit(admission);
                            payTickRequirements(preparation, next, completed);
                            return;
                        }
                        if (attemptCurrent(attempt)) {
                            if (ledger.state().phase() == RecipeCommitLedger.Phase.UNCERTAIN) ledger.pauseAfterCommitFailure();
                            waiting(receipt.status());
                        }
                    } catch (RuntimeException ex) { paymentException(attempt, ex); }
                    finishAttempt(attempt, completed);
                });
                return;
            }
            if (requirement.io().isInput()) {
                int next = index;
                if (components.recipeInputPorts().queueSharedTick(controller, requirement, original, parallelism(),
                        totalTick(), activeInputScope, laneReservations, () -> attemptCurrent(attempt), result -> {
                            try {
                                if (commitTickRequirement(attempt, admission, result)) {
                                    payTickRequirements(preparation, next, completed);
                                    return;
                                }
                            } catch (RuntimeException ex) { paymentException(attempt, ex); }
                            finishAttempt(attempt, completed);
                        })) return;
            }
            var policies = isPerTickOutput(requirement) && recipe().allowPartialOutputs()
                    ? Map.of(original, OutputPolicy.ALLOW_PARTIAL) : Map.<Integer, OutputPolicy>of();
            var result = context(preparation.runtime()).planFixedRequirements(List.of(requirement), parallelism(), policies, List.of(original));
            if (!commitTickRequirement(attempt, admission, result)) { finishAttempt(attempt, completed); return; }
        }
        if (attemptCurrent(attempt) && commitAfterPaymentOutputs()) {
            ledger.markResourcePaid(activeRecipe.getTick(), activeRecipe.needsFinishCommit());
            completePaidTick(preparation, activeRecipe, ledger, attempt);
        }
        finishAttempt(attempt, completed);
    }

    private boolean commitTickRequirement(TickAttempt attempt, RecipeCommitLedger.State admission, PlanningResult result) {
        if (!attemptCurrent(attempt)) return false;
        if (!result.successful() || !result.plan().commitRuntime(ledger::beginNativeExecution, () -> attemptCurrent(attempt))) {
            var rejected = result.successful() ? result.plan().failure() : result.failure();
            if (ledger.state().phase() == RecipeCommitLedger.Phase.UNCERTAIN && (!result.successful()
                    || !settleStressOnlyFailure(result.plan(), effectiveRequirements, ledger, admission, laneReservations))) {
                ledger.pauseAfterCommitFailure();
            }
            if (attemptIdentityCurrent(attempt)) waiting(rejected, !errorPaused());
            return false;
        }
        // Native extension writes may be irreversible; only owner-scoped holds can be released.
        if (!hasOrdinaryNativeEffects(result.plan(), laneReservations)) ledger.completePrefetchDebit(admission);
        return true;
    }

    private void finishAttempt(TickAttempt attempt, Runnable completed) {
        if (tickAttempt == attempt) tickAttempt = null;
        completed.run();
    }

    boolean errorPaused() { return ledger.state().phase() == RecipeCommitLedger.Phase.ERROR_PAUSED; }

    private Map<Integer, OutputPolicy> outputPolicies(List<MachineRequirement> requirements) {
        Map<Integer, OutputPolicy> policies = new LinkedHashMap<>();
        for (int index = 0; index < requirements.size(); index++) {
            if (requirements.get(index).io() == IOType.OUTPUT) policies.put(index, activeRecipe.getRecipe().allowPartialOutputs()
                    ? OutputPolicy.ALLOW_PARTIAL : OutputPolicy.REQUIRE_FULL);
        }
        return policies;
    }

    private List<MachineRequirement> compiledFinishRequirements(List<MachineRequirement> source, List<MachineOutput> sourceOutputs, boolean pricing) {
        List<MachineRequirement> requirements = new ArrayList<>();
        List<MachineOutput> outputs = sourceOutputs.stream()
                .filter(output -> output == null || output.outputType() == null || !isPerTickOutput(output)).toList();
        int outputIndex = 0;
        for (MachineRequirement requirement : source) {
            if (requirement.io() != IOType.OUTPUT || isPerTickOutput(requirement)) continue;
            if (!OutputRegistry.matchesOutputRequirement(requirement)) requirements.add(requirement);
            else if (outputIndex < outputs.size()) {
                requirements.add(finishRequirement(outputs.get(outputIndex++), requirement.tags(), pricing));
            }
        }
        while (outputIndex < outputs.size()) {
            requirements.add(finishRequirement(outputs.get(outputIndex++), List.of(), pricing));
        }
        return requirements;
    }

    private @Nullable MachineRequirement finishRequirement(MachineOutput output, List<String> tags, boolean pricing) {
        if (output == null || !output.validExecutionValue()) {
            throw new IllegalArgumentException("Recipe outputs must contain valid, non-empty values");
        }
        // Codec-only declarations can still be replaced by beforeFinish. They have no native quantity to freeze.
        MachineRequirement requirement = pricing ? OutputRegistry.tryToRequirement(output, tags) : OutputRegistry.toRequirement(output, tags);
        if (pricing && requirement == null) return null;
        if (requirement == null || requirement.io() != IOType.OUTPUT || !requirement.validExecutionValue()) {
            throw new IllegalArgumentException("Output type must produce an output requirement: " + output.outputType().id());
        }
        return requirement;
    }

    private void pausePaymentFailure(RecipeCommitLedger payment, long previousSequence, RuntimeException exception) {
        boolean current = ledger == payment;
        payment.pauseAfterCommitFailure();
        MMCR.LOG.warn("Native recipe payment is uncertain: controller={}", controller.getBlockPos(), exception);
        if (!current) return;
        releaseStressContributions();
        failure = failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of());
        status = CraftingStatus.failure(failureUnloc(failure));
    }

    private boolean consumePaidPrefetch(RecipeCommitLedger payment) {
        if (activePrefetches.isEmpty()) return true;
        TickAttempt attempt = tickAttempt;
        ExecutionStatus rejected;
        try {
            rejected = consumePrefetchedEnergy();
        } catch (RuntimeException exception) {
            // A successful debit publishes its credit before invoking reservation-owner callbacks.
            // A later callback failure must neither erase that credit nor replay an ordinary I/O batch.
            if (ledger != payment || activeRecipe != attempt.recipe()) return false;
            if (payment.state().phase() == RecipeCommitLedger.Phase.UNCERTAIN) payment.pauseAfterCommitFailure();
            logTickFailure("prefetch_notification", controller.executionRuntimeSnapshot(), attempt.recipe().getRecipe(), exception);
            waiting(failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()), false);
            return false;
        }
        if (!attemptIdentityCurrent(attempt)) return false;
        if (rejected == null) return attemptCurrent(attempt);
        // Per-allocation credit already records every successful debit. Retry only unpaid credit.
        waiting(rejected, false);
        return false;
    }

    private void settleGrant(ActiveMachineRecipe recipe, RecipeCommitLedger payment) {
        if (recipe.isFinishPending()) laneReservations.onRecipeFinished();
        payment.settleTick(recipe.getTick(), recipe.isFinishPending());
    }

    private void completePaidTick(@Nullable ProcessingTick preparation, ActiveMachineRecipe recipe,
                                  RecipeCommitLedger payment, TickAttempt attempt) {
        // Both callers validated immediately before entering; no external operation intervenes.
        if (!attemptBound(attempt)) return;
        if (preparation != null && !executeTickPhase(CapabilityTickPhase.AFTER_INPUTS, preparation)) {
            if (attemptCurrent(attempt)) {
                recipe.applyTickGrant(true, false, currentGameTime());
                settleGrant(recipe, payment);
            }
            return;
        }
        if (!attemptCurrent(attempt)) return;
        int gameTime = currentGameTime();
        boolean finalTick = recipe.needsFinishCommit();
        if (!finalTick) {
            recipe.applyTickGrant(true, false, gameTime);
            settleGrant(recipe, payment);
        }
        if (preparation != null && !executeTickPhase(CapabilityTickPhase.AFTER_RECIPE, preparation)) {
            if (attemptCurrent(attempt)) {
                if (finalTick) recipe.applyTickGrant(true, false, gameTime);
                settleGrant(recipe, payment);
            }
            return;
        }
        if (preparation != null && !attemptCurrent(attempt)) return;
        if (finalTick) recipe.beginFinishCommit();
        settleGrant(recipe, payment);
        failure = null;
        status = CraftingStatus.working();
    }

    public void setScreenText(@Nullable ControllerScreenText screenText) {
        this.screenText = screenText;
    }

    /** Prepares a pattern start without consuming resources or occupying this runtime. */
    public @Nullable PreparedStart preparePatternStart(MachineRecipe recipe, long requestedParallelism,
                                                       List<MachineCapability> requestCapabilities) {
        return preparePatternStart(recipe, requestedParallelism, requestCapabilities, null);
    }

    /** Probe live, source-scoped inputs without invoking hooks, reserving a lane or paying. */
    public long probeHostedPattern(EffectiveRecipe recipe, List<MachineCapability> inputs, BlockPos source) {
        return probeHostedPattern(recipe, inputs, source, false);
    }

    public long previewHostedPattern(EffectiveRecipe recipe, List<MachineCapability> inputs, BlockPos source) {
        return probeHostedPattern(recipe, inputs, source, true);
    }

    private long probeHostedPattern(EffectiveRecipe recipe, List<MachineCapability> inputs, BlockPos source, boolean preview) {
        var runtime = controller.executionRuntimeSnapshot();
        if (AsyncRequirementPlanner.capturedRequirementFailure(controller, runtime, recipe.requirements()) != null) return 0;
        var context = new CraftingContext(components.capabilitySnapshot(), contextModifiers(runtime))
                .withReservationOwner(laneReservations).forPatternStart(inputs, source);
        var facets = prefetchFacets(inputs);
        var planned = planStartInputs(context, recipe.requirements(), facets, recipe.parallelismLimit());
        if (!planned.successful() || planned.plan() == null) return 0;
        long limit = planned.plan().parallelism();
        if (facets.isEmpty() || prefetchedEnergyFits(recipe, limit, facets, preview)) return limit;
        long low = 0, high = limit - 1;
        while (low < high) {
            long mid = low + (high - low + 1) / 2;
            if (prefetchedEnergyFits(recipe, mid, facets, preview)) low = mid;
            else high = mid - 1;
        }
        return low;
    }

    private static boolean prefetchedEnergyFits(EffectiveRecipe recipe, long count, List<RecipeEnergyPrefetchFacet> facets, boolean preview) {
        if (preview) return EnergyPrefetchLedger.previewFits(recipe.requirements(), recipe.duration(), count, facets);
        return EnergyPrefetchLedger.allocate(recipe.requirements(), recipe.duration(), count, facets, true).failureIndex() < 0;
    }

    /** A hosted start uses the payable prefix but keeps the source and catalyst fences of an external start. */
    public @Nullable PreparedStart prepareHostedPatternStart(MachineRecipe recipe, long parallelism,
                                                             List<MachineCapability> inputs, BlockPos source) {
        PreparedStart prepared = preparePatternStart(recipe, parallelism, inputs, source);
        if (prepared != null) pendingExactPatternStart = true;
        return prepared;
    }

    /** Plans the complete request on this runtime, never a prefix or a second lane. */
    public @Nullable PreparedStart prepareExactPatternStart(MachineRecipe recipe, long recipeParallelism,
                                                            List<MachineCapability> requestCapabilities,
                                                            @Nullable BlockPos requestSource) {
        PreparedStart prepared = preparePatternStart(recipe, recipeParallelism, requestCapabilities, requestSource);
        if (prepared == null) return null;
        if (prepared.plan().parallelism() != recipeParallelism
                || !strictPatternAmounts(prepared.effective(), recipeParallelism)
                || !samePromisedOutputs(prepared.recipe().outputs(), prepared.effective().outputs(), recipeParallelism)
                || pendingPatternStart != prepared || !preparedStartCurrent(prepared)) {
            releasePatternStart(prepared);
            return null;
        }
        pendingExactPatternStart = true;
        return prepared;
    }

    public boolean requiresPatternRequest() { return requiresPatternRequest; }

    /** Compares nominal output totals and probabilities without constructing scaled stacks or sampling. */
    public static boolean samePromisedOutputs(List<MachineOutput> expected, List<MachineOutput> actual,
                                              long parallelism) {
        if (parallelism <= 0L) return false;
        try {
            return promisedOutputTotals(expected, parallelism).equals(promisedOutputTotals(actual, parallelism));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static Map<Object, Long> promisedOutputTotals(List<MachineOutput> outputs, long parallelism) {
        Map<Object, Long> totals = new LinkedHashMap<>();
        for (MachineOutput output : outputs) {
            long amount = MachineOutput.scaledAmount(output);
            if (amount <= 0L) throw new IllegalArgumentException("Invalid output amount");
            var identity = output.patternPromiseIdentity();
            if (identity == null) throw new IllegalArgumentException("Unknown output identity");
            Object key = List.of(output.outputType(), identity);
            // Two independent chance rolls are not interchangeable with one larger chance stack.
            if (output.chance() != 1F) key = List.of(key, amount);
            totals.merge(List.of(key, output.chance()), Math.multiplyExact(amount, parallelism), Math::addExact);
        }
        return totals;
    }

    private boolean strictPatternAmounts(RecipeStartContext.ExecutionSnapshot effective, long parallelism) {
        try {
            Map<Object, Long> totals = new LinkedHashMap<>();
            var registries = registryAccess();
            var ops = registries == null ? JsonOps.INSTANCE : registries.createSerializationContext(JsonOps.INSTANCE);
            for (MachineRequirement requirement : effective.requirements()) {
                long amount = requirement.batchAmount(effective.duration());
                // Lack of a linear bound forbids compression, not a single native request.
                if (amount <= 0L) continue;
                var key = List.of(requirement.type().id(), requirement.io(), requirement.tags(), requirement.batchIdentity(ops));
                totals.merge(key, Math.multiplyExact(amount, parallelism), Math::addExact);
            }
            return true;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    public @Nullable PreparedStart preparePatternStart(MachineRecipe recipe, long requestedParallelism,
                                                       List<MachineCapability> requestCapabilities,
                                                       @Nullable BlockPos requestSource) {
        return preparePatternStart(recipe, requestedParallelism, requestCapabilities, requestSource, null);
    }

    /** Rebuilds transient inputs at most at q, the admitted p, and finally one copy. */
    public @Nullable PreparedStart preparePendingPatternStart(MachineRecipe recipe, long requestedParallelism,
                                                              LongFunction<List<MachineCapability>> capabilitiesForParallelism,
                                                              @Nullable BlockPos requestSource) {
        if (capabilitiesForParallelism == null) return null;
        return preparePatternStart(recipe, requestedParallelism, null, requestSource, capabilitiesForParallelism);
    }

    private @Nullable PreparedStart preparePatternStart(MachineRecipe recipe, long requestedParallelism,
                                                        List<MachineCapability> requestCapabilities,
                                                        @Nullable BlockPos requestSource,
                                                        @Nullable LongFunction<List<MachineCapability>> capabilitiesForParallelism) {
        if (recipe == null || requestedParallelism <= 0 || active() || errorPaused() || patternStartReserved
                || pendingPatternStart != null || !patternOwnerCurrent()) return null;
        ControllerRuntimeSnapshot runtime = controller.executionRuntimeSnapshot();
        long lifecycle = controller.lifecycleEpoch();
        RecipeCommitLedger originalLedger = ledger;
        BlockEntity sourceOwner = requestSource == null || controller.getLevel() == null ? null
                : controller.getLevel().getBlockEntity(requestSource);
        long isolationChangeVersion = components.inputIsolationChangeVersion();
        long catalogVersion = catalogVersion(recipe.recipePoolId());
        StructureClaimRegistry.ResourceDomain domain = controller.resourceDomain();
        if (!recipeBelongsToMachine(recipe)
                || requestSource != null && !runtime.linkedPortPositions().contains(requestSource)
                || !runtime.moduleConnectionStatus().canRunRecipe(recipe.requiredHostIds())) return null;
        RecipeBehavior behavior = recipeBehavior(runtime);
        if (behavior == null) return null;
        EffectiveRecipe effectiveRecipe = resolve(recipe, runtime);
        if (AsyncRequirementPlanner.capturedRequirementFailure(controller, runtime, effectiveRecipe.requirements()) != null) return null;
        long effectiveParallelism = Math.max(1L, Math.min(requestedParallelism,
                effectiveRecipe.parallelismLimit()));
        List<MachineRequirement> recipeRequirements = effectiveRecipe.requirements();
        List<MachineOutput> outputs = effectiveRecipe.outputs();
        RecipeStartContext.ExecutionSnapshot effective;
        if (behavior.hasBeforeStart()) {
            MachineBehaviorContext machineContext = behaviorContext();
            RecipeStartContext startContext = new RecipeStartContext(machineContext, recipe, requestedParallelism,
                    effectiveParallelism, effectiveRecipe.duration(),
                    MachineRequirement.copyList(recipeRequirements), outputs);
            try {
                behavior.beforeStart().accept(startContext);
            } catch (RuntimeException exception) {
                logCallbackFailure("beforeStart", runtime, recipe, exception);
                return null;
            } finally {
                flushScreenTextReplacements(machineContext.screenText());
            }
            if (startContext.cancelled()) {
                stopEnergyPrefetch();
                for (RecipeEnergyPrefetchFacet facet : prefetchFacets(requestCapabilities)) facet.onPatternPrefetchCancelled(controller);
                return null;
            }
            effective = startContext.snapshot();
        } else {
            effective = new RecipeStartContext.ExecutionSnapshot(effectiveRecipe.duration(),
                    MachineRequirement.copyList(recipeRequirements), outputs);
        }
        if (!startAttemptCurrent(lifecycle, originalLedger) || !patternOwnerCurrent() || !patternSourceCurrent(sourceOwner)
                || pendingPatternStart != null || pendingPaymentStart != null) return null;
        ControllerRuntimeSnapshot current = controller.executionRuntimeSnapshot();
        if (current.structure().version() != runtime.structure().version()
                || current.capabilityVersion() != runtime.capabilityVersion()
                || current.modifierVersion() != runtime.modifierVersion()
                || current.upgradeContentRevision() != runtime.upgradeContentRevision()
                || current.stateVersion() - runtime.stateVersion()
                != components.inputIsolationChangeVersion() - isolationChangeVersion
                || catalogVersion != catalogVersion(recipe.recipePoolId())
                || !Objects.equals(domain, controller.resourceDomain())
                || !recipeBelongsToMachine(recipe)
                || !current.moduleConnectionStatus().canRunRecipe(recipe.requiredHostIds())
                || requestSource != null && !current.linkedPortPositions().contains(requestSource)) return null;
        runtime = current;
        List<MachineRequirement> requirements = effective.requirements().stream()
                .map(MachineRequirement::copyOf).toList();
        if (AsyncRequirementPlanner.capturedRequirementFailure(runtime, requirements) != null
                || behavior.hasBeforeStart() && addedEnvironmentFailure(recipeRequirements, requirements) != null) return null;
        long viewParallelism = effectiveParallelism;
        for (int attempt = 0; attempt < (capabilitiesForParallelism == null ? 1 : 3); attempt++) {
            if (capabilitiesForParallelism != null) {
                requestCapabilities = capabilitiesForParallelism.apply(viewParallelism);
                if (requestCapabilities == null) return null;
            }
            List<RecipeEnergyPrefetchFacet> facets = prefetchFacets(requestCapabilities);
            CraftingContext patternContext = new CraftingContext(components.capabilitySnapshot(), contextModifiers(runtime))
                    .withReservationOwner(laneReservations);
            if (requestSource == null) {
                if (requestCapabilities != null && !requestCapabilities.isEmpty()) {
                    if (patternContext.inputRouting() != null) return null;
                    patternContext = legacyPatternContext(runtime, requestCapabilities);
                }
            } else {
                if (patternContext.inputRouting() != null && patternContext.inputRouting().inputPorts().stream()
                        .noneMatch(port -> port.position().equals(requestSource))) return null;
                patternContext = patternContext.forPatternStart(requestCapabilities, requestSource);
            }
            PlanningResult result = planStartInputs(patternContext, requirements, facets, viewParallelism);
            if (ledger != originalLedger || lifecycle != controller.lifecycleEpoch() || active() || patternStartReserved) return null;
            CraftingPlan plan = result.plan();
            if (capabilitiesForParallelism != null
                    && (!result.successful() || plan == null || plan.parallelism() != viewParallelism)) {
                if (viewParallelism == 1L) {
                    restoreFailure(result.failure() == null ? missingInputStatus() : result.failure());
                    return null;
                }
                viewParallelism = attempt == 0 && result.successful() && plan != null
                        && plan.parallelism() > 0L && plan.parallelism() < viewParallelism ? plan.parallelism() : 1L;
                continue;
            }
            if (!result.successful() || plan == null) {
                restoreFailure(result.failure() == null ? missingInputStatus() : result.failure());
                return null;
            }
            for (RecipeEnergyPrefetchFacet facet : facets) {
                facet.onRecipeSearchStarted(controller);
                facet.onRecipeSearchCandidate(controller, true);
            }
            List<PreparedPrefetch> prefetches = null;
            boolean published = false;
            try {
                try {
                    prefetches = planPrefetches(requirements, effective.duration(), plan.parallelism(), facets);
                } finally {
                    for (RecipeEnergyPrefetchFacet facet : facets) {
                        facet.onRecipeSearchFinished(controller, prefetches != null, true);
                    }
                }
                if (prefetches == null) {
                    if (capabilitiesForParallelism == null || viewParallelism == 1L || attempt >= 2) return null;
                    viewParallelism = 1L;
                    continue;
                }
                PreparedStart prepared = new PreparedStart(effectiveRecipe, runtime, catalogVersion, effective, plan, prefetches,
                        requestCapabilities == null ? List.of() : requestCapabilities, !facets.isEmpty());
                if (!startAttemptCurrent(lifecycle, originalLedger)
                        || !patternOwnerCurrent() || !patternSourceCurrent(sourceOwner) || pendingPatternStart != null || pendingPaymentStart != null
                        || patternStartReserved || !Objects.equals(domain, controller.resourceDomain())
                        || !preparedStartCurrent(prepared)
                        || requestSource != null && !controller.executionRuntimeSnapshot().linkedPortPositions().contains(requestSource)) {
                    return null;
                }
                pendingExactPatternStart = false;
                pendingPatternSourceOwner = sourceOwner;
                pendingPatternSource = requestSource == null ? null : requestSource.immutable();
                pendingPatternDomain = domain;
                pendingPatternLifecycle = lifecycle;
                ledger = new RecipeCommitLedger();
                pendingPatternStart = prepared;
                published = true;
                return pendingPatternStart;
            } finally {
                if (!published && prefetches != null) releaseUnpaidPrefetches(prefetches);
            }
        }
        return null;
    }

    /** Request-only retained materials are checked before their transient views are returned to AE. */
    private static Set<Integer> requestValidatedInputs(List<MachineRequirement> requirements, long parallelism,
                                                       List<MachineCapability> requestCapabilities) {
        if (requestCapabilities == null || requestCapabilities.isEmpty()) return Set.of();
        var context = new CraftingContext(new CapabilitySnapshot(requestCapabilities));
        Set<Integer> validated = new HashSet<>();
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            if (requirement.io() != IOType.INPUT
                     || !(requirement.execution().recordsStartPayment() && requirement.consumptionProbability() == 0F
                    && requirement.type().capabilityIds().stream().anyMatch(id -> RequirementPlanner.isMaterialInput(
                    cn.howxu.mmcr.util.IOType.INPUT, id)))) continue;
            PlanningResult result = context.planInputs(List.of(requirement), parallelism, Set.of(), Set.of());
            if (result.successful() && result.plan() != null && result.plan().parallelism() == parallelism) validated.add(index);
        }
        return Set.copyOf(validated);
    }

    public boolean reservePatternStart() {
        if (active() || errorPaused() || patternStartReserved || !patternOwnerCurrent()) return false;
        patternStartReserved = true;
        if (pendingPatternStart != null) controller.recipeRuntime().updateSlot(this, pendingPatternStart.recipe().source().id());
        return true;
    }

    public void releasePatternStart() {
        PreparedStart prepared = pendingPatternStart;
        pendingPatternStart = null;
        pendingExactPatternStart = false;
        pendingPatternSourceOwner = null;
        if (pendingPaymentStart == prepared) pendingPaymentStart = null;
        pendingPatternSource = null;
        pendingPatternDomain = null;
        patternStartReserved = false;
        if (!active()) releaseStressContributions();
        if (prepared != null) {
            if (!active()) controller.recipeRuntime().updateSlot(this, null);
            releasePreparedPrefetches(prepared);
        }
    }

    /** Returns false when a replacement pattern owns the slot; an already cleared slot needs no runtime release. */
    public boolean releasePatternStart(PreparedStart prepared) {
        if (prepared == null) return false;
        if (pendingPatternStart != prepared) return pendingPatternStart == null;
        releasePatternStart();
        return true;
    }

    public @Nullable ResourceLocation pendingPatternRecipeId() {
        return pendingPatternStart == null ? null : pendingPatternStart.recipe().source().id();
    }

    public boolean commitPatternStart(PreparedStart prepared, Runnable ownershipWrites) {
        Objects.requireNonNull(ownershipWrites, "ownershipWrites");
        if (!patternStartReserved || active() || prepared == null || prepared != pendingPatternStart) return false;
        RecipeCommitLedger payment = ledger;
        boolean complete = false;
        try {
            complete = commitPatternPlan(prepared);
        } catch (RuntimeException exception) {
            if (payment.state().phase() == RecipeCommitLedger.Phase.READY) throw exception;
            payment.pauseAfterCommitFailure();
            if (ledger == payment) quarantineNativeStart(prepared, payment);
        }
        boolean accepted = complete || payment.state().phase() != RecipeCommitLedger.Phase.READY;
        if (!accepted) {
            discardPatternStart(prepared);
            return false;
        }
        try {
            ownershipWrites.run();
        } catch (RuntimeException exception) {
            payment.pauseAfterCommitFailure();
            if (ledger == payment) quarantineNativeStart(prepared, payment);
            MMCR.LOG.warn("Native pattern ownership callback failed: controller={}", controller.getBlockPos(), exception);
        }
        if (complete && ledger == payment && payment.state().phase() != RecipeCommitLedger.Phase.ERROR_PAUSED) {
            activatePatternStart(prepared);
        } else if (pendingPatternStart == prepared) releasePatternStart(prepared);
        else releasePreparedPrefetches(prepared);
        return true;
    }

    public boolean commitPatternStart(PreparedStart prepared) {
        return commitPatternStart(prepared, () -> { });
    }

    boolean commitPatternPlan(PreparedStart prepared) {
        return commitPatternPlan(prepared, () -> true);
    }

    boolean commitPatternPlan(PreparedStart prepared, BooleanSupplier admissionCurrent) {
        if (!patternStartReserved || active() || prepared == null || prepared != pendingPatternStart) return false;
        if (!preparedStartCurrent(prepared) || !admissionCurrent.getAsBoolean()) {
            discardPatternStart(prepared);
            return false;
        }
        pendingPaymentStart = prepared;
        RecipeCommitLedger payment = ledger;
        long lifecycle = controller.lifecycleEpoch();
        try {
            frozenFinish = priceFinishBatch(prepared, Math::random);
            ExecutionStatus commitFailure = commitPreparedStart(prepared);
            if (commitFailure == null) return true;
            if (ledger != payment || lifecycle != controller.lifecycleEpoch()) return false;
            quarantineNativeStart(prepared, payment);
            fail(commitFailure);
            return false;
        } finally {
            // External Pattern callers retain this frame independently of the runtime's current slot.
            if (ledger != payment || lifecycle != controller.lifecycleEpoch() || pendingPaymentStart != prepared) {
                releasePreparedPrefetches(prepared);
            }
        }
    }

    /** The caller retains this journal through notifications, even if cancellation replaces the runtime ledger. */
    @Nullable RecipeCommitLedger patternStartPayment(PreparedStart prepared) {
        PendingPrefetchStart payment = pendingPrefetchStart;
        return payment != null && payment.prepared() == prepared ? payment.payment() : null;
    }

    void releasePreparedPrefetches(PreparedStart prepared) {
        if (prepared == null) return;
        PendingPrefetchStart payment = pendingPrefetchStart;
        if (payment != null && payment.prepared() == prepared) {
            if (payment.payment().state().paidAttempts() > 0L) {
                releasePaidStartPrefetches(prepared);
                return;
            }
            pendingPrefetchStart = null;
        }
        releaseUnpaidPrefetches(prepared.prefetches());
    }

    private void releaseUnpaidPrefetches(List<PreparedPrefetch> prefetches) {
        for (PreparedPrefetch prefetch : prefetches) {
            if (prefetch.released || prefetch.transferred || prefetch.inFlight) continue;
            try {
                long acquired = prefetch.confirmedAmount();
                // An opaque throwing operation cannot authorize releasing somebody else's reservation.
                if (acquired < 0L) continue;
                prefetch.released = true;
                if (acquired > 0L && prefetch.facet().releaseReservation(acquired) != acquired) prefetch.releaseFailed = true;
                if (acquired < prefetch.plan().amount()) prefetch.facet().restoreReservation(prefetch.plan().amount() - acquired);
            } catch (RuntimeException exception) {
                prefetch.releaseFailed = true;
                MMCR.LOG.warn("Failed to release native start ownership: controller={} key={}",
                        controller.getBlockPos(), prefetch.reservationKey(), exception);
            }
        }
    }

    private void releasePaidStartPrefetches(PreparedStart prepared) {
        if (pendingPrefetchStart != null && pendingPrefetchStart.prepared() == prepared) pendingPrefetchStart = null;
        releasePreparedPrefetches(prepared);
    }

    private void discardPatternStart(PreparedStart prepared) {
        if (pendingPatternStart == prepared) releasePatternStart();
        else releasePreparedPrefetches(prepared);
    }

    boolean preparedStartCurrent(PreparedStart prepared) {
        ControllerRuntimeSnapshot current = controller.executionRuntimeSnapshot();
        return prepared.runtime().structure().version() == current.structure().version()
                && (prepared != pendingPatternStart || patternOwnerCurrent()
                && pendingPatternLifecycle == controller.lifecycleEpoch()
                && patternSourceCurrent(pendingPatternSourceOwner)
                && Objects.equals(pendingPatternDomain, controller.resourceDomain())
                && (pendingPatternSource == null || current.linkedPortPositions().contains(pendingPatternSource)))
                && prepared.runtime().capabilityVersion() == current.capabilityVersion()
                && prepared.runtime().modifierVersion() == current.modifierVersion()
                && prepared.runtime().stateVersion() == current.stateVersion()
                && (prepared.plan().inputRoutingRevision() < 0L
                || prepared.plan().inputRoutingRevision() == components.inputRoutingRevision())
                && recipeBelongsToMachine(prepared.recipe().source())
                && current.moduleConnectionStatus().canRunRecipe(prepared.recipe().source().requiredHostIds())
                && prepared.catalogVersion() == catalogVersion(prepared.recipe().source().recipePoolId());
    }

    private boolean patternOwnerCurrent() {
        return !controller.isRemoved() && (!(controller.getLevel() instanceof ServerLevel level)
                || controller.recipeExecutionEligible(level));
    }

    private boolean patternSourceCurrent(@Nullable BlockEntity owner) {
        return owner == null || !owner.isRemoved() && controller.getLevel() != null
                && controller.getLevel().getBlockEntity(owner.getBlockPos()) == owner;
    }

    private static long catalogVersion(ResourceLocation recipePoolId) {
        return RecipeRegistry.catalogForPool(recipePoolId).version();
    }

    boolean activatePatternStart(PreparedStart prepared) {
        PendingPrefetchStart payment = pendingPrefetchStart;
        if (payment == null || payment.prepared() != prepared || payment.payment().state().paidAttempts() == 0L) return false;
        if (payment.payment() != ledger || payment.lifecycle() != controller.lifecycleEpoch()) {
            releasePaidStartPrefetches(prepared);
            return false;
        }
        pendingPrefetchStart = null;
        tickAttempt = null;
        pendingPaymentStart = null;
        activeRecipe = acceptedRecipe;
        requiresPatternRequest = pendingExactPatternStart;
        activeRecipe.setParallelism(prepared.plan().parallelism());
        setActiveInputScope(prepared.plan().inputScope());
        finishPlan = null;
        effectiveRequirements = MachineRequirement.copyList(prepared.effective().requirements().stream()
                .map(MachineRequirement::copyOf).toList());
        effectiveOutputs = MachineOutput.copyList(prepared.effective().outputs());
        presentationEpoch++;
        ActiveMachineRecipe activatingRecipe = activeRecipe;
        activatePrefetches(prepared.prefetches(), effectiveRequirements, activeRecipe.getParallelism());
        if (ledger != payment.payment() || activeRecipe != activatingRecipe
                || controller.lifecycleEpoch() != payment.lifecycle()) return false;
        Set<Integer> admittedInputs = new HashSet<>();
        for (int index = 0; index < effectiveRequirements.size(); index++) {
            if (activeRecipe.inputConsumptionPlan().consumedBatches(index) > 0) admittedInputs.add(index);
        }
        captureInputState(effectiveRequirements, prepared.plan(), admittedInputs);
        captureVersions(prepared.runtime());
        pendingPatternStart = null;
        pendingExactPatternStart = false;
        pendingPatternSourceOwner = null;
        pendingPatternSource = null;
        pendingPatternDomain = null;
        patternStartReserved = false;
        status = CraftingStatus.working();
        failure = null;
        ledger.settleTick(0, false);
        if (errorPaused()) restoreFailure(failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()));
        controller.recipeRuntime().track(this);
        controller.onPatternStartCommitted();
        return true;
    }

    public record PreparedStart(EffectiveRecipe recipe, ControllerRuntimeSnapshot runtime, long catalogVersion,
                                RecipeStartContext.ExecutionSnapshot effective, CraftingPlan plan,
                                List<PreparedPrefetch> prefetches, List<MachineCapability> requestCapabilities,
                                boolean energyInputsExcluded) {
        public PreparedStart {
            prefetches = List.copyOf(prefetches);
            requestCapabilities = List.copyOf(requestCapabilities);
        }

        public PreparedStart(EffectiveRecipe recipe, ControllerRuntimeSnapshot runtime, long catalogVersion,
                             RecipeStartContext.ExecutionSnapshot effective, CraftingPlan plan,
                             List<PreparedPrefetch> prefetches, List<MachineCapability> requestCapabilities) {
            this(recipe, runtime, catalogVersion, effective, plan, prefetches, requestCapabilities, !prefetches.isEmpty());
        }

        public PreparedStart(EffectiveRecipe recipe, ControllerRuntimeSnapshot runtime, long catalogVersion,
                             RecipeStartContext.ExecutionSnapshot effective, CraftingPlan plan,
                             List<PreparedPrefetch> prefetches) {
            this(recipe, runtime, catalogVersion, effective, plan, prefetches, List.of());
        }

        public PreparedStart(EffectiveRecipe recipe, ControllerRuntimeSnapshot runtime,
                             RecipeStartContext.ExecutionSnapshot effective, CraftingPlan plan,
                             List<PreparedPrefetch> prefetches) {
            this(recipe, runtime, CraftingRuntime.catalogVersion(recipe.source().recipePoolId()), effective, plan,
                    prefetches);
        }
    }

    static final class PreparedPrefetch {
        private final String reservationKey;
        private final RecipeEnergyPrefetchFacet facet;
        private final RecipeEnergyPrefetchFacet.PrefetchPlan plan;
        private boolean committed;
        private boolean attempted;
        private boolean inFlight;
        private boolean released;
        private boolean releaseFailed;
        private boolean transferred;

        PreparedPrefetch(String reservationKey, RecipeEnergyPrefetchFacet facet,
                         RecipeEnergyPrefetchFacet.PrefetchPlan plan) {
            this.reservationKey = reservationKey;
            this.facet = facet;
            this.plan = plan;
        }

        String reservationKey() { return reservationKey; }

        RecipeEnergyPrefetchFacet facet() { return facet; }

        RecipeEnergyPrefetchFacet.PrefetchPlan plan() { return plan; }

        long confirmedAmount() {
            if (released || !attempted) return 0L;
            long amount = plan.committedAmount().getAsLong();
            if (amount == -1L && committed) return plan.amount();
            return amount >= 0L && amount <= plan.amount() ? amount : -1L;
        }
    }

    /** Owns start reservations until activation or cancellation, independently of a replacement ledger.
     * @author howxu <dev@howxu.cn>
     */
    private record PendingPrefetchStart(PreparedStart prepared, RecipeCommitLedger payment, long lifecycle) { }


    /** Start preparation does not pay resources or admit an execution. @author howxu <dev@howxu.cn> */
    public enum PreparationResult { READY, DEFERRED, FAILED, CANCELLED }

    /** Only READY carries a prepared execution. @author howxu <dev@howxu.cn> */
    public record StartPreparation(PreparationResult result,
                                   @Nullable RecipeStartContext.ExecutionSnapshot execution) { }

    /** Executes the start behavior callback before shared-IO native admission is requested. */
    public StartPreparation prepareStartAttempt(MachineRecipe recipe, long requestedParallelism) {
        if (active() || patternStartReserved || pendingPatternStart != null || pendingPaymentStart != null) {
            return new StartPreparation(PreparationResult.DEFERRED, null);
        }
        if (recipe == null || requestedParallelism <= 0) {
            fail(failure(BuiltinFailureReasons.RECIPE_START, FailurePhase.RECIPE_START, Map.of()));
            return new StartPreparation(PreparationResult.FAILED, null);
        }
        long lifecycle = controller.lifecycleEpoch();
        RecipeCommitLedger originalLedger = ledger;
        try {
            StartPreparation prepared = prepareStartAttempt(recipe, requestedParallelism, lifecycle, originalLedger);
            if (!startAttemptCurrent(lifecycle, originalLedger)) {
                return new StartPreparation(PreparationResult.CANCELLED, null);
            }
            if (prepared.result() == PreparationResult.READY
                    && (patternStartReserved || pendingPatternStart != null || pendingPaymentStart != null)) {
                return new StartPreparation(PreparationResult.DEFERRED, null);
            }
            return prepared;
        } catch (RuntimeException exception) {
            MMCR.LOG.warn("Recipe start preparation failed: recipe={} controller={}",
                    recipe.id(), controller.getBlockPos(), exception);
            if (!startAttemptCurrent(lifecycle, originalLedger)) {
                return new StartPreparation(PreparationResult.CANCELLED, null);
            }
            fail(failure(BuiltinFailureReasons.RECIPE_START, FailurePhase.RECIPE_START, Map.of()));
            return new StartPreparation(PreparationResult.FAILED, null);
        }
    }

    private StartPreparation prepareStartAttempt(MachineRecipe recipe, long requestedParallelism,
                                                 long lifecycle, RecipeCommitLedger originalLedger) {
        ControllerRuntimeSnapshot runtime = controller.executionRuntimeSnapshot();
        if (!recipeBelongsToMachine(recipe)) {
            fail(failure(BuiltinFailureReasons.RECIPE_START, FailurePhase.RECIPE_START,
                    Map.of("reason", "recipe_pool")));
            return new StartPreparation(PreparationResult.FAILED, null);
        }
        if (!runtime.moduleConnectionStatus().canRunRecipe(recipe.requiredHostIds())) {
            fail(failure(BuiltinFailureReasons.MODULE_CONNECTION, FailurePhase.RECIPE_START, Map.of()));
            return new StartPreparation(PreparationResult.FAILED, null);
        }
        RecipeBehavior behavior = recipeBehavior(runtime);
        if (behavior == null) {
            fail(failure(BuiltinFailureReasons.RECIPE_BEHAVIOR, FailurePhase.RECIPE_START, Map.of()));
            return new StartPreparation(PreparationResult.FAILED, null);
        }
        EffectiveRecipe effectiveRecipe = resolve(recipe, runtime);
        if (!startAttemptCurrent(lifecycle, originalLedger)) {
            return new StartPreparation(PreparationResult.CANCELLED, null);
        }
        long effectiveParallelism = Math.max(1L, Math.min(requestedParallelism,
                effectiveRecipe.parallelismLimit()));
        List<MachineRequirement> requirements = effectiveRecipe.requirements();
        if (!behavior.hasBeforeStart()) {
            return new StartPreparation(PreparationResult.READY,
                    new RecipeStartContext.ExecutionSnapshot(effectiveRecipe.duration(), requirements, effectiveRecipe.outputs()));
        }
        MachineBehaviorContext machineContext = behaviorContext();
        RecipeStartContext startContext = new RecipeStartContext(machineContext, recipe, requestedParallelism,
                effectiveParallelism, effectiveRecipe.duration(),
                MachineRequirement.copyList(requirements), effectiveRecipe.outputs());
        if (!startAttemptCurrent(lifecycle, originalLedger)) {
            return new StartPreparation(PreparationResult.CANCELLED, null);
        }
        try {
            behavior.beforeStart().accept(startContext);
        } catch (RuntimeException exception) {
            logCallbackFailure("beforeStart", runtime, recipe, exception);
            if (!startAttemptCurrent(lifecycle, originalLedger)) {
                return new StartPreparation(PreparationResult.CANCELLED, null);
            }
            fail(failure(BuiltinFailureReasons.RECIPE_BEHAVIOR, FailurePhase.RECIPE_START, Map.of()));
            return new StartPreparation(PreparationResult.FAILED, null);
        } finally {
            flushScreenTextReplacements(machineContext.screenText());
        }
        if (!startAttemptCurrent(lifecycle, originalLedger)) {
            return new StartPreparation(PreparationResult.CANCELLED, null);
        }
        if (startContext.cancelled()) {
            stopEnergyPrefetch();
            failure = null;
            status = CraftingStatus.IDLE;
            return new StartPreparation(PreparationResult.CANCELLED, null);
        }
        if (patternStartReserved || pendingPatternStart != null || pendingPaymentStart != null) {
            return new StartPreparation(PreparationResult.DEFERRED, null);
        }
        var execution = startContext.snapshot();
        var reason = addedEnvironmentFailure(requirements, execution.requirements());
        if (reason != null) {
            fail(failure(reason, FailurePhase.RECIPE_START, Map.of()));
            return new StartPreparation(PreparationResult.FAILED, null);
        }
        return new StartPreparation(PreparationResult.READY, execution);
    }

    // Only predicates introduced by beforeStart lack an admission decision.
    private @Nullable FailureReason addedEnvironmentFailure(List<MachineRequirement> original, List<MachineRequirement> effective) {
        var added = effective.stream().filter(r -> r instanceof EnvironmentCondition && !original.contains(r)).toList();
        return added.isEmpty() ? null : AsyncRequirementPlanner.environmentFailure(controller, added);
    }

    private boolean startAttemptCurrent(long lifecycle, RecipeCommitLedger payment) {
        return lifecycle == controller.lifecycleEpoch() && payment == ledger && !active();
    }

    private FrozenFinishBatch priceFinishBatch(PreparedStart prepared, DoubleSupplier random) {
        return FrozenFinishBatch.price(compiledFinishRequirements(prepared.effective().requirements(),
                prepared.effective().outputs(), true), prepared.plan().parallelism(), random);
    }

    /** Price a base candidate against its current input scope. A submitted debit is not a running process. */
    public void submitCandidate(MachineRecipe recipe, long maximum, @Nullable InputScope scope, BooleanSupplier valid,
                                Consumer<Boolean> completion) {
        submitCandidate(recipe, maximum, scope, valid, completion, Math::random);
    }

    void submitCandidate(MachineRecipe recipe, long maximum, @Nullable InputScope scope, BooleanSupplier valid,
                         Consumer<Boolean> completion, DoubleSupplier random) {
        StartPreparation preparation = prepareStartAttempt(recipe, maximum);
        if (preparation.result() != PreparationResult.READY || !valid.getAsBoolean() || !patternOwnerCurrent()) {
            completion.accept(false);
            return;
        }
        ControllerRuntimeSnapshot snapshot = controller.executionRuntimeSnapshot();
        var definition = resolve(recipe, snapshot);
        var execution = preparation.execution();
        var requirements = execution.requirements();
        var facets = prefetchFacets(List.of());
        long limit = Math.min(maximum, definition.parallelismLimit());
        var indexes = startInputIndexes(requirements, facets);
        var inputs = indexes.stream().map(requirements::get).toList();
        var sampled = new Sampling(random);
        boolean fractional = inputs.stream().anyMatch(input -> input.consumptionProbability() > 0F && input.consumptionProbability() < 1F);
        var pricing = new CraftingContext(components.capabilitySnapshot(), contextModifiers(snapshot), scope,
                fractional ? Sampling.nominalInputs() : sampled).withReservationOwner(laneReservations);
        var price = pricing.planRequirements(inputs, limit, Map.of(), indexes);
        if (!price.successful() || !valid.getAsBoolean()) {
            if (price.failure() != null) fail(price.failure());
            completion.accept(false);
            return;
        }
        long batches = price.plan().parallelism();
        var selectedScope = price.plan().inputScope();
        var actual = fractional ? new CraftingContext(components.capabilitySnapshot(), contextModifiers(snapshot), selectedScope, sampled)
                .withReservationOwner(laneReservations).planRequirements(inputs, batches, Map.of(), indexes) : price;
        if (!actual.successful() || actual.plan().parallelism() != batches || !valid.getAsBoolean()) {
            if (actual.failure() != null) fail(actual.failure());
            completion.accept(false);
            return;
        }
        var priced = new PreparedStart(definition, snapshot, execution, actual.plan(), List.of());
        var outputs = priceFinishBatch(priced, random);
        var payment = new RecipeCommitLedger();
        long lifecycle = controller.lifecycleEpoch();
        ledger = payment;
        pendingPaymentStart = priced;
        BooleanSupplier current = () -> ledger == payment && pendingPaymentStart == priced
                && lifecycle == controller.lifecycleEpoch() && valid.getAsBoolean() && preparedStartCurrent(priced);
        var binding = components.recipeInputPorts();
        var debit = new PlanningContext(batches, 0, false, new PlanningReservations(), Map.of(),
                components.inputRouting(), selectedScope, sampled, laneReservations);
        binding.submitStart(controller, inputs, indexes, debit, actual, current, planned -> {
            boolean started = false;
            try {
                if (!current.getAsBoolean()) return;
                if (!planned.successful()) { fail(planned.failure()); return; }
                var prefetches = planPrefetches(requirements, execution.duration(), batches, facets);
                if (prefetches == null) {
                    fail(failure(BuiltinFailureReasons.MISSING_ENERGY, FailurePhase.RECIPE_START, Map.of()));
                    return;
                }
                if (!current.getAsBoolean()) { releaseUnpaidPrefetches(prefetches); return; }
                var prepared = new PreparedStart(definition, snapshot, priced.catalogVersion(), execution,
                        planned.plan(), prefetches, List.of(), !facets.isEmpty());
                pendingPaymentStart = prepared;
                frozenFinish = outputs;
                finishStartPayment(prepared, payment, lifecycle);
                started = ledger == payment && active() && recipe() == recipe && (payment.state().paidAttempts() > 0
                        || hasOrdinaryNativeEffects(prepared.plan(), laneReservations));
            } finally {
                if (ledger == payment && !active()) {
                    if (pendingPaymentStart == priced) pendingPaymentStart = null;
                    frozenFinish = null;
                }
                completion.accept(started);
            }
        });
    }

    /** A queued quote is not a native payment. Detach it before a replacement claims the slot. */
    public void cancelUnpaidCandidate() {
        if (pendingPaymentStart != null && pendingPaymentStart != pendingPatternStart && pendingPrefetchStart == null
                && ledger.state().phase() == RecipeCommitLedger.Phase.READY) pendingPaymentStart = null;
    }

    private CraftingStatus finishStartPayment(PreparedStart prepared, RecipeCommitLedger payment, long lifecycle) {
        ControllerRuntimeSnapshot runtime = prepared.runtime();
        CraftingPlan plan = prepared.plan();
        boolean committed = false;
        try {
            ExecutionStatus commitFailure = commitPreparedStart(prepared);
            if (!startAttemptCurrent(lifecycle, payment)) return status;
            if (commitFailure != null) {
                if (payment != ledger || lifecycle != controller.lifecycleEpoch()) return status;
                quarantineNativeStart(prepared, payment);
                return fail(commitFailure);
            }
            committed = true;
        } catch (RuntimeException exception) {
            committed = payment.state().phase() == RecipeCommitLedger.Phase.RESOURCE_PAID;
            if (!committed) {
                MMCR.LOG.warn("Native recipe start failed: controller={}", controller.getBlockPos(), exception);
                if (payment != ledger || lifecycle != controller.lifecycleEpoch()) return status;
                quarantineNativeStart(prepared, payment);
                return fail(missingInputStatus());
            }
            payment.pauseAfterCommitFailure();
            MMCR.LOG.warn("Recipe start paid before notification failure: controller={}", controller.getBlockPos(), exception);
        } finally {
            if (pendingPaymentStart == prepared) pendingPaymentStart = null;
            if (!committed) {
                if (payment == ledger && lifecycle == controller.lifecycleEpoch()) releaseStressContributions();
                releasePreparedPrefetches(prepared);
            }
        }
        if (lifecycle != controller.lifecycleEpoch() || payment != ledger || active()
                || pendingPrefetchStart == null || pendingPrefetchStart.prepared() != prepared) {
            releasePaidStartPrefetches(prepared);
            return status;
        }
        pendingPrefetchStart = null;

        tickAttempt = null;
        activeRecipe = acceptedRecipe;
        activeRecipe.setParallelism(plan.parallelism());
        setActiveInputScope(plan.inputScope());
        requiresPatternRequest = false;
        finishPlan = null;
        effectiveRequirements = prepared.effective().requirements();
        effectiveOutputs = prepared.effective().outputs();
        presentationEpoch++;
        try {
            ActiveMachineRecipe activatingRecipe = activeRecipe;
            activatePrefetches(prepared.prefetches(), effectiveRequirements, activeRecipe.getParallelism());
            if (ledger != payment || activeRecipe != activatingRecipe || controller.lifecycleEpoch() != lifecycle) return status;
            captureInputState(effectiveRequirements, plan);
            captureVersions(runtime);
            status = CraftingStatus.working();
            failure = null;
            payment.settleTick(0, false);
            if (payment.state().phase() == RecipeCommitLedger.Phase.ERROR_PAUSED) {
                restoreFailure(failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()));
            }
        } catch (RuntimeException exception) {
            MMCR.LOG.warn("Recipe start activation failed after payment: recipe={} controller={}",
                    prepared.recipe().source().id(), controller.getBlockPos(), exception);
            payment.pauseAfterCommitFailure();
            if (lifecycle == controller.lifecycleEpoch() && payment == ledger && active()) {
                restoreFailure(failure(BuiltinFailureReasons.RECIPE_START, FailurePhase.RECIPE_START, Map.of()));
            }
        }
        if (active() && ledger == payment) controller.recipeRuntime().track(this);
        return status;
    }

    boolean idleTickKnownEmpty() {
        return capabilityTickFailure == null && components.tickFacetsKnownAbsent();
    }

    public CapabilityTickResult tickIdle() {
        if (idleTickKnownEmpty()) return CapabilityTickResult.empty();
        if (!components.hasTickFacets()) {
            return handleCapabilityTickResult(CapabilityTickResult.empty());
        }
        MachineBehaviorContext machineContext = behaviorContext();
        capabilityTickContextBuildCountForTesting++;
        return handleCapabilityTickResult(components.executeTickPhase(new CapabilityTickContext(capabilityGameTime(), CapabilityTickPhase.IDLE,
                null, 1L, new CapabilitySnapshot(components.capabilities()), machineContext)));
    }

    public CapabilityTickResult handleCapabilityTickResult(CapabilityTickResult result) {
        if (result == null) throw new IllegalArgumentException("result must not be null");
        boolean recovered = false;
        if (result.failure() != null) {
            capabilityTickFailure = result.failure();
            waiting(result.failure(), false);
        } else if (capabilityTickFailure != null && capabilityTickFailure.equals(failure)) {
            capabilityTickFailure = null;
            failure = null;
            status = active() ? CraftingStatus.working() : CraftingStatus.IDLE;
            recovered = true;
        }
        if (recovered || result.failure() != null || result.stateChanged()) controller.syncRecipeRuntimeFailure(this);
        return result;
    }

    public CraftingStatus finish() {
        if (finishExecuting) return status;
        finishExecuting = true;
        try {
            return finishAttempt();
        } finally {
            finishExecuting = false;
        }
    }

    private CraftingStatus finishAttempt() {
        if (!active()) return status;
        if (ledger.state().outputPaid()) return completeFinish();
        if (errorPaused()) return status;
        if (!versionsCurrent()) return invalidate(BuiltinFailureReasons.VERSION_INVALIDATED, FailurePhase.RUNTIME);
        if (!activeRecipe.isFinishPending()) return status;
        laneReservations.onRecipeFinished();

        ActiveMachineRecipe finishingRecipe = activeRecipe;
        RecipeCommitLedger finishingPayment = ledger;
        long finishingLifecycle = controller.lifecycleEpoch();
        var runtime = controller.executionRuntimeSnapshot();
        PlanningResult result;
        try {
            if (deliveryRequirements == null && !prepareDelivery(runtime)) return status;
            var context = new CraftingContext(components.capabilitySnapshot(), contextModifiers(runtime), activeInputScope,
                    frozenFinish).withReservationOwner(laneReservations);
            result = context.planFixedRequirements(deliveryRequirements, parallelism(), outputPolicies(deliveryRequirements),
                    IntStream.range(0, deliveryRequirements.size()).boxed().toList());
        } catch (IllegalArgumentException exception) {
            logCallbackFailure("beforeFinish.output_validation", runtime, activeRecipe.getRecipe(), exception);
            return finishBlocked(failure(BuiltinFailureReasons.INVALID_OUTPUTS, FailurePhase.FINISH, Map.of()));
        } catch (RuntimeException exception) {
            logFinishFailure("planning", runtime, activeRecipe.getRecipe(), exception);
            return finishBlocked(failure(BuiltinFailureReasons.FINISH, FailurePhase.FINISH, Map.of()));
        }
        if (activeRecipe != finishingRecipe || ledger != finishingPayment
                || controller.lifecycleEpoch() != finishingLifecycle || controller.isRemoved()) return status;
        finishPlan = result.plan();
        if (!result.successful() || finishPlan == null) {
            return finishBlocked(result.failure() == null ? failure(BuiltinFailureReasons.MISSING_OUTPUT, FailurePhase.FINISH, Map.of()) : result.failure());
        }
        boolean committed;
        RecipeCommitLedger payment = ledger;
        ActiveMachineRecipe completingRecipe = activeRecipe;
        try {
            payment.beginNativeExecution();
            committed = finishPlan.commitRuntime(() -> { }, () -> activeRecipe == completingRecipe && ledger == payment
                    && controller.lifecycleEpoch() == finishingLifecycle && !controller.isRemoved());
            if (committed) payment.markOutputPaid();
            else payment.pauseAfterCommitFailure();
        } catch (RuntimeException exception) {
            logFinishFailure("commit", runtime, completingRecipe.getRecipe(), exception);
            if (payment.state().outputPaid()) {
                if (activeRecipe == completingRecipe) return completeFinish();
                return status;
            }
            payment.pauseAfterCommitFailure();
            if (activeRecipe != completingRecipe) return status;
            return finishBlocked(failure(BuiltinFailureReasons.FINISH, FailurePhase.FINISH, Map.of()));
        }
        if (activeRecipe != completingRecipe) return status;
        if (!committed) {
            return finishBlocked(finishPlan.failure());
        }
        return completeFinish();
    }

    private CraftingStatus completeFinish() {
        ActiveMachineRecipe completingRecipe = activeRecipe;
        RecipeCommitLedger payment = ledger;
        tickAttempt = null;
        if (activeRecipe != null) activeRecipe.applyTickGrant(true, true, currentGameTime());
        releaseActivePrefetches(true);
        if (activeRecipe != completingRecipe || ledger != payment) return status;
        activeRecipe = null;
        setActiveInputScope(null);
        finishPlan = null;
        clearEffectiveRecipe();
        consumedAtStart = Set.of();
        retainedInputs = Set.of();
        resourceDomain = null;
        failure = null;
        status = CraftingStatus.IDLE;
        return status;
    }

    private boolean prepareDelivery(ControllerRuntimeSnapshot runtime) {
        RecipeBehavior behavior = recipeBehavior(runtime);
        if (behavior == null) {
            finishBlocked(failure(BuiltinFailureReasons.RECIPE_BEHAVIOR, FailurePhase.FINISH, Map.of()));
            return false;
        }
        List<MachineOutput> outputs = deliveryOutputs == null ? effectiveOutputs : deliveryOutputs;
        if (deliveryOutputs == null && behavior.hasBeforeFinish()) {
            var finishingRecipe = activeRecipe;
            var payment = ledger;
            long lifecycle = controller.lifecycleEpoch();
            var machineContext = behaviorContext();
            var finish = new RecipeFinishContext(machineContext, finishingRecipe.getRecipe(),
                    finishingRecipe.getMaxParallelism(), finishingRecipe.getParallelism(), outputs);
            var original = finish.outputs();
            try {
                behavior.beforeFinish().accept(finish);
            } catch (RuntimeException exception) {
                logCallbackFailure("beforeFinish", runtime, finishingRecipe.getRecipe(), exception);
                if (activeRecipe == finishingRecipe && ledger == payment && lifecycle == controller.lifecycleEpoch()) {
                    finishBlocked(failure(BuiltinFailureReasons.BEHAVIOR_BEFORE_FINISH, FailurePhase.FINISH, Map.of()));
                }
                return false;
            } finally {
                flushScreenTextReplacements(machineContext.screenText());
            }
            if (activeRecipe != finishingRecipe || ledger != payment || lifecycle != controller.lifecycleEpoch()
                    || !patternOwnerCurrent()) return false;
            if (finish.cancelled()) {
                finishBlocked(failure(BuiltinFailureReasons.BEHAVIOR_BEFORE_FINISH_CANCELLED, FailurePhase.FINISH, Map.of()));
                return false;
            }
            if (finish.outputsDiscarded()) {
                payment.markOutputPaid();
                completeFinish();
                return false;
            }
            outputs = finish.outputs();
            // The native hook also permits in-place edits. Reading its local copies does not re-price a batch.
            if (outputs != original || !sameFinishOutputs(effectiveOutputs, outputs)) frozenFinish = null;
            deliveryOutputs = MachineOutput.copyList(outputs);
            outputs = deliveryOutputs;
        }
        var rules = compiledFinishRequirements(effectiveRequirements, outputs, false);
        if (frozenFinish == null) frozenFinish = FrozenFinishBatch.price(rules, parallelism(), Math::random);
        deliveryRequirements = List.copyOf(rules);
        deliveryOutputs = null;
        return true;
    }

    private boolean sameFinishOutputs(List<MachineOutput> before, List<MachineOutput> after) {
        if (before.size() != after.size()) return false;
        for (int i = 0; i < before.size(); i++) {
            var a = before.get(i);
            var b = after.get(i);
            if (b == null || a.outputType() != b.outputType() || a.chance() != b.chance()) return false;
            if (!a.sameResource(b, () -> {
                var ops = registryAccess().createSerializationContext(NbtOps.INSTANCE);
                return MachineOutput.CODEC.encodeStart(ops, a).getOrThrow().equals(MachineOutput.CODEC.encodeStart(ops, b).getOrThrow());
            })) return false;
        }
        return true;
    }

    public boolean active() {
        return activeRecipe != null;
    }

    private boolean needsRecipeTickContext(RecipeBehavior behavior) {
        return behavior.hasRecipeTick() || components.hasTickFacets();
    }

    private ProcessingTick prepareTick(ControllerRuntimeSnapshot runtime, RecipeBehavior behavior) {
        ProcessingTick preparation = new ProcessingTick(runtime, activeRecipe, controller.lifecycleEpoch(), tickAttempt);
        if (needsRecipeTickContext(behavior)) recipeTickContext(preparation);
        return preparation;
    }

    private RecipeTickContext recipeTickContext(ProcessingTick preparation) {
        if (preparation.tickContext == null) {
            CapabilitySnapshot capabilities = new CapabilitySnapshot(components.capabilities());
            if (cachedPublicRequirementSource != effectiveRequirements) {
                cachedPublicRequirementSource = effectiveRequirements;
                cachedPublicRequirements = RecipeTickContext.readOnlyRequirements(effectiveRequirements);
                cachedPublicOutputs = RecipeTickContext.readOnlyOutputs(effectiveOutputs);
            }
            preparation.tickContext = new RecipeTickContext(behaviorContext(capabilities), activeRecipe.getRecipe(),
                    preparation.currentTick, activeRecipe.getTotalTick(), activeRecipe.getParallelism(),
                    cachedPublicRequirements, cachedPublicOutputs, capabilities);
            recipeTickContextBuildCountForTesting++;
        }
        return preparation.tickContext;
    }

    private boolean executeTickPhase(CapabilityTickPhase phase, ProcessingTick preparation) {
        if (!preparationCurrent(preparation)) return false;
        RecipeCommitLedger payment = ledger;
        RecipeCommitLedger.State admission = payment.state();
        CapabilityTickResult result;
        try {
            if (!components.hasTickFacets()) {
                if (capabilityTickFailure != null) handleCapabilityTickResult(CapabilityTickResult.empty());
                return true;
            }
            RecipeTickContext recipeTickContext = recipeTickContext(preparation);
            capabilityTickContextBuildCountForTesting++;
            result = components.executeTickPhase(new CapabilityTickContext(
                    capabilityGameTime(), phase,
                    recipeTickContext, activeRecipe.getParallelism(), new CapabilitySnapshot(components.capabilities()),
                    recipeTickContext.machineContext()), () -> preparationCurrent(preparation),
                    () -> { if (phase == CapabilityTickPhase.BEFORE_RECIPE) payment.beginNativeExecution(); });
            // AFTER operations never erase the already confirmed ordinary payment or granted progress.
            if (!preparationCurrent(preparation)) {
                if (phase == CapabilityTickPhase.BEFORE_RECIPE
                        && payment.state().phase() == RecipeCommitLedger.Phase.UNCERTAIN) payment.pauseAfterCommitFailure();
                return false;
            }
            if (result.failure() != null && payment.state().phase() == RecipeCommitLedger.Phase.UNCERTAIN) {
                payment.pauseAfterCommitFailure();
            } else payment.completePrefetchDebit(admission);
            handleCapabilityTickResult(result);
        } catch (RuntimeException exception) {
            MMCR.LOG.warn("Machine recipe tick capability phase failed: phase={} controller={}", phase,
                    controller.getBlockPos(), exception);
            if (payment.state().phase() == RecipeCommitLedger.Phase.UNCERTAIN) payment.pauseAfterCommitFailure();
            if (ledger != payment || activeRecipe != preparation.recipe
                    || controller.lifecycleEpoch() != preparation.lifecycleEpoch) return false;
            handleCapabilityTickResult(new CapabilityTickResult(List.of(),
                    failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()), false));
            return false;
        }
        return result.failure() == null && preparationCurrent(preparation);
    }

    private boolean preparationCurrent(ProcessingTick preparation) {
        return activeRecipe == preparation.recipe && preparation.lifecycleEpoch == controller.lifecycleEpoch()
                && attemptCurrent(preparation.attempt);
    }

    private boolean beginTickAttempt() {
        if (tickAttempt != null || !active() || status.isPaused()
                || ledger.state().phase() != RecipeCommitLedger.Phase.READY || ledger.state().finalTickPaid()) return false;
        tickAttempt = new TickAttempt(activeRecipe, ledger, controller.lifecycleEpoch());
        return true;
    }

    private boolean attemptCurrent(@Nullable TickAttempt attempt) {
        return attemptBound(attempt) && versionsCurrent();
    }

    /** Identity checks only; never substitutes for live validation across an execution boundary. */
    private boolean attemptBound(@Nullable TickAttempt attempt) {
        return attemptIdentityCurrent(attempt) && !errorPaused();
    }

    private boolean attemptIdentityCurrent(@Nullable TickAttempt attempt) {
        return attempt != null && tickAttempt == attempt && activeRecipe == attempt.recipe() && ledger == attempt.payment()
                && controller.lifecycleEpoch() == attempt.lifecycleEpoch() && patternOwnerCurrent();
    }

    public void pause() {
        controller.recipeRuntime().pause(this);
        releaseStressContributions();
        tickAttempt = null;
        if (active() && !errorPaused()) status = CraftingStatus.paused();
    }

    /** Releases this lane's contributions, including facets no longer in the component snapshot. */
    public void releaseStressContributions() {
        laneReservations.releaseAll();
    }

    public void resume() {
        if (active() && !errorPaused()) {
            status = failure == null ? CraftingStatus.working() : CraftingStatus.failure(failureUnloc(failure));
            if (timerOnly() && !perTickRequirements().isEmpty()) refreshWatchedConditions();
            controller.recipeRuntime().resume(this);
        }
    }

    public @Nullable ExecutionStatus failure() {
        return failure;
    }

    public CraftingStateSnapshot snapshot() {
        CraftingStateSnapshot previous = cachedStateSnapshot;
        ResourceLocation recipeId = activeRecipe == null ? null : activeRecipe.getRecipe().id();
        long structure = structureVersion == Long.MIN_VALUE ? 0L : structureVersion;
        long capability = capabilityVersion == Long.MIN_VALUE ? 0L : capabilityVersion;
        long modifier = modifierVersion == Long.MIN_VALUE ? 0L : modifierVersion;
        CraftingStatus.Status currentStatus = status.getStatus();
        String statusMessage = status.getUnlocMessage();
        if (previous != null && Objects.equals(previous.recipeId(), recipeId)
                && cachedSnapshotStatus == currentStatus
                && Objects.equals(cachedSnapshotStatusMessage, statusMessage)
                && Objects.equals(cachedSnapshotFailure, failure)
                && previous.structureVersion() == structure
                && previous.capabilityVersion() == capability
                && previous.modifierVersion() == modifier
                && previous.tick() == tickCount() && previous.totalTick() == totalTick()
                && previous.parallelism() == parallelism()
                && previous.maxParallelism() == maxParallelism()) {
            // Equal replacement failures need only one deep comparison, even when the payload is reused.
            cachedSnapshotFailure = failure;
            return previous;
        }
        snapshotBuildCountForTesting++;
        cachedStateSnapshot = new CraftingStateSnapshot(recipeId, status, failure,
                structure, capability, modifier, tickCount(), totalTick(), parallelism(), maxParallelism());
        cachedSnapshotStatus = currentStatus;
        cachedSnapshotStatusMessage = statusMessage;
        cachedSnapshotFailure = failure;
        return cachedStateSnapshot;
    }

    int snapshotBuildCountForTesting() {
        return snapshotBuildCountForTesting;
    }

    int recipeTickContextBuildCountForTesting() {
        return recipeTickContextBuildCountForTesting;
    }

    int capabilityTickContextBuildCountForTesting() {
        return capabilityTickContextBuildCountForTesting;
    }

    /** Value-only observation; does not copy the published crafting status. */
    StateObservation observation() {
        return new StateObservation(recipe() == null ? null : recipe().id(), status.getStatus(), status.getUnlocMessage(),
                failure, structureVersion == Long.MIN_VALUE ? 0L : structureVersion,
                capabilityVersion == Long.MIN_VALUE ? 0L : capabilityVersion,
                modifierVersion == Long.MIN_VALUE ? 0L : modifierVersion,
                tickCount(), totalTick(), parallelism(), activeRecipe == null ? 1 : activeRecipe.getMaxParallelism());
    }

    private boolean matchesObservation(@Nullable ResourceLocation recipeId, CraftingStatus.Status observedStatus,
                                       @Nullable String statusMessage, @Nullable ExecutionStatus observedFailure,
                                       long observedStructureVersion, long observedCapabilityVersion,
                                       long observedModifierVersion, int tick, int totalTick,
                                       long parallelism, long maxParallelism) {
        MachineRecipe recipe = recipe();
        return Objects.equals(recipeId, recipe == null ? null : recipe.id())
                && observedStatus == status.getStatus()
                && Objects.equals(statusMessage, status.getUnlocMessage())
                && Objects.equals(observedFailure, failure)
                && observedStructureVersion == (structureVersion == Long.MIN_VALUE ? 0L : structureVersion)
                && observedCapabilityVersion == (capabilityVersion == Long.MIN_VALUE ? 0L : capabilityVersion)
                && observedModifierVersion == (modifierVersion == Long.MIN_VALUE ? 0L : modifierVersion)
                && tick == tickCount() && totalTick == totalTick()
                && parallelism == parallelism() && maxParallelism == maxParallelism();
    }

    /**
     * Scope-owned scalar baseline; never publish or share while borrowed.
     *
     * @author howxu <dev@howxu.cn>
     */
    static class ObservationBuffer {
        private @Nullable ResourceLocation recipeId;
        private CraftingStatus.Status observedStatus;
        private @Nullable String statusMessage;
        private @Nullable ExecutionStatus observedFailure;
        private long observedStructureVersion;
        private long observedCapabilityVersion;
        private long observedModifierVersion;
        private int tick;
        private int totalTick;
        private long parallelism;
        private long maxParallelism;

        void capture(CraftingRuntime runtime) {
            MachineRecipe recipe = runtime.recipe();
            recipeId = recipe == null ? null : recipe.id();
            observedStatus = runtime.status.getStatus();
            statusMessage = runtime.status.getUnlocMessage();
            observedFailure = runtime.failure;
            observedStructureVersion = runtime.structureVersion == Long.MIN_VALUE ? 0L : runtime.structureVersion;
            observedCapabilityVersion = runtime.capabilityVersion == Long.MIN_VALUE ? 0L : runtime.capabilityVersion;
            observedModifierVersion = runtime.modifierVersion == Long.MIN_VALUE ? 0L : runtime.modifierVersion;
            tick = runtime.tickCount();
            totalTick = runtime.totalTick();
            parallelism = runtime.parallelism();
            maxParallelism = runtime.maxParallelism();
        }

        boolean matches(CraftingRuntime runtime) {
            return runtime.matchesObservation(recipeId, observedStatus, statusMessage, observedFailure,
                    observedStructureVersion, observedCapabilityVersion, observedModifierVersion,
                    tick, totalTick, parallelism, maxParallelism);
        }

        void clear() {
            recipeId = null;
            statusMessage = null;
            observedFailure = null;
        }
    }

    /**
     * Immutable scalar state used for factory change detection.
     *
     * @author howxu <dev@howxu.cn>
     */
    record StateObservation(@Nullable ResourceLocation recipeId, CraftingStatus.Status status, String statusMessage,
                            @Nullable ExecutionStatus failure, long structureVersion, long capabilityVersion,
                            long modifierVersion, int tick, int totalTick, long parallelism, long maxParallelism) {
        boolean matches(CraftingRuntime runtime) {
            return runtime.matchesObservation(recipeId, status, statusMessage, failure,
                    structureVersion, capabilityVersion, modifierVersion,
                    tick, totalTick, parallelism, maxParallelism);
        }
    }

    String recipeIdText() {
        ResourceLocation recipeId = recipe() == null ? null : recipe().id();
        if (!Objects.equals(cachedRecipeId, recipeId)) {
            cachedRecipeId = recipeId;
            cachedRecipeIdText = recipeId == null ? "" : recipeId.toString();
        }
        return cachedRecipeIdText;
    }

    public @Nullable MachineRecipe recipe() {
        return activeRecipe == null ? null : activeRecipe.getRecipe();
    }

    public @Nullable ActiveMachineRecipe activeRecipe() {
        return activeRecipe;
    }

    public ControllerRecipePresentation recipePresentation() {
        long currentParallelism = active() ? parallelism() : 0L;
        int currentDuration = active() ? totalTick() : 0;
        long executionRevision = activeRecipe == null ? 0L : activeRecipe.effectiveExecutionRevision();
        if (cachedRecipePresentation != null
                && cachedPresentationRecipe == activeRecipe
                && cachedPresentationEpoch == presentationEpoch
                && cachedActiveExecutionRevision == executionRevision
                && cachedPresentationParallelism == currentParallelism
                && cachedPresentationDuration == currentDuration) {
            return cachedRecipePresentation;
        }
        cachedRecipePresentation = ControllerRecipePresentation.from(this);
        cachedPresentationRecipe = activeRecipe;
        cachedPresentationEpoch = presentationEpoch;
        cachedActiveExecutionRevision = executionRevision;
        cachedPresentationParallelism = currentParallelism;
        cachedPresentationDuration = currentDuration;
        return cachedRecipePresentation;
    }

    /**
     * Temporary string presentation boundary for unchanged Task 7 packet/menu callers.
     * Remove it when those callers consume the typed failure directly.
     */
    public @Nullable String failureUnloc() {
        return failure == null ? null : failureUnloc(failure);
    }

    public int tickCount() {
        return activeRecipe == null ? 0 : clockStart == Long.MIN_VALUE ? activeRecipe.getTick() : clockProgress(capabilityGameTime());
    }

    public int totalTick() {
        return activeRecipe == null ? 0 : activeRecipe.getTotalTick();
    }

    public long parallelism() {
        return activeRecipe == null ? 0 : activeRecipe.getParallelism();
    }

    public long maxParallelism() {
        return activeRecipe == null ? 1L : activeRecipe.getMaxParallelism();
    }

    public boolean finishPending() {
        return activeRecipe != null && activeRecipe.isFinishPending();
    }

    public void recordSearchFailure(@Nullable ExecutionStatus nextFailure) {
        // An idle candidate miss is not a running-recipe failure; let completed outputs coast to their deadline.
        if (active()) releaseStressContributions();
        failure = nextFailure == null
                ? failure(BuiltinFailureReasons.RECIPE_SEARCH, FailurePhase.RECIPE_SEARCH, Map.of()) : nextFailure;
        status = CraftingStatus.failure(failureUnloc(failure));
    }

    public boolean versionsCurrent() {
        return currentBindings();
    }

    private boolean currentBindings() {
        if (!active()) return true;
        ComponentRuntime components = controller.componentRuntime();
        MachineRecipe recipe = activeRecipe.getRecipe();
        return controller.executionStructureCurrent(structureVersion)
                && capabilityVersion == components.capabilityVersion()
                && inputScopeSourcesCurrent()
                && recipeBelongsToMachine(recipe)
                && components.moduleConnectionStatus().canRunRecipe(recipe.requiredHostIds());
    }

    public @Nullable StructureClaimRegistry.ResourceDomain resourceDomain() {
        return resourceDomain;
    }

    public void invalidate() {
        controller.recipeRuntime().stop(this);
        PreparedStart oldPaymentStart = pendingPaymentStart;
        PreparedStart oldPatternStart = pendingPatternStart;
        LaneReservations oldHoldings = laneReservations;
        // Detach the cancelled identity before any native release/owner callback can start its successor.
        pendingPaymentStart = null;
        pendingPatternStart = null;
        pendingExactPatternStart = false;
        pendingPatternSourceOwner = null;
        pendingPatternSource = null;
        pendingPatternDomain = null;
        laneReservations = new LaneReservations();
        tickAttempt = null;
        ledger = new RecipeCommitLedger();
        activeRecipe = null;
        setActiveInputScope(null);
        finishPlan = null;
        clearEffectiveRecipe();
        consumedAtStart = Set.of();
        retainedInputs = Set.of();
        resourceDomain = null;
        patternStartReserved = false;
        failure = null;
        status = CraftingStatus.IDLE;
        {
            try {
                releaseActivePrefetches();
            } finally {
                try {
                    if (oldPatternStart != null) releasePreparedPrefetches(oldPatternStart);
                    if (oldPaymentStart != null && oldPaymentStart != oldPatternStart) releasePreparedPrefetches(oldPaymentStart);
                } finally {
                    oldHoldings.cancel();
                }
            }
        }
    }

    public void invalidateForSmartInterfaceChange() {
        if (!active() && (pendingPrefetchStart == null || pendingPrefetchStart.payment().state().paidAttempts() == 0L)) {
            releasePatternStart();
        }
    }

    public void invalidateForCatalogChange() {
        if (active()) invalidate(BuiltinFailureReasons.VERSION_INVALIDATED, FailurePhase.RUNTIME);
    }

    public void restore(ActiveMachineRecipe restored, @Nullable StructureClaimRegistry.ResourceDomain domain,
                        long restoredStructureVersion, long restoredCapabilityVersion,
                        long restoredModifierVersion, long restoredComponentStateVersion) {
        RecipeCommitLedger restoredPayment = new RecipeCommitLedger();
        if (restored != null) restoredPayment.settleTick(restored.getTick(), restored.isFinishPending());
        if (restored != null && restored.getDataCompound().getBoolean("native_start_uncertain")) {
            restoredPayment.pauseAfterCommitFailure();
        }
        restore(restored, domain, restoredStructureVersion, restoredCapabilityVersion,
                restoredModifierVersion, restoredComponentStateVersion, restoredPayment);
        if (activeRecipe == restored && ledger == restoredPayment) publishPrefetchOwners();
    }

    private void restore(ActiveMachineRecipe restored, @Nullable StructureClaimRegistry.ResourceDomain domain,
                         long restoredStructureVersion, long restoredCapabilityVersion,
                         long restoredModifierVersion, long restoredComponentStateVersion,
                         RecipeCommitLedger restoredPayment) {
        releaseStressContributions();
        if (restored == null || restored.getRecipe() == null) {
            failLoad();
            return;
        }
        ControllerRuntimeSnapshot runtime = controller.executionRuntimeSnapshot();
        if (!recipeBelongsToMachine(restored.getRecipe())) {
            failLoad();
            return;
        }
        List<MachineRequirement> requirements = restored.hasEffectiveExecutionSnapshot()
                ? restored.effectiveRequirements()
                : restored.getRecipe().runtimeRequirements(contextModifiers(runtime));
        if (!restored.hasValidInputConsumptionPlan(requirements)) {
            failLoad();
            return;
        }
        List<MachineOutput> outputs = restored.hasEffectiveExecutionSnapshot()
                ? restored.effectiveOutputs()
                : restored.getRecipe().runtimeMachineOutputs(contextModifiers(runtime));
        if (!restored.hasEffectiveExecutionSnapshot()) {
            restored.setEffectiveExecutionSnapshot(new RecipeStartContext.ExecutionSnapshot(
                    duration(restored.getRecipe(), runtime),
                    MachineRequirement.copyList(requirements), outputs));
            if (restored.getTotalTick() < 1 || restored.getTick() < 0
                    || restored.getTick() > restored.getTotalTick()
                    || (restored.isFinishPending() && restored.getTick() != restored.getTotalTick())) {
                failLoad();
                return;
            }
        }
        ledger = restoredPayment;
        if (!restorePrefetches(restored, requirements)) {
            failLoad();
            return;
        }
        activeRecipe = restored;
        setActiveInputScope(InputScope.legacy());
        tickAttempt = null;
        finishPlan = null;
        resourceDomain = domain;
        structureVersion = restoredStructureVersion;
        capabilityVersion = restoredCapabilityVersion;
        modifierVersion = restoredModifierVersion;
        componentStateVersion = restoredComponentStateVersion;
        upgradeContentRevision = runtime.upgradeContentRevision();
        effectiveRequirements = MachineRequirement.copyList(requirements);
        effectiveOutputs = MachineOutput.copyList(outputs);
        presentationEpoch++;
        Set<Integer> consumed = new HashSet<>();
        Set<Integer> retained = new HashSet<>();
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            if (!requirement.io().isInput() || !requirement.execution().recordsStartPayment()) continue;
            if (restored.inputConsumptionPlan().consumedBatches(index) > 0) consumed.add(index);
            else retained.add(index);
        }
        consumedAtStart = Set.copyOf(consumed);
        retainedInputs = Set.copyOf(retained);
        List<Integer> consumedBatches = new ArrayList<>(requirements.size());
        for (int index = 0; index < requirements.size(); index++) {
            consumedBatches.add(consumed.contains(index) ? 1 : 0);
        }
        activeRecipe.setInputConsumptionPlan(new ActiveMachineRecipe.InputConsumptionPlan(consumedBatches));
        status = CraftingStatus.working();
        failure = null;
    }

    public void rebindCurrentVersions() {
        if (!active()) return;
        ControllerRuntimeSnapshot runtime = controller.executionRuntimeSnapshot();
        if (capabilityVersion != runtime.capabilityVersion()) releaseStressContributions();
        if (!recipeBelongsToMachine(activeRecipe.getRecipe()) || !inputScopeSourcesCurrent()) {
            invalidate(BuiltinFailureReasons.VERSION_INVALIDATED, FailurePhase.RUNTIME);
            return;
        }
        tickAttempt = null;
        captureVersions(runtime);
        controller.recipeRuntime().track(this);
    }

    public void save(CompoundTag output) { save(output, registryAccess()); }

    public void load(CompoundTag input, @Nullable StructureClaimRegistry.ResourceDomain domain) {
        load(input, domain, registryAccess());
    }

    public void save(CompoundTag output, HolderLookup.Provider registries) {
        if (frozenFinish != null && (active() || pendingPaymentStart != null && ledger.state().phase() != RecipeCommitLedger.Phase.READY)) output.putLongArray("frozen_finish_amounts", frozenFinish.amounts());
        output.putBoolean("requires_pattern_request", pendingPaymentStart != null
                && ledger.state().phase() != RecipeCommitLedger.Phase.READY ? pendingExactPatternStart : requiresPatternRequest);
        if (pendingPaymentStart != null && ledger.state().phase() != RecipeCommitLedger.Phase.READY) {
            savePaidStart(output, pendingPaymentStart, registries);
            return;
        }
        boolean present = activeRecipe != null && activeRecipe.getRecipe() != null && !ledger.state().outputPaid();
        output.putBoolean("active", present);
        ledger.save(output);
        CompoundTag failureOutput = new CompoundTag();
        FailureStatusCodec.write(failureOutput, failure);
        output.put("failure", failureOutput);
        if (present) {
            if (deliveryOutputs != null) output.put("delivery_outputs", MachineOutput.CODEC.listOf().encodeStart(
                    registries.createSerializationContext(NbtOps.INSTANCE), deliveryOutputs).getOrThrow());
            if (deliveryRequirements != null) {
                output.put("delivery_requirements", MachineRequirement.CODEC.listOf().encodeStart(
                        registries.createSerializationContext(NbtOps.INSTANCE), deliveryRequirements).getOrThrow());
            }
            output.putLong("structure_version", structureVersion);
            output.putLong("capability_version", capabilityVersion);
            output.putLong("modifier_version", modifierVersion);
            output.putLong("component_state_version", componentStateVersion);
            output.putLong("upgrade_content_revision", upgradeContentRevision);
            savePrefetchAllocations();
            saveInputScope(output, activeInputScope);
            CompoundTag recipeOutput = new CompoundTag();
            activeRecipe.serialize(recipeOutput, registries);
            recipeOutput.putInt("tick", tickCount());
            output.put("recipe", recipeOutput);
        }
    }

    public void load(CompoundTag input, @Nullable StructureClaimRegistry.ResourceDomain domain,
                     HolderLookup.Provider registries) {
        frozenFinish = null;
        deliveryRequirements = null;
        deliveryOutputs = null;
        boolean restoredPatternRequest = input.getBoolean("requires_pattern_request");
        boolean active = input.getBoolean("active");
        if (!active) {
            invalidate();
            requiresPatternRequest = restoredPatternRequest;
            restoreFailure(readFailure(input, null));
            return;
        }
        InputScope restoredScope = readInputScope(input);
        if (restoredScope == null) {
            failLoad();
            return;
        }
        ResourceLocation recipePoolId = controller.currentRecipePoolId();
        if (recipePoolId == null) {
            failLoad();
            return;
        }
        ActiveMachineRecipe.LoadResult loaded = ActiveMachineRecipe.loadForPool(
                input.getCompound("recipe"), registries, recipePoolId);
        if (!loaded.successful()) {
            failLoad();
            return;
        }
        RecipeCommitLedger restoredLedger = new RecipeCommitLedger();
        if (!restoredLedger.load(input, loaded.recipe().getTick(), loaded.recipe().isFinishPending())) {
            failLoad();
            return;
        }
        if (restoredLedger.state().outputPaid()) {
            invalidate();
            return;
        }
        ledger = restoredLedger;
        requiresPatternRequest = restoredPatternRequest;
        long restoredUpgradeContentRevision = (input.contains("upgrade_content_revision") ? input.getLong("upgrade_content_revision") : Long.MIN_VALUE);
        restore(loaded.recipe(), domain,
                input.contains("structure_version") ? input.getLong("structure_version") : Long.MIN_VALUE,
                input.contains("capability_version") ? input.getLong("capability_version") : Long.MIN_VALUE,
                input.contains("modifier_version") ? input.getLong("modifier_version") : Long.MIN_VALUE,
                input.contains("component_state_version") ? input.getLong("component_state_version") : Long.MIN_VALUE,
                restoredLedger);
        if (activeRecipe == loaded.recipe() && ledger == restoredLedger) {
            if (input.contains("frozen_finish_amounts")) frozenFinish = new FrozenFinishBatch(input.getLongArray("frozen_finish_amounts"));
            if (input.contains("delivery_outputs")) {
                deliveryOutputs = MachineOutput.CODEC.listOf().parse(registries.createSerializationContext(NbtOps.INSTANCE),
                        input.get("delivery_outputs")).result().orElse(null);
                if (!finishPending() || deliveryOutputs == null) { failLoad(); return; }
            }
            if (input.contains("delivery_requirements")) {
                var rules = MachineRequirement.CODEC.listOf().parse(registries.createSerializationContext(NbtOps.INSTANCE),
                        input.get("delivery_requirements")).result().orElse(null);
                if (!finishPending() || rules == null || frozenFinish == null || rules.size() != frozenFinish.amounts().length) {
                    failLoad();
                    return;
                }
                deliveryRequirements = rules;
            }
            requiresPatternRequest = restoredPatternRequest;
            setActiveInputScope(restoredScope);
            if (restoredUpgradeContentRevision != Long.MIN_VALUE) {
                upgradeContentRevision = restoredUpgradeContentRevision;
            }
            restoreFailure(readFailure(input, loaded.recipe().getRecipe().id()));
            if (errorPaused() && failure == null) {
                restoreFailure(failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()));
            }
            publishPrefetchOwners();
        }
    }

    private static @Nullable ExecutionStatus readFailure(CompoundTag input, @Nullable ResourceLocation recipeId) {
        if (input.contains("failure")) return FailureStatusCodec.read(input.getCompound("failure"));
        if (!input.getBoolean("has_failure")) return null;
        return FailureStatusMigration.craftingFailure(input.getString("failure_reason"), recipeId);
    }

    public @Nullable InputScope activeInputScope() {
        return activeInputScope != null ? activeInputScope
                : pendingPaymentStart != null && ledger.state().phase() != RecipeCommitLedger.Phase.READY
                ? pendingPaymentStart.plan().inputScope() : null;
    }

    private static void saveInputScope(CompoundTag output, @Nullable InputScope scope) {
        if (scope == null) return;
        CompoundTag node = new CompoundTag();
        node.putInt("version", 1);
        node.putString("kind", scope.kind().name());
        node.put("sources", BlockPos.CODEC.listOf().encodeStart(NbtOps.INSTANCE, scope.sources()).getOrThrow());
        output.put("input_scope", node);
    }

    private static @Nullable InputScope readInputScope(CompoundTag input) {
        if (!input.contains("input_scope")) return InputScope.legacy();
        if (!input.contains("input_scope", Tag.TAG_COMPOUND)) return null;
        CompoundTag node = input.getCompound("input_scope");
        if (node.getInt("version") != 1 || !node.contains("sources")) return null;
        List<BlockPos> positions = BlockPos.CODEC.listOf().parse(NbtOps.INSTANCE,
                node.get("sources")).result().orElse(null);
        if (positions == null || new HashSet<>(positions).size() != positions.size()) return null;
        try {
            InputScope.Kind kind = InputScope.Kind.valueOf(node.getString("kind"));
            if (kind == InputScope.Kind.LEGACY && !positions.isEmpty()
                    || kind == InputScope.Kind.ISOLATED && positions.size() != 1) return null;
            return new InputScope(kind, positions);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private void setActiveInputScope(@Nullable InputScope scope) {
        activeInputScope = scope;
        checkedInputScope = null;
        checkedInputRouting = null;
    }

    private boolean inputScopeSourcesCurrent() {
        if (activeInputScope == null || activeInputScope.kind() == InputScope.Kind.LEGACY) return true;
        // Resolve custom providers live even on a memo hit; their facet presence may change without rebinding.
        InputRoutingFacet routing = components.inputRouting();
        if (checkedInputScope == activeInputScope && checkedInputRouting == routing) return inputScopeSourcesValid;
        Set<BlockPos> positions = components.inputSourcePositions(routing);
        boolean valid = true;
        List<BlockPos> sources = activeInputScope.sources();
        for (int index = 0; index < sources.size(); index++) {
            if (!positions.contains(sources.get(index))) {
                valid = false;
                break;
            }
        }
        checkedInputScope = activeInputScope;
        checkedInputRouting = routing;
        inputScopeSourcesValid = valid;
        inputScopeValidationCountForTesting++;
        return valid;
    }

    int inputScopeValidationCountForTesting() { return inputScopeValidationCountForTesting; }

    private void failLoad() {
        invalidate();
        failure = failure(BuiltinFailureReasons.RECIPE_LOAD, FailurePhase.RECIPE_LOAD, Map.of());
        status = CraftingStatus.failure(failureUnloc(failure));
    }

    private void restoreFailure(@Nullable ExecutionStatus restoredFailure) {
        if (restoredFailure == null) return;
        failure = restoredFailure;
        status = CraftingStatus.failure(failureUnloc(failure));
    }

    private CraftingStatus waiting(@Nullable ExecutionStatus nextFailure) {
        return waiting(nextFailure, true);
    }

    /** Only a pre-commit Create power check may retain the lane's previous input contributions. */
    private CraftingStatus waiting(@Nullable ExecutionStatus nextFailure, boolean allowInputRetention) {
        ActiveMachineRecipe recipe = activeRecipe;
        RecipeCommitLedger payment = ledger;
        LaneReservations owner = laneReservations;
        failure = nextFailure == null
                ? failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()) : nextFailure;
        status = CraftingStatus.failure(failureUnloc(failure));
        boolean retainInput = allowInputRetention && !errorPaused() && isPowerWait(failure);
        if (retainInput) owner.releaseOutputs();
        else owner.releaseAll();
        if (activeRecipe != recipe || ledger != payment) return status;
        if (recipe != null && recipe.getRecipe().doesCancelRecipeOnPerTickFailure()
                && !BuiltinFailureReasons.MISSING_ENERGY.equals(failure.reason())) {
            tickAttempt = null;
            activeRecipe = null;
            setActiveInputScope(null);
            finishPlan = null;
            clearEffectiveRecipe();
            resourceDomain = null;
            laneReservations = new LaneReservations();
            try {
                releaseActivePrefetches();
            } finally {
                owner.cancel();
            }
        }
        return status;
    }

    private boolean isPowerWait(ExecutionStatus status) {
        if (status == null) return false;
        for (var requirement : effectiveRequirements) {
            if (requirement instanceof WatchedCondition condition && condition.retainsInputOn(status.reason())) return true;
        }
        return false;
    }

    private CraftingStatus finishBlocked(@Nullable ExecutionStatus nextFailure) {
        releaseStressContributions();
        failure = nextFailure == null
                ? failure(BuiltinFailureReasons.FINISH, FailurePhase.FINISH, Map.of()) : nextFailure;
        status = CraftingStatus.failure(failureUnloc(failure));
        return status;
    }

    private CraftingStatus invalidate(FailureReason reason, FailurePhase phase) {
        releaseStressContributions();
        tickAttempt = null;
        failure = failure(reason, phase, Map.of());
        releaseActivePrefetches();
        activeRecipe = null;
        setActiveInputScope(null);
        finishPlan = null;
        clearEffectiveRecipe();
        consumedAtStart = Set.of();
        retainedInputs = Set.of();
        resourceDomain = null;
        status = CraftingStatus.failure(failureUnloc(failure));
        return status;
    }

    private CraftingStatus fail(@Nullable ExecutionStatus nextFailure) {
        // An unpaid idle restart rejection must not revoke the completed recipe's native output grace.
        if (active() || pendingPaymentStart != null) releaseStressContributions();
        failure = nextFailure == null
                ? failure(BuiltinFailureReasons.RECIPE_START, FailurePhase.RECIPE_START, Map.of()) : nextFailure;
        status = CraftingStatus.failure(failureUnloc(failure));
        return status;
    }

    private MachineBehaviorContext behaviorContext() {
        MachineBehaviorContext context = screenText == null ? controller.behaviorContext() : controller.behaviorContext(screenText);
        lastBehaviorScreenText = context.screenText();
        return context;
    }

    private MachineBehaviorContext behaviorContext(CapabilitySnapshot capabilities) {
        MachineBehaviorContext context = screenText == null
                ? controller.behaviorContext(capabilities)
                : controller.behaviorContext(capabilities, screenText);
        lastBehaviorScreenText = context.screenText();
        return context;
    }

    private static void flushScreenTextReplacements(ControllerScreenText screenText) {
        if (screenText instanceof ControllerScreenTextState state) state.flushReplacements();
    }

    private CraftingContext context(ControllerRuntimeSnapshot runtime) {
        return new CraftingContext(components.capabilitySnapshot(), contextModifiers(runtime), activeInputScope)
                .withReservationOwner(laneReservations);
    }

    private CraftingContext legacyPatternContext(ControllerRuntimeSnapshot runtime, List<MachineCapability> requestCapabilities) {
        List<MachineCapability> capabilities = new ArrayList<>(components.capabilities());
        if (requestCapabilities != null) capabilities.addAll(requestCapabilities);
        return new CraftingContext(new CapabilitySnapshot(capabilities), contextModifiers(runtime))
                .withReservationOwner(laneReservations);
    }

    private List<RecipeEnergyPrefetchFacet> prefetchFacets(List<MachineCapability> requestCapabilities) {
        List<MachineCapability> capabilities = new ArrayList<>(components.capabilities());
        if (requestCapabilities != null) capabilities.addAll(requestCapabilities);
        return new CapabilitySnapshot(capabilities).facets(RecipeEnergyPrefetchFacet.class);
    }

    private static PlanningResult planStartInputs(CraftingContext context, List<MachineRequirement> requirements,
                                                  List<RecipeEnergyPrefetchFacet> facets, long parallelism) {
        List<Integer> indexes = startInputIndexes(requirements, facets);
        List<MachineRequirement> inputs = indexes.stream().map(requirements::get).toList();
        return context.planRequirements(inputs, parallelism, Map.of(), indexes);
    }

    private static List<Integer> startInputIndexes(List<MachineRequirement> requirements,
                                                  List<RecipeEnergyPrefetchFacet> facets) {
        List<Integer> indexes = new ArrayList<>();
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            if (requirement.io() != RecipeModifier.IOType.INPUT || requirement instanceof EnvironmentCondition) continue;
            if (!facets.isEmpty() && RecipeEnergyRate.isInput(requirement)) continue;
            indexes.add(index);
        }
        return List.copyOf(indexes);
    }

    private @Nullable List<PreparedPrefetch> planPrefetches(List<MachineRequirement> requirements, int duration,
                                                             long parallelism, List<RecipeEnergyPrefetchFacet> facets) {
        var allocation = EnergyPrefetchLedger.allocate(requirements, duration, parallelism, facets, false);
        return allocation.failureIndex() >= 0 ? null : allocation.candidates().stream()
                .map(candidate -> new PreparedPrefetch(candidate.key(), candidate.facet(), candidate.plan())).toList();
    }

    private @Nullable ExecutionStatus commitPreparedStart(PreparedStart prepared) {
        if (!preparedStartCurrent(prepared)) {
            return failure(BuiltinFailureReasons.VERSION_INVALIDATED, FailurePhase.RECIPE_START, Map.of());
        }
        RecipeCommitLedger payment = ledger;
        long lifecycle = controller.lifecycleEpoch();
        LaneReservations startingHoldings = laneReservations;
        ActiveMachineRecipe startingRecipe = new ActiveMachineRecipe(prepared.recipe().source(),
                prepared.plan().parallelism(), prepared.effective());
        Runnable beforeNative = payment::beginNativeExecution;
        boolean complete = false;
        boolean prefetchException = false;
        pendingPrefetchStart = new PendingPrefetchStart(prepared, payment, lifecycle);
        Set<Integer> preflightIndexes = new LinkedHashSet<>();
        List<MachineRequirement> requirements = prepared.effective().requirements();
        PlanningReservations reservations = new PlanningReservations();
        Sampling startSampling = new Sampling();
        for (int index = 0; index < requirements.size(); index++) {
            var requirement = requirements.get(index);
            if (requirement.execution() == RequirementExecutionPolicy.PREFLIGHT_INPUT) {
                CapabilityResult result = RequirementHandlerRegistry.checkStart(requirement, components.capabilities(),
                        new PlanningContext(prepared.plan().parallelism(), index, false, reservations, Map.of(),
                                null, null, startSampling));
                if (!result.success()) return result.status();
                preflightIndexes.add(index);
            }
        }
        try {
            for (PreparedPrefetch prefetch : prepared.prefetches()) {
                if (payment != ledger || lifecycle != controller.lifecycleEpoch() || pendingPaymentStart != prepared) return missingInputStatus();
                if (payment.state().phase() == RecipeCommitLedger.Phase.READY && !preparedStartCurrent(prepared)) {
                    return failure(BuiltinFailureReasons.VERSION_INVALIDATED, FailurePhase.RECIPE_START, Map.of());
                }
                beforeNative.run();
                prefetch.attempted = true;
                prefetch.inFlight = true;
                CapabilityResult result;
                try {
                    result = prefetch.plan().operation().commit();
                    prefetch.committed = result != null && result.success();
                } catch (RuntimeException exception) {
                    prefetchException = true;
                    throw exception;
                } finally {
                    prefetch.inFlight = false;
                }
                if (result == null || !result.success() || prefetch.confirmedAmount() != prefetch.plan().amount()) {
                    payment.pauseAfterCommitFailure();
                    return result == null || result.status() == null
                            ? failure(BuiltinFailureReasons.MISSING_ENERGY, FailurePhase.RECIPE_START, Map.of()) : result.status();
                }
                if (payment != ledger || lifecycle != controller.lifecycleEpoch()) return missingInputStatus();
            }
            // Recheck live conditions after prefetch callbacks, before any ordinary startup input.
            reservations = new PlanningReservations();
            for (int index : preflightIndexes) {
                CapabilityResult result = RequirementHandlerRegistry.checkStart(requirements.get(index),
                        components.capabilities(), new PlanningContext(prepared.plan().parallelism(), index, false,
                                reservations, Map.of(), null, null, startSampling));
                if (!result.success()) return result.status();
            }
            Set<Integer> unpaidInputs = new HashSet<>(preflightIndexes);
            List<Integer> energyIndexes = new ArrayList<>();
            for (int index = 0; index < requirements.size(); index++) {
                if (RecipeEnergyRate.isInput(requirements.get(index))) {
                    unpaidInputs.add(index);
                    energyIndexes.add(index);
                }
            }
            // Native storage writes cannot be rolled back on 1.21.1. Re-plan the
            // combined live energy demand without executing it; only recipe ticks pay.
            if (!energyIndexes.isEmpty() && !prepared.energyInputsExcluded()) {
                PlanningResult checked = legacyPatternContext(prepared.runtime(), prepared.requestCapabilities())
                        .planFixedRequirements(energyIndexes.stream().map(requirements::get).toList(),
                                prepared.plan().parallelism(), Map.of(), energyIndexes);
                if (!checked.successful()) return checked.failure() == null ? missingInputStatus() : checked.failure();
            }
            if (payment.state().phase() == RecipeCommitLedger.Phase.READY && !preparedStartCurrent(prepared)) {
                return failure(BuiltinFailureReasons.VERSION_INVALIDATED, FailurePhase.RECIPE_START, Map.of());
            }
            if (!prepared.plan().commitInputsRuntime(unpaidInputs, beforeNative,
                    () -> payment == ledger && lifecycle == controller.lifecycleEpoch()
                            && pendingPaymentStart == prepared)) {
                if (payment.state().phase() == RecipeCommitLedger.Phase.UNCERTAIN) payment.pauseAfterCommitFailure();
                return prepared.plan().failure() == null ? missingInputStatus() : prepared.plan().failure();
            }
            payment.markResourcePaid(0, false);
            Set<Integer> validatedInputs = pendingExactPatternStart
                    ? requestValidatedInputs(requirements, prepared.plan().parallelism(), prepared.requestCapabilities()) : Set.of();
            List<Integer> consumed = new ArrayList<>();
            for (int index = 0; index < requirements.size(); index++) {
                MachineRequirement requirement = requirements.get(index);
                boolean input = requirement.io().isInput() && requirement.execution().recordsStartPayment();
                consumed.add(input && (prepared.plan().hasOperations(index) || validatedInputs.contains(index)) ? 1 : 0);
            }
            startingRecipe.setInputConsumptionPlan(new ActiveMachineRecipe.InputConsumptionPlan(consumed));
            acceptedRecipe = startingRecipe;
            complete = true;
            return null;
        } catch (RuntimeException exception) {
            payment.pauseAfterCommitFailure();
            throw exception;
        } finally {
                if (!complete && !prefetchException && payment.state().paidAttempts() == 0L
                        && payment == ledger && lifecycle == controller.lifecycleEpoch()
                        && pendingPaymentStart == prepared && !hasOrdinaryNativeEffects(prepared.plan(), startingHoldings)
                        && prepared.prefetches().stream().allMatch(prefetch -> !prefetch.inFlight
                                && !prefetch.transferred && prefetch.confirmedAmount() >= 0L)) {
                    // These are known owner-scoped holds, not an irreversible ordinary resource prefix.
                    startingHoldings.releaseAll();
                    releasePreparedPrefetches(prepared);
                    if (prepared.prefetches().stream().noneMatch(prefetch -> prefetch.releaseFailed)) {
                        payment.settleReleasedStart();
                    }
                } else if (payment == ledger && lifecycle == controller.lifecycleEpoch()
                        && payment.state().phase() != RecipeCommitLedger.Phase.RESOURCE_PAID) startingHoldings.releaseAll();
        }
    }

    private static boolean hasOrdinaryNativeEffects(CraftingPlan plan, LaneReservations owner) {
        for (var requirementPlan : plan.requirements()) {
            int index = requirementPlan.requirementIndex();
            if (!plan.wasNativeExecuted(index)) continue;
            if (requirementPlan.operations().stream().anyMatch(operation -> !owner.owns(operation))) return true;


        }
        return false;
    }

    private void quarantineNativeStart(PreparedStart prepared, RecipeCommitLedger payment) {
        if (payment != ledger || payment.state().phase() == RecipeCommitLedger.Phase.READY || active()) return;
        payment.pauseAfterCommitFailure();
        activeRecipe = new ActiveMachineRecipe(prepared.recipe().source(), prepared.plan().parallelism(), prepared.effective());
        requiresPatternRequest = pendingExactPatternStart;
        activeRecipe.setParallelism(prepared.plan().parallelism());
        setActiveInputScope(prepared.plan().inputScope());
        effectiveRequirements = MachineRequirement.copyList(prepared.effective().requirements());
        effectiveOutputs = MachineOutput.copyList(prepared.effective().outputs());
        captureInputState(effectiveRequirements, prepared.plan());
        captureVersions(prepared.runtime());
        activeRecipe.getDataCompound().putBoolean("native_start_uncertain", true);
        presentationEpoch++;
        if (pendingPrefetchStart != null && pendingPrefetchStart.prepared() == prepared) pendingPrefetchStart = null;
        activatePrefetches(prepared.prefetches(), effectiveRequirements, prepared.plan().parallelism());
    }

    private void savePaidStart(CompoundTag output, PreparedStart prepared, HolderLookup.Provider registries) {
        ActiveMachineRecipe saved = new ActiveMachineRecipe(prepared.recipe().source(), prepared.plan().parallelism(),
                prepared.effective());
        saved.setParallelism(prepared.plan().parallelism());
        List<Integer> consumed = new ArrayList<>();
        int planIndex = 0;
        for (MachineRequirement requirement : prepared.effective().requirements()) {
            boolean input = requirement.io().isInput() && requirement.execution().recordsStartPayment();
            boolean executed = ledger.state().phase() == RecipeCommitLedger.Phase.RESOURCE_PAID
                    ? prepared.plan().hasOperations(planIndex) : prepared.plan().wasNativeExecuted(planIndex);
            consumed.add(input && executed ? 1 : 0);
            planIndex++;
        }
        saved.setInputConsumptionPlan(ledger.state().phase() == RecipeCommitLedger.Phase.RESOURCE_PAID && acceptedRecipe != null
                ? acceptedRecipe.inputConsumptionPlan() : new ActiveMachineRecipe.InputConsumptionPlan(consumed));
        if (ledger.state().phase() != RecipeCommitLedger.Phase.RESOURCE_PAID) saved.getDataCompound().putBoolean("native_start_uncertain", true);
        if (!prepared.prefetches().isEmpty()) {
            Map<String, StoredPrefetch> allocations = new LinkedHashMap<>();
            for (PreparedPrefetch prefetch : prepared.prefetches()) {
                if (!prefetch.attempted || prefetch.released) continue;
                long confirmed = prefetch.confirmedAmount();
                if (confirmed == 0L) continue;
                long amount = Math.max(0L, confirmed);
                long uncertain = confirmed < 0L ? prefetch.plan().amount() : 0L;
                StoredPrefetch old = allocations.get(prefetch.reservationKey());
                allocations.put(prefetch.reservationKey(), new StoredPrefetch(prefetch.reservationKey(),
                        Math.addExact(old == null ? 0L : old.amount(), amount),
                        Math.addExact(old == null ? 0L : old.batchAmount(), prefetch.plan().amount()),
                        Math.addExact(old == null ? 0L : old.uncertainAmount(), uncertain)));
            }
            ListTag tags = new ListTag();
            allocations.forEach((key, allocation) -> {
                CompoundTag tag = new CompoundTag();
                tag.putString(PREFETCH_ALLOCATION_KEY, key);
                tag.putLong(PREFETCH_ALLOCATION_AMOUNT, allocation.amount());
                tag.putLong(PREFETCH_BATCH_AMOUNT, allocation.batchAmount());
                if (allocation.uncertainAmount() > 0L) tag.putLong(PREFETCH_UNCERTAIN_AMOUNT, allocation.uncertainAmount());
                tags.add(tag);
            });
            if (!tags.isEmpty()) saved.getDataCompound().put(PREFETCH_ALLOCATIONS_KEY, tags);
        }
        output.putBoolean("active", true);
        saveInputScope(output, prepared.plan().inputScope());
        ledger.save(output);
        CompoundTag failureTag = new CompoundTag();
        FailureStatusCodec.write(failureTag, failure);
        output.put("failure", failureTag);
        output.putLong("structure_version", prepared.runtime().structure().version());
        output.putLong("capability_version", prepared.runtime().capabilityVersion());
        output.putLong("modifier_version", prepared.runtime().modifierVersion());
        output.putLong("component_state_version", prepared.runtime().stateVersion());
        CompoundTag recipeTag = new CompoundTag();
        saved.serialize(recipeTag, registries);
        output.put("recipe", recipeTag);
    }

    private ExecutionStatus missingInputStatus() {
        return failure(BuiltinFailureReasons.MISSING_INPUT, FailurePhase.RECIPE_START, Map.of());
    }

    private void activatePrefetches(List<PreparedPrefetch> prefetches, List<MachineRequirement> requirements,
                                    long parallelism) {
        Map<String, ActivePrefetch> allocations = new LinkedHashMap<>();
        for (PreparedPrefetch prefetch : prefetches) {
            if (!prefetch.attempted || prefetch.released || prefetch.transferred) continue;
            long confirmed = prefetch.confirmedAmount();
            if (confirmed == 0L) continue;
            long amount = Math.max(0L, confirmed);
            long uncertain = confirmed < 0L ? prefetch.plan().amount() : 0L;
            ActivePrefetch existing = allocations.get(prefetch.reservationKey());
            long remaining = Math.addExact(existing == null ? 0L : existing.remaining(), amount);
            long batch = Math.addExact(existing == null ? 0L : existing.batchAmount(), prefetch.plan().amount());
            allocations.put(prefetch.reservationKey(), new ActivePrefetch(prefetch.reservationKey(), prefetch.facet(),
                    remaining, batch, Math.addExact(existing == null ? 0L : existing.uncertainAmount(), uncertain)));
            prefetch.transferred = true;
        }
        activePrefetches = List.copyOf(allocations.values());
        prefetchedEnergyPerTick = prefetchedEnergyPerTick(requirements, parallelism);
        prefetchedEnergyRemaining = activePrefetches.stream()
                .mapToLong(ActivePrefetch::remaining).reduce(0L, Math::addExact);
        prefetchedEnergyTickConsumed = 0L;
        prefetchedEnergyConsumedTick = -1;
        publishPrefetchOwners();
    }

    private void publishPrefetchOwners() {
        ActiveMachineRecipe recipe = activeRecipe;
        RecipeCommitLedger payment = ledger;
        List<ActivePrefetch> owned = activePrefetches;
        Map<String, Long> remainingByKey = new LinkedHashMap<>();
        Set<RecipeEnergyPrefetchFacet> facets = new LinkedHashSet<>(prefetchFacets(List.of()));
        for (ActivePrefetch prefetch : owned) {
            remainingByKey.put(prefetch.reservationKey(), prefetch.remaining());
            facets.add(prefetch.facet());
        }
        for (RecipeEnergyPrefetchFacet facet : facets) {
            if (activeRecipe != recipe || ledger != payment || activePrefetches != owned) return;
            facet.onRecipeReservationChanged(this, remainingByKey.getOrDefault(facet.reservationKey(), 0L),
                    () -> { if (activeRecipe == recipe && ledger == payment) invalidate(); });
            if (activeRecipe != recipe || ledger != payment || activePrefetches != owned) return;
            long nextBatch = owned.stream()
                    .filter(prefetch -> prefetch.reservationKey().equals(facet.reservationKey()))
                    .mapToLong(ActivePrefetch::batchAmount).findFirst().orElse(0L);
            facet.onRecipeContinuationRequested(this, errorPaused() ? 0L : nextBatch);
        }
    }

    /** Forget transient callbacks on controller unload, without refunding its saved allocation. */
    public void detachPrefetchOwner() {
        stopEnergyPrefetch();
        for (RecipeEnergyPrefetchFacet facet : prefetchFacets(List.of())) {
            facet.onPatternPrefetchCancelled(controller);
        }
        for (ActivePrefetch prefetch : activePrefetches) {
            prefetch.facet().onRecipeReservationChanged(this, 0L, () -> {});
        }
    }

    /** Called after a complete candidate search, not after a last-recipe retry alone. */
    public void stopEnergyPrefetch() {
        Set<RecipeEnergyPrefetchFacet> facets = new LinkedHashSet<>(prefetchFacets(List.of()));
        for (ActivePrefetch prefetch : activePrefetches) facets.add(prefetch.facet());
        for (RecipeEnergyPrefetchFacet facet : facets) facet.onRecipeContinuationRequested(this, 0L);
    }

    private boolean restorePrefetches(ActiveMachineRecipe restored, List<MachineRequirement> requirements) {
        activePrefetches = List.of();
        prefetchedEnergyPerTick = 0L;
        prefetchedEnergyRemaining = 0L;
        prefetchedEnergyTickConsumed = 0L;
        prefetchedEnergyConsumedTick = -1;
        CompoundTag data = restored.getDataCompound();
        boolean partialStart = data.getBoolean("native_start_uncertain");
        if (partialStart && (!errorPaused() || restored.getTick() != 0 || restored.isFinishPending())) return false;
        if (!data.contains(PREFETCH_ALLOCATIONS_KEY)) {
            return !data.getBoolean(PREFETCH_RESERVATION_KEY);
        }
        ListTag allocationList = data.getList(PREFETCH_ALLOCATIONS_KEY, Tag.TAG_COMPOUND);
        if (allocationList.isEmpty()) return false;
        List<StoredPrefetch> allocations = new ArrayList<>();
        Set<String> storedKeys = new HashSet<>();
        for (int index = 0; index < allocationList.size(); index++) {
            CompoundTag allocation = allocationList.getCompound(index);
            if (allocation.isEmpty()) return false;
            String reservationKey = allocation.getString(PREFETCH_ALLOCATION_KEY);
            if (!(allocation.get(PREFETCH_ALLOCATION_AMOUNT) instanceof LongTag longTag)) return false;
            long amount = longTag.getAsLong();
            if (reservationKey.isBlank() || !storedKeys.add(reservationKey) || amount < 0L) return false;
            long batchAmount = allocation.contains(PREFETCH_BATCH_AMOUNT)
                    ? allocation.getLong(PREFETCH_BATCH_AMOUNT) : -1L;
            if (allocation.contains(PREFETCH_BATCH_AMOUNT) && batchAmount < amount) return false;
            long uncertain = allocation.contains(PREFETCH_UNCERTAIN_AMOUNT)
                    ? allocation.getLong(PREFETCH_UNCERTAIN_AMOUNT) : 0L;
            if (uncertain < 0L || uncertain > 0L && !partialStart
                    || uncertain > 0L && (batchAmount < 0L || uncertain > batchAmount - amount)) return false;
            allocations.add(new StoredPrefetch(reservationKey, amount, batchAmount, uncertain));
        }
        if (allocations.isEmpty()) return false;

        Map<String, RecipeEnergyPrefetchFacet> facetsByKey = new LinkedHashMap<>();
        for (RecipeEnergyPrefetchFacet facet : prefetchFacets(List.of())) {
            String reservationKey;
            try {
                reservationKey = facet.reservationKey();
            } catch (RuntimeException exception) {
                return false;
            }
            if (reservationKey == null || reservationKey.isBlank() || facetsByKey.putIfAbsent(reservationKey, facet) != null) {
                return false;
            }
        }
        long perTick = prefetchedEnergyPerTick(requirements, restored.getParallelism());
        long total = SaturatingLong.multiply(perTick, restored.getTotalTick());
        int committedTicks = restored.getTick() + (restored.isFinishPending() ? 1 : 0);
        long remaining = Math.max(0L, total - SaturatingLong.multiply(perTick, committedTicks));
        long tickConsumed = data.getLong(PREFETCH_TICK_CONSUMED_KEY);
        if (tickConsumed < 0L || tickConsumed > perTick || tickConsumed > remaining
                || (restored.isFinishPending() && tickConsumed != 0L)) return false;
        remaining -= tickConsumed;
        long allocationTotal = 0L;
        List<ActivePrefetch> restoredPrefetches = new ArrayList<>(allocations.size());
        for (StoredPrefetch allocation : allocations) {
            if (!facetsByKey.containsKey(allocation.reservationKey())) return false;
            try {
                allocationTotal = Math.addExact(allocationTotal, allocation.amount());
            } catch (ArithmeticException exception) {
                return false;
            }
        }
        if (partialStart ? allocationTotal > remaining : allocationTotal != remaining) return false;
        long batchTotal = 0L;
        boolean legacy = false;
        try {
            for (StoredPrefetch allocation : allocations) {
                legacy |= allocation.batchAmount() < 0L;
                batchTotal = Math.addExact(batchTotal,
                        allocation.batchAmount() < 0L ? allocation.amount() : allocation.batchAmount());
            }
        } catch (ArithmeticException exception) {
            return false;
        }
        if (batchTotal > total || !partialStart && !legacy && batchTotal != total) return false;
        long unassigned = total - batchTotal;
        try {
            for (StoredPrefetch allocation : allocations) {
                RecipeEnergyPrefetchFacet facet = facetsByKey.get(allocation.reservationKey());
                long batchAmount = allocation.batchAmount();
                if (batchAmount < 0L) {
                    // Old ledgers retained only balances. Reconstruct a full batch in debit order.
                    batchAmount = allocation.amount() + unassigned;
                    unassigned = 0L;
                }
                ActivePrefetch restoredPrefetch = new ActivePrefetch(allocation.reservationKey(), facet,
                        allocation.amount(), batchAmount, allocation.uncertainAmount());
                if (allocation.amount() > 0L) facet.restoreSavedReservation(this, allocation.amount());
                restoredPrefetches.add(restoredPrefetch);
            }
        } catch (RuntimeException exception) {
            rollbackRestoredPrefetches(restoredPrefetches);
            return false;
        }
        activePrefetches = List.copyOf(restoredPrefetches);
        prefetchedEnergyPerTick = perTick;
        prefetchedEnergyRemaining = allocationTotal;
        prefetchedEnergyTickConsumed = tickConsumed;
        prefetchedEnergyConsumedTick = restored.getTick();
        return true;
    }

    private void savePrefetchAllocations() {
        if (activeRecipe == null) return;
        CompoundTag data = activeRecipe.getDataCompound();
        data.remove(PREFETCH_RESERVATION_KEY);
        data.remove(PREFETCH_ALLOCATIONS_KEY);
        data.remove(PREFETCH_TICK_CONSUMED_KEY);
        if (activePrefetches.isEmpty()) return;
        ListTag allocations = new ListTag();
        for (ActivePrefetch prefetch : activePrefetches) {
            CompoundTag allocation = new CompoundTag();
            allocation.putString(PREFETCH_ALLOCATION_KEY, prefetch.reservationKey());
            allocation.putLong(PREFETCH_ALLOCATION_AMOUNT, prefetch.remaining());
            allocation.putLong(PREFETCH_BATCH_AMOUNT, prefetch.batchAmount());
            if (prefetch.uncertainAmount() > 0L) allocation.putLong(PREFETCH_UNCERTAIN_AMOUNT, prefetch.uncertainAmount());
            allocations.add(allocation);
        }
        data.put(PREFETCH_ALLOCATIONS_KEY, allocations);
        if (!activeRecipe.isFinishPending() && prefetchedEnergyConsumedTick == activeRecipe.getTick()
                && prefetchedEnergyTickConsumed > 0L) {
            data.putLong(PREFETCH_TICK_CONSUMED_KEY, prefetchedEnergyTickConsumed);
        }
    }

    private static void rollbackRestoredPrefetches(List<ActivePrefetch> restoredPrefetches) {
        for (ActivePrefetch prefetch : restoredPrefetches) {
            if (prefetch.remaining() <= 0L) continue;
            try {
                prefetch.facet().releaseReservation(prefetch.remaining());
            } catch (RuntimeException ignored) {
                // Continue releasing the remaining facets after one rollback failure.
            }
        }
    }

    private static long prefetchedEnergyPerTick(List<MachineRequirement> requirements, long parallelism) {
        long total = 0L;
        for (MachineRequirement requirement : requirements) {
            if (requirement instanceof RecipeEnergyRate energy && energy.io().isInput()) {
                total = SaturatingLong.add(total, SaturatingLong.multiply(energy.fePerTick(), parallelism));
            }
        }
        return total;
    }

    private @Nullable ExecutionStatus consumePrefetchedEnergy() {
        ActiveMachineRecipe consumingRecipe = activeRecipe;
        RecipeCommitLedger payment = ledger;
        TickAttempt attempt = tickAttempt;
        long lifecycle = controller.lifecycleEpoch();
        List<ActivePrefetch> owned = activePrefetches;
        if (prefetchedEnergyConsumedTick != consumingRecipe.getTick()) {
            prefetchedEnergyConsumedTick = consumingRecipe.getTick();
            prefetchedEnergyTickConsumed = 0L;
        }
        long remaining = Math.min(prefetchedEnergyPerTick - prefetchedEnergyTickConsumed, prefetchedEnergyRemaining);
        if (remaining <= 0L) return null;
        List<ActivePrefetch> updated = owned.size() == 1 ? owned : new ArrayList<>(owned);
        for (int index = 0; index < updated.size() && remaining > 0L; index++) {
            if (!prefetchConsumptionCurrent(consumingRecipe, payment, attempt, lifecycle, owned)) return missingInputStatus();
            ActivePrefetch prefetch = updated.get(index);
            long consumed = Math.min(remaining, prefetch.remaining());
            if (consumed <= 0L) continue;
            CapabilityResult result;
            RecipeCommitLedger.State admission = payment.state();
            LongValueStorage observed = prefetch.facet() instanceof MachineCapability capability
                    ? CapabilityFactories.valueStorage(capability, LongValueStorage.class) : null;
            long beforeAmount = observed == null ? 0L : observed.amount();
            payment.beginNativeExecution();
            try {
                result = prefetch.facet().consumeReservation(consumed);
            } catch (RuntimeException exception) {
                logTickFailure("prefetch_consume", controller.executionRuntimeSnapshot(), consumingRecipe.getRecipe(), exception);
                // Use the same actual local-debit observation as a negative result. Unknown outcomes remain paused.
                result = CapabilityResult.failure(failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()));
            }
            if (!prefetchConsumptionCurrent(consumingRecipe, payment, attempt, lifecycle, owned)) {
                if (payment.state().phase() == RecipeCommitLedger.Phase.UNCERTAIN) payment.pauseAfterCommitFailure();
                return missingInputStatus();
            }
            if (result == null || !result.success()) {
                // A negative result is not a rollback. An observable completed debit still owns tick credit.
                long moved = observed == null ? -1L : beforeAmount - observed.amount();
                if (moved < 0L || moved > consumed) {
                    payment.pauseAfterCommitFailure();
                } else {
                    if (moved > 0L) {
                        activePrefetches = replacePrefetchAllocation(updated, index, new ActivePrefetch(
                                prefetch.reservationKey(), prefetch.facet(), prefetch.remaining() - moved, prefetch.batchAmount()));
                        owned = activePrefetches;
                        prefetchedEnergyRemaining -= moved;
                        prefetchedEnergyTickConsumed += moved;
                    }
                    payment.completePrefetchDebit(admission);
                    if (moved > 0L) prefetch.facet().onRecipeReservationChanged(this,
                            prefetch.remaining() - moved,
                            () -> { if (activeRecipe == consumingRecipe && ledger == payment) invalidate(); });
                    if (!prefetchConsumptionCurrent(consumingRecipe, payment, attempt, lifecycle, owned)) return missingInputStatus();
                }
                return result == null || result.status() == null
                        ? failure(BuiltinFailureReasons.MISSING_ENERGY, FailurePhase.PER_TICK, Map.of()) : result.status();
            }
            // Publish each successful debit before visiting the next allocation, which may fail.
            activePrefetches = replacePrefetchAllocation(updated, index, new ActivePrefetch(
                    prefetch.reservationKey(), prefetch.facet(), prefetch.remaining() - consumed, prefetch.batchAmount()));
            owned = activePrefetches;
            prefetchedEnergyRemaining -= consumed;
            prefetchedEnergyTickConsumed += consumed;
            payment.completePrefetchDebit(admission);
            prefetch.facet().onRecipeReservationChanged(this, prefetch.remaining() - consumed,
                    () -> { if (activeRecipe == consumingRecipe && ledger == payment) invalidate(); });
            if (!prefetchConsumptionCurrent(consumingRecipe, payment, attempt, lifecycle, owned)) return missingInputStatus();
            remaining -= consumed;
        }
        if (remaining > 0L) return missingInputStatus();
        return null;
    }

    private static List<ActivePrefetch> replacePrefetchAllocation(List<ActivePrefetch> working, int index,
                                                                 ActivePrefetch allocation) {
        if (working.size() == 1) return List.of(allocation);
        working.set(index, allocation);
        return List.copyOf(working);
    }

    private boolean prefetchConsumptionCurrent(ActiveMachineRecipe recipe, RecipeCommitLedger payment,
                                               @Nullable TickAttempt attempt, long lifecycle,
                                               List<ActivePrefetch> owned) {
        return activeRecipe == recipe && ledger == payment && activePrefetches == owned
                && controller.lifecycleEpoch() == lifecycle && !controller.isRemoved()
                && (attempt == null || attemptCurrent(attempt));
    }

    private void releaseActivePrefetches() {
        releaseActivePrefetches(false);
    }

    private void releaseActivePrefetches(boolean keepContinuation) {
        List<ActivePrefetch> prefetches = activePrefetches;
        ActiveMachineRecipe recipe = activeRecipe;
        RecipeCommitLedger payment = ledger;
        Set<RecipeEnergyPrefetchFacet> facets = new LinkedHashSet<>(prefetchFacets(List.of()));
        for (ActivePrefetch prefetch : prefetches) facets.add(prefetch.facet());
        activePrefetches = List.of();
        prefetchedEnergyPerTick = 0L;
        prefetchedEnergyRemaining = 0L;
        prefetchedEnergyTickConsumed = 0L;
        prefetchedEnergyConsumedTick = -1;
        if (!keepContinuation) for (RecipeEnergyPrefetchFacet facet : facets) {
            if (activeRecipe != recipe || ledger != payment) break;
            try {
                facet.onRecipeContinuationRequested(this, 0L);
            } catch (RuntimeException exception) {
                MMCR.LOG.warn("Failed to withdraw recipe continuation: controller={}", controller.getBlockPos(), exception);
            }
        }
        for (ActivePrefetch prefetch : prefetches) {
            try {
                if (prefetch.remaining() > 0L) prefetch.facet().releaseReservation(prefetch.remaining());
                if (activeRecipe == recipe && ledger == payment) {
                    prefetch.facet().onRecipeReservationChanged(this, 0L,
                            () -> { if (activeRecipe == recipe && ledger == payment) invalidate(); });
                }
            } catch (RuntimeException exception) {
                MMCR.LOG.warn("Failed to release prefetched recipe energy: controller={} key={}",
                        controller.getBlockPos(), prefetch.reservationKey(), exception);
            }
        }
    }

    private PlanningResult planPerTick(CraftingContext context) {
        List<MachineRequirement> source = perTickRequirements();
        List<MachineRequirement> requirements = new ArrayList<>();
        List<Integer> indexes = new ArrayList<>();
        Map<Integer, OutputPolicy> policies = new LinkedHashMap<>();
        for (int index = 0; index < source.size(); index++) {
            MachineRequirement requirement = source.get(index);
            if (isAfterPaymentOutput(requirement)) continue;
            int original = cachedPerTickRequirementIndexes.get(index);
            requirements.add(requirement);
            indexes.add(original);
            if (isPerTickOutput(requirement)) policies.put(original, activeRecipe.getRecipe().allowPartialOutputs()
                    ? OutputPolicy.ALLOW_PARTIAL : OutputPolicy.REQUIRE_FULL);
        }
        return context.planFixedRequirements(requirements, activeRecipe.getParallelism(), policies, indexes);
    }

    private boolean settleStressOnlyFailure(CraftingPlan plan, List<MachineRequirement> requirements, RecipeCommitLedger payment,
                                            RecipeCommitLedger.State admission, LaneReservations owner) {
        if (admission.phase() == RecipeCommitLedger.Phase.UNCERTAIN || hasOrdinaryNativeEffects(plan, owner)) return false;
        owner.releaseAll();
        payment.completePrefetchDebit(admission);
        return payment.state().phase() == admission.phase();
    }

    private boolean commitAfterPaymentOutputs() {
        for (MachineRequirement requirement : perTickRequirements()) {
            if (isAfterPaymentOutput(requirement)) return commitAfterPaymentOutputs(controller.executionRuntimeSnapshot());
        }
        return true;
    }

    private boolean commitAfterPaymentOutputs(ControllerRuntimeSnapshot runtime) {
        TickAttempt attempt = tickAttempt;
        RecipeCommitLedger payment = ledger;
        ActiveMachineRecipe recipe = activeRecipe;
        if (!attemptCurrent(attempt)) return false;
        LaneReservations owner = laneReservations;
        RecipeCommitLedger.State admission = payment.state();
        List<MachineRequirement> originalRequirements = effectiveRequirements;
        CraftingPlan plan = null;
        List<MachineRequirement> source = perTickRequirements();
        List<MachineRequirement> outputs = new ArrayList<>();
        List<Integer> indexes = new ArrayList<>();
        for (int index = 0; index < source.size(); index++) {
            if (!isAfterPaymentOutput(source.get(index))) continue;
            outputs.add(source.get(index));
            indexes.add(cachedPerTickRequirementIndexes.get(index));
        }
        if (outputs.isEmpty()) return true;
        try {
            PlanningResult result = context(runtime).planFixedRequirements(outputs, recipe.getParallelism(),
                    Map.of(), indexes);
            if (!attemptCurrent(attempt)) return false;
            plan = result.plan();
            if (!result.successful() || plan == null || plan.parallelism() < recipe.getParallelism()) {
                waiting(result.failure(), false);
                return false;
            }
            if (!plan.commitRuntime(payment::beginNativeExecution, () -> attemptCurrent(attempt))) {
                if (!settleStressOnlyFailure(plan, originalRequirements, payment, admission, owner)) payment.pauseAfterCommitFailure();
                if (activeRecipe == recipe && ledger == payment && tickAttempt == attempt
                        && controller.lifecycleEpoch() == attempt.lifecycleEpoch()) waiting(plan.failure(), false);
                return false;
            }
            payment.completePrefetchDebit(admission);
            return attemptCurrent(attempt);
        } catch (RuntimeException exception) {
            if ((plan == null || !settleStressOnlyFailure(plan, originalRequirements, payment, admission, owner))
                    && payment.state().phase() == RecipeCommitLedger.Phase.UNCERTAIN) payment.pauseAfterCommitFailure();
            logTickFailure("stress_output_commit", runtime, recipe.getRecipe(), exception);
            if (activeRecipe == recipe && ledger == payment && tickAttempt == attempt
                    && controller.lifecycleEpoch() == attempt.lifecycleEpoch()) {
                waiting(failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()), false);
            }
            return false;
        }
    }

    private static boolean isAfterPaymentOutput(MachineRequirement requirement) {
        return requirement.io() == RecipeModifier.IOType.OUTPUT && requirement.execution() == RequirementExecutionPolicy.AFTER_PAYMENT_OUTPUT;
    }

    private List<MachineRequirement> perTickRequirements() {
        boolean hasPrefetches = !activePrefetches.isEmpty();
        if (cachedPerTickSource == effectiveRequirements && cachedPerTickConsumed == consumedAtStart
                && cachedPerTickRetained == retainedInputs && cachedPerTickHasPrefetches == hasPrefetches) {
            return cachedPerTickRequirements;
        }
        List<MachineRequirement> requirements = new ArrayList<>();
        List<Integer> indexes = new ArrayList<>();
        List<MachineRequirement> source = effectiveRequirements;
        for (int index = 0; index < source.size(); index++) {
            MachineRequirement requirement = source.get(index);
            if (requirement.io() == RecipeModifier.IOType.INPUT) {
                if (requirement instanceof StructureCondition || requirement instanceof EnvironmentCondition) continue;
                if (hasPrefetches && RecipeEnergyRate.isInput(requirement)) continue;
                // A zero payment bit records the actual inventory effect, not a future obligation.
                if (consumedAtStart.contains(index) || retainedInputs.contains(index)) continue;
                requirements.add(requirement);
                indexes.add(index);
            } else if (isPerTickOutput(requirement)) {
                requirements.add(requirement);
                indexes.add(index);
            }
        }
        cachedPerTickSource = effectiveRequirements;
        cachedPerTickConsumed = consumedAtStart;
        cachedPerTickRetained = retainedInputs;
        cachedPerTickHasPrefetches = hasPrefetches;
        cachedPerTickRequirements = List.copyOf(requirements);
        cachedPerTickRequirementIndexes = List.copyOf(indexes);
        return cachedPerTickRequirements;
    }

    private static boolean isPerTickOutput(MachineRequirement requirement) {
        return requirement.io() == RecipeModifier.IOType.OUTPUT
                && requirement.execution().tickOutput();
    }

    private static boolean isPerTickOutput(MachineOutput output) {
        return output.perTickOutput();
    }

    private RecipeBehavior recipeBehavior(ControllerRuntimeSnapshot runtime) {
        MachineBehavior behavior = runtime.structure().machine() == null
                ? runtime.structure().configuredMachine() == null ? null : runtime.structure().configuredMachine().behavior()
                : runtime.structure().machine().behavior();
        return behavior instanceof RecipeBehavior recipeBehavior ? recipeBehavior : null;
    }

    private boolean recipeBelongsToMachine(MachineRecipe recipe) {
        ResourceLocation recipePoolId = controller.currentRecipePoolId();
        return recipePoolId != null && recipePoolId.equals(recipe.recipePoolId());
    }

    private void logCallbackFailure(String phase, ControllerRuntimeSnapshot runtime, MachineRecipe recipe,
                                    RuntimeException exception) {
        MMCR.LOG.warn("Machine behavior callback failed: phase={} machine={} recipe={} controller={}", phase,
                runtime.machineId(), recipe.id(), controller.getBlockPos(), exception);
    }

    private void logTickFailure(String phase, ControllerRuntimeSnapshot runtime, MachineRecipe recipe,
                                RuntimeException exception) {
        MMCR.LOG.warn("Native recipe tick failed: phase={} machine={} recipe={} controller={}", phase,
                runtime.machineId(), recipe.id(), controller.getBlockPos(), exception);
    }

    private void logFinishFailure(String phase, ControllerRuntimeSnapshot runtime, MachineRecipe recipe,
                                   RuntimeException exception) {
        MMCR.LOG.warn("Machine recipe finish failed: phase={} machine={} recipe={} controller={}", phase,
                runtime.machineId(), recipe.id(), controller.getBlockPos(), exception);
    }

    private List<RecipeModifier> contextModifiers(ControllerRuntimeSnapshot runtime) {
        return MachineModifier.recipeModifiers(components.modifierList());
    }

    private EffectiveRecipe resolve(MachineRecipe recipe, ControllerRuntimeSnapshot runtime) {
        long catalog = catalogVersion(recipe.recipePoolId());
        if (cachedEffectiveRecipe != null && cachedEffectiveRecipe.source() == recipe
                && cachedEffectiveStructure == runtime.structure().version()
                && cachedEffectiveCapability == runtime.capabilityVersion()
                && cachedEffectiveModifier == runtime.modifierVersion()
                && cachedEffectiveState == runtime.stateVersion()
                && cachedEffectiveUpgrade == runtime.upgradeContentRevision() && cachedEffectiveCatalog == catalog
                && cachedEffectiveMaxParallelism == runtime.maxParallelism()
                && cachedEffectiveLaneLimit == runtime.factory().laneLimit()) {
            return cachedEffectiveRecipe;
        }
        cachedEffectiveRecipe = new EffectiveRecipeResolver().resolve(recipe, runtime, components.modifierList());
        cachedEffectiveStructure = runtime.structure().version();
        cachedEffectiveCapability = runtime.capabilityVersion();
        cachedEffectiveModifier = runtime.modifierVersion();
        cachedEffectiveState = runtime.stateVersion();
        cachedEffectiveUpgrade = runtime.upgradeContentRevision();
        cachedEffectiveCatalog = catalog;
        cachedEffectiveMaxParallelism = runtime.maxParallelism();
        cachedEffectiveLaneLimit = runtime.factory().laneLimit();
        return cachedEffectiveRecipe;
    }

    /** Returns outputs using the same runtime modifier context as pattern-start preparation. */
    public List<MachineOutput> runtimeMachineOutputs(MachineRecipe recipe, ControllerRuntimeSnapshot runtime) {
        return recipe.runtimeMachineOutputs(contextModifiers(runtime));
    }

    /** Resolves candidate limits and duration without beforeStart, planning, or reserving a slot. */
    public @Nullable EffectiveRecipe effectivePatternRecipe(MachineRecipe recipe) {
        if (recipe == null || !patternOwnerCurrent() || !recipeBelongsToMachine(recipe)) return null;
        ControllerRuntimeSnapshot runtime = controller.executionRuntimeSnapshot();
        if (!runtime.structure().formed() || !runtime.structure().structureAreaLoaded() || controller.isRedstonePaused()
                || recipeBehavior(runtime) == null
                || !runtime.moduleConnectionStatus().canRunRecipe(recipe.requiredHostIds())
                || !controller.recipesForMachine().contains(recipe)) return null;
        return resolve(recipe, runtime);
    }

    private void captureVersions(ControllerRuntimeSnapshot runtime) {
        structureVersion = runtime.structure().version();
        capabilityVersion = runtime.capabilityVersion();
        modifierVersion = runtime.modifierVersion();
        componentStateVersion = runtime.stateVersion();
        upgradeContentRevision = runtime.upgradeContentRevision();
        resourceDomain = controller.resourceDomain();
    }

    private void captureInputState(List<MachineRequirement> requirements, CraftingPlan plan) {
        captureInputState(requirements, plan, Set.of());
    }

    private void captureInputState(List<MachineRequirement> requirements, CraftingPlan plan,
                                   Set<Integer> requestValidatedInputs) {
        Set<Integer> consumed = new HashSet<>();
        Set<Integer> retained = new HashSet<>();
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            if (!requirement.io().isInput() || !requirement.execution().recordsStartPayment()) {
                continue;
            }
            boolean executed = ledger.state().phase() == RecipeCommitLedger.Phase.ERROR_PAUSED
                    ? plan.wasNativeExecuted(index) : plan.hasOperations(index);
            // "Consumed" also marks request materials already checked and returned at admission.
            // Persisting this through the existing plan keeps reloads from rechecking expired AE views.
            if (executed || requestValidatedInputs.contains(index)) consumed.add(index);
            else retained.add(index);
        }
        consumedAtStart = Set.copyOf(consumed);
        retainedInputs = Set.copyOf(retained);
        List<Integer> consumedBatches = new ArrayList<>(requirements.size());
        for (int index = 0; index < requirements.size(); index++) {
            consumedBatches.add(consumed.contains(index) ? 1 : 0);
        }
        activeRecipe.setInputConsumptionPlan(new ActiveMachineRecipe.InputConsumptionPlan(consumedBatches));
    }

    private void clearEffectiveRecipe() {
        deliveryOutputs = null;
        deliveryRequirements = null;
        frozenFinish = null;
        effectiveRequirements = List.of();
        effectiveOutputs = List.of();
        presentationEpoch++;
    }

    private List<MachineRequirement> effectiveRequirements() {
        return activeRecipe != null && activeRecipe.hasEffectiveExecutionSnapshot()
                ? activeRecipe.effectiveRequirements() : effectiveRequirements;
    }

    public List<MachineOutput> activeOutputs() {
        List<MachineOutput> source = activeRecipe != null && activeRecipe.hasEffectiveExecutionSnapshot()
                ? activeRecipe.effectiveOutputs() : effectiveOutputs;
        return List.copyOf(source);
    }

    public List<MachineRequirement> activeRequirements() {
        return List.copyOf(effectiveRequirements());
    }

    private int duration(MachineRecipe recipe, ControllerRuntimeSnapshot runtime) {
        List<RecipeModifier> modifiers = new ArrayList<>(recipe.modifiers());
        modifiers.addAll(contextModifiers(runtime));
        return Math.max(1, IntegrationTypeHelper.asInt(
                IntegrationTypeHelper.applyDuration(modifiers, recipe.getRecipeTotalTickTime())));
    }

    private int currentGameTime() {
        if (controller.getLevel() == null) return 0;
        long gameTime = controller.getLevel().getGameTime();
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, gameTime));
    }

    private HolderLookup.Provider registryAccess() {
        if (controller.getLevel() != null && controller.getLevel().registryAccess() != null) {
            return controller.getLevel().registryAccess();
        }
        return HolderLookup.Provider.create(java.util.stream.Stream.empty());
    }

    private long capabilityGameTime() {
        return controller.getLevel() == null ? 0L : controller.getLevel().getGameTime();
    }

    private ExecutionStatus failure(FailureReason reason, FailurePhase phase, Map<String, String> details) {
        ResourceLocation source = MMCR.id("crafting_runtime");
        return ExecutionStatus.blocked(source, source,
                FailureOccurrence.at(reason, source, phase,
                        activeRecipe == null ? null : activeRecipe.getRecipe().id(), null, details));
    }

    /**
     * Keeps the pre-grant tick and lazily owns callback data for either execution path.
     *
     * @author howxu <dev@howxu.cn>
     */
    private static final class ProcessingTick {
        private final ControllerRuntimeSnapshot runtime;
        private final int currentTick;
        private final ActiveMachineRecipe recipe;
        private final long lifecycleEpoch;
        private final TickAttempt attempt;
        private @Nullable RecipeTickContext tickContext;

        private ProcessingTick(ControllerRuntimeSnapshot runtime, ActiveMachineRecipe recipe, long lifecycleEpoch,
                                     TickAttempt attempt) {
            this.runtime = runtime;
            this.currentTick = recipe.getTick();
            this.recipe = recipe;
            this.lifecycleEpoch = lifecycleEpoch;
            this.attempt = attempt;
        }

        private ControllerRuntimeSnapshot runtime() {
            return runtime;
        }
    }

    /** Identity shared by preparation, payment and both AFTER phases. @author howxu <dev@howxu.cn> */
    private record TickAttempt(ActiveMachineRecipe recipe, RecipeCommitLedger payment,
                               long lifecycleEpoch) { }

    private record StoredPrefetch(String reservationKey, long amount, long batchAmount, long uncertainAmount) {
    }

    private record ActivePrefetch(String reservationKey, RecipeEnergyPrefetchFacet facet, long remaining,
                                  long batchAmount, long uncertainAmount) {
        private ActivePrefetch(String reservationKey, RecipeEnergyPrefetchFacet facet, long remaining, long batchAmount) {
            this(reservationKey, facet, remaining, batchAmount, 0L);
        }
    }

    private static String failureUnloc(ExecutionStatus status) {
        if (status == null) return "";
        FailureReason reason = status.reason();
        return (reason == null ? BuiltinFailureReasons.UNKNOWN : reason).translationKey();
    }
}
