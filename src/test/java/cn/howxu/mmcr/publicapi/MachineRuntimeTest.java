package cn.howxu.mmcr.publicapi;

import cn.howxu.mmcr.publicapi.runtime.*;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MachineRuntimeTest {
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
