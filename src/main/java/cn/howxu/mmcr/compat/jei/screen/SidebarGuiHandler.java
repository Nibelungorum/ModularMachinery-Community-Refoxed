package cn.howxu.mmcr.compat.jei.screen;

import cn.howxu.mmcr.client.gui.AbstractScrollableTextScreen;
import cn.howxu.mmcr.client.gui.StyledButton;
import cn.howxu.mmcr.compat.jei.JeiMachineRecipeTypes;
import cn.howxu.mmcr.compat.jei.JeiRuntimeReloader;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.handlers.IGuiClickableArea;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.recipe.IFocusFactory;
import mezz.jei.api.runtime.IRecipesGui;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** Controller recipe links and sidebar exclusion areas for JEI.
 * @author HowXu {@literal <dev@howxu.cn>} */
final class SidebarGuiHandler implements IGuiContainerHandler<AbstractScrollableTextScreen<?>> {
    @Override
    public List<IGuiClickableArea> getGuiClickableAreas(AbstractScrollableTextScreen<?> screen, double guiX, double guiY) {
        var area = screen.recipePoolAreaAt(guiX, guiY).orElse(null);
        if (area == null || !JeiRuntimeReloader.hasRegisteredPoolDisplays(area.poolId())) return List.of();
        return List.of(new PoolLink(area.poolId(), area.bounds()));
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private record PoolLink(ResourceLocation poolId, Rect2i getArea) implements IGuiClickableArea {
        @Override
        public void getTooltip(ITooltipBuilder tooltip) {
            tooltip.add(Component.translatable("gui.mmcr.jei.view_recipes"));
        }

        @Override
        public void onClick(IFocusFactory focusFactory, IRecipesGui recipesGui) {
            // JEI checks category visibility in showTypes; keep that lookup off the hover path.
            recipesGui.showTypes(List.of(JeiMachineRecipeTypes.forPool(poolId)));
        }
    }

    @Override
    public List<Rect2i> getGuiExtraAreas(AbstractScrollableTextScreen<?> screen) {
        int left = screen.getGuiLeft();
        int right = left + screen.getXSize();
        List<Rect2i> areas = new ArrayList<>();
        for (var child : screen.children()) {
            if (child instanceof StyledButton button && button.visible
                    && (button.getX() < left || button.getRight() > right)) {
                areas.add(new Rect2i(button.getX(), button.getY(), button.getWidth(), button.getHeight()));
            }
        }
        return areas;
    }
}
