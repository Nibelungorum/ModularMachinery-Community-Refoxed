package cn.howxu.mmcr.publicapi.runtime;

import cn.howxu.mmcr.internal.tile.MachineInspection;
import java.util.List;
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

    /** Collects detached IO totals, not simulated insertion limits. */
    public static Optional<MachineIoSnapshot> queryIo(ServerLevel level, BlockPos pos) {
        return MachineInspection.queryIo(level, pos);
    }

    /** Reads bound ports in binding order, retaining empty slots and unreadable endpoints. */
    public static Optional<List<MachinePortSnapshot>> queryPorts(ServerLevel level, BlockPos pos) {
        return MachineInspection.queryPorts(level, pos);
    }
}
