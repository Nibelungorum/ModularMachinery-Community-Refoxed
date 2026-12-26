package cn.howxu.mmcr.publicapi.runtime;

import cn.howxu.mmcr.internal.tile.MachineInspection;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Read-only server-thread queries. An absent or unloaded controller yields an empty Optional. */
public final class MachineRuntime {
    private MachineRuntime() {}

    /** Reads live progress without collecting IO or opening a screen. */
    public static Optional<MachineRuntimeSnapshot> query(ServerLevel level, BlockPos pos) {
        return MachineInspection.query(level, pos);
    }
}
