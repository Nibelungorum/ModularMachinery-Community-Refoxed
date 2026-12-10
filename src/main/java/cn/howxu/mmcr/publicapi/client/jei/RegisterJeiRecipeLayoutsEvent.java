package cn.howxu.mmcr.publicapi.client.jei;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.Event;

import java.util.function.BiConsumer;

/** Client registration on NeoForge.EVENT_BUS. Each assignment replaces any earlier one for that pool.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class RegisterJeiRecipeLayoutsEvent extends Event {
    private final BiConsumer<ResourceLocation, RecipeLayoutSize> register;

    public RegisterJeiRecipeLayoutsEvent(BiConsumer<ResourceLocation, RecipeLayoutSize> register) {
        this.register = register;
    }

    public void setCategoryForRecipePool(ResourceLocation poolId, RecipeLayoutSize size) {
        register.accept(poolId, size);
    }

    public void setCategoryForRecipePool(ResourceLocation poolId, String size) {
        setCategoryForRecipePool(poolId, RecipeLayoutSize.parse(size));
    }

    public void setCategoryForRecipePool(String poolId, RecipeLayoutSize size) {
        setCategoryForRecipePool(ResourceLocation.parse(poolId), size);
    }

    public void setCategoryForRecipePool(String poolId, String size) {
        setCategoryForRecipePool(poolId, RecipeLayoutSize.parse(size));
    }
}
