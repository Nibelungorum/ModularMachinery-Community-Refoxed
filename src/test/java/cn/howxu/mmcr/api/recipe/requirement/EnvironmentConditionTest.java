package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static cn.howxu.mmcr.api.recipe.requirement.WeatherType.*;
import static org.junit.jupiter.api.Assertions.*;

/** @author HowXu {@literal <dev@howxu.cn>} */
class EnvironmentConditionTest {
    private static EnvironmentSnapshot snapshot(WeatherType weather) {
        return new EnvironmentSnapshot(ResourceLocation.parse("minecraft:overworld"), new BlockPos(6, -20, 3),
                ResourceLocation.parse("minecraft:badlands"), Set.of(ResourceLocation.parse("c:is_hot")), weather != null, weather, 18000);
    }

    @Test
    void matchesTheUnionBeforeApplyingBlacklistAndKeepsTagsSeparateFromIo() {
        var mixed = BiomeRequirement.of(List.of("minecraft:desert", "#c:is_hot"), false);
        assertNull(mixed.checkEnvironment(snapshot(RAIN)));
        assertTrue(mixed.tags().isEmpty());
        assertSame(BuiltinFailureReasons.BIOME_MISMATCH, new BiomeRequirement(mixed.biomes(), mixed.biomeTags(), true)
                .checkEnvironment(snapshot(RAIN)));
        var worlds = new DimensionRequirement(List.of(ResourceLocation.parse("the_nether"), ResourceLocation.parse("overworld")), true);
        assertSame(BuiltinFailureReasons.DIMENSION_MISMATCH, worlds.checkEnvironment(snapshot(null)));
        assertNull(PositionRequirement.of("(4,8]", "[-64,0)", null).checkEnvironment(snapshot(null)));
        assertSame(BuiltinFailureReasons.POSITION_MISMATCH, PositionRequirement.of("(4,8]", "[4,)", null).checkEnvironment(snapshot(CLEAR)));
    }

    @Test
    void weatherIsExclusiveAndUnsupportedDimensionsBypassEvenAFullBlacklist() {
        for (var condition : List.of(new WeatherRequirement(List.of(RAIN), false), new WeatherRequirement(List.of(THUNDER, RAIN), false),
                new WeatherRequirement(List.of(CLEAR), true), new WeatherRequirement(List.of(THUNDER), true),
                new WeatherRequirement(List.of(values()), true))) {
            assertNull(condition.checkEnvironment(snapshot(null)));
            for (WeatherType type : values()) {
                assertEquals(condition.weather().contains(type) != condition.blacklist(), condition.checkEnvironment(snapshot(type)) == null);
            }
        }
    }
}
