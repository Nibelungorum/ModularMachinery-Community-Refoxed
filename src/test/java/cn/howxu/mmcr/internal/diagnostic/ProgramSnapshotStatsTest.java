package cn.howxu.mmcr.internal.diagnostic;

import cn.howxu.mmcr.api.capability.async.AsyncCapabilityRequest;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner.Requirement;
import cn.howxu.mmcr.internal.recipe.CompiledRecipeProgram.Stage;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** @author HowXu {@literal <dev@howxu.cn>} */
class ProgramSnapshotStatsTest {
    @Test
    void report_keeps_physical_only_and_request_only_families_across_stages_and_batches() {
        var stats = new ProgramSnapshotStats();
        var unused = ResourceLocation.parse("test:unrequested");
        var shared = ResourceLocation.parse("test:shared");
        var fallback = ResourceLocation.parse("test:no_snapshot");
        var slot = new AsyncCapabilitySnapshot.ResourceSlot(Optional.empty(), 0, 4);
        var stage = new Stage(List.of(new Requirement(0, 1, List.of(
                new AsyncCapabilityRequest.Scalar(shared, 1, 1, false),
                new AsyncCapabilityRequest.Scalar(fallback, 1, 1, false)))), List.of(), List.of());
        for (int batch = 0; batch < 2; batch++) {
            stats.captured(new AsyncCapabilitySnapshot.Resource(unused, List.of(slot, slot)), 1500);
            stats.captured(new AsyncCapabilitySnapshot.Scalar(shared, 1, 2, 1), 2700);
            stats.described(stage);
            stats.described(stage);
        }
        assertThat(stats.toString()).contains("test:unrequested=2/4/3/0", "test:shared=2/0/5/4", "test:no_snapshot=0/0/0/4");
    }
}
