package cn.howxu.mmcr.internal.tile;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Direct-signal neighbors indexed by the position actually written, including writes without neighbor updates.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class DirectSignalWatch {
    private static final Direction[] FACES = Direction.values();
    private static final Map<ServerLevel, Map<BlockPos, Set<MachineControllerBlockEntity>>> LEVELS = new WeakHashMap<>();

    private DirectSignalWatch() { }

    static void bind(ServerLevel level, MachineControllerBlockEntity controller) {
        var positions = LEVELS.computeIfAbsent(level, ignored -> new HashMap<>());
        for (Direction face : FACES) positions.computeIfAbsent(controller.getBlockPos().relative(face),
                ignored -> new LinkedHashSet<>()).add(controller);
    }

    static void unbind(ServerLevel level, MachineControllerBlockEntity controller) {
        var positions = LEVELS.get(level);
        if (positions == null) return;
        for (Direction face : FACES) {
            var pos = controller.getBlockPos().relative(face);
            var owners = positions.get(pos);
            if (owners != null && owners.remove(controller) && owners.isEmpty()) positions.remove(pos);
        }
        if (positions.isEmpty()) LEVELS.remove(level);
    }

    public static void discard(ServerLevel level) { LEVELS.remove(level); }

    public static void stateChanged(ServerLevel level, BlockPos pos) {
        var positions = LEVELS.get(level);
        if (positions == null) return;
        var owners = positions.get(pos);
        if (owners != null) for (var owner : List.copyOf(owners)) owner.refreshDirectSignal();
    }

    static boolean powered(ServerLevel level, BlockPos pos) {
        for (Direction face : FACES) {
            var source = pos.relative(face);
            if (level.hasChunkAt(source) && level.getDirectSignal(source, face) > 0) return true;
        }
        return false;
    }
}
