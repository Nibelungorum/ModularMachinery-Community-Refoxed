package cn.howxu.mmcr.internal.diagnostic;

import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.internal.recipe.CompiledRecipeProgram.Stage;
import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashMap;
import java.util.Map;

/** Counts physical reads separately from requests emitted by the compiled stages.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
final class ProgramSnapshotStats {
    private final Map<ResourceLocation, Family> families = new LinkedHashMap<>();

    void captured(AsyncCapabilitySnapshot snapshot, long nanos) {
        ResourceLocation id = switch (snapshot) {
            case AsyncCapabilitySnapshot.Resource r -> r.capabilityId();
            case AsyncCapabilitySnapshot.Scalar s -> s.capabilityId();
            case AsyncCapabilitySnapshot.Heat h -> h.capabilityId();
        };
        var family = families.computeIfAbsent(id, ignored -> new Family());
        family.reads++;
        family.nanos += nanos;
        if (snapshot instanceof AsyncCapabilitySnapshot.Resource resource) family.slots += resource.slots().size();
    }

    void described(Stage stage) {
        for (var requirement : stage.requirements()) for (var request : requirement.requests())
            families.computeIfAbsent(request.capabilityId(), ignored -> new Family()).requests++;
    }

    @Override public String toString() { return families.toString(); }

    /** Tuple in the order printed in the log header. @author HowXu {@literal <dev@howxu.cn>} */
    private static final class Family {
        private long reads, slots, nanos, requests;
        @Override public String toString() { return reads + "/" + slots + "/" + nanos / 1000 + "/" + requests; }
    }
}
