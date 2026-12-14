package cn.howxu.mmcr.api.recipe.requirement;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** @author HowXu {@literal <dev@howxu.cn>} */
class TimeRequirementTest {
    @Test
    void mergesOnTicksBeforeSortingInClockOrder() {
        var time = new TimeRequirement(List.of("[8000,9000]", "[2000,6000]", "[18000,24000]", "[0,3000]",
                "[8000,9000]", "[8002,8050]", "[9001,10000]", "[10002,10005]"));
        assertEquals(List.of(new TimeRequirement.Period(18000, 6000), new TimeRequirement.Period(8000, 10000),
                new TimeRequirement.Period(10002, 10005)), time.periods());
        for (int tick = 0; tick < 24000; tick++) {
            assertEquals(tick <= 6000 || tick >= 18000 || tick >= 8000 && tick <= 10000 || tick >= 10002 && tick <= 10005,
                    time.contains(tick));
        }
    }

    @Test
    void cycleSeamAndMidnightAreDifferent() {
        var morning = new TimeRequirement(List.of("[18000,24000]"));
        assertTrue(morning.contains(0));
        assertFalse(morning.contains(1));
        assertEquals(List.of(new TimeRequirement.Period(15000, 21000)), new TimeRequirement(List.of("[15000,21000]")).periods());
        assertEquals(List.of(new TimeRequirement.Period(23999, 1)), new TimeRequirement(List.of("[0,1]", "[23999,23999]")).periods());
        for (var intervals : List.of(List.of("[0,12000]", "[12000,24000]"), List.of("[0,23999]"), List.of("[1,24000]"))) {
            assertTrue(new TimeRequirement(intervals).allDay());
        }
    }

    @Test
    void validatesBeforeFoldingTheSeam() {
        assertThrows(IllegalArgumentException.class, () -> new TimeRequirement(List.of()));
        for (String text : List.of("[-1,4]", "[24000,24000]", "[0,0]", "[18000,6000]", "[0,24001]", "[4,)", "(,6000]", "(1,3]")) {
            assertThrows(IllegalArgumentException.class, () -> new TimeRequirement(List.of(text)), text);
        }
    }
}
