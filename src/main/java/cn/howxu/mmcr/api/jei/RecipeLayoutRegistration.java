package cn.howxu.mmcr.api.jei;

import cn.howxu.mmcr.publicapi.client.jei.RecipeLayoutSize;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Collects pool overrides for one client registration pass. Later writes replace earlier ones.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class RecipeLayoutRegistration {
    private final Map<ResourceLocation, RecipeLayoutSize> overrides = new HashMap<>();

    public void setCategoryForRecipePool(ResourceLocation poolId, RecipeLayoutSize size) {
        overrides.put(Objects.requireNonNull(poolId), Objects.requireNonNull(size));
    }

    public void setCategoryForRecipePool(ResourceLocation poolId, String size) {
        setCategoryForRecipePool(poolId, RecipeLayoutSize.parse(size));
    }

    public Map<ResourceLocation, RecipeLayoutSize> snapshot() {
        return Map.copyOf(overrides);
    }
}
