package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.MMCR;
import net.minecraft.CrashReport;
import net.minecraft.ReportType;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.config.NeoForgeServerConfig;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;

/**
 * Outstanding structure checks for one server level, indexed by their next visit.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class StructureCheckSchedule {
    private static final Map<ServerLevel, StructureCheckSchedule> LEVELS = new WeakHashMap<>();
    private boolean roundPending;
    private @Nullable ReportedException pendingCrash;
    private long dispatchingTick = Long.MIN_VALUE;
    private final Map<BlockPos, Long> deadlines = new HashMap<>();
    private final TreeMap<Long, LinkedHashSet<BlockPos>> due = new TreeMap<>();

    StructureCheckSchedule() { }

    static void schedule(ServerLevel level, BlockPos pos, long tick) {
        LEVELS.computeIfAbsent(level, ignored -> new StructureCheckSchedule()).schedule(pos, tick);
    }

    static void cancel(ServerLevel level, BlockPos pos) {
        StructureCheckSchedule schedule = LEVELS.get(level);
        if (schedule != null) schedule.cancel(pos);
    }

    public static void discard(ServerLevel level) {
        LEVELS.remove(level);
    }

    public static void beginLevelTick(ServerLevel level, boolean running) {
        LEVELS.computeIfAbsent(level, ignored -> new StructureCheckSchedule()).roundPending = running;
    }

    /** Fresh block entities have loaded; Post consumes this turn instead if the level skipped BE ticking. */
    public static void dispatchLevelTick(ServerLevel level) {
        StructureCheckSchedule schedule = LEVELS.get(level);
        if (schedule == null || !schedule.roundPending) return;
        schedule.roundPending = false;
        if (level.tickRateManager().runsNormally()) dispatchDue(level);
    }

    public static void dispatchDue(ServerLevel level) {
        StructureCheckSchedule schedule = LEVELS.get(level);
        if (schedule == null) return;
        long now = level.getGameTime();
        schedule.dispatchingTick = now;
        try {
            for (BlockPos pos; (pos = schedule.pollDue(now)) != null;) {
                checkLoadedController(level, pos);
            }
        } finally {
            schedule.dispatchingTick = Long.MIN_VALUE;
        }
    }

    /** Structure work runs outside the vanilla BE ticker; retain its per-owner crash policy. */
    static void checkLoadedController(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || !(chunk.getBlockEntity(pos) instanceof MachineControllerBlockEntity controller)) return;
        try {
            controller.tickStructure(level, pos);
        } catch (Throwable error) {
            var crash = handleFault(chunk, controller, error);
            if (crash != null) throw crash;
        }
    }

    static void scanFailed(ServerLevel level, MachineControllerBlockEntity owner, Throwable error) {
        BlockPos pos = owner.getBlockPos();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || chunk.getBlockEntity(pos) != owner || owner.isRemoved()) return;
        var crash = handleFault(chunk, owner, error);
        if (crash != null) {
            // The worker coordinator isolates callback exceptions. Raise the fatal report at the Level fence instead.
            var schedule = LEVELS.computeIfAbsent(level, ignored -> new StructureCheckSchedule());
            if (schedule.pendingCrash == null) schedule.pendingCrash = crash;
        }
    }

    private static @Nullable ReportedException handleFault(LevelChunk chunk, MachineControllerBlockEntity owner, Throwable error) {
        var report = CrashReport.forThrowable(error, "Ticking block entity");
        owner.fillCrashReportCategory(report.addCategory("Block entity being ticked"));
        if (!NeoForgeServerConfig.INSTANCE.removeErroringBlockEntities.get()) return new ReportedException(report);
        MMCR.LOG.error("{}", report.getFriendlyReport(ReportType.CRASH));
        BlockPos pos = owner.getBlockPos();
        if (chunk.getBlockEntity(pos) == owner) {
            owner.setRemoved();
            chunk.removeBlockEntity(pos);
        }
        return null;
    }

    public static void rethrowScanFailure(ServerLevel level) {
        var schedule = LEVELS.get(level);
        if (schedule != null && schedule.pendingCrash != null) {
            var crash = schedule.pendingCrash;
            schedule.pendingCrash = null;
            throw crash;
        }
    }

    void schedule(BlockPos pos, long tick) {
        // A check may invalidate itself. Dispatch that retry on the next tick, not in this drain.
        if (tick <= dispatchingTick) tick = dispatchingTick + 1;
        BlockPos key = pos.immutable();
        Long previous = deadlines.put(key, tick);
        if (previous != null) {
            if (previous == tick) return;
            remove(previous, key);
        }
        due.computeIfAbsent(tick, ignored -> new LinkedHashSet<>()).add(key);
    }

    void cancel(BlockPos pos) {
        Long previous = deadlines.remove(pos);
        if (previous != null) remove(previous, pos);
    }

    private void remove(long tick, BlockPos pos) {
        var bucket = due.get(tick);
        bucket.remove(pos);
        if (bucket.isEmpty()) due.remove(tick);
    }

    @Nullable BlockPos pollDue(long now) {
        var first = due.firstEntry();
        if (first == null || first.getKey() > now) return null;
        var bucket = first.getValue();
        BlockPos pos = bucket.removeFirst();
        if (bucket.isEmpty()) due.pollFirstEntry();
        deadlines.remove(pos);
        return pos;
    }
}
