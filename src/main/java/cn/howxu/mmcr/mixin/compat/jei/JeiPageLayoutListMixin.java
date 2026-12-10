package cn.howxu.mmcr.mixin.compat.jei;

import cn.howxu.mmcr.compat.jei.JeiPreviewLifecycle;
import cn.howxu.mmcr.compat.jei.MachineStructureCategory;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.gui.recipes.layouts.IRecipeLayoutList;
import mezz.jei.gui.recipes.layouts.LazyRecipeLayoutList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Associates page-owned layouts with their lazily created previews, excluding bookmark tooltips.
 *
 * @author HowXu {@literal <dev@howxu.cn>}
 */
@Mixin(value = LazyRecipeLayoutList.class, remap = false)
abstract class JeiPageLayoutListMixin implements IRecipeLayoutList {
    // JEI creates bookmarked-first entries in the constructor and other entries in createRecipeLayout.
    @ModifyExpressionValue(method = {"<init>", "createRecipeLayout"}, at = @At(value = "INVOKE",
            target = "Lmezz/jei/api/recipe/IRecipeManager;createRecipeLayoutDrawableOrShowError(Lmezz/jei/api/recipe/category/IRecipeCategory;Ljava/lang/Object;Lmezz/jei/api/recipe/IFocusGroup;)Lmezz/jei/api/gui/IRecipeLayoutDrawable;"))
    private IRecipeLayoutDrawable<?> mmcr$trackPageLayout(IRecipeLayoutDrawable<?> layout) {
        if (layout.getRecipeCategory() instanceof MachineStructureCategory && layout instanceof IRecipeExtrasBuilder builder) {
            JeiPreviewLifecycle.bindPage(builder, this);
        }
        return layout;
    }
}
