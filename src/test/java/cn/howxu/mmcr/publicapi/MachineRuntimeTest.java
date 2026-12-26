package cn.howxu.mmcr.publicapi;

import cn.howxu.mmcr.publicapi.recipe.IoDirection;
import cn.howxu.mmcr.publicapi.runtime.MachineLaneSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachinePortSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineRuntimeSnapshot;
import cn.howxu.mmcr.publicapi.runtime.MachineStorageSnapshot;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MachineRuntimeTest {
    @Test
    void emptySlotsUnknownCapacityAndUnavailablePortsAreDistinct() {
        var slots = new ArrayList<MachineStorageSnapshot>();
        slots.add(new MachineStorageSnapshot(3, null, 0, null));
        var pos = new BlockPos.MutableBlockPos(1, 2, 3);
        var type = ResourceLocation.parse("minecraft:fluid");
        var port = new MachinePortSnapshot(pos, IoDirection.OUTPUT,
                type, List.of("upper"), "mB", true, slots, null);
        slots.clear();
        pos.set(0, 0, 0);
        assertEquals(2, port.position().getY());
        assertEquals(3, port.storages().getFirst().index());
        assertNull(port.storages().getFirst().resourceId());
        assertNull(port.storages().getFirst().capacity());
        assertThrows(UnsupportedOperationException.class, port.storages()::clear);
    }

    @Test
    void lanesAreDetachedAndRetainTheirOwnProgress() {
        var lanes = new ArrayList<MachineLaneSnapshot>();
        lanes.add(new MachineLaneSnapshot("base", null, 2, 10, 1, null));
        lanes.add(new MachineLaneSnapshot("second", null, 7, 20, 4, null));
        var state = new MachineRuntimeSnapshot(null, true, true, false, 1, null, lanes);
        lanes.clear();
        assertEquals(2, state.lanes().getFirst().tick());
        assertEquals(7, state.lanes().getLast().tick());
        assertThrows(UnsupportedOperationException.class, state.lanes()::clear);
    }
}
