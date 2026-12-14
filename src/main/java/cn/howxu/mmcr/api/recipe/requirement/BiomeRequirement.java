package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.BiomeRequirementSpec;
import com.mojang.serialization.Codec;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** @author HowXu {@literal <dev@howxu.cn>} */
public record BiomeRequirement(List<ResourceLocation> biomes, List<ResourceLocation> biomeTags, boolean blacklist)
        implements EnvironmentCondition {
    public static final RequirementType<BiomeRequirement> TYPE = EnvironmentCondition.type("biome",
            EnvironmentCondition.selection("biomes", Codec.STRING, BiomeRequirement::of,
                    BiomeRequirement::selectors, BiomeRequirement::blacklist));

    public BiomeRequirement {
        biomes = EnvironmentCondition.ids(biomes);
        biomeTags = EnvironmentCondition.ids(biomeTags);
        if (biomes.isEmpty() && biomeTags.isEmpty()) throw new IllegalArgumentException("Missing biomes");
    }

    public static BiomeRequirement of(List<String> selectors, boolean blacklist) {
        var ids = new ArrayList<ResourceLocation>();
        var tags = new ArrayList<ResourceLocation>();
        for (String selector : selectors) {
            boolean tag = selector.startsWith("#");
            ResourceLocation id = ResourceLocation.tryParse(tag ? selector.substring(1) : selector);
            if (id == null) throw new IllegalArgumentException("Invalid biome selector: " + selector);
            (tag ? tags : ids).add(id);
        }
        return new BiomeRequirement(ids, tags, blacklist);
    }

    private List<String> selectors() {
        return Stream.concat(biomes.stream().map(ResourceLocation::toString), biomeTags.stream().map(id -> "#" + id)).toList();
    }

    public boolean accepts(ResourceLocation id, Predicate<ResourceLocation> hasTag) {
        return (biomes.contains(id) || biomeTags.stream().anyMatch(hasTag)) != blacklist;
    }

    @Override public BiomeRequirementSpec publicView() { return RequirementAdapters.view(this); }
    @Override public RequirementType<BiomeRequirement> type() { return TYPE; }
    @Override public FailureReason checkEnvironment(EnvironmentSnapshot environment) {
        return environment.biome() != null && accepts(environment.biome(), environment.biomeTags()::contains)
                ? null : BuiltinFailureReasons.BIOME_MISMATCH;
    }
}
