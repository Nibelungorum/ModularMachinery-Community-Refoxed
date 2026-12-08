package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.ValueFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityRequests;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.storage.FloatValueStorage;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;

import java.util.List;

/**
 * Plans built-in smart-interface requirements.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class SmartInterfaceRequirementHandler implements RequirementHandler<SmartInterfaceRequirement> {
    @Override
    public boolean hasFinishReceiver(SmartInterfaceRequirement requirement, List<MachineCapability> ports, PlanningContext context) {
        for (var capability : ports) {
            var facet = capability.facet(ValueFacet.class).orElse(null);
            if (facet != null && facet.storage() instanceof FloatValueStorage storage
                    && storage.value(requirement.interfaceType()).isPresent()) return true;
        }
        return false;
    }

    @Override
    public RequirementPlan plan(SmartInterfaceRequirement requirement, List<MachineCapability> capabilities,
                                PlanningContext context) {
        IOType direction = IOType.valueOf(requirement.io().name());
        for (MachineCapability capability : capabilities) {
            ValueFacet<?> facet = capability.facet(ValueFacet.class).orElse(null);
            if (facet == null || !(facet.storage() instanceof FloatValueStorage storage)) continue;
            if (requirement.io() == RecipeModifier.IOType.INPUT) {
                if (storage.value(requirement.interfaceType())
                        .filter(value -> value >= requirement.minValue() && value <= requirement.maxValue()).isPresent()) {
                    return new RequirementPlan(context.requirementIndex(), context.requestedParallelism(), List.of(), null);
                }
                continue;
            }
            if (storage.value(requirement.interfaceType()).isPresent()) {
                return RequirementHandlerSupport.deferredPlan(context, context.requestedParallelism(),
                        (parallelism, reservations) -> new RequirementPlan.OperationPlan(List.of(
                                capability.prepare(new CapabilityRequests.SmartValueRequest(
                                        capability.view().type(), direction, parallelism,
                                        requirement.interfaceType(), requirement.minValue()))), null));
            }
        }
        return RequirementHandlerSupport.blockedPlan(requirement, context,
                requirement.io() == RecipeModifier.IOType.INPUT
                        ? BuiltinFailureReasons.MISSING_INPUT : BuiltinFailureReasons.MISSING_OUTPUT);
    }
}
