package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.registration.ApiRegistrationException;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.LevelRequirementSpec;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * @author howxu <dev@howxu.cn>
 */
public record LevelRequirement(RecipeModifier.IOType io, ResourceLocation typeId, ResourceLocation levelId)
        implements StructureCondition {
    @Override public FailureReason checkStructure(ControllerRuntimeSnapshot snapshot) {
        var required = MachineLevelRegistry.getLevel(levelId);
        var actual = snapshot.foundLevels().get(typeId);
        return required == null || actual == null || actual.priority() < required.priority()
                ? BuiltinFailureReasons.LEVEL_INSUFFICIENT : null;
    }

    @Override public LevelRequirementSpec publicView() { return RequirementAdapters.view(this); }
    @Override public void validateReferences(ResourceLocation recipeId, Map<ResourceLocation, MachineLevel> levels) {
        if (!levels.containsKey(levelId)) throw new ApiRegistrationException("Recipe " + recipeId + " refers to unknown machine level " + levelId);
    }
    @Override public boolean displaysIngredientSlot() { return false; }
    @Override public FailurePhase preflightPhase() { return FailurePhase.LEVEL_CHECK; }
    @Override public Map<String, String> failureDetails(ControllerRuntimeSnapshot snapshot) {
        var actual = snapshot.foundLevels().get(typeId);
        return actual == null ? Map.of("level_type", typeId.toString(), "required_level", levelId.toString())
                : Map.of("level_type", typeId.toString(), "required_level", levelId.toString(), "actual_level", actual.id().toString());
    }

    private static final ResourceLocation TYPE_ID = MMCR.id("level");
    public static final MapCodec<LevelRequirement> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.STRING.fieldOf("type").forGetter(ignored -> TYPE_ID.toString()),
            RecipeModifier.IO_TYPE_CODEC.optionalFieldOf("io", RecipeModifier.IOType.INPUT)
                    .forGetter(LevelRequirement::io),
            ResourceLocation.CODEC.fieldOf("level_type").forGetter(LevelRequirement::typeId),
            ResourceLocation.CODEC.fieldOf("level").forGetter(LevelRequirement::levelId)
    ).apply(instance, (ignored, io, typeId, levelId) ->
            new LevelRequirement(io, typeId, levelId)));
    private static final RequirementHandler<LevelRequirement> HANDLER = new LevelRequirementHandler();
    private static final Consumer<List<MachineRequirement>> VALIDATE = LevelRequirement::validateDeclarations;
    public static final RequirementType<LevelRequirement> TYPE =
            new RequirementType.Definition<>(TYPE_ID, CODEC, HANDLER, LevelRequirement::copy) {
                @Override public Consumer<List<MachineRequirement>> declarationValidator() { return VALIDATE; }
            };

    private static void validateDeclarations(List<MachineRequirement> requirements) {
        var levels = requirements.stream().filter(LevelRequirement.class::isInstance).map(LevelRequirement.class::cast).toList();
        if (levels.size() > 64) throw new IllegalArgumentException("A recipe may require at most 64 machine levels");
        var types = new HashSet<ResourceLocation>();
        for (var requirement : levels) {
            if (!types.add(requirement.typeId)) throw new IllegalArgumentException("Duplicate machine level requirement type: " + requirement.typeId);
            var level = MachineLevelRegistry.getLevel(requirement.levelId);
            if (level == null) throw new IllegalArgumentException("Unknown machine level: " + requirement.levelId);
            if (!level.typeId().equals(requirement.typeId)) throw new IllegalArgumentException("Machine level " + requirement.levelId
                    + " does not belong to type " + requirement.typeId);
        }
    }

    public LevelRequirement {
        if (io != RecipeModifier.IOType.INPUT) {
            throw new IllegalArgumentException("Level requirements must use input direction");
        }
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(levelId, "levelId");
    }

    public static LevelRequirement input(ResourceLocation typeId, ResourceLocation levelId) {
        return new LevelRequirement(RecipeModifier.IOType.INPUT, typeId, levelId);
    }

    public LevelRequirement(ResourceLocation typeId, ResourceLocation levelId) {
        this(RecipeModifier.IOType.INPUT, typeId, levelId);
    }

    private static LevelRequirement copy(LevelRequirement requirement) {
        return input(requirement.typeId(), requirement.levelId());
    }

    @Override
    public boolean countsForSpecificity() { return false; }

    @Override
    public long batchAmount(int duration) { return 0; }

    @Override
    public float consumptionProbability() { return 1F; }

    @Override
    public Object derivationVersion() { return type().handler(); }

    @Override
    public RequirementType<LevelRequirement> type() {
        return TYPE;
    }
}
