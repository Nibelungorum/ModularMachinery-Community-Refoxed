package cn.howxu.mmcr.internal.diagnostic;

import cn.howxu.mmcr.internal.diagnostic.FactoryTickerTimings.Group;
import cn.howxu.mmcr.internal.diagnostic.FactoryTickerTimings.Method;
import cn.howxu.mmcr.internal.diagnostic.FactoryTickerTimings.Phase;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** @author HowXu {@literal <dev@howxu.cn>} */
class FactorySearchTraceTest {
    @Test
    void nestedAndRepeatedPhasesReconcileWithTheActualTicker() {
        var timings = new FactoryTickerTimings();
        timings.begin(true);
        timings.add(Phase.WAIT_LIMITS_AND_SCHEDULE, 4);
        timings.add(Phase.WAIT_CHECK, 8);
        timings.add(Phase.ACCOUNT_BEFORE, 5);
        timings.add(Phase.CAPABILITY_IDLE, 10);
        timings.add(Phase.FACTORY, 40);
        timings.add(Phase.FACTORY, 20);
        timings.add(Phase.CONTROLLER_WORK, 100);
        timings.add(Phase.STRUCTURE_TICK, 15);
        timings.add(Phase.RUNTIME, 115);
        timings.finish(120, true);

        var idle = timings.summary(Group.IDLE_NO_SEARCH);
        long[] inclusive = idle.inclusive();
        assertEquals(60, inclusive[Phase.FACTORY.ordinal()]);
        assertEquals(100, inclusive[Phase.CONTROLLER_WORK.ordinal()]);
        assertEquals(115, inclusive[Phase.RUNTIME.ordinal()]);
        assertEquals(37, idle.ns[Phase.FACTORY.ordinal()]);
        assertEquals(4, idle.ns[Phase.WAIT_CHECK.ordinal()]);
        assertEquals(2, idle.calls[Phase.FACTORY.ordinal()]);
        assertEquals(40, idle.ns[Phase.CONTROLLER_WORK.ordinal()]);
        assertEquals(5, idle.unclassified);
        assertEquals(idle.total, Arrays.stream(idle.ns).sum() + idle.unclassified);
    }

    @Test
    void activeLaneBreakdownReconcilesWithoutClassifyingQuotaChecksAsSearch() {
        var timings = new FactoryTickerTimings();
        timings.begin(false);
        timings.add(Phase.INSTALLED_GATE, 2);
        for (int i = 0; i < 2; i++) {
            timings.add(Phase.LANE_ACCOUNT_BEFORE, 1);
            timings.add(Phase.LANE_EXECUTE, 4);
            timings.add(Phase.LANE_ACCOUNT_AFTER, 1);
        }
        timings.add(Phase.ADMISSION_QUOTA_SCAN, 3);
        timings.add(Phase.FACTORY, 20);
        timings.add(Phase.CONTROLLER_WORK, 22);
        timings.finish(25, false);

        var active = timings.summary(Group.OTHER_NO_SEARCH);
        assertEquals(2, active.calls[Phase.LANE_EXECUTE.ordinal()]);
        assertEquals(3, active.ns[Phase.FACTORY.ordinal()]);
        assertEquals(active.total, Arrays.stream(active.ns).sum() + active.unclassified);
        assertEquals(0, timings.summary(Group.SEARCH).ticks);
    }

    @Test
    void methodEntriesAreCountedPerInvocationAndAttributedOnlyWhenTheTickEnds() {
        var timings = new FactoryTickerTimings();
        timings.begin(true);
        timings.called(Method.structureSnapshot);
        timings.called(Method.structureSnapshot);
        timings.search(); // The search starts after the calls.
        timings.finish(15, true);
        timings.called(Method.structureSnapshot); // Outside the measured ticker.
        timings.begin(true);
        timings.called(Method.structureSnapshot);
        timings.called(Method.waitForBaseRetry); // A skipped no-op must still be in the idle denominator.
        timings.add(Phase.FACTORY, 2);
        timings.add(Phase.CONTROLLER_WORK, 3);
        timings.finish(5, true);

        assertEquals(2, timings.summary(Group.SEARCH).entries[Method.structureSnapshot.ordinal()]);
        assertEquals(1, timings.summary(Group.WAIT_HIT).entries[Method.structureSnapshot.ordinal()]);
    }

    @Test
    void lateSearchClassifiesTheWholeTickWithoutPollutingFollowingIdleTicks() {
        var timings = new FactoryTickerTimings();
        timings.begin(true);
        timings.add(Phase.CAPABILITY_IDLE, 1);
        timings.add(Phase.FACTORY, 5);
        timings.add(Phase.CONTROLLER_WORK, 5);
        timings.search();
        timings.finish(6, true);
        timings.search(); // A search outside the ticker is not part of the next real tick.
        for (boolean initiallyIdle : new boolean[]{true, false, true}) {
            timings.begin(initiallyIdle);
            timings.add(Phase.CAPABILITY_IDLE, 2);
            timings.add(Phase.FACTORY, 4);
            timings.add(Phase.CONTROLLER_WORK, 4);
            timings.finish(5, true);
        }
        timings.begin(true);
        timings.finish(3, true); // No factory idle branch ran.
        assertFalse(timings.recording());
        assertEquals(6, timings.summary(Group.SEARCH).total);
        assertEquals(2, timings.summary(Group.IDLE_NO_SEARCH).ticks);
        assertEquals(10, timings.summary(Group.IDLE_NO_SEARCH).total);
        assertEquals(4, timings.summary(Group.IDLE_NO_SEARCH).ns[Phase.CAPABILITY_IDLE.ordinal()]);
        assertEquals(8, timings.summary(Group.OTHER_NO_SEARCH).total);
    }

    @Test
    void preparationIsNotInheritedByWorkersOrRetainedBetweenControllers() {
        var trace = new FactorySearchTrace(null, null, "bulk");
        trace.enterPreparation();
        try {
            assertSame(trace, FactorySearchTrace.preparing());
            assertNull(CompletableFuture.supplyAsync(FactorySearchTrace::preparing).join());
        } finally {
            trace.leavePreparation();
        }
        assertNull(FactorySearchTrace.preparing());
    }

    @Test
    void limitsDistinctKeysWithoutLosingLargeStacksOrFurtherOccurrencesOfKnownItems() {
        var input = new FactorySearchTrace.Inventory(32);
        for (int i = 0; i < 17; i++) input.slot(ResourceLocation.parse("test:item_" + i), 100_000);
        input.slot(ResourceLocation.parse("test:item_0"), 100_000);
        assertTrue(input.truncated);
        assertFalse(input.items.containsKey(ResourceLocation.parse("test:item_16")));
        assertEquals(200_000L, input.items.get(ResourceLocation.parse("test:item_0")));
        assertEquals(1_800_000L, input.total);
    }
}
