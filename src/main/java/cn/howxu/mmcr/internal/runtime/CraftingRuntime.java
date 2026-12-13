package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.internal.recipe.RequirementPlanner;
import cn.howxu.mmcr.api.recipe.requirement.WatchedCondition;
import com.mojang.serialization.Codec;
import java.util.Arrays;
import cn.howxu.mmcr.internal.recipe.EnergyPrefetchPlanner;
import cn.howxu.mmcr.internal.recipe.EnergyPrefetchPlanner.Allocation;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import net.neoforged.neoforge.transfer.transaction.Transaction;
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
import cn.howxu.mmcr.api.recipe.requirement.StructureCondition;
import cn.howxu.mmcr.api.recipe.requirement.EnvironmentCondition;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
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
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport.Sampling;
import cn.howxu.mmcr.internal.recipe.RecipeThread;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.sync.FailureStatusCodec;
import cn.howxu.mmcr.internal.sync.FailureStatusMigration;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import com.mojang.serialization.JsonOps;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    private @Nullable Identifier cachedRecipeId;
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
        return behavior != null && !behavior.hasRecipeTick() && !components.hasTickFacets() && prefetch.isEmpty()
                && perTickRequirements().stream().allMatch(r -> r.io().isInput() && r instanceof WatchedCondition);
    }

    void startClock(long now, Runnable conditionChanged) {
        clockStart = now;
        if (conditionListeners.isEmpty()) for (var requirement : perTickRequirements()) {
            if (requirement instanceof WatchedCondition condition) conditionListeners.add(condition.watch(context(controller.executionRuntimeSnapshot()), conditionChanged));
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

    void markProcessingComplete() {
        activeRecipe.beginFinishCommit();
        ledger.settleTick(totalTick(), true);
    }

    boolean wakesFor(ResourceAvailabilityNotifier.Reason reason, @Nullable Object resource) {
        if (finishPending()) return reason == ResourceAvailabilityNotifier.Reason.OUTPUT_CAPACITY;
        if (failure == null || failure.reason() == null) return false;
        // A retained clock condition has its own threshold-specific notification.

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
            if (!attemptCurrent(attempt)) { finishAttempt(attempt, completed); return; }
            payTickRequirements(preparation, completed);
        } catch (RuntimeException exception) {
            pausePaymentFailure(attempt.payment(), attempt.payment().state().sequence(), exception);
            finishAttempt(attempt, completed);
        }
    }

    private void payTickRequirements(ProcessingTick preparation, Runnable completed) {
        var attempt = preparation.attempt;
        var requirements = perTickRequirements();
        var indexes = cachedPerTickRequirementIndexes;
        Map<Integer, OutputPolicy> policies = new LinkedHashMap<>();
        if (recipe().allowPartialOutputs()) for (int i = 0; i < requirements.size(); i++) {
            if (requirements.get(i).io() == IOType.OUTPUT) policies.put(indexes.get(i), OutputPolicy.ALLOW_PARTIAL);
        }
        var pricing = new PlanningContext(parallelism(), -1, false, new PlanningReservations(), policies,
                components.inputRouting(), activeInputScope, new Sampling());
        Consumer<PlanningResult> settle = result -> {
            long sequence = attempt.payment().state().sequence();
            try {
                if (!attemptCurrent(attempt)) return;
                if (!result.successful()) { waiting(result.failure()); return; }
                try (var tx = Transaction.openRoot()) {
                    if (!result.plan().commit(tx)) { waiting(result.plan().failure()); return; }
                    if (!attemptCurrent(attempt)) return;
                    attempt.payment().markResourcePaid(activeRecipe.getTick(), activeRecipe.needsFinishCommit(), tx);
                    tx.commit();
                }
                if (attemptCurrent(attempt) && consumePaidPrefetch(attempt.payment()))
                    completePaidTick(preparation, attempt.recipe(), attempt.payment(), attempt);
            } catch (RuntimeException exception) {
                pausePaymentFailure(attempt.payment(), sequence, exception);
            } finally { finishAttempt(attempt, completed); }
        };
        if (!components.recipeInputPorts().queueSharedTick(controller, requirements, indexes, totalTick(), pricing,
                () -> attemptCurrent(attempt), settle)) {
            settle.accept(new RequirementPlanner().planFixed(requirements, components.capabilities(), pricing, indexes));
        }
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
        if (output == null || !OutputRegistry.isCanonical(output) || !Float.isFinite(output.chance()) || output.chance() < 0 || output.chance() > 1) {
            throw new IllegalArgumentException("Recipe outputs must contain valid, non-empty values");
        }
        // Codec-only declarations can still be replaced by beforeFinish. They have no native quantity to freeze.
        MachineRequirement requirement = pricing ? OutputRegistry.tryToRequirement(output, tags) : OutputRegistry.toRequirement(output, tags);
        if (pricing && requirement == null) return null;
        if (requirement == null || requirement.io() != IOType.OUTPUT || requirement.ioAmount().orElse(1L) <= 0L) {
            throw new IllegalArgumentException("Output type must produce an output requirement: " + output.outputType().id());
        }
        return requirement;
    }

    private void pausePaymentFailure(RecipeCommitLedger payment, long previousSequence, RuntimeException exception) {
        boolean current = attemptCurrent(tickAttempt) && tickAttempt.payment() == payment;
        boolean paid = payment.state().sequence() > previousSequence;
        if (paid) payment.pauseAfterCommitFailure();
        MMCR.LOG.warn("Recipe transaction failed: controller={} paid={}", controller.getBlockPos(), paid, exception);
        if (!current || payment != ledger) return;
        ExecutionStatus rejected = failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of());
        if (paid) {
            failure = rejected;
            status = CraftingStatus.failure(failureUnloc(rejected));
            tickAttempt = null;
        } else {
            waiting(rejected);
        }
    }

    private boolean consumePaidPrefetch(RecipeCommitLedger payment) {
        if (prefetch.isEmpty()) return true;
        TickAttempt attempt = tickAttempt;
        try {
            ExecutionStatus rejected = prefetch.consume(() -> failure(BuiltinFailureReasons.MISSING_ENERGY, FailurePhase.PER_TICK, Map.of()));
            if (!attemptCurrent(attempt)) return false;
            if (rejected == null) return true;
            // The existing reservation boundary follows the ordinary resource commit. Never replay the latter.
            payment.pauseAfterCommitFailure();
            failure = rejected;
            status = CraftingStatus.failure(failureUnloc(rejected));
            return false;
        } catch (RuntimeException exception) {
            pausePaymentFailure(payment, payment.state().sequence() - 1L, exception);
            return false;
        }
    }

    private void settleGrant(ActiveMachineRecipe recipe, RecipeCommitLedger payment) {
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
                .forPatternStart(inputs, source);
        var facets = prefetchFacets(inputs);
        var indexes = startInputIndexes(recipe.requirements(), facets);
        var planned = context.planRequirements(indexes.stream().map(recipe.requirements()::get).toList(), recipe.parallelismLimit(), Map.of(), indexes);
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
        if (preview) return EnergyPrefetchPlanner.previewFits(recipe.requirements(), recipe.duration(), count, facets);
        var reservations = planPrefetches(recipe.requirements(), recipe.duration(), count, facets);
        if (reservations == null) return false;
        EnergyPrefetchPlanner.discard(reservations);
        return true;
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
            Object identity = output.patternPromiseIdentity();
            if (identity == null) throw new IllegalArgumentException("Unknown output identity");
            // Two independent rolls cannot be replaced by one roll for twice the quantity.
            Object key = List.of(output.outputType(), identity, output.chance());
            if (output.chance() != 1F) key = List.of(key, amount);
            totals.merge(key, Math.multiplyExact(amount, parallelism), Math::addExact);
        }
        return totals;
    }

    private boolean strictPatternAmounts(RecipeStartContext.ExecutionSnapshot effective, long parallelism) {
        try {
            Map<Object, Long> totals = new LinkedHashMap<>();
            var ops = registryAccess() == null ? JsonOps.INSTANCE : registryAccess().createSerializationContext(JsonOps.INSTANCE);
            for (MachineRequirement requirement : effective.requirements()) {
                var amount = requirement.batchAmount(effective.duration());
                if (amount.isEmpty() || amount.getAsLong() == 0L) continue;
                if (amount.getAsLong() < 0L) return false;
                var key = List.of(requirement.type().id(), requirement.io(), requirement.tags(), requirement.batchIdentity(ops));
                totals.merge(key, Math.multiplyExact(amount.getAsLong(), parallelism), Math::addExact);
            }
            return true;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    public @Nullable PreparedStart preparePatternStart(MachineRecipe recipe, long requestedParallelism,
                                                        List<MachineCapability> requestCapabilities,
                                                        @Nullable BlockPos requestSource) {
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
            if (startContext.cancelled()) return null;
            effective = startContext.snapshot();
        } else {
            effective = new RecipeStartContext.ExecutionSnapshot(effectiveRecipe.duration(),
                    MachineRequirement.copyList(recipeRequirements), outputs);
        }
        if (!startAttemptCurrent(lifecycle, originalLedger) || !patternOwnerCurrent()
                || !patternSourceCurrent(sourceOwner)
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
        List<RecipeEnergyPrefetchFacet> facets = prefetchFacets(requestCapabilities);
        CraftingContext patternContext = new CraftingContext(components.capabilitySnapshot(), contextModifiers(runtime));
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
        var indexes = startInputIndexes(requirements, facets);
        PlanningResult result = patternContext.planRequirements(indexes.stream().map(requirements::get).toList(), effectiveParallelism, Map.of(), indexes);
        CraftingPlan plan = result.plan();
        if (!result.successful() || plan == null) return null;
        List<Allocation> prefetches = planPrefetches(requirements, effective.duration(), plan.parallelism(), facets);
        if (prefetches == null) return null;
        PreparedStart prepared = new PreparedStart(effectiveRecipe, runtime, catalogVersion, effective, plan, prefetches,
                requestCapabilities == null ? List.of() : requestCapabilities, !facets.isEmpty());
        if (!startAttemptCurrent(lifecycle, originalLedger) || !patternOwnerCurrent() || !patternSourceCurrent(sourceOwner)
                || pendingPatternStart != null || pendingPaymentStart != null || patternStartReserved
                || !Objects.equals(domain, controller.resourceDomain()) || !preparedStartCurrent(prepared)
                || requestSource != null && !controller.executionRuntimeSnapshot().linkedPortPositions().contains(requestSource)) {
            EnergyPrefetchPlanner.discard(prefetches);
            return null;
        }
        pendingPatternStart = prepared;
        pendingExactPatternStart = false;
        pendingPatternSourceOwner = sourceOwner;
        pendingPatternSource = requestSource == null ? null : requestSource.immutable();
        pendingPatternDomain = domain;
        pendingPatternLifecycle = lifecycle;
        ledger = new RecipeCommitLedger();
        return pendingPatternStart;
    }

    /** Request-only retained materials are checked before their transient views are returned to AE. */
    private static Set<Integer> requestValidatedInputs(List<MachineRequirement> requirements, long parallelism,
                                                       List<MachineCapability> requestCapabilities) {
        if (requestCapabilities == null || requestCapabilities.isEmpty()) return Set.of();
        var context = new CraftingContext(new CapabilitySnapshot(requestCapabilities));
        Set<Integer> validated = new HashSet<>();
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            if (!requirement.isCatalyst()) continue;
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
        PendingPrefetchStart payment = pendingPrefetchStart;
        pendingPatternStart = null;
        pendingExactPatternStart = false;
        pendingPatternSourceOwner = null;
        pendingPatternSource = null;
        pendingPatternDomain = null;
        pendingPaymentStart = null;
        patternStartReserved = false;
        if (!active()) controller.recipeRuntime().updateSlot(this, null);
        if (payment != null) releasePreparedPrefetches(payment.prepared());
        if (prepared != null && (payment == null || payment.prepared() != prepared)) releasePreparedPrefetches(prepared);
    }

    /** Returns false when a replacement pattern owns the slot; an already cleared slot needs no runtime release. */
    public boolean releasePatternStart(PreparedStart prepared) {
        if (prepared == null) return false;
        if (pendingPatternStart != prepared) return pendingPatternStart == null;
        releasePatternStart();
        return true;
    }

    public @Nullable Identifier pendingPatternRecipeId() {
        return pendingPatternStart == null ? null : pendingPatternStart.recipe().source().id();
    }

    public boolean commitPatternStart(PreparedStart prepared) {
        return commitPatternStart(prepared, ignored -> { });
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
        EnergyPrefetchPlanner.discard(prepared.prefetches());
    }

    private void releasePaidStartPrefetches(PreparedStart prepared) {
        if (pendingPrefetchStart == null || pendingPrefetchStart.prepared() != prepared) return;
        pendingPrefetchStart = null;
        for (Allocation prefetch : prepared.prefetches()) {
            try {
                prefetch.facet().releaseReservation(prefetch.plan().amount());
            } catch (RuntimeException exception) {
                MMCR.LOG.warn("Failed to release committed start energy: controller={} key={}",
                        controller.getBlockPos(), prefetch.reservationKey(), exception);
            }
        }
    }

    private void discardPatternStart(PreparedStart prepared) {
        if (pendingPatternStart == prepared) releasePatternStart();
        else releasePreparedPrefetches(prepared);
    }

    private boolean preparedStartCurrent(PreparedStart prepared) {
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

    private static long catalogVersion(Identifier recipePoolId) {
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
        prefetch.activate(prepared.prefetches(), effectiveRequirements, activeRecipe.getParallelism());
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
                                List<Allocation> prefetches, List<MachineCapability> requestCapabilities,
                                boolean energyInputsExcluded) {
        public PreparedStart {
            prefetches = List.copyOf(prefetches);
            requestCapabilities = List.copyOf(requestCapabilities);
        }

        public PreparedStart(EffectiveRecipe recipe, ControllerRuntimeSnapshot runtime, long catalogVersion,
                             RecipeStartContext.ExecutionSnapshot effective, CraftingPlan plan,
                             List<Allocation> prefetches, List<MachineCapability> requestCapabilities) {
            this(recipe, runtime, catalogVersion, effective, plan, prefetches, requestCapabilities, !prefetches.isEmpty());
        }

        public PreparedStart(EffectiveRecipe recipe, ControllerRuntimeSnapshot runtime, long catalogVersion,
                             RecipeStartContext.ExecutionSnapshot effective, CraftingPlan plan,
                             List<Allocation> prefetches) {
            this(recipe, runtime, catalogVersion, effective, plan, prefetches, List.of());
        }

        public PreparedStart(EffectiveRecipe recipe, ControllerRuntimeSnapshot runtime,
                             RecipeStartContext.ExecutionSnapshot effective, CraftingPlan plan,
                             List<Allocation> prefetches) {
            this(recipe, runtime, CraftingRuntime.catalogVersion(recipe.source().recipePoolId()), effective, plan,
                    prefetches);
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
        boolean fractional = inputs.stream().anyMatch(input -> input.consumeChance() > 0F && input.consumeChance() < 1F);
        var pricing = new CraftingContext(components.capabilitySnapshot(), contextModifiers(snapshot), scope,
                fractional ? Sampling.nominalInputs() : sampled);
        var price = pricing.planRequirements(inputs, limit, Map.of(), indexes);
        if (!price.successful() || !valid.getAsBoolean()) {
            if (price.failure() != null) fail(price.failure());
            completion.accept(false);
            return;
        }
        long batches = price.plan().parallelism();
        var selectedScope = price.plan().inputScope();
        var actual = fractional ? new CraftingContext(components.capabilitySnapshot(), contextModifiers(snapshot), selectedScope, sampled)
                .planRequirements(inputs, batches, Map.of(), indexes) : price;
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
                components.inputRouting(), selectedScope, sampled);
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
                if (!current.getAsBoolean()) { EnergyPrefetchPlanner.discard(prefetches); return; }
                var prepared = new PreparedStart(definition, snapshot, priced.catalogVersion(), execution,
                        planned.plan(), prefetches, List.of(), !facets.isEmpty());
                pendingPaymentStart = prepared;
                frozenFinish = outputs;
                finishStartPayment(prepared, payment, lifecycle);
                started = ledger == payment && active() && recipe() == recipe && payment.state().paidAttempts() > 0;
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
            ExecutionStatus commitFailure;
            try (var transaction = Transaction.openRoot()) {
                commitFailure = commitPreparedStart(prepared, transaction);
                if (commitFailure == null && startAttemptCurrent(lifecycle, payment)) transaction.commit();
            }
            if (!startAttemptCurrent(lifecycle, payment)) return status;
            if (commitFailure != null) {
                if (payment != ledger || lifecycle != controller.lifecycleEpoch()) return status;
                return fail(commitFailure);
            }
            committed = true;
        } catch (RuntimeException exception) {
            committed = payment.state().phase() == RecipeCommitLedger.Phase.RESOURCE_PAID;
            if (!committed) {
                MMCR.LOG.warn("Native recipe start failed: controller={}", controller.getBlockPos(), exception);
                if (payment != ledger || lifecycle != controller.lifecycleEpoch()) return status;
                return fail(missingInputStatus());
            }
            payment.pauseAfterCommitFailure();
            MMCR.LOG.warn("Recipe start paid before notification failure: controller={}", controller.getBlockPos(), exception);
        } finally {
            if (pendingPaymentStart == prepared) pendingPaymentStart = null;
            if (!committed) {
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
            prefetch.activate(prepared.prefetches(), effectiveRequirements, activeRecipe.getParallelism());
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
            waiting(result.failure());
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

        ActiveMachineRecipe finishingRecipe = activeRecipe;
        RecipeCommitLedger finishingPayment = ledger;
        long finishingLifecycle = controller.lifecycleEpoch();
        var runtime = controller.executionRuntimeSnapshot();
        PlanningResult result;
        try {
            if (deliveryRequirements == null && !prepareDelivery(runtime)) return status;
            var context = new CraftingContext(components.capabilitySnapshot(), contextModifiers(runtime), activeInputScope,
                    frozenFinish);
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
            try (var tx = Transaction.openRoot()) {
                committed = finishPlan.commit(tx) && activeRecipe == completingRecipe && ledger == payment
                        && controller.lifecycleEpoch() == finishingLifecycle && patternOwnerCurrent();
                if (committed) {
                    payment.markOutputPaid(tx);
                    tx.commit();
                }
            }
        } catch (RuntimeException exception) {
            logFinishFailure("commit", runtime, completingRecipe.getRecipe(), exception);
            if (payment.state().outputPaid()) {
                if (activeRecipe == completingRecipe) return completeFinish();
                return status;
            }
            // An aborted output transaction is safe to retry.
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
        releaseActivePrefetches();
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
                try (var tx = Transaction.openRoot()) { payment.markOutputPaid(tx); tx.commit(); }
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
            if (MachineOutput.scaledAmount(a) != MachineOutput.scaledAmount(b)) return false;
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
                    recipeTickContext.machineContext()), () -> preparationCurrent(preparation));
            if (!preparationCurrent(preparation)) return false;
            handleCapabilityTickResult(result);
        } catch (RuntimeException exception) {
            MMCR.LOG.warn("Machine recipe tick capability phase failed: phase={} controller={}", phase,
                    controller.getBlockPos(), exception);
            if (!preparationCurrent(preparation)) return false;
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
        return attempt != null && tickAttempt == attempt && activeRecipe == attempt.recipe() && ledger == attempt.payment()
                && controller.lifecycleEpoch() == attempt.lifecycleEpoch() && patternOwnerCurrent() && !errorPaused();
    }

    private boolean attemptIdentityCurrent(@Nullable TickAttempt attempt) {
        return attempt != null && tickAttempt == attempt && activeRecipe == attempt.recipe() && ledger == attempt.payment()
                && controller.lifecycleEpoch() == attempt.lifecycleEpoch() && patternOwnerCurrent();
    }

    public void pause() {
        controller.recipeRuntime().pause(this);
        tickAttempt = null;
        if (active() && !errorPaused()) status = CraftingStatus.paused();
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
        Identifier recipeId = activeRecipe == null ? null : activeRecipe.getRecipe().id();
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

    private boolean matchesObservation(@Nullable Identifier recipeId, CraftingStatus.Status observedStatus,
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
        private @Nullable Identifier recipeId;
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
    record StateObservation(@Nullable Identifier recipeId, CraftingStatus.Status status, String statusMessage,
                            @Nullable ExecutionStatus failure, long structureVersion, long capabilityVersion,
                            long modifierVersion, int tick, int totalTick, long parallelism, long maxParallelism) {
        boolean matches(CraftingRuntime runtime) {
            return runtime.matchesObservation(recipeId, status, statusMessage, failure,
                    structureVersion, capabilityVersion, modifierVersion,
                    tick, totalTick, parallelism, maxParallelism);
        }
    }

    String recipeIdText() {
        Identifier recipeId = recipe() == null ? null : recipe().id();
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
        // Detach the cancelled identity before any native release/owner callback can start its successor.
        pendingPaymentStart = null;
        pendingPatternStart = null;
        pendingExactPatternStart = false;
        pendingPatternSourceOwner = null;
        pendingPatternSource = null;
        pendingPatternDomain = null;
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
        releaseActivePrefetches();
        if (oldPatternStart != null) releasePreparedPrefetches(oldPatternStart);
        if (oldPaymentStart != null && oldPaymentStart != oldPatternStart) releasePreparedPrefetches(oldPaymentStart);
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
                        long structure, long capability, long modifier, long state) {
        var payment = new RecipeCommitLedger();
        if (restored != null) payment.settleTick(restored.getTick(), restored.isFinishPending());
        restore(restored, domain, structure, capability, modifier, state, payment);
    }

    private void restore(ActiveMachineRecipe restored, @Nullable StructureClaimRegistry.ResourceDomain domain,
                         long restoredStructureVersion, long restoredCapabilityVersion,
                         long restoredModifierVersion, long restoredComponentStateVersion,
                         RecipeCommitLedger restoredPayment) {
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
        if (!prefetch.restore(restored, requirements, () -> prefetchFacets(List.of()), errorPaused())) {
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
            if (!requirement.io().isInput() || !requirement.paysAtStart()) continue;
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
        if (!recipeBelongsToMachine(activeRecipe.getRecipe()) || !inputScopeSourcesCurrent()) {
            invalidate(BuiltinFailureReasons.VERSION_INVALIDATED, FailurePhase.RUNTIME);
            return;
        }
        tickAttempt = null;
        captureVersions(runtime);
        controller.recipeRuntime().track(this);
    }

    public @Nullable InputScope activeInputScope() {
        return activeInputScope != null ? activeInputScope
                : pendingPaymentStart != null && ledger.state().paidAttempts() > 0L
                ? pendingPaymentStart.plan().inputScope() : null;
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
        failure = nextFailure == null
                ? failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()) : nextFailure;
        status = CraftingStatus.failure(failureUnloc(failure));
        if (activeRecipe != null && activeRecipe.getRecipe().doesCancelRecipeOnPerTickFailure()
                && !BuiltinFailureReasons.MISSING_ENERGY.equals(failure.reason())) {
            tickAttempt = null;
            activeRecipe = null;
            setActiveInputScope(null);
            finishPlan = null;
            clearEffectiveRecipe();
            resourceDomain = null;
            releaseActivePrefetches();
        }
        return status;
    }

    private CraftingStatus finishBlocked(@Nullable ExecutionStatus nextFailure) {
        failure = nextFailure == null
                ? failure(BuiltinFailureReasons.FINISH, FailurePhase.FINISH, Map.of()) : nextFailure;
        status = CraftingStatus.failure(failureUnloc(failure));
        return status;
    }

    private CraftingStatus invalidate(FailureReason reason, FailurePhase phase) {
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
        return activeInputScope == null
                ? new CraftingContext(components.capabilitySnapshot(), contextModifiers(runtime))
                : new CraftingContext(components.capabilitySnapshot(), contextModifiers(runtime), activeInputScope);
    }

    private CraftingContext legacyPatternContext(ControllerRuntimeSnapshot runtime, List<MachineCapability> requestCapabilities) {
        List<MachineCapability> capabilities = new ArrayList<>(components.capabilities());
        if (requestCapabilities != null) capabilities.addAll(requestCapabilities);
        return new CraftingContext(new CapabilitySnapshot(capabilities), contextModifiers(runtime));
    }

    private List<RecipeEnergyPrefetchFacet> prefetchFacets(List<MachineCapability> requestCapabilities) {
        List<MachineCapability> capabilities = new ArrayList<>(components.capabilities());
        if (requestCapabilities != null) capabilities.addAll(requestCapabilities);
        return new CapabilitySnapshot(capabilities).facets(RecipeEnergyPrefetchFacet.class);
    }

    private static List<Integer> startInputIndexes(List<MachineRequirement> requirements,
                                                  List<RecipeEnergyPrefetchFacet> facets) {
        List<Integer> indexes = new ArrayList<>();
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            if (requirement.io() != RecipeModifier.IOType.INPUT || requirement instanceof EnvironmentCondition) continue;
            if (!facets.isEmpty() && requirement.prefetchEnergyPerTick().isPresent()) continue;
            indexes.add(index);
        }
        return List.copyOf(indexes);
    }

    private static @Nullable List<Allocation> planPrefetches(List<MachineRequirement> requirements, int duration,
                                                             long parallelism, List<RecipeEnergyPrefetchFacet> facets) {
        var reserved = EnergyPrefetchPlanner.reserve(requirements, duration, parallelism, facets);
        return reserved.failedIndex() < 0 ? reserved.allocations() : null;
    }

    private ExecutionStatus missingInputStatus() {
        return failure(BuiltinFailureReasons.MISSING_INPUT, FailurePhase.RECIPE_START, Map.of());
    }

    private void releaseActivePrefetches() {
        prefetch.release(controller.getBlockPos());
    }

    private List<MachineRequirement> perTickRequirements() {
        boolean hasPrefetches = !prefetch.isEmpty();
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
                if (hasPrefetches && requirement.prefetchEnergyPerTick().isPresent()) continue;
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
        return requirement.perTickOutput();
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
        Identifier recipePoolId = controller.currentRecipePoolId();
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

    private @Nullable HolderLookup.Provider registryAccess() {
        return controller.getLevel() == null ? null : controller.getLevel().registryAccess();
    }

    private long capabilityGameTime() {
        return controller.getLevel() == null ? 0L : controller.getLevel().getGameTime();
    }

    private ExecutionStatus failure(FailureReason reason, FailurePhase phase, Map<String, String> details) {
        Identifier source = MMCR.id("crafting_runtime");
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

    private static String failureUnloc(ExecutionStatus status) {
        if (status == null) return "";
        FailureReason reason = status.reason();
        return (reason == null ? BuiltinFailureReasons.UNKNOWN : reason).translationKey();
    }
    private final EnergyPrefetchLedger prefetch = new EnergyPrefetchLedger();

    public boolean commitPatternStart(PreparedStart prepared, Consumer<TransactionContext> transactionWrites) {
        if (!patternStartReserved || active() || prepared == null || prepared != pendingPatternStart) return false;
        if (!preparedStartCurrent(prepared)) {
            discardPatternStart(prepared);
            return false;
        }
        boolean committed = false;
        RecipeCommitLedger payment = ledger;
        long lifecycle = controller.lifecycleEpoch();
        pendingPaymentStart = prepared;
        frozenFinish = priceFinishBatch(prepared, Math::random);
        try (Transaction transaction = Transaction.openRoot()) {
            ExecutionStatus commitFailure = commitPreparedStart(prepared, transaction);
            if (commitFailure != null) {
                fail(commitFailure);
                return false;
            }
            transactionWrites.accept(transaction);
            if (!patternStartCurrentBeforeRootCommit(prepared, payment)) return false;
            transaction.commit();
            committed = true;
        } catch (RuntimeException exception) {
            committed = payment.state().phase() == RecipeCommitLedger.Phase.RESOURCE_PAID;
            if (!committed) throw exception;
            payment.pauseAfterCommitFailure();
            MMCR.LOG.warn("Pattern start paid before notification failure: controller={}", controller.getBlockPos(), exception);
        } finally {
            if (pendingPaymentStart == prepared) pendingPaymentStart = null;
            if (!committed) discardPatternStart(prepared);
        }
        if (payment != ledger || lifecycle != controller.lifecycleEpoch()) {
            releasePaidStartPrefetches(prepared);
            return false;
        }
        activatePatternStart(prepared);
        return true;
    }

    boolean commitPatternPlan(PreparedStart prepared, TransactionContext transaction) {
        if (!patternStartReserved || active() || prepared == null || prepared != pendingPatternStart) return false;
        if (!preparedStartCurrent(prepared)) {
            discardPatternStart(prepared);
            return false;
        }
        pendingPaymentStart = prepared;
        frozenFinish = priceFinishBatch(prepared, Math::random);
        ExecutionStatus commitFailure = commitPreparedStart(prepared, transaction);
        if (commitFailure == null) return true;
        fail(commitFailure);
        return false;
    }

    boolean patternStartCurrentBeforeRootCommit(PreparedStart prepared, @Nullable RecipeCommitLedger payment) {
        PendingPrefetchStart pending = pendingPrefetchStart;
        return patternStartReserved && prepared != null && prepared == pendingPatternStart
                && pendingPaymentStart == prepared && pending != null && pending.prepared() == prepared
                && pending.payment() == payment && startAttemptCurrent(pending.lifecycle(), payment)
                && preparedStartCurrent(prepared);
    }

    public void save(ValueOutput output) {
        if (frozenFinish != null && (active() || pendingPaymentStart != null && ledger.state().paidAttempts() > 0))
            output.store("frozen_finish_amounts", Codec.LONG_STREAM, Arrays.stream(frozenFinish.amounts()));
        output.putBoolean("requires_pattern_request", pendingPaymentStart != null && ledger.state().paidAttempts() > 0L
                ? pendingExactPatternStart : requiresPatternRequest);
        if (pendingPaymentStart != null && ledger.state().paidAttempts() > 0L) {
            savePaidStart(output, pendingPaymentStart);
            return;
        }
        boolean present = activeRecipe != null && activeRecipe.getRecipe() != null && !ledger.state().outputPaid();
        output.putBoolean("active", present);
        ledger.save(output);
        FailureStatusCodec.write(output.child("failure"), failure);
        if (present) {
            output.putLong("structure_version", structureVersion);
            output.putLong("capability_version", capabilityVersion);
            output.putLong("modifier_version", modifierVersion);
            output.putLong("component_state_version", componentStateVersion);
            output.putLong("upgrade_content_revision", upgradeContentRevision);
            prefetch.save(activeRecipe);
            saveInputScope(output, activeInputScope);
            if (deliveryRequirements != null) output.store("delivery_requirements", MachineRequirement.CODEC.listOf(), deliveryRequirements);
            if (deliveryOutputs != null) output.store("delivery_outputs", MachineOutput.CODEC.listOf(), deliveryOutputs);
            var recipeOutput = output.child("recipe");
            activeRecipe.serialize(recipeOutput, registryAccess());
            recipeOutput.putInt("tick", tickCount());
        }
    }

    public void load(ValueInput input, @Nullable StructureClaimRegistry.ResourceDomain domain) {
        boolean restoredPatternRequest = input.getBooleanOr("requires_pattern_request", false);
        boolean active = input.getBooleanOr("active", false);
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
        Identifier recipePoolId = controller.currentRecipePoolId();
        if (recipePoolId == null) {
            failLoad();
            return;
        }
        ActiveMachineRecipe.LoadResult loaded = ActiveMachineRecipe.loadForPool(
                input.childOrEmpty("recipe"), recipePoolId);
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
        var frozen = input.read("frozen_finish_amounts", Codec.LONG_STREAM).map(v -> new FrozenFinishBatch(v.toArray())).orElse(null);
        var rules = input.read("delivery_requirements", MachineRequirement.CODEC.listOf()).orElse(null);
        var outputs = input.read("delivery_outputs", MachineOutput.CODEC.listOf()).orElse(null);
        var keys = input.keySet();
        boolean finishing = loaded.recipe().isFinishPending();
        if (keys.contains("frozen_finish_amounts") && frozen == null
                || keys.contains("delivery_outputs") && (!finishing || outputs == null)
                || keys.contains("delivery_requirements") && (!finishing || rules == null || frozen == null
                || rules.size() != frozen.amounts().length)) {
            failLoad(); // A damaged delivery is not permission to run the hook or sample its outputs again.
            return;
        }
        ledger = restoredLedger;
        long restoredUpgradeContentRevision = input.getLongOr("upgrade_content_revision", Long.MIN_VALUE);
        restore(loaded.recipe(), domain,
                input.getLongOr("structure_version", Long.MIN_VALUE),
                input.getLongOr("capability_version", Long.MIN_VALUE),
                input.getLongOr("modifier_version", Long.MIN_VALUE),
                input.getLongOr("component_state_version", Long.MIN_VALUE), restoredLedger);
        if (activeRecipe == loaded.recipe() && ledger == restoredLedger) {
            frozenFinish = frozen;
            deliveryRequirements = rules;
            deliveryOutputs = outputs;
            requiresPatternRequest = restoredPatternRequest;
            setActiveInputScope(restoredScope);
            if (restoredUpgradeContentRevision != Long.MIN_VALUE) {
                upgradeContentRevision = restoredUpgradeContentRevision;
            }
            restoreFailure(readFailure(input, loaded.recipe().getRecipe().id()));
            if (errorPaused() && failure == null) {
                restoreFailure(failure(BuiltinFailureReasons.PER_TICK, FailurePhase.PER_TICK, Map.of()));
            }
        }
    }

    private static @Nullable ExecutionStatus readFailure(ValueInput input, @Nullable Identifier recipeId) {
        var failureInput = input.child("failure");
        if (failureInput.isPresent()) return FailureStatusCodec.read(failureInput.get());
        if (!input.getBooleanOr("has_failure", false)) return null;
        return FailureStatusMigration.craftingFailure(input.getStringOr("failure_reason", ""), recipeId);
    }

    private static void saveInputScope(ValueOutput output, @Nullable InputScope scope) {
        if (scope == null) return;
        ValueOutput node = output.child("input_scope");
        node.putInt("version", 1);
        node.putString("kind", scope.kind().name());
        node.store("sources", BlockPos.CODEC.listOf(), scope.sources());
    }

    private static @Nullable InputScope readInputScope(ValueInput input) {
        if (!input.keySet().contains("input_scope")) return InputScope.legacy();
        ValueInput node = input.child("input_scope").orElse(null);
        if (node == null || node.getIntOr("version", -1) != 1) return null;
        List<BlockPos> positions = node.read("sources", BlockPos.CODEC.listOf()).orElse(null);
        if (positions == null || new HashSet<>(positions).size() != positions.size()) return null;
        try {
            InputScope.Kind kind = InputScope.Kind.valueOf(node.getStringOr("kind", ""));
            if (kind == InputScope.Kind.LEGACY && !positions.isEmpty()
                    || kind == InputScope.Kind.ISOLATED && positions.size() != 1) return null;
            return new InputScope(kind, positions);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private @Nullable ExecutionStatus commitPreparedStart(PreparedStart prepared, TransactionContext transaction) {
        if (!preparedStartCurrent(prepared)) {
            return failure(BuiltinFailureReasons.VERSION_INVALIDATED, FailurePhase.RECIPE_START, Map.of());
        }
        long lifecycle = controller.lifecycleEpoch();
        RecipeCommitLedger payment = ledger;
        Set<Integer> continuousInputs = new HashSet<>();
        // Check continuous debits at admission; only actual recipe ticks pay them.
        List<MachineRequirement> requirements = prepared.effective().requirements();
        for (int index = 0; index < requirements.size(); index++) {
            if (requirements.get(index).preflightInput()) continuousInputs.add(index);
        }
        if (!prepared.plan().checkInputs(continuousInputs, transaction)
                || !prepared.plan().commitInputsExcept(continuousInputs, transaction)) {
            ExecutionStatus failure = prepared.plan().failure();
            return failure == null ? missingInputStatus() : failure;
        }
        for (Allocation prefetch : prepared.prefetches()) {
            CapabilityResult result = prefetch.plan().operation().commit(transaction);
            if (result == null || !result.success()) {
                return result == null || result.status() == null
                        ? failure(BuiltinFailureReasons.MISSING_ENERGY, FailurePhase.RECIPE_START, Map.of()) : result.status();
            }
        }
        if (!preparedStartCurrent(prepared) || !startAttemptCurrent(lifecycle, payment)) {
            return failure(BuiltinFailureReasons.VERSION_INVALIDATED, FailurePhase.RECIPE_START, Map.of());
        }
        pendingPrefetchStart = new PendingPrefetchStart(prepared, ledger, controller.lifecycleEpoch());
        ledger.markResourcePaid(0, false, transaction);
        acceptedRecipe = new ActiveMachineRecipe(prepared.recipe().source(), prepared.plan().parallelism(), prepared.effective());
        // Inspect the request's remainder after all input payments, not its pre-payment contents.
        Set<Integer> validatedInputs = pendingExactPatternStart
                ? requestValidatedInputs(prepared.effective().requirements(), prepared.plan().parallelism(), prepared.requestCapabilities())
                : Set.of();
        List<Integer> consumed = new ArrayList<>();
        for (int index = 0; index < prepared.effective().requirements().size(); index++) {
            MachineRequirement requirement = prepared.effective().requirements().get(index);
            boolean input = requirement.paysAtStart();
            consumed.add(input && (prepared.plan().hasOperations(index) || validatedInputs.contains(index)) ? 1 : 0);
        }
        acceptedRecipe.setInputConsumptionPlan(new ActiveMachineRecipe.InputConsumptionPlan(consumed));
        return null;
    }

    private void savePaidStart(ValueOutput output, PreparedStart prepared) {
        ActiveMachineRecipe saved = new ActiveMachineRecipe(prepared.recipe().source(), prepared.plan().parallelism(),
                prepared.effective());
        saved.setInputConsumptionPlan(acceptedRecipe.inputConsumptionPlan());
        EnergyPrefetchLedger.savePrepared(saved, prepared.prefetches());
        output.putBoolean("active", true);
        saveInputScope(output, prepared.plan().inputScope());
        ledger.save(output);
        FailureStatusCodec.write(output.child("failure"), failure);
        output.putLong("structure_version", prepared.runtime().structure().version());
        output.putLong("capability_version", prepared.runtime().capabilityVersion());
        output.putLong("modifier_version", prepared.runtime().modifierVersion());
        output.putLong("component_state_version", prepared.runtime().stateVersion());
        saved.serialize(output.child("recipe"), registryAccess());
    }

    private void captureInputState(List<MachineRequirement> requirements, CraftingPlan plan,
                                   Set<Integer> requestValidatedInputs) {
        Set<Integer> consumed = new HashSet<>();
        Set<Integer> retained = new HashSet<>();
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            if (!requirement.paysAtStart()) {
                continue;
            }
            // "Consumed" also marks request materials already checked and returned at admission.
            // Persisting this through the existing plan keeps reloads from rechecking expired AE views.
            if (plan.hasOperations(index) || requestValidatedInputs.contains(index)) consumed.add(index);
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

    private List<Integer> cachedPerTickRequirementIndexes = List.of();
    private final List<Runnable> conditionListeners = new ArrayList<>();

    void unwatchConditions() {
        for (var remove : conditionListeners) remove.run();
        conditionListeners.clear();
    }

    boolean refreshWatchedConditions() {
        var requirements = perTickRequirements();
        if (requirements.isEmpty()) return true;
        var recipe = activeRecipe;
        var planned = context(controller.executionRuntimeSnapshot()).planFixedRequirements(requirements, parallelism(), Map.of(), cachedPerTickRequirementIndexes);
        if (recipe != activeRecipe) return false;
        if (!planned.successful() || !planned.plan().commit()) {
            waiting(planned.successful() ? planned.plan().failure() : planned.failure());
            return false;
        }
        failure = null;
        status = CraftingStatus.working();
        return true;
    }
}
