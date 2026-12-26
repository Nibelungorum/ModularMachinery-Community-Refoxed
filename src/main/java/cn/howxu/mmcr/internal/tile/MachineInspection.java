package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.internal.api.facade.runtime.IoAdapters;
import cn.howxu.mmcr.internal.runtime.CraftingStateSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineIoSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineLaneSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachinePortSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineRuntimeSnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.Nullable;

/** Server-side bridge for detached public inspection values. */
public final class MachineInspection {
    private MachineInspection() {}

    private static Optional<MachineControllerBlockEntity> controller(ServerLevel level, BlockPos pos) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Machine inspection requires the server thread");
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || !(chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK)
                instanceof MachineControllerBlockEntity controller) || controller.isRemoved()) return Optional.empty();
        return Optional.of(controller);
    }

    public static Optional<MachineRuntimeSnapshot> query(ServerLevel level, BlockPos pos) {
        return controller(level, pos).map(MachineControllerBlockEntity::inspectRuntime);
    }

    public static Optional<List<MachinePortSnapshot>> queryPorts(ServerLevel level, BlockPos pos) {
        return controller(level, pos).map(value -> PortInspection.read(level, value));
    }

    public static Optional<MachineIoSnapshot> queryIo(ServerLevel level, BlockPos pos) {
        return queryPorts(level, pos).map(PortInspection::summarize);
    }

    static MachineRuntimeSnapshot snapshot(MachineControllerBlockEntity controller, MachineControllerRuntime runtime,
                                           @Nullable ExecutionStatus failure) {
        var structure = controller.currentStructureSnapshot();
        var machine = structure.machine() != null ? structure.machine() : structure.configuredMachine();
        var lanes = new ArrayList<MachineLaneSnapshot>();
        if (structure.formed() && structure.structureAreaLoaded() && machine != null && machine.behavior() instanceof RecipeBehavior) {
            if (controller.hasFactoryController()) {
                runtime.factoryRuntime().inspectLanes((id, state) -> lanes.add(lane(id, state)));
            } else {
                lanes.add(lane("base", runtime.craftingRuntime().snapshot()));
            }
        }
        return new MachineRuntimeSnapshot(machine == null ? null : machine.registryName(), structure.formed(),
                controller.isRuntimeActive(), controller.isRedstonePaused(), structure.matchedStage(),
                IoAdapters.wrap(failure), lanes);
    }

    private static MachineLaneSnapshot lane(String id, CraftingStateSnapshot state) {
        return new MachineLaneSnapshot(id, state.recipeId(), state.tick(), state.totalTick(), state.parallelism(),
                IoAdapters.wrap(state.failure()));
    }
}
