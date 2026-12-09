package cn.howxu.mmcr.internal.tile;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class StructureCheckScheduleTest {
    @Test
    void only_due_positions_are_dispatched_and_consumed() {
        var schedule = new StructureCheckSchedule();
        for (int x = 0; x < 1000; x++) schedule.schedule(new BlockPos(x, 0, 0), 200);
        var first = new BlockPos(1, 0, 0);
        var second = new BlockPos(8, 0, 0);
        schedule.schedule(first, 10);
        schedule.schedule(second, 10);
        var visited = new ArrayList<BlockPos>();
        for (BlockPos pos; (pos = schedule.pollDue(10)) != null;) visited.add(pos);
        assertThat(visited).containsExactlyInAnyOrder(first, second);
        assertThat(schedule.pollDue(11)).isNull();
        visited.clear();
        for (BlockPos pos; (pos = schedule.pollDue(200)) != null;) visited.add(pos);
        assertThat(visited).hasSize(998).doesNotContain(first, second);
    }

    @Test
    void postponing_and_unloading_remove_the_old_visit() {
        var schedule = new StructureCheckSchedule();
        var kept = BlockPos.ZERO;
        var unloaded = kept.east();
        schedule.schedule(kept, 1);
        schedule.schedule(unloaded, 1);
        schedule.schedule(kept, 20);
        schedule.schedule(kept, 20);
        schedule.cancel(unloaded);
        assertThat(schedule.pollDue(19)).isNull();
        assertThat(schedule.pollDue(21)).isEqualTo(kept);
        assertThat(schedule.pollDue(21)).isNull();
    }
}
