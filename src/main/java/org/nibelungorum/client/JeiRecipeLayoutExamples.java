package org.nibelungorum.client;

import cn.howxu.mmcr.publicapi.client.jei.RecipeLayoutSize;
import cn.howxu.mmcr.publicapi.client.jei.RegisterJeiRecipeLayoutsEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/** Selects JEI layouts for individual built-in recipe pools.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
@EventBusSubscriber(value = Dist.CLIENT)
public final class JeiRecipeLayoutExamples {
    private JeiRecipeLayoutExamples() {}

    @SubscribeEvent
    public static void registerLayouts(RegisterJeiRecipeLayoutsEvent event) {
        event.setCategoryForRecipePool("mmcr:cracker", RecipeLayoutSize.SMALL);
        event.setCategoryForRecipePool("mmcr:alloy_furnace", RecipeLayoutSize.MEDIUM);
        event.setCategoryForRecipePool("mmcr:blast_furnace", RecipeLayoutSize.BIG);
        // Pools not registered here or by another listener follow the player's configuration.
    }
}
