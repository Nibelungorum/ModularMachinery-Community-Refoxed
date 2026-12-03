package cn.howxu.mmcr.internal.diagnostic;

import cn.howxu.mmcr.internal.capability.FixedPlanningRoute;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static cn.howxu.mmcr.internal.diagnostic.RecipePhaseTimings.Phase.*;
import static org.assertj.core.api.Assertions.assertThat;

/** @author HowXu {@literal <dev@howxu.cn>} */
class RecipePhaseTimingsTest {
    @Test
    void energy_route_probe_compares_ordered_instances_even_when_a_list_is_reused() {
        record Fixed(int id) implements FixedPlanningRoute {}
        var first = new Fixed(1);
        var replacement = new Fixed(1);
        var dynamic = new Object();
        var ports = new ArrayList<>(List.of(first, dynamic));
        var times = new RecipePhaseTimings();
        times.observeEnergyOutputRoute(ports, List.of(first));
        times.resetWindow();
        times.observeEnergyOutputRoute(ports, List.of(first));
        Collections.reverse(ports);
        times.observeEnergyOutputRoute(ports, List.of(first));
        ports.set(1, replacement);
        times.observeEnergyOutputRoute(ports, List.of(replacement));
        assertThat(times.routeReport()).isEqualTo("samples=3 samePorts=1 sameMatches=2 ports=6 dynamicPorts=3 matches=3 dynamicMatches=0");
    }

    @Test
    void fixed_io_children_follow_the_exact_plan_and_do_not_absorb_reentrant_or_other_controller_calls() {
        var times = new RecipePhaseTimings();
        var lane = new Object();
        var reservations = new Object();
        var otherLane = new Object();
        times.enter(IO_FIXED_PLAN, 0, lane);
        assertThat(times.measuring(IO_FIXED_PLAN, lane)).isTrue();
        assertThat(times.measuring(IO_FIXED_PLAN, otherLane)).isFalse();
        times.enter(IO_FIXED_HANDLER, 10, reservations);
        assertThat(times.measuring(IO_FIXED_PLAN, lane)).isFalse();
        assertThat(times.measuring(IO_FIXED_HANDLER, reservations)).isTrue();
        times.enter(IO_OUTPUT_CAPACITY, 20, reservations);
        times.leave(35);
        times.leave(60);
        assertThat(times.measuring(IO_FIXED_PLAN, lane)).isTrue();
        times.leave(75);
        assertThat(times.measuring(IO_FIXED_PLAN, lane)).isFalse();
        assertThat(times.report(false)).contains("IO_FIXED_PLAN=1/75/25", "IO_FIXED_HANDLER=1/50/35", "IO_OUTPUT_CAPACITY=1/15/15");
        assertThat(times.report(true)).isEmpty();
    }

    @Test
    void repeated_dirty_notifications_do_not_count_as_additional_lane_refreshes() {
        var times = new RecipePhaseTimings();
        times.scheduleEvent(RecipePhaseTimings.ScheduleEvent.THREAD_NOTIFICATION);
        times.scheduleEvent(RecipePhaseTimings.ScheduleEvent.THREAD_NOTIFICATION);
        times.enter(TICKER, 0);
        times.enter(SCHEDULE, 10);
        times.enter(SCHEDULE_CATALOG, 11);
        times.leave(15);
        times.enter(SCHEDULE_DIRTY, 20);
        times.scheduleEvent(RecipePhaseTimings.ScheduleEvent.TICKING_UNCHANGED);
        times.leave(22);
        times.leave(24);
        times.leave(30);
        assertThat(times.report(true)).contains("SCHEDULE=1/14/8", "SCHEDULE_CATALOG=1/4/4", "SCHEDULE_DIRTY=1/2/2");
        assertThat(times.scheduleReport()).contains("THREAD_NOTIFICATION=2", "TICKING_UNCHANGED=1").doesNotContain("IDLE_DEADLINE");
        times.resetWindow();
        assertThat(times.scheduleReport()).isEmpty();
    }

    @Test
    void nested_finish_and_restart_partition_the_tick_without_charging_post_tick_work() {
        var times = new RecipePhaseTimings();
        times.enter(TICKER, 0);
        times.enter(ADVANCE, 10);
        times.enter(FINISH, 20);
        times.leave(40);
        times.enter(RESTART, 45);
        times.leave(60);
        times.leave(70);
        times.leave(100);
        times.enter(RESTART, 150);
        times.enter(INPUT_COMMIT, 160);
        times.leave(170);
        times.leave(180);

        assertThat(times.report(true)).contains("TICKER=1/100/40", "ADVANCE=1/60/25", "FINISH=1/20/20", "RESTART=1/15/15")
                .doesNotContain("INPUT_COMMIT");
        assertThat(times.report(false)).contains("RESTART=1/30/20", "INPUT_COMMIT=1/10/10").doesNotContain("TICKER");
        times.endTick();
        times.endTick(); // No controller ticker in the second level tick.
        assertThat(times.tickerDistribution()).isEqualTo("50/100/100");
        times.resetWindow();
        assertThat(times.report(true)).isEmpty();
        assertThat(times.report(false)).isEmpty();
    }
}
