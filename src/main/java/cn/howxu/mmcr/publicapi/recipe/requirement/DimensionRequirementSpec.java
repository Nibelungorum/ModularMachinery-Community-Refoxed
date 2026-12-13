package cn.howxu.mmcr.publicapi.recipe.requirement;

import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.List;

/** @author HowXu {@literal <dev@howxu.cn>} */
public interface DimensionRequirementSpec extends RequirementSpec {
    List<Identifier> dimensions();
    boolean blacklist();

    interface Builder {
        Builder dimension(Identifier id);
        default Builder dimension(ResourceKey<Level> key) { return dimension(key.identifier()); }
        Builder blacklist();
    }
}
