package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.EnergyRequirementSpec;

import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.RecipeSyncCodec;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * @author howxu <dev@howxu.cn>
 */
public record EnergyRequirement(RecipeModifier.IOType io, long fePerTick, List<String> tags) implements RecipeEnergyRate {
    @Override public EnergyRequirementSpec publicView() { return RequirementAdapters.view(this); }
    @Override public boolean validExecutionValue() { return fePerTick >= 0L; }
    @Override public FailureReason shortageReason() { return io.isInput() ? BuiltinFailureReasons.MISSING_ENERGY : BuiltinFailureReasons.MISSING_OUTPUT; }

    private static final ResourceLocation TYPE_ID = ResourceLocation.fromNamespaceAndPath("neoforge", "energy");
    public static final MapCodec<EnergyRequirement> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.STRING.fieldOf("type").forGetter(value -> TYPE_ID.toString()),
            RecipeModifier.IO_TYPE_CODEC.optionalFieldOf("io", RecipeModifier.IOType.INPUT)
                    .forGetter(EnergyRequirement::io),
            Codec.LONG.fieldOf("fe_per_tick").forGetter(EnergyRequirement::fePerTick),
            Codec.STRING.listOf().optionalFieldOf("tags", List.of()).forGetter(EnergyRequirement::tags)
    ).apply(instance, (ignored, io, fePerTick, tags) -> new EnergyRequirement(io, fePerTick, tags)));
    private static final RequirementHandler<EnergyRequirement> HANDLER = new EnergyRequirementHandler();
    public static final RequirementType<EnergyRequirement> TYPE =
            new RequirementType.Definition<>(TYPE_ID, CODEC, HANDLER, EnergyRequirement::copy,
                    RecipeSyncCodec.json(CODEC.codec(), EnergyRequirement::validateSync));

    public EnergyRequirement(long fePerTick) {
        this(RecipeModifier.IOType.INPUT, fePerTick, List.of());
    }

    public EnergyRequirement(long fePerTick, List<String> tags) {
        this(RecipeModifier.IOType.INPUT, fePerTick, tags);
    }

    public EnergyRequirement(RecipeModifier.IOType io, long fePerTick) {
        this(io, fePerTick, List.of());
    }

    public EnergyRequirement {
        if (io == null) io = RecipeModifier.IOType.INPUT;
        tags = tags == null ? List.of() : List.copyOf(tags);
    }

    private static EnergyRequirement copy(EnergyRequirement requirement) {
        return new EnergyRequirement(requirement.io(), requirement.fePerTick(), requirement.tags());
    }

    private static void validateSync(EnergyRequirement requirement) {
        if (requirement.fePerTick() < 1L) {
            throw new IllegalArgumentException("Invalid energy rate: " + requirement.fePerTick());
        }
        if (requirement.tags().size() > 1024) {
            throw new IllegalArgumentException("Invalid tag count: " + requirement.tags().size());
        }
    }

    @Override
    public RequirementExecutionPolicy execution() { return RequirementExecutionPolicy.TICK_IO; }

    @Override
    public long batchAmount(int duration) { return Math.multiplyExact(fePerTick, (long) duration); }

    @Override
    public float consumptionProbability() { return 1F; }

    @Override
    public ScalarRecipeRule scalarRule() {
        return new ScalarRecipeRule(type().id(), fePerTick, 1F, 1F, true,
                (io.isInput() ? BuiltinFailureReasons.MISSING_ENERGY : BuiltinFailureReasons.MISSING_OUTPUT).id(), true);
    }

    @Override
    public Object derivationVersion() { return type().handler(); }

    @Override
    public RequirementType<EnergyRequirement> type() {
        return TYPE;
    }

}
