package cn.howxu.mmcr.internal.diagnostic;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.internal.runtime.ComponentRuntime;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.util.SaturatingLong;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.LinkedHashMap;
import java.util.Map;

/** Operator-selected, server-thread-only diagnostic window. No world or capability polling.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class FactorySearchTrace {
    private static FactorySearchTrace active;
    private static final ThreadLocal<FactorySearchTrace> preparation = new ThreadLocal<>();
    private final ServerLevel level;
    private final MachineControllerBlockEntity controller;
    private final String scenario;
    private final long start = System.nanoTime();
    private int ticks;
    private long lastTickerTime = Long.MIN_VALUE, verifiedUntil = Long.MIN_VALUE;
    private boolean predictedWait, sawPower;
    private int correctSkips, unsafeSkips, missedSkips, correctRuns;
    private int powerReads, poweredReads, powerEdges, predictedPowerEdges, noPowerReadOnPrediction;
    private final StringBuilder unsafeTimes = new StringBuilder();
    private int lanes = -1, laneLimit = -1, activeLanes = -1, indexedTypes = -1, poolSize = -1, indexedSize = -1;
    private long parallelLimit = -1;
    private final Map<String, Long> events = new LinkedHashMap<>();
    private final Map<String, Measurement> phases = new LinkedHashMap<>();
    private Inventory largestInput;
    private final FactoryTickerTimings tickerTimings = new FactoryTickerTimings();

    FactorySearchTrace(ServerLevel level, MachineControllerBlockEntity controller, String scenario) {
        this.level = level;
        this.controller = controller;
        this.scenario = scenario;
        for (String key : new String[]{"asyncPrepare", "syncSearch", "context", "patternRequest", "patternActivated", "mainProof", "workerConflictPass"}) events.put(key, 0L);
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var pos = Commands.argument("controller", BlockPosArgument.blockPos());
        for (String scenario : new String[]{"small", "bulk", "pattern"}) {
            pos.then(Commands.literal(scenario).executes(ctx -> {
                var source = ctx.getSource();
                var at = BlockPosArgument.getLoadedBlockPos(ctx, "controller");
                if (!(source.getLevel().getBlockEntity(at) instanceof MachineControllerBlockEntity target)) {
                    source.sendFailure(Component.translatable("command.mmcr.searchtrace.controller"));
                    return 0;
                }
                if (active != null) {
                    source.sendFailure(Component.translatable("command.mmcr.searchtrace.busy"));
                    return 0;
                }
                active = new FactorySearchTrace(source.getLevel(), target, scenario);
                active.report("begin");
                source.sendSuccess(() -> Component.translatable("command.mmcr.searchtrace.started", scenario), false);
                return 1;
            }));
        }
        dispatcher.register(Commands.literal("mmcr").then(Commands.literal("searchtrace").requires(s -> s.hasPermission(2)).then(pos)));
    }

    public static FactorySearchTrace of(MachineControllerBlockEntity target) {
        return active != null && active.controller == target && active.level.getServer().isSameThread() ? active : null;
    }

    public static void called(MachineControllerBlockEntity target, FactoryTickerTimings.Method method) {
        var trace = of(target);
        if (trace != null) trace.tickerTimings.called(method);
    }

    public static void called(ComponentRuntime components, FactoryTickerTimings.Method method) {
        var trace = active;
        if (trace != null && trace.level.getServer().isSameThread() && trace.controller.componentRuntime() == components)
            trace.tickerTimings.called(method);
    }

    public static FactoryTickerTimings tickerOf(MachineControllerBlockEntity target) {
        var trace = of(target);
        return trace != null && trace.tickerTimings.recording() ? trace.tickerTimings : null;
    }

    public long beginTicker(int activeLanes, long gameTime) {
        // Only the preceding tick's verified wait; do not poll a lane or port for this prediction.
        predictedWait = activeLanes == 0 && gameTime == lastTickerTime + 1 && gameTime < verifiedUntil;
        lastTickerTime = gameTime;
        verifiedUntil = Long.MIN_VALUE;
        sawPower = false;
        tickerTimings.begin(activeLanes == 0);
        return System.nanoTime();
    }

    public void verifiedWait(long until) { verifiedUntil = until; }

    public void recordPower(boolean powered, boolean previouslyPowered) {
        sawPower = true;
        powerReads++;
        if (powered) poweredReads++;
        if (powered != previouslyPowered) {
            powerEdges++;
            if (predictedWait) predictedPowerEdges++;
        }
    }

    public void searchStarted() { tickerTimings.search(); }

    public static void endTick(ServerLevel level) {
        if (active == null || active.level != level) return;
        active.ticks++;
        if (active.controller.isRemoved()) finish("removed");
        else if (active.ticks >= 200 || System.nanoTime() - active.start >= 30_000_000_000L) finish("end");
        else if (active.ticks == 1 || active.ticks % 50 == 0) active.report("progress");
    }

    public static void unload(ServerLevel level) {
        if (active != null && active.level == level) finish("unload");
    }

    private static void finish(String reason) {
        active.report(reason);
        active = null;
    }

    public static FactorySearchTrace preparing() { return preparation.get(); }
    public void enterPreparation() { preparation.set(this); }
    public void leavePreparation() { preparation.remove(); }

    public void ticker(long from, int lanes, int limit, int activeLanes) {
        this.lanes = lanes;
        this.laneLimit = limit;
        this.activeLanes = activeLanes;
        long elapsed = System.nanoTime() - from;
        tickerTimings.finish(elapsed, activeLanes == 0);
        boolean actualWait = verifiedUntil != Long.MIN_VALUE;
        if (predictedWait) {
            if (actualWait) correctSkips++;
            else {
                unsafeSkips++;
                if (unsafeSkips <= 5) unsafeTimes.append(' ').append(lastTickerTime);
            }
            if (!sawPower) noPowerReadOnPrediction++;
        } else if (actualWait) missedSkips++;
        else correctRuns++;
        sample("controllerTick", elapsed);
    }

    public void contextShape(long parallel, int types, int poolSize, int indexedSize) {
        parallelLimit = parallel;
        indexedTypes = types;
        this.poolSize = poolSize;
        this.indexedSize = indexedSize;
    }

    public long windowId() { return start; }
    /** Detached worker-local counters; read only after continuation publishes its terminal outcome. */
    public static final class ConflictCost {
        public final long window;
        public long calls, pairs, ns, maxNs;
        public ConflictCost(long window) { this.window = window; }
    }

    public void worker(ConflictCost cost) {
        if (cost == null || cost.window != start) return;
        count("workerConflictPass", cost.calls);
        count("workerPairsVisited", cost.pairs);
        var m = phases.computeIfAbsent("workerConflictCompleted", ignored -> new Measurement());
        m.n += cost.calls;
        m.total += cost.ns;
        m.max = Math.max(m.max, cost.maxNs);
    }

    public void count(String key, long amount) { events.merge(key, amount, Long::sum); }
    public void timing(String phase, long from) { sample(phase, System.nanoTime() - from); }
    public void sample(String phase, long ns) { phases.computeIfAbsent(phase, ignored -> new Measurement()).add(ns); }
    public void input(Inventory view) {
        if (largestInput == null || view.total > largestInput.total) largestInput = view;
    }

    /** Aggregates one already captured item input view, never a second native inventory read. */
    public static final class Inventory {
        final Map<ResourceLocation, Long> items = new LinkedHashMap<>();
        final int slots;
        long total;
        int occupied;
        boolean truncated;
        public Inventory(int slots) { this.slots = slots; }
        public void slot(ResourceLocation id, long amount) {
            if (amount <= 0) return;
            occupied++;
            total = SaturatingLong.add(total, amount);
            if (items.size() < 16 || items.containsKey(id)) items.merge(id, amount, SaturatingLong::add);
            else truncated = true;
        }
        @Override public String toString() { return "slots=" + slots + ",occupied=" + occupied + ",units=" + total + ",byItem=" + items + ",truncated=" + truncated; }
    }

    static final class Measurement {
        long n, total, max;
        void add(long ns) { n++; total += ns; max = Math.max(max, ns); }
        @Override public String toString() { return n + "/" + total / 1000 + "/" + max / 1000; }
    }

    private void report(String reason) {
        MMCR.LOG.info("[factory-search] {} scenario={} dim={} pos={} pool={} mode={} lastLanes[active/allocated/limit]={}/{}/{} lastContext[parallel/indexTypes/pool/indexed]={}/{}/{}/{} ticks={} elapsedMs={} events={} phases[count/totalUs/maxUs]={} largestCapturedInputPort={}",
                reason, scenario, level.dimension().location(), controller.getBlockPos().toShortString(), controller.currentRecipePoolId(),
                controller.activeWorkMode(), activeLanes, lanes, laneLimit, parallelLimit, indexedTypes, poolSize, indexedSize, ticks, (System.nanoTime() - start) / 1_000_000, events, phases,
                largestInput == null ? "not-observed" : largestInput);
        if (!reason.equals("begin")) MMCR.LOG.info("[factory-ticker] {} pos={} exclusive[calls/totalUs/usPerGroupTick]={}",
                reason, controller.getBlockPos().toShortString(), tickerTimings);
        if (reason.equals("end")) {
            MMCR.LOG.info("[factory-shadow] pos={} factoryDispatchOnly[skipHit={} skipWrong={} ranButWaited={} runNeeded={}] wrongSkipGameTimes=[{}] redstone[reads={} powered={} edges={} edgesOnPredictedSkip={} notReadOnPredictedSkip={}]",
                    controller.getBlockPos().toShortString(), correctSkips, unsafeSkips, missedSkips, correctRuns,
                    unsafeTimes, powerReads, poweredReads, powerEdges, predictedPowerEdges, noPowerReadOnPrediction);
            MMCR.LOG.info("[factory-redstone] pos={} directFaces[lastState reads/stateChanges/signalChangesWithoutStateChange]={}",
                    controller.getBlockPos().toShortString(), tickerTimings.signalSources());
            for (var check : tickerTimings.safetyChecks())
                MMCR.LOG.info("[factory-safety] pos={} exclusiveUs {}", controller.getBlockPos().toShortString(), check);
            for (var group : FactoryTickerTimings.Group.values()) {
                if (tickerTimings.summary(group).ticks > 0)
                    MMCR.LOG.info("[factory-tree] pos={} group={} path calls inclusiveUs/t selfUs/t {}",
                            controller.getBlockPos().toShortString(), group, tickerTimings.tree(group));
            }
        }
    }
}
