package cn.howxu.mmcr.internal.diagnostic;

import java.util.Arrays;
import java.util.Locale;

/** Exclusive time inside actual controller ticker invocations, separate from level-end and worker work.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class FactoryTickerTimings {
    public enum Phase {
        FLUSH_STRUCTURE, STRUCTURE_TICK, CONTROLLER_WORK, EXECUTION_SNAPSHOT(CONTROLLER_WORK),
        REDSTONE(CONTROLLER_WORK), CONTROLLER_FINISH(CONTROLLER_WORK), FACTORY(CONTROLLER_WORK),
        ACCOUNT_BEFORE(FACTORY), CAPABILITY_IDLE(FACTORY), ACCOUNT_AFTER(FACTORY),
        SNAPSHOT_PUBLISH, STATE_PUBLISH, PERSISTENCE;

        private final Phase parent;
        Phase() { this(null); }
        Phase(Phase parent) { this.parent = parent; }
    }

    enum Group { IDLE_NO_SEARCH, SEARCH, OTHER_NO_SEARCH }
    private static final Phase[] PHASES = Phase.values();
    private final long[] exclusive = new long[PHASES.length];
    private final int[] calls = new int[PHASES.length];
    private final Summary[] groups = {new Summary(), new Summary(), new Summary()};
    private boolean recording, startedIdle, searched;

    void begin(boolean idle) {
        Arrays.fill(exclusive, 0L);
        Arrays.fill(calls, 0);
        recording = true;
        startedIdle = idle;
        searched = false;
    }

    boolean recording() { return recording; }
    public void search() { if (recording) searched = true; }
    public void elapsed(Phase phase, long from) { add(phase, System.nanoTime() - from); }

    void add(Phase phase, long ns) {
        calls[phase.ordinal()]++;
        exclusive[phase.ordinal()] += ns;
        if (phase.parent != null) exclusive[phase.parent.ordinal()] -= ns;
    }

    void finish(long totalNs, boolean endedIdle) {
        recording = false;
        // A factory idle tick actually ran; active/non-factory ticks do not dilute the baseline.
        Group group = searched ? Group.SEARCH : startedIdle && endedIdle && calls[Phase.CAPABILITY_IDLE.ordinal()] > 0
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
    }

    Summary summary(Group group) { return groups[group.ordinal()]; }

    static final class Summary {
        long ticks, total, max, unclassified;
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
            return out.append(" unclassified=").append(row(ticks, unclassified)).toString();
        }
    }

    @Override public String toString() {
        StringBuilder out = new StringBuilder();
        for (Group group : Group.values()) out.append(group).append('{').append(summary(group)).append("} ");
        return out.toString();
    }
}
