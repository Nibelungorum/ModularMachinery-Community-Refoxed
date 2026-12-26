package cn.howxu.mmcr.publicapi.runtime;

import java.util.List;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

/** Controller state at query time, independent of screen observers and stored resources. */
public record MachineRuntimeSnapshot(@Nullable Identifier machineId, boolean formed, boolean active,
                                     boolean redstonePaused, int matchedStage, @Nullable RuntimeFailure failure,
                                     List<MachineLaneSnapshot> lanes) {
    public MachineRuntimeSnapshot {
        lanes = List.copyOf(lanes);
    }
}
