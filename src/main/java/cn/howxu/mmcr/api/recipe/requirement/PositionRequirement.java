package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.PositionRequirementSpec;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/** @author HowXu {@literal <dev@howxu.cn>} */
public record PositionRequirement(@Nullable CoordinateRange x, @Nullable CoordinateRange y, @Nullable CoordinateRange z)
        implements EnvironmentCondition {
    private record Axes(Optional<String> x, Optional<String> y, Optional<String> z) {}
    private static final MapCodec<Axes> AXES = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.STRING.optionalFieldOf("x").forGetter(Axes::x), Codec.STRING.optionalFieldOf("y").forGetter(Axes::y),
            Codec.STRING.optionalFieldOf("z").forGetter(Axes::z)
    ).apply(instance, Axes::new));
    public static final RequirementType<PositionRequirement> TYPE = EnvironmentCondition.type("position",
            EnvironmentCondition.withoutBlacklist(AXES).flatXmap(
                    axes -> EnvironmentCondition.decode(() -> of(axes.x.orElse(null), axes.y.orElse(null), axes.z.orElse(null))),
                    value -> DataResult.success(new Axes(text(value.x), text(value.y), text(value.z)))));

    public PositionRequirement {
        x = restricted(x);
        y = restricted(y);
        z = restricted(z);
        if (x == null && y == null && z == null) throw new IllegalArgumentException("Missing coordinate bounds");
    }

    private static @Nullable CoordinateRange restricted(@Nullable CoordinateRange range) {
        return range == null || range.lower() == null && range.upper() == null ? null : range;
    }

    private static Optional<String> text(@Nullable CoordinateRange range) {
        return Optional.ofNullable(range).map(CoordinateRange::toString);
    }

    public static PositionRequirement of(@Nullable String x, @Nullable String y, @Nullable String z) {
        return new PositionRequirement(x == null ? null : CoordinateRange.parse(x), y == null ? null : CoordinateRange.parse(y),
                z == null ? null : CoordinateRange.parse(z));
    }

    @Override public PositionRequirementSpec publicView() { return RequirementAdapters.view(this); }
    @Override public RequirementType<PositionRequirement> type() { return TYPE; }
    @Override public FailureReason checkEnvironment(EnvironmentSnapshot environment) {
        var pos = environment.position();
        return (x == null || x.contains(pos.getX())) && (y == null || y.contains(pos.getY())) && (z == null || z.contains(pos.getZ()))
                ? null : BuiltinFailureReasons.POSITION_MISMATCH;
    }
}
