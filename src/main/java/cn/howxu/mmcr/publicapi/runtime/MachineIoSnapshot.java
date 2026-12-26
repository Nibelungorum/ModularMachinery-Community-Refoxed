package cn.howxu.mmcr.publicapi.runtime;

import cn.howxu.mmcr.publicapi.recipe.IoDirection;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** Physical storage grouped by direction, type and resource ID. Heat remains per port. */
public record MachineIoSnapshot(List<Total> totals, List<MachinePortSnapshot> heatPorts, boolean complete) {
    public MachineIoSnapshot {
        totals = List.copyOf(totals);
        heatPorts = List.copyOf(heatPorts);
    }

    /** Empty slots contribute to a separate null-ID bucket, not to every compatible resource. */
    public record Total(IoDirection direction, ResourceLocation type, @Nullable ResourceLocation resourceId, String unit,
                        long amount, @Nullable Long capacity) {}
}
