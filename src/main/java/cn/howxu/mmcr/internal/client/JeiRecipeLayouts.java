package cn.howxu.mmcr.internal.client;

import cn.howxu.mmcr.api.jei.RecipeLayoutRegistration;
import cn.howxu.mmcr.config.ClientConfig;
import cn.howxu.mmcr.publicapi.client.jei.RecipeLayoutSize;
import cn.howxu.mmcr.publicapi.client.jei.RegisterJeiRecipeLayoutsEvent;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/** Publishes one immutable pool-to-layout table for JEI machine recipe categories.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class JeiRecipeLayouts {
    private static volatile @Nullable Map<ResourceLocation, RecipeLayoutSize> active;
    private static @Nullable Map<ResourceLocation, RecipeLayoutSize> scriptDeclarations;

    private JeiRecipeLayouts() {}

    public static RecipeLayoutSize forPool(ResourceLocation poolId) {
        var current = active;
        var override = current == null ? null : current.get(poolId);
        if (override != null) return override;
        return ClientConfig.SPEC.isLoaded() ? ClientConfig.JEI_RECIPE_LAYOUT.get() : RecipeLayoutSize.MEDIUM;
    }

    public static synchronized void collect() {
        var registration = new RecipeLayoutRegistration();
        NeoForge.EVENT_BUS.post(new RegisterJeiRecipeLayoutsEvent(registration::setCategoryForRecipePool));
        active = registration.snapshot();
    }

    public static synchronized void replaceScriptDeclarations(Map<ResourceLocation, RecipeLayoutSize> declarations) {
        if (declarations.equals(scriptDeclarations) || (scriptDeclarations == null && declarations.isEmpty())) return;
        // Scripts participate as an ordinary listener, not as a higher- or lower-priority lookup layer.
        boolean firstRegistration = scriptDeclarations == null;
        scriptDeclarations = Map.copyOf(declarations);
        if (firstRegistration) {
            NeoForge.EVENT_BUS.addListener(RegisterJeiRecipeLayoutsEvent.class, event -> {
                var scripts = scriptDeclarations;
                if (scripts != null) scripts.forEach(event::setCategoryForRecipePool);
            });
        }
        if (active != null) collect();
    }
}
