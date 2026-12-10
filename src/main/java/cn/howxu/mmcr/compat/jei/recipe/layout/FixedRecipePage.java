package cn.howxu.mmcr.compat.jei.recipe.layout;

import cn.howxu.mmcr.compat.jei.MachineRecipeDisplay;
import cn.howxu.mmcr.compat.jei.recipe.RecipeText;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.widgets.IRecipeWidget;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** Draws the extras for one fixed-size recipe and hit-tests them using the same preset.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
record FixedRecipePage(FixedRecipeLayout layout, MachineRecipeDisplay recipe, List<FixedRecipeGrid> grids,
                       IDrawable frame, IIngredientManager ingredients, List<RecipeText> lines) implements IRecipeWidget {
    private static final int TEXT_X = 8, ROW_HEIGHT = 10;
    private static final ScreenPosition ORIGIN = new ScreenPosition(0, 0);

    @Override public ScreenPosition getPosition() { return ORIGIN; }

    @Override public ScreenRectangle getScreenRectangle() { return new ScreenRectangle(0, 0, FixedRecipeLayout.WIDTH, layout.height()); }

    @Override public void drawWidget(GuiGraphics graphics, double mouseX, double mouseY) {
        for (var grid : grids) grid.drawExtras(graphics, frame);
        int split = inputBarHeight();
        if (split > 0) drawBar(graphics, layout.energyInputTexture, 0, split);
        if (!recipe.energyOutputs().isEmpty()) drawBar(graphics, layout.energyOutputTexture, split, layout.energyBar.height() - split);
        for (int i = 0; i < lines.size(); i++) {
            int y = layout.textY + ROW_HEIGHT * i;
            int right = rowRight(i);
            graphics.enableScissor(TEXT_X, y, right, y + ROW_HEIGHT);
            graphics.pose().pushPose();
            graphics.pose().translate(TEXT_X, y, 0);
            graphics.pose().scale(RecipeText.SCALE, RecipeText.SCALE, 1F);
            lines.get(i).renderer().draw(graphics, 0, 0, (int) ((right - TEXT_X) / RecipeText.SCALE));
            graphics.pose().popPose();
            graphics.disableScissor();
        }
    }

    private int rowRight(int row) {
        return layout.textY + ROW_HEIGHT * (row + 1) > layout.transfer.y() ? layout.transfer.x() - 2 : FixedRecipeLayout.WIDTH - TEXT_X;
    }

    private int inputBarHeight() {
        if (recipe.energyInputs().isEmpty()) return 0;
        int height = layout.energyBar.height();
        return recipe.energyOutputs().isEmpty() ? height : height / 2;
    }

    private void drawBar(GuiGraphics graphics, ResourceLocation texture, int offset, int height) {
        var bar = layout.energyBar;
        graphics.blit(texture, bar.left(), bar.top() + offset, 0, offset,
                bar.width(), height, bar.width(), bar.height());
    }

    @Override public void getTooltip(ITooltipBuilder tooltip, double x, double y) {
        for (var grid : grids) grid.getTooltip(tooltip, x, y, ingredients);
        int px = (int) Math.floor(x), py = (int) Math.floor(y);
        if (layout.energyBar.containsPoint(px, py)) {
            var energies = py - layout.energyBar.top() < inputBarHeight() ? recipe.energyInputs() : recipe.energyOutputs();
            energies.forEach(energy -> tooltip.add(RecipeText.energy(energy, recipe.durationTicks())));
        } else if (y >= layout.textY && x >= TEXT_X) {
            int row = (py - layout.textY) / ROW_HEIGHT;
            if (row < lines.size() && x < rowRight(row)) tooltip.addAll(lines.get(row).tooltip());
        }
    }
}
