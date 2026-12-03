package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import org.jetbrains.annotations.Nullable;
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
    private boolean readSnapshots;

    public ProgramStartCapture(CraftingContext context) { this.context = context; }

    @Override
    public List<AsyncResourceValue> resources(Identifier family, IOType direction) {
        if (filterByFamily == null) filterByFamily = hasIndependentFamilies(context.capabilitySnapshot().capabilities());
        return captures.computeIfAbsent(filterByFamily ? family : null, id -> {
            var captured = context.captureAsyncCapabilities(id == null ? null : Set.of(id));
            if (!captured.isEmpty()) readSnapshots = true;
            return CraftingContext.capturedResources(captured);
        }).resources(family, direction);
    }

    /** Null if this capture used physical descriptors or had to inspect unfiltered ports. */
    public @Nullable Set<Identifier> unreadFamilies() {
        return readSnapshots || captures.containsKey(null) ? null : Set.copyOf(captures.keySet());
    }

    public static boolean stillUnread(List<MachineCapability> ports, Set<Identifier> families) {
        return families.isEmpty() || hasIndependentFamilies(ports) && ports.stream().noneMatch(port ->
                families.contains(port.type().id()) && port.facet(AsyncPlanningFacet.class).isPresent());
    }

    private static boolean hasIndependentFamilies(List<MachineCapability> ports) {
        var identities = new IdentityHashMap<Object, Identifier>();
        for (var port : ports) {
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
