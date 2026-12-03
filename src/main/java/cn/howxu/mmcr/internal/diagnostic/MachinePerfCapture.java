package cn.howxu.mmcr.internal.diagnostic;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner.PreparedPlan;
import cn.howxu.mmcr.internal.recipe.CompiledRecipeProgram.Stage;
import cn.howxu.mmcr.internal.recipe.ProgramStartCapture;
import cn.howxu.mmcr.internal.recipe.RecipeThread.StartResult;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import java.util.Arrays;
import java.util.List;

/** Bounded server-thread measurement. Nothing is timed until an operator selects a controller.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class MachinePerfCapture {
    private static MachinePerfCapture active;
    private final ServerLevel level;
    private final MachineControllerBlockEntity controller;
    private boolean recording;
    private int ticks, tickerCalls, structureChecks, contexts, batches;
    private long candidateCount, units, minParallel = Long.MAX_VALUE, maxParallel;
    private long tickerNs, structureNs, contextNs, postNs, sharedBatchNs, flushNs;
    private int installCalls, installs, captures, startFallbacks, tickFallbacks, finishFallbacks;
    private long installNs, captureNs, planStartNs, poolOrderNs, inputItemsNs, indexedFilterNs;
    private long snapshotPassNs, portsConsidered, descriptorsCaptured;
    private CraftingContext programContext;
    private final ProgramSnapshotStats snapshots = new ProgramSnapshotStats();
    private final int[] restartResults = new int[StartResult.values().length];

    private final RecipePhaseTimings phases;
    private final Thread serverThread = Thread.currentThread();
    private int previousBatches;
    private long previousUnits;

    private MachinePerfCapture(ServerLevel level, MachineControllerBlockEntity controller, boolean deep) {
        phases = deep ? new RecipePhaseTimings() : null;
        this.level = level;
        this.controller = controller;
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mmcr").then(Commands.literal("perf").requires(s -> s.hasPermission(2))
                .then(Commands.argument("controller", BlockPosArgument.blockPos())
                        .executes(ctx -> start(ctx, false))
                        .then(Commands.literal("deep").executes(ctx -> start(ctx, true))))));
    }

    private static int start(CommandContext<CommandSourceStack> ctx, boolean deep) throws CommandSyntaxException {
        var source = ctx.getSource();
        var pos = BlockPosArgument.getLoadedBlockPos(ctx, "controller");
        if (!(source.getLevel().getBlockEntity(pos) instanceof MachineControllerBlockEntity target)) {
            source.sendFailure(Component.translatable("command.mmcr.perf.not_controller"));
            return 0;
        }
        if (active != null) {
            source.sendFailure(Component.translatable("command.mmcr.perf.busy"));
            return 0;
        }
        active = new MachinePerfCapture(source.getLevel(), target, deep);
        source.sendSuccess(() -> Component.translatable("command.mmcr.perf.started", pos.toShortString()), false);
        return 1;
    }

    public static RecipePhaseTimings phase(MachineControllerBlockEntity target, RecipePhaseTimings.Phase phase) {
        return phase(target, phase, null);
    }

    public static RecipePhaseTimings phase(MachineControllerBlockEntity target, RecipePhaseTimings.Phase phase, Object subject) {
        var timings = deepTimings(target);
        return timings == null ? null : timings.enter(phase, System.nanoTime(), subject);
    }

    /** Only attribute a shared planner/operation call to the exact enclosing controller attempt. */
    public static RecipePhaseTimings child(RecipePhaseTimings.Phase parent, Object subject, RecipePhaseTimings.Phase phase) {
        return child(parent, subject, phase, subject);
    }

    public static RecipePhaseTimings child(RecipePhaseTimings.Phase parent, Object subject, RecipePhaseTimings.Phase phase, Object childSubject) {
        var capture = active;
        if (capture == null || capture.phases == null || capture.serverThread != Thread.currentThread()
                || !capture.recording || !capture.phases.measuring(parent, subject)) return null;
        return capture.phases.enter(phase, System.nanoTime(), childSubject);
    }

    public static void scheduleEvent(MachineControllerBlockEntity target, RecipePhaseTimings.ScheduleEvent event) {
        var timings = deepTimings(target);
        if (timings != null) timings.scheduleEvent(event);
    }

    private static RecipePhaseTimings deepTimings(MachineControllerBlockEntity target) {
        var capture = forController(target);
        return capture == null || capture.phases == null || capture.serverThread != Thread.currentThread() ? null : capture.phases;
    }

    public static void beginTick(ServerLevel level) {
        if (active != null && active.level == level) active.recording = true;
    }

    public static MachinePerfCapture forLevel(ServerLevel level) {
        return active != null && active.recording && active.level == level ? active : null;
    }

    public static MachinePerfCapture forController(MachineControllerBlockEntity target) {
        return active != null && active.recording && active.controller == target ? active : null;
    }

    public static void discard(ServerLevel level) {
        if (active != null && active.level == level) active = null;
    }

    public void ticker(long start) { tickerNs += System.nanoTime() - start; tickerCalls++; }
    public void structure(long start) { structureNs += System.nanoTime() - start; structureChecks++; }
    public void context(long start, int candidates) {
        contextNs += System.nanoTime() - start;
        contexts++;
        candidateCount += candidates;
    }
    public void contextParts(long start, long ordered, long inputs, long filtered) {
        poolOrderNs += ordered - start;
        inputItemsNs += inputs - ordered;
        indexedFilterNs += filtered - inputs;
    }

    public void syncInstall(long start, boolean installed) {
        installNs += System.nanoTime() - start;
        installCalls++;
        if (installed) installs++;
    }

    public void compilation(long start) { captureNs += System.nanoTime() - start; captures++; }

    public PreparedPlan planStart(CraftingContext context, List<MachineRequirement> starts, long parallelism,
                                  List<Integer> indexes, List<MachineRequirement> ticks) {
        CraftingContext previous = programContext;
        programContext = context;
        long start = System.nanoTime();
        try (var timing = phase(controller, RecipePhaseTimings.Phase.START_STAGE)) {
            return ProgramStartCapture.prepare(context, starts, parallelism, indexes, ticks);
        } finally {
            planStartNs += System.nanoTime() - start;
            programContext = previous;
        }
    }

    public static MachinePerfCapture forProgramContext(CraftingContext context) {
        return active != null && active.recording && active.programContext == context ? active : null;
    }

    public AsyncCapabilitySnapshot snapshot(AsyncPlanningFacet facet) {
        long start = System.nanoTime();
        try (var timing = phase(controller, RecipePhaseTimings.Phase.PHYSICAL_SNAPSHOT)) {
            var result = facet.captureSnapshot();
            snapshots.captured(result, System.nanoTime() - start);
            return result;
        }
    }

    public void snapshotPass(long start, int ports, int descriptors) {
        snapshotPassNs += System.nanoTime() - start;
        portsConsidered += ports;
        descriptorsCaptured += descriptors;
    }

    public void stages(Stage start, Stage tick, Stage finish) {
        snapshots.described(start);
        snapshots.described(tick);
        snapshots.described(finish);
        startFallbacks += start.fallbackIndices().size();
        tickFallbacks += tick.fallbackIndices().size();
        finishFallbacks += finish.fallbackIndices().size();
    }

    public void sharedBatch(long start) { sharedBatchNs += System.nanoTime() - start; }
    public void flush(long start) { flushNs += System.nanoTime() - start; }
    public void restart(StartResult result) { restartResults[result.ordinal()]++; }
    public void finished(long parallelism) {
        batches++;
        units += parallelism;
        minParallel = Math.min(minParallel, parallelism);
        maxParallel = Math.max(maxParallel, parallelism);
    }

    public void endTick(long start) {
        postNs += System.nanoTime() - start;
        recording = false;
        if (phases != null) phases.endTick();
        if (++ticks % 200 != 0) return;
        MMCR.LOG.info("[machine-perf] dim={} pos={} gameTime={} mode={} cumulativeTicks={} tickerCalls={} "
                        + "batches={} units={} parallelMin={} parallelMax={} contexts={} candidatesTotal={} "
                        + "lastRecipeResults{}={} structureChecks={} tickerUs={} structureUs={} contextUs={} "
                        + "levelPostUs={} sharedBatchUs={} portFlushUs={}",
                level.dimension().location(), controller.getBlockPos().toShortString(), level.getGameTime(),
                controller.activeWorkMode(), ticks, tickerCalls, batches, units, batches == 0 ? 0 : minParallel,
                maxParallel, contexts, candidateCount, Arrays.toString(StartResult.values()), Arrays.toString(restartResults),
                structureChecks, tickerNs / 1000, structureNs / 1000, contextNs / 1000,
                postNs / 1000, sharedBatchNs / 1000, flushNs / 1000);
        MMCR.LOG.info("[machine-perf-detail] pos={} cumulativeTicks={} syncInstallCalls={} syncInstallAccepted={} syncInstallUs={} "
                        + "captureCalls={} captureUs={} captureStartPlanUs={} snapshotPassUs={} portsConsidered={} capturedViews={} "
                        + "fallbacks[start/tick/finish]={}/{}/{} "
                        + "snapshots[reads/slots/us/descriptorRequests]={} contextPoolOrderUs={} contextInputItemsUs={} contextFilterUs={}",
                controller.getBlockPos().toShortString(), ticks, installCalls, installs, installNs / 1000,
                captures, captureNs / 1000, planStartNs / 1000, snapshotPassNs / 1000, portsConsidered, descriptorsCaptured,
                startFallbacks, tickFallbacks, finishFallbacks,
                snapshots, poolOrderNs / 1000, inputItemsNs / 1000, indexedFilterNs / 1000);
        if (phases != null) {
            MMCR.LOG.info("[machine-perf-phases] pos={} ticks={}-{} batches={} units={} tickerNs[mean/p95/max]={} calls/inclusiveNs/selfNs ticker=[{}] outsideTicker=[{}] scheduleEvents=[{}] energyOutputRoutes=[{}]",
                    controller.getBlockPos().toShortString(), ticks - 199, ticks, batches - previousBatches,
                    units - previousUnits, phases.tickerDistribution(), phases.report(true), phases.report(false), phases.scheduleReport(), phases.routeReport());
            previousBatches = batches;
            previousUnits = units;
            phases.resetWindow();
        }
        if (ticks == 1200) active = null;
    }
}
