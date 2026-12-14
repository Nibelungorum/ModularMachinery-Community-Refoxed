package cn.howxu.mmcr.publicapi.recipe.requirement;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

import java.util.List;

/** @author HowXu {@literal <dev@howxu.cn>} */
public interface BiomeRequirementSpec extends RequirementSpec {
    List<ResourceLocation> biomes();
    List<ResourceLocation> biomeTags();
    boolean blacklist();

    interface Builder {
        Builder biome(ResourceLocation id);
        default Builder biome(ResourceKey<Biome> key) { return biome(key.location()); }
        Builder tag(ResourceLocation id);
        default Builder tag(TagKey<Biome> tag) { return tag(tag.location()); }
        Builder blacklist();
    }
}
