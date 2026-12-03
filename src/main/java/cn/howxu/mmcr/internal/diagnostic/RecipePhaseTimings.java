package cn.howxu.mmcr.internal.diagnostic;

import cn.howxu.mmcr.internal.capability.FixedPlanningRoute;

import java.util.Arrays;
import java.util.List;

/** Nested, main-thread measurements for one selected controller. Each active scope closes in LIFO order.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class RecipePhaseTimings implements AutoCloseable {
    public enum Phase {
        TICKER, STRUCTURE, CONTROLLER_WORK, DISPATCH, PUBLICATION, FACTORY, SCHEDULE, SCHEDULE_CATALOG,
        SCHEDULE_POOL, SCHEDULE_TIMEOUT, SCHEDULE_RESET, SCHEDULE_DIRTY, INSTALLED_GATE, SEARCH_CONTEXT,
        LANE, ACCOUNTING, RECIPE_TICK, TICK_PREPARE, ADVANCE, FINISH, OUTPUT_PLAN, OUTPUT_COMMIT, COMPLETION,
        RESTART, START_PREPARE, START_PLAN, INPUT_MATCH, PREFETCH, INPUT_COMMIT, CONTINUOUS_IO, INSTALL, PROGRAM_LAYOUT, PROGRAM_REBIND, PROGRAM_CAPTURE, START_STAGE, PHYSICAL_SNAPSHOT,
        IO_BINDING_CHECK, IO_NATIVE_BUDGET, IO_NATIVE_MOVE, IO_FIXED_PLAN, IO_TOPOLOGY, IO_MATCH_PORTS, IO_REUSE_PORTS,
        IO_FIXED_HANDLER, IO_FALLBACK_PLAN, IO_MATERIALIZE, IO_OUTPUT_CAPACITY, IO_OUTPUT_RESERVE,
        IO_FIXED_COMMIT, IO_VALIDITY, IO_VALIDATE_OPERATION, IO_EFFECT_OPERATION, IO_ROUTE_PROBE
    }

    public enum ScheduleEvent {
        CLEAN, TICKING_UNCHANGED, TICKING_UPDATED, IDLE_DEADLINE, ACCOUNTING_MARK, RECIPE_CHANGE_MARK_ALL, THREAD_NOTIFICATION
    }

    private final int[] scheduleEvents = new int[ScheduleEvent.values().length];

    public void scheduleEvent(ScheduleEvent event) { scheduleEvents[event.ordinal()]++; }

    String scheduleReport() {
        StringBuilder line = new StringBuilder();
        for (var event : ScheduleEvent.values()) {
            int count = scheduleEvents[event.ordinal()];
            if (count > 0) line.append(' ').append(event).append('=').append(count);
        }
        return line.toString();
    }

    // Compare consecutive untagged energy-output matches on the selected controller, across window boundaries.
    private List<?> previousPorts, previousMatches;
    private int routeSamples, samePorts, sameMatches, portsSeen, dynamicPorts, matchesSeen, dynamicMatches;

    public void observeEnergyOutputRoute(List<?> ports, List<?> matches) {
        try (var ignored = enter(Phase.IO_ROUTE_PROBE, System.nanoTime())) {
            routeSamples++;
            if (sameInstances(previousPorts, ports)) samePorts++;
            else previousPorts = List.copyOf(ports);
            if (sameInstances(previousMatches, matches)) sameMatches++;
            else previousMatches = List.copyOf(matches);
            portsSeen += ports.size();
            matchesSeen += matches.size();
            for (var port : ports) if (!(port instanceof FixedPlanningRoute)) dynamicPorts++;
            for (var port : matches) if (!(port instanceof FixedPlanningRoute)) dynamicMatches++;
        }
    }

    private static boolean sameInstances(List<?> previous, List<?> current) {
        if (previous == null || previous.size() != current.size()) return false;
        for (int i = 0; i < current.size(); i++) if (previous.get(i) != current.get(i)) return false;
        return true;
    }

    String routeReport() {
        return "samples=" + routeSamples + " samePorts=" + samePorts + " sameMatches=" + sameMatches
                + " ports=" + portsSeen + " dynamicPorts=" + dynamicPorts + " matches=" + matchesSeen + " dynamicMatches=" + dynamicMatches;
    }

    private static final Phase[] PHASES = Phase.values();
    private static final int SLOTS = PHASES.length * 2;
    private final long[] calls = new long[SLOTS], total = new long[SLOTS], self = new long[SLOTS];
    private int[] slots = new int[16];
    private Object[] subjects = new Object[16];
    private long[] starts = new long[16], children = new long[16];
    private int depth;
    private final long[] tickerSamples = new long[200];
    private int samples;
    private long currentTick;

    RecipePhaseTimings enter(Phase phase, long now) { return enter(phase, now, null); }

    boolean measuring(Phase phase, Object subject) {
        return depth > 0 && subject != null && subjects[depth - 1] == subject && slots[depth - 1] % PHASES.length == phase.ordinal();
    }

    RecipePhaseTimings enter(Phase phase, long now, Object subject) {
        if (depth == slots.length) {
            subjects = Arrays.copyOf(subjects, depth * 2);
            slots = Arrays.copyOf(slots, depth * 2);
            starts = Arrays.copyOf(starts, depth * 2);
            children = Arrays.copyOf(children, depth * 2);
        }
        boolean ticker = depth == 0 ? phase == Phase.TICKER : slots[depth - 1] < PHASES.length;
        slots[depth] = (ticker ? 0 : PHASES.length) + phase.ordinal();
        subjects[depth] = subject;
        starts[depth] = now;
        children[depth++] = 0;
        return this;
    }

    @Override public void close() { leave(System.nanoTime()); }

    void leave(long now) {
        int slot = slots[--depth];
        subjects[depth] = null;
        long elapsed = now - starts[depth];
        calls[slot]++;
        total[slot] += elapsed;
        self[slot] += elapsed - children[depth];
        if (depth > 0) children[depth - 1] += elapsed;
        else if (slot == Phase.TICKER.ordinal()) currentTick += elapsed;
    }

    void endTick() {
        tickerSamples[samples++] = currentTick;
        currentTick = 0;
    }

    String tickerDistribution() {
        Arrays.sort(tickerSamples, 0, samples);
        long totalNs = 0;
        for (int i = 0; i < samples; i++) totalNs += tickerSamples[i];
        return totalNs / samples + "/" + tickerSamples[(95 * samples + 99) / 100 - 1] + "/" + tickerSamples[samples - 1];
    }

    String report(boolean ticker) {
        StringBuilder line = new StringBuilder();
        for (Phase phase : PHASES) {
            int slot = (ticker ? 0 : PHASES.length) + phase.ordinal();
            if (calls[slot] > 0) line.append(' ').append(phase).append('=').append(calls[slot]).append('/')
                    .append(total[slot]).append('/').append(self[slot]);
        }
        return line.toString();
    }

    void resetWindow() {
        samples = 0;
        routeSamples = samePorts = sameMatches = portsSeen = dynamicPorts = matchesSeen = dynamicMatches = 0;
        Arrays.fill(scheduleEvents, 0);
        Arrays.fill(calls, 0);
        Arrays.fill(total, 0);
        Arrays.fill(self, 0);
    }
}
