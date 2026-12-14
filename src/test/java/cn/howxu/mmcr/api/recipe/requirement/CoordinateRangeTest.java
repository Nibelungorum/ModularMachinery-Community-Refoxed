package cn.howxu.mmcr.api.recipe.requirement;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** @author HowXu {@literal <dev@howxu.cn>} */
class CoordinateRangeTest {
    @Test
    void finiteEndsKeepTheirInclusivity() {
        var x = CoordinateRange.parse("(4,8]");
        assertFalse(x.contains(4));
        assertTrue(x.contains(5));
        assertTrue(x.contains(8));
        assertFalse(x.contains(9));
        assertEquals("(4,8]", x.toString());
        assertTrue(CoordinateRange.parse("[-64,0)").contains(-64));
        assertFalse(CoordinateRange.parse("[-64,0)").contains(0));
        assertTrue(CoordinateRange.parse("[4,4]").contains(4));
    }

    @Test
    void missingEndpointsDoNotConstrainCoordinates() {
        for (String text : List.of("[4,]", "[4,)")) {
            assertTrue(CoordinateRange.parse(text).contains(4));
            assertTrue(CoordinateRange.parse(text).contains(Integer.MAX_VALUE));
        }
        assertFalse(CoordinateRange.parse("(4,)").contains(4));
        assertTrue(CoordinateRange.parse("[,16]").contains(16));
        assertFalse(CoordinateRange.parse("(,16)").contains(16));
        assertTrue(CoordinateRange.parse("(,16)").contains(Integer.MIN_VALUE));
    }

    @Test
    void rejectsEmptyIntegerSetsAndMalformedBounds() {
        for (String text : List.of("(4,5)", "(2147483647,)", "(,-2147483648)", "[4,3]", "[3,3)",
                "[1,2147483648]", "[1.5,3]", "4,8", "[1,2,3]", "[ ]")) {
            assertThrows(IllegalArgumentException.class, () -> CoordinateRange.parse(text), text);
        }
        assertThrows(IllegalArgumentException.class, () -> PositionRequirement.of("(,)", null, null));
    }
}
