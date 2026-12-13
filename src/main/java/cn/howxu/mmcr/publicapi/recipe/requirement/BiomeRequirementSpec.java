package cn.howxu.mmcr.publicapi.recipe.requirement;

import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

import java.util.List;

/** @author HowXu {@literal <dev@howxu.cn>} */
public interface BiomeRequirementSpec extends RequirementSpec {
    List<Identifier> biomes();
    List<Identifier> biomeTags();
    boolean blacklist();

    interface Builder {
        Builder biome(Identifier id);
        default Builder biome(ResourceKey<Biome> key) { return biome(key.identifier()); }
        Builder tag(Identifier id);
        default Builder tag(TagKey<Biome> tag) { return tag(tag.location()); }
        Builder blacklist();
    }
}
