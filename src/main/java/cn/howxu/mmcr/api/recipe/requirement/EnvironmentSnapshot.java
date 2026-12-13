package cn.howxu.mmcr.api.recipe.requirement;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Only values, never a world, registry or live biome holder.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public record EnvironmentSnapshot(Identifier dimension, BlockPos position, @Nullable Identifier biome, Set<Identifier> biomeTags,
                                  boolean canHaveWeather, @Nullable WeatherType weather, int time) {
    public EnvironmentSnapshot {
        position = position.immutable();
        biomeTags = Set.copyOf(biomeTags);
    }

    public static @Nullable EnvironmentSnapshot capture(@Nullable Level level, BlockPos controller,
                                                         Stream<? extends MachineRequirement> requirements) {
        if (level == null) return null;
        boolean needed = false, needsBiome = false, needsWeather = false, needsTime = false;
        var iterator = requirements.iterator();
        while (iterator.hasNext()) {
            if (!(iterator.next() instanceof EnvironmentCondition condition)) continue;
            needed = true;
            needsBiome |= condition instanceof BiomeRequirement;
            needsWeather |= condition instanceof WeatherRequirement;
            needsTime |= condition instanceof TimeRequirement;
        }
        if (!needed) return null;
        var biome = needsBiome ? level.getBiome(controller) : null;
        boolean hasWeather = !needsWeather || level.canHaveWeather();
        WeatherType weather = !needsWeather || !hasWeather ? null : level.isThundering() ? WeatherType.THUNDER
                : level.isRaining() ? WeatherType.RAIN : WeatherType.CLEAR;
        return new EnvironmentSnapshot(level.dimension().identifier(), controller,
                biome == null ? null : biome.unwrapKey().orElseThrow().identifier(),
                biome == null ? Set.of() : biome.tags().map(TagKey::location).collect(Collectors.toUnmodifiableSet()),
                hasWeather, weather, needsTime ? Math.floorMod(level.getOverworldClockTime(), TimeRequirement.DAY) : -1);
    }
}
