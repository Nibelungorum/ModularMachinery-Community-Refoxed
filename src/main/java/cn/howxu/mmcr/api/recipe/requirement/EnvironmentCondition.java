package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/** Immutable admission predicate, independent of ports and resource modifiers.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface EnvironmentCondition extends MachineRequirement {
    @Nullable FailureReason checkEnvironment(EnvironmentSnapshot environment);

    static @Nullable FailureReason firstFailure(@Nullable EnvironmentSnapshot snapshot, List<? extends MachineRequirement> requirements) {
        for (var requirement : requirements) {
            if (!(requirement instanceof EnvironmentCondition condition)) continue;
            if (snapshot == null) return BuiltinFailureReasons.RECIPE_SEARCH;
            FailureReason failure = condition.checkEnvironment(snapshot);
            if (failure != null) return failure;
        }
        return null;
    }

    @Override default RecipeModifier.IOType io() { return RecipeModifier.IOType.INPUT; }
    @Override default boolean countsForSpecificity() { return false; }
    @Override default boolean displaysIngredientSlot() { return false; }
    @Override default boolean participatesInSearch() { return false; }

    static <R extends EnvironmentCondition> RequirementType<R> type(String name, MapCodec<R> fields) {
        Identifier id = Identifier.withDefaultNamespace(name);
        MapCodec<R> codec = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Identifier.CODEC.fieldOf("type").forGetter(ignored -> id),
                RecipeModifier.IO_TYPE_CODEC.optionalFieldOf("io", RecipeModifier.IOType.INPUT)
                        .validate(io -> io.isInput() ? DataResult.success(io) : DataResult.error(() -> name + " must be input"))
                        .forGetter(R::io),
                fields.forGetter(value -> value)
        ).apply(instance, (ignored, io, value) -> value));
        RequirementHandler<R> handler = new RequirementHandler<>() {
            @Override public List<SearchOverlap> captureOverlap(R requirement) { return List.of(); }
            @Override public Object derivationToken() { return this; }
            @Override public RequirementPlan plan(R requirement, List<MachineCapability> capabilities, PlanningContext context) {
                return new RequirementPlan(context.requirementIndex(), context.requestedParallelism(), List.of(), null);
            }
        };
        return new RequirementType.Definition<>(id, codec, handler, value -> value);
    }

    static <T, R extends EnvironmentCondition> MapCodec<R> selection(String field, Codec<T> element,
            BiFunction<List<T>, Boolean, R> create, Function<R, List<T>> values, Function<R, Boolean> blacklist) {
        return Codec.mapPair(element.listOf().fieldOf(field), Codec.BOOL.optionalFieldOf("blacklist", false))
                .flatXmap(pair -> decode(() -> create.apply(pair.getFirst(), pair.getSecond())),
                        value -> DataResult.success(Pair.of(values.apply(value), blacklist.apply(value))));
    }

    static <R> MapCodec<R> withoutBlacklist(MapCodec<R> fields) {
        return Codec.mapPair(fields, Codec.BOOL.optionalFieldOf("blacklist")).flatXmap(
                pair -> pair.getSecond().isPresent() ? DataResult.error(() -> "This condition does not support blacklist")
                        : DataResult.success(pair.getFirst()),
                value -> DataResult.success(Pair.of(value, Optional.empty())));
    }

    static <R> DataResult<R> decode(Supplier<R> constructor) {
        try {
            return DataResult.success(constructor.get());
        } catch (IllegalArgumentException e) {
            return DataResult.error(e::getMessage);
        }
    }

    static List<Identifier> ids(List<Identifier> values) {
        if (values.stream().anyMatch(id -> id.getPath().isEmpty() || id.getNamespace().isEmpty())) {
            throw new IllegalArgumentException("Empty resource identifier");
        }
        return values.stream().distinct().toList();
    }
}
