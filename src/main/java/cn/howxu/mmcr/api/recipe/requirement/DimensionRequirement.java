package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.DimensionRequirementSpec;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** @author HowXu {@literal <dev@howxu.cn>} */
public record DimensionRequirement(List<ResourceLocation> dimensions, boolean blacklist) implements EnvironmentCondition {
    public static final RequirementType<DimensionRequirement> TYPE = EnvironmentCondition.type("dimension",
            EnvironmentCondition.selection("dimensions", ResourceLocation.CODEC, DimensionRequirement::new,
                    DimensionRequirement::dimensions, DimensionRequirement::blacklist));

    public DimensionRequirement {
        dimensions = EnvironmentCondition.ids(dimensions);
        if (dimensions.isEmpty()) throw new IllegalArgumentException("Missing dimensions");
    }

    @Override public DimensionRequirementSpec publicView() { return RequirementAdapters.view(this); }
    @Override public RequirementType<DimensionRequirement> type() { return TYPE; }
    @Override public FailureReason checkEnvironment(EnvironmentSnapshot environment) {
        return dimensions.contains(environment.dimension()) != blacklist ? null : BuiltinFailureReasons.DIMENSION_MISMATCH;
    }
}
