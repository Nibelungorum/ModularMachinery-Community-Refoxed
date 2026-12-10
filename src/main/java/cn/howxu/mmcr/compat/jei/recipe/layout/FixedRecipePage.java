package cn.howxu.mmcr.compat.jei.recipe.layout;

import cn.howxu.mmcr.compat.jei.JeiRecipeLine;
import cn.howxu.mmcr.compat.jei.MachineRecipeDisplay;
import cn.howxu.mmcr.compat.jei.recipe.RecipeText;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.widgets.IRecipeWidget;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.List;

import static cn.howxu.mmcr.compat.jei.recipe.layout.FixedRecipeLayout.ROW_HEIGHT;
import static cn.howxu.mmcr.compat.jei.recipe.layout.FixedRecipeLayout.TEXT_X;

/** Draws the extras for one fixed-size recipe and hit-tests them using the same preset.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
record FixedRecipePage(FixedRecipeLayout layout, MachineRecipeDisplay recipe, List<FixedRecipeGrid> grids,
                       IDrawable frame, IIngredientManager ingredients, List<JeiRecipeLine> lines) implements IRecipeWidget {
    private static final ScreenPosition ORIGIN = new ScreenPosition(0, 0);

    @Override public ScreenPosition getPosition() { return ORIGIN; }

    @Override public void drawWidget(GuiGraphicsExtractor graphics, double mouseX, double mouseY) {
        for (var grid : grids) grid.drawExtras(graphics, frame);
        int split = inputBarHeight();
        if (split > 0) drawBar(graphics, layout.energyInputTexture, 0, split);
        if (!recipe.energyOutputs().isEmpty()) drawBar(graphics, layout.energyOutputTexture, split, layout.energyBar.height() - split);
        for (int i = 0; i < lines.size(); i++) {
            int y = layout.textY + ROW_HEIGHT * i;
            int right = layout.rowRight(i);
            graphics.enableScissor(TEXT_X, y, right, y + ROW_HEIGHT);
            graphics.pose().pushMatrix();
            graphics.pose().translate(TEXT_X, y);
            graphics.pose().scale(RecipeText.SCALE);
            lines.get(i).draw(graphics, 0, 0, (int) ((right - TEXT_X) / RecipeText.SCALE));
            graphics.pose().popMatrix();
            graphics.disableScissor();
        }
    }

    private int inputBarHeight() {
        if (recipe.energyInputs().isEmpty()) return 0;
        int height = layout.energyBar.height();
        return recipe.energyOutputs().isEmpty() ? height : height / 2;
    }

    private void drawBar(GuiGraphicsExtractor graphics, Identifier texture, int offset, int height) {
        var bar = layout.energyBar;
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, bar.left(), bar.top() + offset, 0, offset,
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
            if (row < lines.size() && x < layout.rowRight(row)) lines.get(row).tooltip().ifPresent(tooltip::add);
        }
    }
}
