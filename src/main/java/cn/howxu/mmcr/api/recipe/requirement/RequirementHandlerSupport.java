package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.internal.recipe.OutputResourceStorage;
import java.util.Objects;
import java.util.function.DoubleSupplier;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.ResourceFacet;
import cn.howxu.mmcr.api.capability.facet.ValueFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityRequests;
import cn.howxu.mmcr.api.capability.plan.OutputFit;
import cn.howxu.mmcr.api.capability.plan.OutputSimulation;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.util.SaturatingLong;
import cn.howxu.mmcr.util.IOType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared mechanics for the built-in requirement handlers.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class RequirementHandlerSupport {
    private RequirementHandlerSupport() {
    }

    public static ExecutionStatus blocked(MachineRequirement requirement, PlanningContext context,
                                          FailureReason reason) {
        return blocked(requirement, context, reason, Map.of());
    }

    public static ExecutionStatus blocked(MachineRequirement requirement, PlanningContext context,
                                          FailureReason reason, Map<String, String> details) {
        FailureOccurrence occurrence = FailureOccurrence.at(reason, requirement.type().id(),
                FailurePhase.REQUIREMENT_PLAN, null, context.requirementIndex(), details);
        return ExecutionStatus.blocked(requirement.type().id(), requirement.type().id(), occurrence);
    }

    public static ExecutionStatus blocked(MachineRequirement requirement, FailureReason reason) {
        return blocked(requirement, reason, Map.of());
    }

    public static ExecutionStatus blocked(MachineRequirement requirement, FailureReason reason,
                                         Map<String, String> details) {
        FailureOccurrence occurrence = FailureOccurrence.at(reason, requirement.type().id(),
                FailurePhase.REQUIREMENT_PLAN, null, null, details);
        return ExecutionStatus.blocked(requirement.type().id(), requirement.type().id(), occurrence);
    }

    public static RequirementPlan blockedPlan(MachineRequirement requirement, PlanningContext context,
                                              FailureReason reason) {
        return blockedPlan(requirement, context, reason, Map.of());
    }

    public static RequirementPlan blockedPlan(MachineRequirement requirement, PlanningContext context,
                                              FailureReason reason, Map<String, String> details) {
        return new RequirementPlan(context.requirementIndex(), 0L, List.of(),
                blocked(requirement, context, reason, details));
    }

    public static RequirementPlan blockedOutputPlan(MachineRequirement requirement, PlanningContext context,
                                                    FailureReason reason, long requested) {
        return blockedOutputPlan(requirement, context, reason, requested, Map.of());
    }

    public static RequirementPlan blockedOutputPlan(MachineRequirement requirement, PlanningContext context,
                                                    FailureReason reason, long requested,
                                                    Map<String, String> details) {
        return RequirementPlan.withOutputSimulation(context.requirementIndex(), 0, List.of(),
                blocked(requirement, context, reason, details), new OutputSimulation(requested, 0L, OutputFit.NONE));
    }

    public static RequirementPlan deferredPlan(PlanningContext context, long maxParallelism,
                                               RequirementPlan.OperationFactory factory) {
        return new RequirementPlan(context.requirementIndex(), maxParallelism, List.of(), null, factory);
    }

    public static RequirementPlan deferredPlan(PlanningContext context, long maxParallelism,
                                               RequirementPlan.OperationFactory factory,
                                               RequirementPlan.ReservationFactory reservationFactory) {
        return new RequirementPlan(context.requirementIndex(), maxParallelism, List.of(), null,
                factory, reservationFactory);
    }

    static ResourceStorage<?> resourceStorage(MachineCapability capability, Class<?> resourceType) {
        if (capability == null) return null;
        ResourceFacet<?> facet = capability.facet(ResourceFacet.class).orElse(null);
        if (facet != null) return facet.resourceType().equals(resourceType) ? facet.storage() : null;
        ValueFacet<?> valueFacet = capability.facet(ValueFacet.class).orElse(null);
        return valueFacet != null && valueFacet.storage() instanceof ResourceStorage<?> storage
                && storage.resourceType().equals(resourceType) ? storage : null;
    }

    public static long scaled(long amount, long parallelism) {
        return SaturatingLong.multiply(amount, parallelism);
    }

    public static List<MachineCapability> prioritizedOutputCapabilities(List<MachineCapability> capabilities) {
        return capabilities.stream()
                .sorted(Comparator.comparingInt(MachineCapability::outputPriority).reversed())
                .toList();
    }

    public static OutputSimulation outputSimulation(long requested, long accepted) {
        if (requested <= 0L) return null;
        OutputFit fit = accepted == 0L ? OutputFit.NONE
                : accepted == requested ? OutputFit.FULL : OutputFit.PARTIAL;
        return new OutputSimulation(requested, accepted, fit);
    }

    public static RequirementPlan.ReservationFactory reservationFactory(RequirementPlan.OperationFactory operationFactory) {
        return new RequirementPlan.ReservationFactory() {
            @Override
            public ExecutionStatus reserve(long parallelism, PlanningReservations reservations) {
                return operationFactory.create(parallelism, reservations).failure();
            }

            @Override
            public RequirementPlan.ReservationResult reserveResult(long parallelism,
                                                                    PlanningReservations reservations) {
                RequirementPlan.OperationPlan operationPlan = operationFactory.create(parallelism, reservations);
                return new RequirementPlan.ReservationResult(operationPlan.failure(),
                        operationPlan.outputSimulation());
            }
        };
    }

    public static <R> RequirementPlan.OperationPlan resourceOperations(
            Map<MachineCapability, List<CapabilityRequests.ResourceAction<R>>> actionMap,
            IOType direction, long parallelism, boolean materialize, OutputSimulation outputSimulation) {
        return resourceOperations(actionMap, List.of(), direction, parallelism, materialize, outputSimulation);
    }

    public static <R> RequirementPlan.OperationPlan resourceOperations(
            Map<MachineCapability, List<CapabilityRequests.ResourceAction<R>>> actionMap,
            List<CapabilityOperation> dynamicOperations, IOType direction,
            long parallelism, boolean materialize, OutputSimulation outputSimulation) {
        List<CapabilityOperation> operations = new ArrayList<>(dynamicOperations);
        if (materialize) {
            for (Map.Entry<MachineCapability, List<CapabilityRequests.ResourceAction<R>>> entry : actionMap.entrySet()) {
                operations.add(entry.getKey().prepare(new CapabilityRequests.ResourceRequest<>(
                        entry.getKey().view().type(), direction,
                        parallelism, entry.getValue())));
            }
        }
        return new RequirementPlan.OperationPlan(List.copyOf(operations), null, outputSimulation);
    }

    public static long saturatingAdd(long first, long second) {
        return SaturatingLong.add(first, second);
    }

    /**
     * @deprecated A boolean can represent only one output unit; use {@link #outputExpectation(float, PlanningContext)}
     * for a parallel batch.
     */
    @Deprecated
    public static boolean shouldProduce(float chance) {
        return OutputExpectation.sample(chance, Math::random).amount(1L, 1L) > 0L;
    }

    /** @deprecated Use the sampled expectation to size the entire output batch. */
    @Deprecated
    public static boolean shouldProduce(float chance, PlanningContext context) {
        return outputExpectation(chance, context).amount(1L, 1L) > 0L;
    }

    public static OutputExpectation outputExpectation(float chance, PlanningContext context) {
        if (context.sampling() == Sampling.NOMINAL_INPUTS) return OutputExpectation.sample(chance, () -> 0D);
        return context.sampling() == null ? OutputExpectation.sample(chance, Math::random)
                : context.sampling().outputs.computeIfAbsent(context.requirementIndex(),
                        ignored -> OutputExpectation.sample(chance, context.sampling().random));
    }

    public static ConsumeProfile consumeProfile(float chance, long parallelism, PlanningContext context) {
        if (context.sampling() == Sampling.NOMINAL_INPUTS) return new ConsumeProfile(null, chance > 0 ? 1F : 0F);
        return context.sampling() == null ? consumeProfile(chance, parallelism)
                : context.sampling().inputs.computeIfAbsent(context.requirementIndex(),
                        ignored -> consumeProfile(chance, parallelism, context.sampling().random));
    }

    /**
     * Lazy probability decisions shared only by alternative scopes of one planning call.
     * @author howxu <dev@howxu.cn>
     */
    public static class Sampling {
        private static final Sampling NOMINAL_INPUTS = new Sampling(() -> 0D);
        public static Sampling nominalInputs() { return NOMINAL_INPUTS; }
        private final DoubleSupplier random;
        public Sampling() { this(Math::random); }
        public Sampling(DoubleSupplier random) { this.random = Objects.requireNonNull(random); }

        private final Map<Integer, ConsumeProfile> inputs = new LinkedHashMap<>();
        private final Map<Integer, OutputExpectation> outputs = new LinkedHashMap<>();
    }

    public static ConsumeProfile consumeProfile(float chance, long parallelism) {
        return consumeProfile(chance, parallelism, Math::random);
    }

    public record ConsumeProfile(boolean[] decisions, float chance) {
        public ConsumeProfile {
            decisions = decisions == null ? null : decisions.clone();
        }
        public boolean[] decisions() {
            return decisions == null ? null : decisions.clone();
        }
        public long consumedBatches(long parallelism) {
            if (decisions == null) return chance >= 1F ? parallelism : Math.round(parallelism * (double) chance);
            long consumed = 0L;
            int limit = (int) Math.min(parallelism, decisions.length);
            for (int index = 0; index < limit; index++) {
                if (decisions[index]) consumed++;
            }
            return consumed;
        }
    }


    private static ConsumeProfile consumeProfile(float chance, long parallelism, DoubleSupplier random) {
        if (parallelism <= 1_024L) {
            boolean[] decisions = new boolean[(int) parallelism];
            for (int index = 0; index < decisions.length; index++) {
                decisions[index] = chance >= 1F || random.getAsDouble() < chance;
            }
            return new ConsumeProfile(decisions, chance);
        }
        return new ConsumeProfile(null, chance);
    }

    public static boolean hasResourceReceiver(ResourceStorage<?> store, Object resource, PlanningContext context) {
        if (store == null || !store.acceptsOutputs() || !store.resourceType().isInstance(resource)) return false;
        if (store instanceof OutputResourceStorage<?>) return true; // A dynamic network destination, even if currently full.
        for (int slot = 0; slot < store.size(); slot++) {
            if (!store.isValidResource(slot, resource)) continue;
            var current = context.reservations().resource(store, slot);
            if (context.reservations().amount(store, slot) == 0 ? store.capacityResource(slot, resource) > 0 : resource.equals(current)) return true;
        }
        return false;
    }
}
