package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.InputScopeFamilies;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.internal.capability.FixedPlanningRoute;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner.PreparedPlan;
import org.jetbrains.annotations.Nullable;
import net.minecraft.resources.ResourceLocation;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Captures descriptor inputs, not balances or permission for a subsequent payment.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class ProgramStartCapture {
    private ProgramStartCapture() {}

    public static PreparedPlan prepare(CraftingContext context, List<MachineRequirement> starts, long parallelism,
                                       List<Integer> indexes, List<MachineRequirement> ticks) {
        var ports = context.capabilitySnapshot().capabilities();
        var capabilities = context.captureAsyncCapabilities(families(ports, starts, ticks));
        return CraftingContext.prepareAsyncPlan(starts, parallelism, capabilities, context.inputRouting(), context.inputScope())
                .withIndexes(indexes);
    }

    /** Recheck descriptor sources, including mixed native/compatibility families, without sampling balances. */
    public static boolean independentOfContents(List<MachineCapability> ports, List<MachineRequirement> starts,
                                                List<MachineRequirement> ticks) {
        var wanted = families(ports, starts, ticks);
        return !CraftingContext.hasAsyncCaptureSource(ports, wanted);
    }

    private static @Nullable Set<ResourceLocation> families(List<MachineCapability> ports,
            List<MachineRequirement> starts, List<MachineRequirement> ticks) {
        Set<ResourceLocation> families = new HashSet<>();
        if (!collect(starts, families, true) || !collect(ticks, families, false)) return null;
        // The full capture deduplicates by physical identity, not advertised family. Do not split
        // an alias group across the filter or assume an extension's snapshot has its advertised id.
        for (var port : ports) {
            if (!(port instanceof FixedPlanningRoute)) return null;
        }
        return !families.isEmpty() && splitsPhysicalStorage(ports, families) ? null : families;
    }

    private static boolean splitsPhysicalStorage(List<MachineCapability> ports, Set<ResourceLocation> families) {
        var identities = new IdentityHashMap<Object, Boolean>();
        for (var port : ports) {
            var facet = port.facet(AsyncPlanningFacet.class).orElse(null);
            if (facet == null) continue;
            boolean wanted = families.contains(port.type().id());
            Boolean previous = identities.put(facet.planningIdentity(), wanted);
            if (previous != null && previous != wanted) return true;
        }
        return false;
    }

    private static boolean collect(List<MachineRequirement> requirements, Set<ResourceLocation> families, boolean start) {
        for (var requirement : requirements) {
            var input = RecipeSearchInput.forRequirement(requirement);
            if (input == null || !input.collectDescriptorFamilies(requirement, families)) return false;
            if (!requirement.io().isInput()) continue;
            // Start routing must still detect sources not represented in a non-legacy input scope.
            if (start) for (var id : requirement.type().capabilityIds()) {
                if (InputScopeFamilies.isIsolated(id)) families.add(id);
            }
        }
        return true;
    }
}
