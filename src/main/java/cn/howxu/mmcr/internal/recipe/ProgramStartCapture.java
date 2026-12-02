package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.requirement.TickCapture;
import cn.howxu.mmcr.internal.capability.FixedPlanningRoute;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Lazily reads the keys requested by stage handlers during one program installation, never payment balances.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class ProgramStartCapture implements TickCapture {
    private final CraftingContext context;
    private final Map<Identifier, TickCapture> captures = new HashMap<>();
    private Boolean filterByFamily;

    public ProgramStartCapture(CraftingContext context) { this.context = context; }

    @Override
    public List<AsyncResourceValue> resources(Identifier family, IOType direction) {
        if (filterByFamily == null) filterByFamily = hasIndependentFamilies();
        return captures.computeIfAbsent(filterByFamily ? family : null, id -> CraftingContext.capturedResources(
                context.captureAsyncCapabilities(id == null ? null : Set.of(id)))).resources(family, direction);
    }

    private boolean hasIndependentFamilies() {
        var identities = new IdentityHashMap<Object, Identifier>();
        for (var port : context.capabilitySnapshot().capabilities()) {
            if (!(port instanceof FixedPlanningRoute)) return false;
            var facet = port.facet(AsyncPlanningFacet.class).orElse(null);
            if (facet == null) continue;
            var id = port.type().id();
            var previous = identities.put(facet.planningIdentity(), id);
            if (previous != null && !previous.equals(id)) return false;
        }
        return true;
    }
}
