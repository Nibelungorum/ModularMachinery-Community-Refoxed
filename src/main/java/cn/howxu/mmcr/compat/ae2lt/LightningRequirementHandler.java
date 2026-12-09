package cn.howxu.mmcr.compat.ae2lt;

import cn.howxu.mmcr.internal.recipe.FinishOutputAmount;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityRequests;
import cn.howxu.mmcr.api.capability.plan.OutputPolicy;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.api.compat.ae2lt.LightningTier;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.internal.capability.CapabilityFactories;
import cn.howxu.mmcr.internal.recipe.OutputResourceStorage;
import cn.howxu.mmcr.util.IOType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import cn.howxu.mmcr.api.recipe.requirement.SearchDemand;
import cn.howxu.mmcr.api.recipe.requirement.SearchOverlap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plans both lightning tiers through existing transactional resource reservations.
 * @author howxu <dev@howxu.cn> */
public final class LightningRequirementHandler implements RequirementHandler<LightningRequirement> {
    @Override
    public List<SearchOverlap> captureOverlap(LightningRequirement requirement) {
        return List.of(new SearchOverlap(requirement.type().id(), Set.of(requirement.tier().requirementId()), false));
    }

    @Override
    public SearchDemand captureSearch(LightningRequirement lightning) {
        if (!LightningBridge.get().available()) return null;
        boolean output = lightning.io() == RecipeModifier.IOType.OUTPUT;
        var value = LightningResourceValues.lightning(lightning.tier());
        return new SearchDemand(SearchDemand.Kind.RESOURCE, lightning.amount(), 0D, lightning.chance(), 1F,
                true, output ? LightningFailureReasons.OUTPUT_BLOCKED : LightningFailureReasons.INPUT_MISSING,
                output ? new SearchDemand.Output(lightning.tier(), value) : null,
                output ? null : new SearchDemand.Matcher(value, ignored -> Set.of(value)), SearchDemand.Ports.STANDARD);
    }

    @Override public Object derivationToken() { return this; }

    @Override
    public RequirementPlan plan(LightningRequirement requirement, List<MachineCapability> capabilities,
                                PlanningContext context) {
        if (!LightningBridge.get().available()) {
            return RequirementHandlerSupport.blockedPlan(requirement, context, LightningFailureReasons.UNAVAILABLE);
        }
        boolean output = requirement.io() == RecipeModifier.IOType.OUTPUT;
        long requested = context.requestedParallelism();
        FinishOutputAmount expectation = output
                ? FinishOutputAmount.forRequirement(requirement.chance(), context) : null;
        if (output && expectation.amount(requirement.amount(), requested) == 0L) {
            return new RequirementPlan(context.requirementIndex(), requested, List.of(), null);
        }
        List<MachineCapability> ports = output
                ? RequirementHandlerSupport.prioritizedOutputCapabilities(capabilities) : capabilities;
        boolean partial = output && context.outputPolicy() == OutputPolicy.ALLOW_PARTIAL;
        long needed = output ? expectation.amount(requirement.amount(), requested)
                : RequirementHandlerSupport.scaled(requirement.amount(), requested);
        long available = 0L;
        for (var capability : ports) {
            if (available >= needed) break;
            var storage = storage(capability);
            if (storage == null) continue;
            if (output && storage instanceof OutputResourceStorage<LightningTier> dynamic) {
                available = RequirementHandlerSupport.saturatingAdd(available, dynamic.outputCapacity(requirement.tier()));
                continue;
            }
            for (int slot = 0; available < needed && slot < storage.size(); slot++) {
                var current = storage.resource(slot);
                if (output ? current != null && current != requirement.tier() : current != requirement.tier()) continue;
                long amount = output ? storage.isValid(slot, requirement.tier())
                        ? Math.max(0L, storage.capacity(slot, requirement.tier()) - storage.amount(slot)) : 0L
                        : storage.amount(slot);
                available = RequirementHandlerSupport.saturatingAdd(available, amount);
            }
        }
        long maximum = output ? expectation.maximum(requirement.amount(), requested, available, partial)
                : Math.min(requested, available / requirement.amount());
        if (maximum == 0L) return output
                ? RequirementHandlerSupport.blockedOutputPlan(requirement, context, LightningFailureReasons.OUTPUT_BLOCKED,
                        expectation.amount(requirement.amount(), requested))
                : RequirementHandlerSupport.blockedPlan(requirement, context, LightningFailureReasons.INPUT_MISSING);
        return RequirementHandlerSupport.deferredPlan(context, maximum,
                (parallelism, reservations) -> operations(requirement, ports, context, parallelism, expectation,
                        reservations, partial, true),
                RequirementHandlerSupport.reservationFactory((parallelism, reservations) ->
                        operations(requirement, ports, context, parallelism, expectation, reservations, partial, false)));
    }

