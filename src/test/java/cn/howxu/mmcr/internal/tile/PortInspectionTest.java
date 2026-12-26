package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.publicapi.recipe.IoDirection;
import cn.howxu.mmcr.publicapi.runtime.MachinePortSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineStorageSnapshot;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PortInspectionTest {
    @Test
    void totalsSeparateDirectionsAndEmptyCapacityWhilePreservingIncompleteReads() {
        var fluid = ResourceLocation.parse("minecraft:fluid");
        var water = ResourceLocation.parse("minecraft:water");
        var first = new MachinePortSnapshot(BlockPos.ZERO, IoDirection.OUTPUT, fluid, List.of(), "mB", true,
                List.of(new MachineStorageSnapshot(0, water, 100, 500L), new MachineStorageSnapshot(1, null, 0, 500L)), null);
        var second = new MachinePortSnapshot(BlockPos.ZERO.above(), IoDirection.OUTPUT, fluid, List.of(), "mB", true,
                List.of(new MachineStorageSnapshot(0, water, 250, null)), null);
        var input = new MachinePortSnapshot(BlockPos.ZERO.below(), IoDirection.INPUT, fluid, List.of(), "mB", true,
                List.of(new MachineStorageSnapshot(0, water, 150, 300L)), null);
        var unknown = new MachinePortSnapshot(BlockPos.ZERO.east(), IoDirection.INPUT, fluid, List.of(), "mB", false, List.of(), null);
        var result = PortInspection.summarize(List.of(first, second, input, unknown));
        assertFalse(result.complete());
        assertEquals(3, result.totals().size());
        assertEquals(350, result.totals().getFirst().amount());
        assertNull(result.totals().getFirst().capacity());
        assertEquals(500L, result.totals().get(1).capacity());
        assertEquals(150, result.totals().getLast().amount());
    }
}
