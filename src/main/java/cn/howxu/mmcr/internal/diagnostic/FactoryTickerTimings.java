package cn.howxu.mmcr.internal.diagnostic;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Exclusive time inside actual controller ticker invocations, separate from level-end and worker work.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class FactoryTickerTimings {
    public enum Phase {
        IO_LOOKUP, IO_BEFORE, RUNTIME, IO_AFTER,
        BEFORE_PERMIT(IO_BEFORE), BEFORE_ROUND(IO_BEFORE), BEFORE_WAITERS(IO_BEFORE),
        AFTER_PERMIT(IO_AFTER), AFTER_ROUND(IO_AFTER), AFTER_WAITERS(IO_AFTER),
        FLUSH_STRUCTURE(RUNTIME), STRUCTURE_TICK(RUNTIME), STRUCTURE_ORIENTATION(STRUCTURE_TICK), STRUCTURE_CHECK(STRUCTURE_TICK),
        STRUCTURE_DUE(STRUCTURE_CHECK), CHECK_DIRTY(STRUCTURE_CHECK), CHECK_SAFETY(STRUCTURE_CHECK), CHECK_CONTINUATION(STRUCTURE_CHECK), CHECK_DIAGNOSTIC(STRUCTURE_CHECK),
        SAFETY_SETUP(CHECK_SAFETY), SENTINEL_PLAN(CHECK_SAFETY), SENTINEL_REPLACEMENTS(CHECK_SAFETY),
        SENTINEL_MATCH(CHECK_SAFETY), SAFETY_AREA(CHECK_SAFETY), SCAN_BEGIN(CHECK_SAFETY),
        SCAN_GUARDS(CHECK_SAFETY), SCAN_CAPTURE(CHECK_SAFETY), SCAN_LOCAL_RESULT(CHECK_SAFETY),
        SCAN_TASK_BUILD(CHECK_SAFETY), SCAN_SUBMIT(CHECK_SAFETY), SAFETY_REMAINDER(CHECK_SAFETY), SAFETY_PUBLISH(CHECK_SAFETY),
        CONTROLLER_WORK(RUNTIME), DISPATCH_STRUCTURE(CONTROLLER_WORK), INITIAL_STATE(CONTROLLER_WORK), RESUME(CONTROLLER_WORK), DISPATCH_MODE(CONTROLLER_WORK), SCREEN_TEXT(CONTROLLER_WORK),
        REDSTONE(CONTROLLER_WORK), CONTROLLER_FINISH(CONTROLLER_WORK), FACTORY(CONTROLLER_WORK),
        OUTER_WAIT(CONTROLLER_WORK), SILENT_FACES(REDSTONE), SIGNAL_CHUNK(REDSTONE), SIGNAL_STATE(REDSTONE), SIGNAL_BLOCK(REDSTONE), SIGNAL_FALLBACK(REDSTONE),
        SIGNAL_GUARDS(SIGNAL_CHUNK), SIGNAL_GET_CHUNK(SIGNAL_CHUNK),
        TEXT_CONTEXT(SCREEN_TEXT), TEXT_HANDLERS(SCREEN_TEXT), TEXT_FLUSH(SCREEN_TEXT),
        FINAL_COMPARE(CONTROLLER_FINISH), FINAL_PUBLISH(CONTROLLER_FINISH), FINAL_MENU(CONTROLLER_FINISH),
        WAIT_CHECK(FACTORY), WAIT_POOL(WAIT_CHECK), WAIT_DEADLINE(WAIT_CHECK), WAIT_BINDINGS(WAIT_CHECK), WAIT_CATALOG(WAIT_CHECK), WAIT_RESULT(WAIT_CHECK), WAIT_LIMITS_AND_SCHEDULE(WAIT_CHECK), FACTORY_PREPARE(FACTORY), SEARCH_CONTEXT(FACTORY), ASYNC_PREPARE(FACTORY),
        FINISH_READY(FACTORY), INSTALLED_GATE(FACTORY), ADMISSION_QUOTA_SCAN(FACTORY), LANE_ACCOUNT_BEFORE(FACTORY), LANE_EXECUTE(FACTORY), LANE_ACCOUNT_AFTER(FACTORY),
        ACCOUNT_BEFORE(FACTORY), CAPABILITY_IDLE(FACTORY), ACCOUNT_AFTER(FACTORY),
        CAPACITY_SETTINGS(WAIT_LIMITS_AND_SCHEDULE),
        SNAPSHOT_PUBLISH(RUNTIME), STATE_PUBLISH(RUNTIME), PERSISTENCE(RUNTIME);

        private final Phase parent;
        Phase() { this(null); }
        Phase(Phase parent) { this.parent = parent; }
    }

    // Names match actual method entries; unlike phases these counts intentionally include nested calls.
    public enum Method {
        structureSnapshot, buildStructureSnapshot, checkControllerOrientation, resolveRecipePools, executionSnapshot, buildCurrentSnapshot, currentRecipePoolId, recipesForMachine,
        maxParallelism, hasTickFacets, effectiveFactoryThreadLimit, factorySchedulerThreadCount,
        ensureBaseLane, setLaneLimit, hostedLanesCurrent, refreshLaneSchedules, refreshLaneSchedule,
        refreshLaneAccounting, waitForBaseRetry, reuseVerifiedBaseWait, hasTickBehavior, hasActiveOperation, discreteRuntimeStateChanged, checkFactoryBroadcastState
    }

    enum Group { WAIT_HIT, IDLE_NO_SEARCH, SEARCH, OTHER_NO_SEARCH }
    private static final Phase[] PHASES = Phase.values();
    private static final Method[] METHODS = Method.values();
    private final int[] entries = new int[METHODS.length];
    private final long[] exclusive = new long[PHASES.length];
    private final int[] calls = new int[PHASES.length];
    private final Summary[] groups = {new Summary(), new Summary(), new Summary(), new Summary()};
    private boolean recording, startedIdle, searched;
    private final List<SafetyCheck> safetyChecks = new ArrayList<>();

    public SafetyCheck beginSafetyCheck(long gameTime) {
        var check = new SafetyCheck(gameTime);
        safetyChecks.add(check);
        check.start = check.last = System.nanoTime();
        return check;
    }

    /** One real ticker invocation of the safety pass; never captured by worker tasks.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    public final class SafetyCheck {
        private final long gameTime;
        private final long[] durations = new long[PHASES.length];
        private long start, last;
        private int captured = -1;
        private String outcome = "no_batch";

        private SafetyCheck(long gameTime) { this.gameTime = gameTime; }

        public void lap(Phase phase) {
            long now = System.nanoTime();
            long elapsed = now - last;
            last = now;
            durations[phase.ordinal()] += elapsed;
            add(phase, elapsed);
        }

        public void captured(int entries) { captured = entries; }
        public void outcome(String result) { outcome = result; }

        @Override public String toString() {
            StringBuilder out = new StringBuilder().append("gameTime=").append(gameTime)
                    .append(" entries=").append(captured).append(" outcome=").append(outcome)
                    .append(" totalUs=").append((last - start) / 1000.0);
            for (Phase p : PHASES) {
                if (durations[p.ordinal()] != 0) out.append(' ').append(p).append('=').append(durations[p.ordinal()] / 1000.0);
            }
            return out.toString();
        }
    }

    List<SafetyCheck> safetyChecks() { return safetyChecks; }
    private final BlockState[] lastNeighbors = new BlockState[Direction.values().length];
    private final int[] lastSignal = new int[lastNeighbors.length], sameStateSignalChanges = new int[lastNeighbors.length];
    private final int[] faceReads = new int[lastNeighbors.length], stateChanges = new int[lastNeighbors.length];

    public void signalSample(Direction face, BlockState state, int signal) {
        int i = face.ordinal();
        if (faceReads[i]++ != 0) {
            if (lastNeighbors[i] != state) stateChanges[i]++;
            else if (lastSignal[i] != signal) sameStateSignalChanges[i]++;
        }
        lastNeighbors[i] = state;
        lastSignal[i] = signal;
    }

    String signalSources() {
        StringBuilder out = new StringBuilder();
        for (Direction face : Direction.values()) {
            int i = face.ordinal();
            if (faceReads[i] > 0) out.append(face).append('=').append(lastNeighbors[i]).append(' ')
                    .append(faceReads[i]).append('/').append(stateChanges[i]).append('/').append(sameStateSignalChanges[i]).append(';');
        }
        return out.toString();
    }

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
        Group group = Group.OTHER_NO_SEARCH;
        if (searched) group = Group.SEARCH;
        else if (startedIdle && endedIdle) {
            if (entries[Method.waitForBaseRetry.ordinal()] > 0 || entries[Method.reuseVerifiedBaseWait.ordinal()] > 0) group = Group.WAIT_HIT;
            else if (calls[Phase.CAPABILITY_IDLE.ordinal()] > 0) group = Group.IDLE_NO_SEARCH;
        }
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

        // Enum order puts parents first. Fold each inclusive child into its direct parent once.
        long[] inclusive() {
            long[] result = ns.clone();
            for (int i = PHASES.length - 1; i >= 0; i--) {
                Phase parent = PHASES[i].parent;
                if (parent != null) result[parent.ordinal()] += result[i];
            }
            return result;
        }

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

    String tree(Group group) {
        Summary s = summary(group);
        if (s.ticks == 0) return "ticks=0";
        long[] inclusive = s.inclusive();
        StringBuilder out = new StringBuilder("ticks=").append(s.ticks);
        appendTree(out, s, inclusive, null, "ticker", s.ticks, s.total, s.unclassified);
        return out.toString();
    }

    private void appendTree(StringBuilder out, Summary s, long[] inclusive, Phase parent, String path,
                            long calls, long total, long self) {
        out.append(String.format(Locale.ROOT, "%n  %s %d %.3f %.3f", path, calls,
                total / (1000.0 * s.ticks), self / (1000.0 * s.ticks)));
        for (Phase p : PHASES) {
            int i = p.ordinal();
            if (p.parent == parent && s.calls[i] != 0)
                appendTree(out, s, inclusive, p, path + "/" + p, s.calls[i], inclusive[i], s.ns[i]);
        }
    }

    @Override public String toString() {
        StringBuilder out = new StringBuilder();
        for (Group group : Group.values()) out.append(group).append('{').append(summary(group)).append("} ");
        return out.toString();
    }
}