    private RequirementPlan.OperationPlan operations(LightningRequirement requirement, List<MachineCapability> ports,
            PlanningContext context, long parallelism, FinishOutputAmount expectation,
            PlanningReservations reservations, boolean partial, boolean materialize) {
        boolean output = requirement.io() == RecipeModifier.IOType.OUTPUT;
        long requested = output ? expectation.amount(requirement.amount(), parallelism)
                : RequirementHandlerSupport.scaled(requirement.amount(), parallelism);
        if (requested == 0L) return new RequirementPlan.OperationPlan(List.of(), null);
        long remaining = requested;
        Map<MachineCapability, List<CapabilityRequests.ResourceAction<LightningTier>>> actions = new LinkedHashMap<>();
        List<CapabilityOperation> dynamicOperations = new ArrayList<>();
        for (var capability : ports) {
            var storage = storage(capability);
            if (storage == null) continue;
            if (output && storage instanceof OutputResourceStorage<LightningTier> dynamic) {
                var planned = dynamic.planOutput(requirement.tier(), remaining, reservations, materialize);
                remaining -= planned.accepted();
                if (materialize && planned.operation() != null) dynamicOperations.add(planned.operation());
            } else {
                List<CapabilityRequests.ResourceAction<LightningTier>> portActions = new ArrayList<>();
                for (int slot = 0; slot < storage.size() && remaining > 0L; slot++) {
                    Object current = reservations.resource(storage, slot);
                    long amount = reservations.amount(storage, slot);
                    if (output ? current != null && current != requirement.tier() : current != requirement.tier()) continue;
                    if (output && !storage.isValid(slot, requirement.tier())) continue;
                    long moved = Math.min(remaining, output
                            ? Math.max(0L, storage.capacity(slot, requirement.tier()) - amount) : amount);
                    boolean reserved = moved > 0L && (output
                            ? reservations.reserveInsert(storage, slot, requirement.tier(), moved)
                            : reservations.reserveExtract(storage, slot, requirement.tier(), moved));
                    if (!reserved) continue;
                    portActions.add(new CapabilityRequests.ResourceAction<>(slot, requirement.tier(), moved, output));
                    remaining -= moved;
                }
                if (!portActions.isEmpty()) actions.put(capability, portActions);
            }
            if (remaining == 0L) break;
        }
        var simulation = output ? RequirementHandlerSupport.outputSimulation(requested, requested - remaining) : null;
        if (remaining > 0L && (!partial || remaining == requested)) {
            return new RequirementPlan.OperationPlan(List.of(), RequirementHandlerSupport.blocked(requirement, context,
                    output ? LightningFailureReasons.OUTPUT_BLOCKED : LightningFailureReasons.INPUT_MISSING,
                    Map.of("required", Long.toString(requested), "available", Long.toString(requested - remaining),
                            "shortfall", Long.toString(remaining))), simulation);
        }
        return RequirementHandlerSupport.resourceOperations(actions, dynamicOperations,
                IOType.valueOf(requirement.io().name()), parallelism, materialize, simulation);
    }

    private static ResourceStorage<LightningTier> storage(MachineCapability capability) {
        return CapabilityFactories.resourceStorage(capability, LightningTier.class);
    }

    @Override
    public LightningRequirement applyModifiers(LightningRequirement requirement, List<RecipeModifier> modifiers) {
        double adjusted = RecipeModifier.applyModifiers(modifiers, "", requirement.io(), (double) requirement.amount(), false);
        long amount = Double.isNaN(adjusted) || adjusted <= 1D ? 1L
                : adjusted >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (long) Math.floor(adjusted);
        float chance = requirement.io() == RecipeModifier.IOType.OUTPUT
                ? MachineOutput.clampChance(RecipeModifier.applyModifiers(modifiers, "", requirement.io(),
                        requirement.chance(), true)) : 1F;
        return new LightningRequirement(requirement.tier(), requirement.io(), amount, chance, requirement.tags());
    }

    @Override
    public LightningRequirement applyLevelModifiers(LightningRequirement requirement, double energyMultiplier,
                                                     double outputMultiplier) {
        if (requirement.io() != RecipeModifier.IOType.OUTPUT) return requirement;
        if (outputMultiplier <= 0D) return new LightningRequirement(requirement.tier(), requirement.io(),
                requirement.amount(), 0F, requirement.tags());
        long amount = Math.max(1L, Math.min(Integer.MAX_VALUE, (long) Math.floor(requirement.amount() * outputMultiplier)));
        return new LightningRequirement(requirement.tier(), requirement.io(), amount, requirement.chance(), requirement.tags());
    }

    @Override
    public boolean overlaps(LightningRequirement requirement, MachineRequirement other) {
        return requirement.io() == RecipeModifier.IOType.INPUT && other instanceof LightningRequirement lightning
                && lightning.io() == RecipeModifier.IOType.INPUT && requirement.tier() == lightning.tier();
    }

    @Override
    public List<ResourceWakeup> resourceWakeups(LightningRequirement requirement) {
        boolean output = requirement.io() == RecipeModifier.IOType.OUTPUT;
        return List.of(new ResourceWakeup(output
                ? Set.of(BuiltinFailureReasons.MISSING_OUTPUT.id(), BuiltinFailureReasons.FINISH.id(),
                        LightningFailureReasons.OUTPUT_BLOCKED.id())
                : Set.of(BuiltinFailureReasons.MISSING_INPUT.id(), BuiltinFailureReasons.PER_TICK.id(),
                        LightningFailureReasons.INPUT_MISSING.id()),
                output ? WakeupReason.OUTPUT_CAPACITY : WakeupReason.INPUT_AVAILABLE,
                resource -> resource == requirement.tier()));
    }

    @Override public boolean hasFinishReceiver(LightningRequirement rule, List<MachineCapability> ports, PlanningContext context) {
        return ports.stream().anyMatch(port -> RequirementHandlerSupport.hasResourceReceiver(storage(port), rule.tier(), context));
    }
}
