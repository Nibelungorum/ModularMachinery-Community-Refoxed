package cn.howxu.mmcr.api.recipe.requirement;

import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

/** Optional exact-item index and script edit. A display sample alone is not proof that an input can be indexed.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface RecipeItemInput extends MachineRequirement {
    @Nullable Item exactIndexItem();
    default @Nullable MachineRequirement replaceExactCount(Item item, int expected, int replacement) { return null; }
}
