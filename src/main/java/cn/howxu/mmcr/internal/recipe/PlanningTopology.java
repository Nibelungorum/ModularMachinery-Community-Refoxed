package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.capability.plan.InputRoutingIndex;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.internal.capability.FixedPlanningRoute;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.IntConsumer;

/** Ordered occurrences, not balances: aliases retain their own isolation checks and tags.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
final class PlanningTopology {
    final List<MachineCapability> capabilities;
    private final Map<IOType, Map<ResourceLocation, BitSet>> fixed;
    private final BitSet dynamic;
    private Map<Set<ResourceLocation>, List<MachineCapability>> outputRoutes;
    private InputRoutingFacet routing;
    private InputRoutingIndex index;

    PlanningTopology(List<MachineCapability> capabilities, boolean indexed) {
        this.capabilities = indexed ? List.copyOf(capabilities) : capabilities;
        fixed = indexed ? new EnumMap<>(IOType.class) : null;
        dynamic = indexed ? new BitSet() : null;
        if (!indexed) return;
        for (int i = 0; i < capabilities.size(); i++) {
            var capability = capabilities.get(i);
            if (capability instanceof FixedPlanningRoute) {
                var view = capability.view();
                for (IOType direction : view.directions().values()) {
                    fixed.computeIfAbsent(direction, ignored -> new HashMap<>())
                            .computeIfAbsent(view.type().id(), ignored -> new BitSet()).set(i);
                }
            } else dynamic.set(i);
        }
        for (var byId : fixed.values()) for (var mask : byId.values()) mask.or(dynamic);
    }

    InputRoutingIndex routing(InputRoutingFacet current) {
        if (routing != current) {
            index = current == null ? null : InputRoutingIndex.capture(current);
            routing = current;
        }
        return index;
    }

    List<MachineCapability> matching(MachineRequirement requirement, IntPredicate allowed) {
        if (fixed == null) return RequirementPlanner.matchingCapabilities(requirement, capabilities, allowed);
        if (fixedRoutes() && requirement.tags().isEmpty() && !requirement.io().isInput()) {
            if (outputRoutes == null) outputRoutes = new HashMap<>();
            return outputRoutes.computeIfAbsent(requirement.type().capabilityIds(), ignored -> collect(requirement, allowed));
        }
        return collect(requirement, allowed);
    }

    private List<MachineCapability> collect(MachineRequirement requirement, IntPredicate allowed) {
        var result = new ArrayList<MachineCapability>();
        visitMatching(requirement, allowed, i -> result.add(capabilities.get(i)));
        return List.copyOf(result);
    }

    boolean fixedRoutes() { return dynamic != null && dynamic.isEmpty(); }

    void visitMatching(MachineRequirement requirement, IntPredicate allowed, IntConsumer matched) {
        var ids = requirement.type().capabilityIds();
        IOType direction = IOType.valueOf(requirement.io().name());
        var candidates = candidates(ids, direction);
        for (int i = candidates.nextSetBit(0); i >= 0; i = candidates.nextSetBit(i + 1)) {
            var capability = capabilities.get(i);
            var view = capability.view();
            var id = view.type().id();
            if (dynamic.get(i) && (!ids.contains(id) || !view.directions().supports(direction))) continue;
            if (RequirementPlanner.isMaterialInput(direction, id) && !allowed.test(i)) continue;
            if (requirement.tags().isEmpty() || requirement.tags().stream().anyMatch(capability.view()::matchesTag))
                matched.accept(i);
        }
    }

    private BitSet candidates(Set<ResourceLocation> ids, IOType direction) {
        var byId = fixed.get(direction);
        if (byId == null || ids.isEmpty()) return dynamic;
        if (ids.size() == 1) return byId.getOrDefault(ids.iterator().next(), dynamic);
        var candidates = (BitSet) dynamic.clone();
        for (var id : ids) {
            var group = byId.get(id);
            if (group != null) candidates.or(group);
        }
        return candidates;
    }
}
