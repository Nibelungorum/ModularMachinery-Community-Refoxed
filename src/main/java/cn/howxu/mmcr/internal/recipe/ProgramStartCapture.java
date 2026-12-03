package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.InputScopeFamilies;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.compat.mekanism.MekanismRecipeTypes;
import cn.howxu.mmcr.internal.capability.FixedPlanningRoute;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.internal.diagnostic.MachinePerfCapture;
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
        var capture = MachinePerfCapture.forProgramContext(context);
        long start = capture == null ? 0L : System.nanoTime();
        var ports = context.capabilitySnapshot().capabilities();
        var capabilities = context.captureAsyncCapabilities(families(ports, starts, ticks));
        if (capture != null) capture.snapshotPass(start, ports.size(), capabilities.size());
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
        if (families.contains(MekanismRecipeTypes.CHEMICAL) && chemicalFallback(ports)) {
            families.remove(MekanismRecipeTypes.CHEMICAL);
        }
        return !families.isEmpty() && splitsPhysicalStorage(ports, families) ? null : families;
    }

    public static boolean chemicalFallback(List<MachineCapability> ports) {
        return ports.stream().anyMatch(port -> port.type().id().equals(MekanismRecipeTypes.CHEMICAL)
                && port.directions().supports(IOType.INPUT) && port.facet(AsyncPlanningFacet.class).isEmpty());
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
            if (!(requirement instanceof ItemRequirement || requirement instanceof FluidRequirement
                    || requirement instanceof ResourceSearch || requirement instanceof EnergyRequirement)) return false;
            if (!requirement.io().isInput()) continue;
            // Native resource inputs discover actual component-bearing keys. Scalar descriptors and outputs do not.
            if (!(requirement instanceof EnergyRequirement)) families.add(requirement.type().id());
            // Start routing must still detect sources not represented in a non-legacy input scope.
            if (start) for (var id : requirement.type().capabilityIds()) {
                if (InputScopeFamilies.isIsolated(id)) families.add(id);
            }
        }
        return true;
    }
}
