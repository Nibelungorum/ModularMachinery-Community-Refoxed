package cn.howxu.mmcr.api.jei;

import cn.howxu.mmcr.publicapi.client.jei.RecipeLayoutSize;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Collects pool overrides for one client registration pass. Later writes replace earlier ones.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class RecipeLayoutRegistration {
    private final Map<Identifier, RecipeLayoutSize> overrides = new HashMap<>();

    public void setCategoryForRecipePool(Identifier poolId, RecipeLayoutSize size) {
        overrides.put(Objects.requireNonNull(poolId), Objects.requireNonNull(size));
    }

    public void setCategoryForRecipePool(Identifier poolId, String size) {
        setCategoryForRecipePool(poolId, RecipeLayoutSize.parse(size));
    }

    public Map<Identifier, RecipeLayoutSize> snapshot() {
        return Map.copyOf(overrides);
    }
}
