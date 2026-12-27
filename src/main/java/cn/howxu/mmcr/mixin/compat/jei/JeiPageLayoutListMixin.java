package cn.howxu.mmcr.mixin.compat.jei;

import cn.howxu.mmcr.compat.jei.JeiPreviewLifecycle;
import cn.howxu.mmcr.compat.jei.MachineStructureCategory;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.recipe.advanced.IRecipeButtonControllerFactory;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.gui.recipes.IRecipeLayoutWithButtons;
import mezz.jei.gui.recipes.layouts.IRecipeLayoutList;
import mezz.jei.gui.recipes.layouts.LazyRecipeLayoutList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Associates page-owned layouts with their lazily created previews, excluding bookmark tooltips.
 *
 * @author HowXu {@literal <dev@howxu.cn>}
 */
@Mixin(value = LazyRecipeLayoutList.class, remap = false)
abstract class JeiPageLayoutListMixin implements IRecipeLayoutList {
    @ModifyExpressionValue(method = "<init>", at = @At(value = "INVOKE",
            target = "Lmezz/jei/api/recipe/IRecipeManager;createRecipeLayoutDrawableOrShowError(Lmezz/jei/api/recipe/category/IRecipeCategory;Ljava/lang/Object;Lmezz/jei/api/recipe/IFocusGroup;)Lmezz/jei/api/gui/IRecipeLayoutDrawable;"))
    private IRecipeLayoutDrawable<?> mmcr$trackBookmarkedLayout(IRecipeLayoutDrawable<?> layout) {
        mmcr$bindPage(layout);
        return layout;
    }

    // JEI 19.70 reuses slot 0 in createRecipeLayout, so bind while 'this' is valid at method entry.
    @Inject(method = "createRecipeLayoutWithButtons", at = @At("HEAD"))
    private void mmcr$trackPageLayout(IRecipeLayoutDrawable<?> layout, IIngredientManager ingredientManager,
            List<IRecipeButtonControllerFactory> factories, CallbackInfoReturnable<IRecipeLayoutWithButtons<?>> cir) {
        mmcr$bindPage(layout);
    }

    @Unique
    private void mmcr$bindPage(IRecipeLayoutDrawable<?> layout) {
        if (layout.getRecipeCategory() instanceof MachineStructureCategory && layout instanceof IRecipeExtrasBuilder builder) {
            JeiPreviewLifecycle.bindPage(builder, this);
        }
    }
}
