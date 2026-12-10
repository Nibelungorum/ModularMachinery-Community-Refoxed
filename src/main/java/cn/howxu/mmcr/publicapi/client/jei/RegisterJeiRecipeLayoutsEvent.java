package cn.howxu.mmcr.publicapi.client.jei;

import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.Event;

import java.util.function.BiConsumer;

/** Client registration on NeoForge.EVENT_BUS. Each assignment replaces any earlier one for that pool.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class RegisterJeiRecipeLayoutsEvent extends Event {
    private final BiConsumer<Identifier, RecipeLayoutSize> register;

    public RegisterJeiRecipeLayoutsEvent(BiConsumer<Identifier, RecipeLayoutSize> register) {
        this.register = register;
    }

    public void setCategoryForRecipePool(Identifier poolId, RecipeLayoutSize size) {
        register.accept(poolId, size);
    }

    public void setCategoryForRecipePool(Identifier poolId, String size) {
        setCategoryForRecipePool(poolId, RecipeLayoutSize.parse(size));
    }

    public void setCategoryForRecipePool(String poolId, RecipeLayoutSize size) {
        setCategoryForRecipePool(Identifier.parse(poolId), size);
    }

    public void setCategoryForRecipePool(String poolId, String size) {
        setCategoryForRecipePool(poolId, RecipeLayoutSize.parse(size));
    }
}
