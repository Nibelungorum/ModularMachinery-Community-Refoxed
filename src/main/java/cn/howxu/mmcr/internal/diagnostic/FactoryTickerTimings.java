package cn.howxu.mmcr.internal.diagnostic;

import java.util.Arrays;
import java.util.Locale;

/** Exclusive time inside actual controller ticker invocations, separate from level-end and worker work.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class FactoryTickerTimings {
    public enum Phase {
        FLUSH_STRUCTURE, STRUCTURE_TICK, CONTROLLER_WORK, DISPATCH_STRUCTURE(CONTROLLER_WORK),
        REDSTONE(CONTROLLER_WORK), CONTROLLER_FINISH(CONTROLLER_WORK), FACTORY(CONTROLLER_WORK),
        WAIT_CHECK(FACTORY), WAIT_LIMITS_AND_SCHEDULE(WAIT_CHECK), FACTORY_PREPARE(FACTORY), SEARCH_CONTEXT(FACTORY), ASYNC_PREPARE(FACTORY),
        FINISH_READY(FACTORY), INSTALLED_GATE(FACTORY), ADMISSION_QUOTA_SCAN(FACTORY), LANE_ACCOUNT_BEFORE(FACTORY), LANE_EXECUTE(FACTORY), LANE_ACCOUNT_AFTER(FACTORY),
        ACCOUNT_BEFORE(FACTORY), CAPABILITY_IDLE(FACTORY), ACCOUNT_AFTER(FACTORY),
        SNAPSHOT_PUBLISH, STATE_PUBLISH, PERSISTENCE;

        private final Phase parent;
        Phase() { this(null); }
        Phase(Phase parent) { this.parent = parent; }
    }

    // Names match actual method entries; unlike phases these counts intentionally include nested calls.
    public enum Method {
        structureSnapshot, buildStructureSnapshot, checkControllerOrientation, resolveRecipePools, executionSnapshot, buildCurrentSnapshot, currentRecipePoolId, recipesForMachine,
        maxParallelism, hasTickFacets, effectiveFactoryThreadLimit, factorySchedulerThreadCount,
        ensureBaseLane, setLaneLimit, hostedLanesCurrent, refreshLaneSchedules, refreshLaneSchedule,
        refreshLaneAccounting, waitForBaseRetry, hasTickBehavior, hasActiveOperation, discreteRuntimeStateChanged, checkFactoryBroadcastState
    }

    enum Group { IDLE_NO_SEARCH, SEARCH, OTHER_NO_SEARCH }
    private static final Phase[] PHASES = Phase.values();
    private static final Method[] METHODS = Method.values();
    private final int[] entries = new int[METHODS.length];
    private final long[] exclusive = new long[PHASES.length];
    private final int[] calls = new int[PHASES.length];
    private final Summary[] groups = {new Summary(), new Summary(), new Summary()};
    private boolean recording, startedIdle, searched;

    void begin(boolean idle) {
        Arrays.fill(exclusive, 0L);
        Arrays.fill(calls, 0);
        Arrays.fill(entries, 0);
        recording = true;
        startedIdle = idle;
        searched = false;
    }

    void called(Method method) { if (recording) entries[method.ordinal()]++; }

    boolean recording() { return recording; }
    public void search() { if (recording) searched = true; }
    public void elapsed(Phase phase, long from) { lap(phase, from); }

    public long lap(Phase phase, long from) {
        long now = System.nanoTime();
        add(phase, now - from);
        return now;
    }

    void add(Phase phase, long ns) {
        calls[phase.ordinal()]++;
        exclusive[phase.ordinal()] += ns;
        if (phase.parent != null) exclusive[phase.parent.ordinal()] -= ns;
    }

    void finish(long totalNs, boolean endedIdle) {
        recording = false;
        // Include both ordinary idle execution and a proven no-work retry wait in the same baseline.
        boolean factoryIdle = calls[Phase.CAPABILITY_IDLE.ordinal()] > 0 || entries[Method.waitForBaseRetry.ordinal()] > 0;
        Group group = searched ? Group.SEARCH : startedIdle && endedIdle && factoryIdle
                ? Group.IDLE_NO_SEARCH : Group.OTHER_NO_SEARCH;
        Summary summary = summary(group);
        summary.ticks++;
        summary.total += totalNs;
        summary.max = Math.max(summary.max, totalNs);
        long remaining = totalNs;
        for (Phase phase : PHASES) {
            int i = phase.ordinal();
            summary.calls[i] += calls[i];
            summary.ns[i] += exclusive[i];
            remaining -= exclusive[i];
        }
        summary.unclassified += remaining;
        for (int i = 0; i < entries.length; i++) summary.entries[i] += entries[i];
    }

    Summary summary(Group group) { return groups[group.ordinal()]; }

    static final class Summary {
        long ticks, total, max, unclassified;
        final long[] entries = new long[METHODS.length];
        final long[] calls = new long[PHASES.length], ns = new long[PHASES.length];

        private String row(long count, long time) {
            return String.format(Locale.ROOT, "%d/%.3f/%.3f", count, time / 1000.0, time / (1000.0 * ticks));
        }

        @Override public String toString() {
            if (ticks == 0) return "ticks=0";
            StringBuilder out = new StringBuilder("total=").append(row(ticks, total)).append(" maxTickUs=").append(max / 1000.0);
            for (Phase phase : PHASES) {
                int i = phase.ordinal();
                if (calls[i] > 0) out.append(' ').append(phase).append('=').append(row(calls[i], ns[i]));
            }
            out.append(" unclassified=").append(row(ticks, unclassified)).append(" functions[count/perTick]=");
            Arrays.stream(METHODS).filter(m -> entries[m.ordinal()] != 0
                            || m == Method.buildStructureSnapshot && entries[Method.structureSnapshot.ordinal()] != 0)
                    .sorted((a, b) -> Long.compare(entries[b.ordinal()], entries[a.ordinal()]))
                    .forEach(m -> out.append(m).append(':').append(entries[m.ordinal()]).append('/')
                            .append(String.format(Locale.ROOT, "%.2f", (double) entries[m.ordinal()] / ticks)).append(' '));
            return out.toString();
        }
    }

    @Override public String toString() {
        StringBuilder out = new StringBuilder();
        for (Group group : Group.values()) out.append(group).append('{').append(summary(group)).append("} ");
        return out.toString();
    }
}
