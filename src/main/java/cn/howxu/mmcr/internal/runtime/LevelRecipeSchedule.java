package cn.howxu.mmcr.internal.runtime;

import net.minecraft.server.level.ServerLevel;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;

/** Only due recipe work is visited, including a controller's discovery and recovery deadlines.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
final class LevelRecipeSchedule {
    private static final Map<ServerLevel, LevelRecipeSchedule> LEVELS = new WeakHashMap<>();
    private final TreeMap<Long, LinkedHashSet<Deadline>> due = new TreeMap<>();

    private final ArrayDeque<Runnable> postHooks = new ArrayDeque<>();
    private boolean inPost;
    private long completedTick = Long.MIN_VALUE;

    static long earnedThrough(ServerLevel level) {
        var schedule = LEVELS.get(level);
        long now = level.getGameTime();
        return schedule != null && schedule.completedTick == now ? now : now - 1;
    }

    static void afterRecipeTick(ServerLevel level, Runnable action) {
        LEVELS.computeIfAbsent(level, ignored -> new LevelRecipeSchedule()).postHooks.addLast(action);
    }

    static void settlePost(ServerLevel level, Runnable settle) {
        var schedule = LEVELS.computeIfAbsent(level, ignored -> new LevelRecipeSchedule());
        if (schedule.inPost) return;
        schedule.inPost = true;
        try {
            dispatch(level);
            settle.run();
            if (level.tickRateManager().runsNormally()) schedule.completedTick = level.getGameTime();
            while (!schedule.postHooks.isEmpty()) schedule.postHooks.removeFirst().run();
        } finally { schedule.inPost = false; }
    }

    final class Deadline {
        final ServerLevel level;
        final long tick;
        final Runnable action;
        private boolean cancelled;

        Deadline(ServerLevel level, long tick, Runnable action) {
            this.level = level;
            this.tick = tick;
            this.action = action;
        }

        void cancel() {
            cancelled = true;
            var entries = due.get(tick);
            if (entries != null && entries.remove(this) && entries.isEmpty()) due.remove(tick);
        }
    }

    static Deadline at(ServerLevel level, long tick, Runnable action) {
        var schedule = LEVELS.computeIfAbsent(level, ignored -> new LevelRecipeSchedule());
        var deadline = schedule.new Deadline(level, tick, action);
        schedule.due.computeIfAbsent(tick, ignored -> new LinkedHashSet<>()).add(deadline);
        return deadline;
    }

    static void dispatch(ServerLevel level) {
        if (!level.tickRateManager().runsNormally()) return;
        var schedule = LEVELS.get(level);
        if (schedule == null) return;
        long now = level.getGameTime();
        while (!schedule.due.isEmpty() && schedule.due.firstKey() <= now) {
            for (var deadline : schedule.due.pollFirstEntry().getValue()) {
                if (!deadline.cancelled) deadline.action.run();
            }
        }
    }

    static void discard(ServerLevel level) { LEVELS.remove(level); }
}
