package cn.howxu.mmcr.publicapi.recipe.requirement;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.List;

/** @author HowXu {@literal <dev@howxu.cn>} */
public interface DimensionRequirementSpec extends RequirementSpec {
    List<ResourceLocation> dimensions();
    boolean blacklist();

    interface Builder {
        Builder dimension(ResourceLocation id);
        default Builder dimension(ResourceKey<Level> key) { return dimension(key.location()); }
        Builder blacklist();
    }
}
