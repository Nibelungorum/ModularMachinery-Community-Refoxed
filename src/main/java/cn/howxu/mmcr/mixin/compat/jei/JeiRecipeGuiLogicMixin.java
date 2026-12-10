package cn.howxu.mmcr.mixin.compat.jei;

import cn.howxu.mmcr.compat.jei.JeiPreviewLifecycle;
import cn.howxu.mmcr.compat.jei.MachineRecipeCategory;
import cn.howxu.mmcr.compat.jei.MachineStructureCategory;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.gui.recipes.IRecipeLayoutWithButtons;
import mezz.jei.gui.recipes.layouts.IRecipeLayoutList;
import mezz.jei.gui.recipes.lookups.ILookupState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * JEI exposes no widget/layout disposal API; state replacement discards its recipe layouts.
 *
 * @author howxu <dev@howxu.cn>
 */
@Mixin(targets = "mezz.jei.gui.recipes.RecipeGuiLogic", remap = false)
abstract class JeiRecipeGuiLogicMixin {
    @Shadow private @Nullable IRecipeCategory<?> cachedRecipeCategory;
    @Shadow private @Nullable IRecipeLayoutList cachedRecipeLayoutsWithButtons;
    @Shadow public abstract IRecipeCategory<?> getSelectedRecipeCategory();
    @Unique private int mmcr$layoutWidth;
    @Unique private int mmcr$layoutHeight;

    @Inject(method = "getVisibleRecipeLayoutsWithButtons", at = @At("HEAD"))
    private void mmcr$invalidateResizedLayouts(CallbackInfoReturnable<List<IRecipeLayoutWithButtons<?>>> callback) {
        var category = getSelectedRecipeCategory();
        if (!(category instanceof MachineStructureCategory || category instanceof MachineRecipeCategory)) return;
        int width = category.getWidth();
        int height = category.getHeight();
        // JEI's cache key includes the category instance, but not its current content dimensions.
        if (category == cachedRecipeCategory && cachedRecipeLayoutsWithButtons != null
                && (width != mmcr$layoutWidth || height != mmcr$layoutHeight)) {
            if (category instanceof MachineStructureCategory) JeiPreviewLifecycle.closePage(cachedRecipeLayoutsWithButtons);
            cachedRecipeLayoutsWithButtons = null;
        }
        mmcr$layoutWidth = width;
        mmcr$layoutHeight = height;
    }

    @Inject(method = "setState(Lmezz/jei/gui/recipes/lookups/ILookupState;Z)Z", at = @At(value = "INVOKE",
            target = "Lmezz/jei/gui/recipes/IRecipeLogicStateListener;onStateChange()V"))
    private void mmcr$closeDiscardedPreviews(ILookupState state, boolean addToHistory,
            CallbackInfoReturnable<Boolean> callback) {
        JeiPreviewLifecycle.closeActive();
    }
}
