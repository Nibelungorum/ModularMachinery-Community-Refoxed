package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.recipe.InputScopeFamilies;
import cn.howxu.mmcr.api.capability.facet.ItemHandlerFacet;
import cn.howxu.mmcr.api.capability.facet.FluidHandlerFacet;
import cn.howxu.mmcr.api.capability.plan.OutputPolicy;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.internal.capability.FixedPlanningRoute;
import cn.howxu.mmcr.internal.capability.NativeReservationAccess;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport.Sampling;
import cn.howxu.mmcr.api.capability.plan.InputRoutingIndex;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.CraftingPlan;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.plan.PlanningResult;
import cn.howxu.mmcr.api.capability.plan.OutputSimulation;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntPredicate;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.jetbrains.annotations.Nullable;

/**
 * Resolves requirements through the handler registry and capability protocol.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class RequirementPlanner {
    private final PlanningTopology bound;
    private List<MachineCapability> installedPorts;
    private boolean fixedRoutes;
    private List<MachineCapability> energyOutputs;

    public RequirementPlanner() { bound = null; }

    /** Lane-owned planner over an immutable capability snapshot; reservations are still per call. */
    public RequirementPlanner(List<MachineCapability> capabilities) { bound = new PlanningTopology(capabilities, true); }
    public PlanningResult plan(List<MachineRequirement> requirements,
                               List<MachineCapability> capabilities,
                               PlanningContext context) {
        List<Integer> requirementIndexes = new ArrayList<>(requirements == null ? 0 : requirements.size());
        if (requirements != null) {
            for (int index = 0; index < requirements.size(); index++) requirementIndexes.add(index);
        }
        return plan(requirements, capabilities, context,
                requirementIndexes);
    }

    public PlanningResult plan(List<MachineRequirement> requirements,
                               List<MachineCapability> capabilities,
                               PlanningContext context,
                               List<Integer> requirementIndexes) {
        return planScoped(requirements, capabilities, context, requirementIndexes, false, false);
    }

    /** Plans an already active batch without searching for a smaller candidate. */
    public PlanningResult planExact(List<MachineRequirement> requirements,
                                    List<MachineCapability> capabilities,
                                    PlanningContext context,
                                    List<Integer> requirementIndexes) {
        return planScoped(requirements, capabilities, context, requirementIndexes, false, true);
    }

    private PlanningResult planScoped(List<MachineRequirement> requirements, List<MachineCapability> capabilities,
                                      PlanningContext context, List<Integer> indexes, boolean fixed, boolean exact) {
        if (requirements == null || capabilities == null || context == null
                || indexes == null || indexes.size() != requirements.size()) {
            throw new IllegalArgumentException("requirements, capabilities, context and matching indexes are required");
        }
        try (var ignored = PlanningReadScope.open()) {
            return planInReadScope(requirements, capabilities, context, indexes, fixed, exact);
        }
    }

    private PlanningResult planInReadScope(List<MachineRequirement> requirements, List<MachineCapability> capabilities,
                                           PlanningContext context, List<Integer> indexes, boolean fixed, boolean exact) {
        PlanningTopology topology = bound != null && bound.capabilities == capabilities
                ? bound : new PlanningTopology(capabilities, requirements.size() > 1);
        InputRoutingIndex routing = topology.routing(context.inputRouting());
        if (context.inputScope() != null || routing == null) {
            IntPredicate allowed = context.inputScope() == null
                    || context.inputScope().kind() == InputScope.Kind.LEGACY ? ignored -> true
                    : routing == null ? ignored -> false : routing.allowed(context.inputScope());
            return fixed ? planFixedSingle(requirements, topology, context, indexes, allowed)
                    : planSingle(requirements, topology, context, indexes, allowed, exact);
        }
        boolean materialInputs = requirements.stream().anyMatch(requirement -> requirement.type().capabilityIds()
                .stream().anyMatch(id -> isMaterialInput(IOType.valueOf(requirement.io().name()), id)));
        List<InputScope> scopes = context.inputRouting().scopes(materialInputs);
        Sampling sampling = context.sampling() != null ? context.sampling() : scopes.size() > 1 ? new Sampling() : null;
        PlanningResult bestFailure = null;
        int completed = -1;
        for (InputScope scope : scopes) {
            PlanningContext scoped = context.forScope(scope, sampling);
            IntPredicate allowed = routing.allowed(scope);
            PlanningResult result = fixed ? planFixedSingle(requirements, topology, scoped, indexes, allowed)
                    : planSingle(requirements, topology, scoped, indexes, allowed, exact);
            if (result.successful()) return result;
            int progress = result.failureRequirementIndex() == null ? -1 : indexes.indexOf(result.failureRequirementIndex());
            if (bestFailure == null || progress > completed) {
                bestFailure = result;
                completed = progress;
            }
        }
        return bestFailure;
    }

    private PlanningResult planSingle(List<MachineRequirement> requirements,
                                      PlanningTopology topology, PlanningContext context,
                                      List<Integer> requirementIndexes, IntPredicate allowed, boolean exactParallelism) {
        if (requirements == null || topology == null || context == null) {
            throw new IllegalArgumentException("requirements, capabilities and context must not be null");
        }
        if (requirementIndexes == null || requirementIndexes.size() != requirements.size()) {
            throw new IllegalArgumentException("requirement indexes must match requirements");
        }
        if (context.requestedParallelism() <= 0) {
            throw new IllegalArgumentException("requested parallelism must be positive");
        }

        List<RequirementPlan> plans = new ArrayList<>(requirements.size());
        long parallelism = context.requestedParallelism();
        ExecutionStatus parallelismFailure = null;
        Integer parallelismFailureIndex = null;
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            RequirementHandler<MachineRequirement> handler = handler(requirement.type());
            List<MachineCapability> matching = topology.matching(requirement, allowed);
            RequirementPlan requirementPlan = handler.plan(requirement, matching,
                    context.forRequirement(requirementIndexes.get(index), context.reservations()));
            if (!requirementPlan.successful()) {
                return failed(requirementPlan.failure(), requirementIndexes.get(index), plans, requirementPlan);
            }
            if (parallelismFailure == null && requirementPlan.maxParallelism() <= 0) {
                parallelismFailure = failure(requirement, requirementIndexes.get(index));
                parallelismFailureIndex = requirementIndexes.get(index);
            }
            parallelism = Math.min(parallelism, requirementPlan.maxParallelism());
            plans.add(requirementPlan.preparedAt(context.requestedParallelism()));
        }
        if (parallelism <= 0) {
            return new PlanningResult(null, parallelismFailure, outputSimulations(plans), parallelismFailureIndex);
        }
        long lower = 0L;
        long upper = parallelism;
        ReservationAttempt lastFailure = null;
        if (exactParallelism) {
            ReservationAttempt attempt = reserveCandidate(plans, requirementIndexes,
                    context.requestedParallelism(), context.reservations());
            if (!attempt.successful()) {
                return new PlanningResult(null, attempt.failure(), attempt.outputSimulations(), attempt.failureIndex());
            }
            for (int index = 0; index < plans.size(); index++) {
                if (plans.get(index).maxParallelism() < context.requestedParallelism()) {
                    return new PlanningResult(null, failure(requirements.get(index), requirementIndexes.get(index)),
                            attempt.outputSimulations(), requirementIndexes.get(index));
                }
            }
            lower = context.requestedParallelism();
        } else {
            // A fully feasible batch needs no search through smaller parallelism values.
            ReservationAttempt attempt = reserveCandidate(plans, requirementIndexes, upper, context.reservations());
            if (attempt.successful()) {
                lower = upper;
            } else {
                lastFailure = attempt;
                upper--;
            }
        }
        while (lower < upper) {
            long distance = upper - lower;
            long candidate = lower + (distance >>> 1) + (distance & 1L);
            ReservationAttempt attempt = reserveCandidate(plans, requirementIndexes, candidate,
                    context.reservations());
            if (attempt.successful()) {
                lower = candidate;
            } else {
                lastFailure = attempt;
                upper = candidate - 1L;
            }
        }
        if (lower <= 0L) {
            return new PlanningResult(null, lastFailure == null ? null : lastFailure.failure(),
                    lastFailure == null ? List.of() : lastFailure.outputSimulations(),
                    lastFailure == null ? null : lastFailure.failureIndex());
        }
        long selectedParallelism = lower;

        PlanningReservations materializationReservations = context.reservations().copy();
        List<RequirementPlan> materialized = new ArrayList<>(plans.size());
        Map<Integer, RecipeModifier.IOType> directions = new LinkedHashMap<>();
        for (int index = 0; index < plans.size(); index++) {
            RequirementPlan plan = plans.get(index);
            RequirementPlan resolved = plan.materialize(selectedParallelism, materializationReservations,
                    failure(requirements.get(index), requirementIndexes.get(index),
                            BuiltinFailureReasons.UNSAFE_OPERATION_PARALLELISM));
            if (!resolved.successful()) {
                return failed(resolved.failure(), requirementIndexes.get(index), materialized, resolved);
            }
            materialized.add(resolved);
            directions.put(requirementIndexes.get(index), requirements.get(index).io());
        }
        return new PlanningResult(craftingPlan(materialized, selectedParallelism, directions, context, materializationReservations.debitsEntrustedInput()), null);
    }

    /** Only a finish batch may discard an output with no destination. Full same-kind storage is a destination. */
    private static boolean hasFinishReceiver(MachineRequirement requirement, List<MachineCapability> ports,
                                             PlanningReservations reservations) {
        if (requirement instanceof ItemRequirement item) {
            var output = item.stack(null);
            for (var port : ports) {
                var facet = port.facet(ItemHandlerFacet.class).orElse(null);
                if (facet == null || facet.itemHandler() == null) continue;
                var handler = facet.itemHandler();
                if (handler instanceof NativeReservationAccess access && access.outputAvailable(output, reservations) > 0) return true;
                for (int i = 0; i < handler.getSlots(); i++) {
                    var current = reservations.item(handler, i);
                    if (handler.isItemValid(i, output) && (current.isEmpty() || ItemStack.isSameItemSameComponents(current, output))) return true;
                }
            }
            return false;
        }
        if (requirement instanceof FluidRequirement fluid) {
            var output = fluid.stack();
            for (var port : ports) {
                var facet = port.facet(FluidHandlerFacet.class).orElse(null);
                if (facet == null || facet.fluidHandler() == null) continue;
                var handler = facet.fluidHandler();
                if (handler instanceof NativeReservationAccess access && access.outputAvailable(output, reservations) > 0) return true;
                for (int i = 0; i < handler.getTanks(); i++) {
                    var current = reservations.fluid(handler, i);
                    if (handler.isFluidValid(i, output) && (current.isEmpty() || FluidStack.isSameFluidSameComponents(current, output))) return true;
                }
            }
            return false;
        }
        return !ports.isEmpty();
    }

    /** Lane-owned across installed attempts. The immutable list identity includes replacements and order. */
    public PlanningResult planInstalledTick(List<MachineRequirement> requirements, CapabilitySnapshot snapshot,
                                            PlanningContext context, List<Integer> requirementIndexes) {
        var ports = snapshot.capabilities();
        if (installedPorts != ports) {
            energyOutputs = null;
            fixedRoutes = ports.stream().allMatch(port -> port instanceof FixedPlanningRoute);
            installedPorts = ports;
        }
        return planFixed(requirements, ports, context, requirementIndexes);
    }

    /** Resolves the complete requirement set at fixed parallelism; native commit retains completed effects. */
    public PlanningResult planFixed(List<MachineRequirement> requirements,
                                    List<MachineCapability> capabilities,
                                    PlanningContext context,
                                    List<Integer> requirementIndexes) {
        return planScoped(requirements, capabilities, context, requirementIndexes, true, true);
    }

    private PlanningResult planFixedSingle(List<MachineRequirement> requirements,
                                           PlanningTopology topology, PlanningContext context,
                                           List<Integer> requirementIndexes, IntPredicate allowed) {
        return planBoundInputs(requirements, topology, context, requirementIndexes,
                requirement -> topology.matching(requirement, allowed));
    }

    PlanningResult planBoundInputs(List<MachineRequirement> requirements, PlanningTopology topology,
                                   PlanningContext context, List<Integer> requirementIndexes,
                                   Function<MachineRequirement, List<MachineCapability>> matchedPorts) {
        if (requirements == null || topology == null || context == null) {
            throw new IllegalArgumentException("requirements, capabilities and context must not be null");
        }
        if (requirementIndexes == null || requirementIndexes.size() != requirements.size()) {
            throw new IllegalArgumentException("requirement indexes must match requirements");
        }
        long selected = context.requestedParallelism();
        PlanningReservations feasibilityReservations = context.reservations().copy();
        List<RequirementPlan> plans = new ArrayList<>(requirements.size());
        List<PlanningReservations> materializationBases = new ArrayList<>(requirements.size());
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            int originalIndex = requirementIndexes.get(index);
            boolean cacheable = installedPorts == topology.capabilities && fixedRoutes && requirement instanceof EnergyRequirement
                    && requirement.io() == RecipeModifier.IOType.OUTPUT && requirement.tags().isEmpty();
            List<MachineCapability> matching;
            if (cacheable && energyOutputs != null) {
                matching = energyOutputs;
            } else {
                matching = matchedPorts.apply(requirement);
                if (cacheable && installedPorts == topology.capabilities) energyOutputs = matching;
            }
            PlanningContext requirementContext = context.forRequirement(originalIndex, feasibilityReservations);
            // Include every preceding callback's budget, but exclude this requirement's own reservation.
            // Its factory may reserve again, or may only create operations; neither changes feasibility.
            materializationBases.add(feasibilityReservations.copy());
            RequirementPlan resolved;
            if (context.sampling() instanceof FrozenFinishBatch && requirement.io() == RecipeModifier.IOType.OUTPUT
                    && requirementContext.outputPolicy() == OutputPolicy.ALLOW_PARTIAL) {
                if (!hasFinishReceiver(requirement, matching, feasibilityReservations)) {
                    plans.add(new RequirementPlan(originalIndex, selected, List.of(), null));
                    continue;
                }
                requirementContext = new PlanningContext(selected, originalIndex, false, feasibilityReservations,
                        Map.of(), context.inputRouting(), context.inputScope(), context.sampling(), context.reservationOwner());
            }
            var registered = handler(requirement.type());
            var operations = registered.planFixed(requirement, matching, requirementContext);
            if (operations != null) {
                resolved = RequirementPlan.withOutputSimulation(originalIndex, selected, operations.operations(),
                        operations.failure(), operations.outputSimulation());
            } else {
                RequirementPlan plan = handler(requirement.type()).plan(requirement, matching, requirementContext);
                if (!plan.successful()) return failed(plan.failure(), originalIndex, plans, plan);
                RequirementPlan.ReservationResult reservation = plan.reservationResult(selected, feasibilityReservations);
                if (reservation.failure() != null) {
                    RequirementPlan rejected = RequirementPlan.withOutputSimulation(originalIndex, selected,
                            List.of(), reservation.failure(), reservation.outputSimulation() == null
                                    ? plan.outputSimulation() : reservation.outputSimulation());
                    return failed(reservation.failure(), originalIndex, plans, rejected);
                }
                if (plan.maxParallelism() < selected) {
                    return failed(failure(requirement, originalIndex), originalIndex, plans, plan);
                }
                resolved = plan.preparedAt(selected);
                if (reservation.outputSimulation() != null) {
                    resolved = new RequirementPlan(originalIndex, resolved.maxParallelism(), resolved.operations(),
                            resolved.failure(), reservation.outputSimulation(), resolved.operationFactory(),
                            resolved.reservationFactory(), selected);
                }
                if (plan.reservationFactory() == null) {
                    // Legacy factories without a simulation callback establish their budget by materializing once.
                    resolved = resolved.materialize(selected, feasibilityReservations,
                            failure(requirement, originalIndex, BuiltinFailureReasons.UNSAFE_OPERATION_PARALLELISM));
                }
            }
            if (!resolved.successful()) return failed(resolved.failure(), originalIndex, plans, resolved);
            plans.add(resolved);
        }
        List<RequirementPlan> materialized = new ArrayList<>(plans.size());
        Map<Integer, RecipeModifier.IOType> directions = new LinkedHashMap<>();
        for (int index = 0; index < plans.size(); index++) {
            int originalIndex = requirementIndexes.get(index);
            RequirementPlan resolved = plans.get(index).materialize(selected, materializationBases.get(index),
                    failure(requirements.get(index), originalIndex, BuiltinFailureReasons.UNSAFE_OPERATION_PARALLELISM));
            if (!resolved.successful()) return failed(resolved.failure(), originalIndex, materialized, resolved);
            materialized.add(resolved);
            directions.put(originalIndex, requirements.get(index).io());
        }
        return new PlanningResult(craftingPlan(materialized, selected, directions, context, false), null);
    }

    private static CraftingPlan craftingPlan(List<RequirementPlan> plans, long parallelism,
                                             Map<Integer, RecipeModifier.IOType> directions, PlanningContext context, boolean entrustedDebit) {
        return new CraftingPlan(plans, parallelism, directions,
                context.inputScope() == null ? InputScope.legacy() : context.inputScope(),
                context.inputRouting() == null ? -1L : context.inputRouting().revision(), entrustedDebit);
    }

    private static ReservationAttempt reserveCandidate(List<RequirementPlan> plans,
                                                        List<Integer> requirementIndexes,
                                                        long candidate,
                                                        PlanningReservations baseReservations) {
        PlanningReservations reservations = baseReservations.copy();
        List<OutputSimulation> candidateOutputSimulations = new ArrayList<>(outputSimulations(plans));
        for (int index = 0; index < plans.size(); index++) {
            RequirementPlan.ReservationResult reservation = plans.get(index)
                    .reservationResult(candidate, reservations);
            if (reservation.outputSimulation() != null) {
                candidateOutputSimulations.add(reservation.outputSimulation());
            }
            ExecutionStatus failure = reservation.failure();
            if (failure != null) {
                return new ReservationAttempt(false, failure, requirementIndexes.get(index),
                        candidateOutputSimulations);
            }
        }
        return new ReservationAttempt(true, null, null, candidateOutputSimulations);
    }

    private record ReservationAttempt(boolean successful, ExecutionStatus failure, Integer failureIndex,
                                      List<OutputSimulation> outputSimulations) {
    }

    private static PlanningResult failed(ExecutionStatus failure, int failureRequirementIndex,
                                         List<RequirementPlan> completed, RequirementPlan failed) {
        List<RequirementPlan> plans = new ArrayList<>(completed);
        plans.add(failed);
        return new PlanningResult(null, failure, outputSimulations(plans), failureRequirementIndex);
    }

    private static List<OutputSimulation> outputSimulations(List<RequirementPlan> plans) {
        return plans.stream()
                .map(RequirementPlan::outputSimulation)
                .filter(Objects::nonNull)
                .toList();
    }

    public static List<MachineCapability> matchingCapabilities(MachineRequirement requirement,
                                                                  List<MachineCapability> capabilities) {
        return matchingCapabilities(requirement, capabilities, null, null);
    }

    public static boolean isMaterialInput(IOType direction, ResourceLocation capabilityId) {
        return direction == IOType.INPUT && InputScopeFamilies.isIsolated(capabilityId);
    }

    public static List<MachineCapability> matchingCapabilities(MachineRequirement requirement,
            List<MachineCapability> capabilities, @Nullable InputRoutingFacet routing, @Nullable InputScope scope) {
        IntPredicate allowed = scope == null || scope.kind() == InputScope.Kind.LEGACY ? ignored -> true
                : routing == null ? ignored -> false : InputRoutingIndex.capture(routing).allowed(scope);
        return matchingCapabilities(requirement, capabilities, allowed);
    }

    static List<MachineCapability> matchingCapabilities(MachineRequirement requirement,
            List<MachineCapability> capabilities, IntPredicate allowed) {
        var capabilityIds = requirement.type().capabilityIds();
        IOType direction = IOType.valueOf(requirement.io().name());
        return IntStream.range(0, capabilities.size())
                .filter(index -> {
                    var view = capabilities.get(index).view();
                    return capabilityIds.contains(view.type().id())
                            && view.directions().supports(direction)
                            && (!isMaterialInput(direction, view.type().id()) || allowed.test(index));
                })
                .mapToObj(capabilities::get)
                .filter(capability -> requirement.tags().isEmpty()
                        || requirement.tags().stream().anyMatch(capability.view()::matchesTag))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private static RequirementHandler<MachineRequirement> handler(RequirementType<?> type) {
        RequirementHandler<?> handler = RequirementHandlerRegistry.handlerFor(type);
        if (handler == null) throw new IllegalArgumentException("No requirement handler for " + type.id());
        return (RequirementHandler<MachineRequirement>) handler;
    }

    private static @Nullable ExecutionStatus failure(MachineRequirement requirement, int requirementIndex) {
        if (requirement == null) return null;
        FailureReason reason = requirement.io() == RecipeModifier.IOType.OUTPUT
                ? BuiltinFailureReasons.MISSING_OUTPUT
                : requirement instanceof EnergyRequirement
                ? BuiltinFailureReasons.MISSING_ENERGY : BuiltinFailureReasons.MISSING_INPUT;
        return failure(requirement, requirementIndex, reason);
    }

    private static @Nullable ExecutionStatus failure(MachineRequirement requirement, int requirementIndex,
                                                     FailureReason reason) {
        if (requirement == null) return null;
        FailureOccurrence occurrence = FailureOccurrence.at(reason, requirement.type().id(),
                FailurePhase.REQUIREMENT_PLAN, null, requirementIndex, Map.of());
        return ExecutionStatus.blocked(requirement.type().id(), requirement.type().id(), occurrence);
    }
}
