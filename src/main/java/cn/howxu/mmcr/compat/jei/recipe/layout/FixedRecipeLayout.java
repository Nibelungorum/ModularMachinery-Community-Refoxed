package cn.howxu.mmcr.compat.jei.recipe.layout;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.compat.jei.JeiRecipeBackground;
import cn.howxu.mmcr.compat.jei.JeiRecipeLine;
import cn.howxu.mmcr.compat.jei.MachineRecipeDisplay;
import cn.howxu.mmcr.compat.jei.MachineRecipeLayout;
import cn.howxu.mmcr.compat.jei.recipe.LevelRecipeLine;
import cn.howxu.mmcr.compat.jei.recipe.EnvironmentRecipeLine;
import cn.howxu.mmcr.compat.jei.recipe.RecipeText;
import cn.howxu.mmcr.internal.client.JeiRecipeLayouts;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IScalableDrawable;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.BiConsumer;

/** Fixed JEI machine recipe presets in unscaled content coordinates.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public enum FixedRecipeLayout {
    SMALL("small", 71, 2, 2),
    MEDIUM("medium", 110, 3, 4);

    public static final int WIDTH = 168;
    private static final int GRID_TOP = 8;
    static final int TEXT_X = 8, ROW_HEIGHT = 10;
    private final int height, gridRows, textRows;
    private final IScalableDrawable background;
    final ScreenPosition transfer;
    final ScreenRectangle energyBar;
    final Identifier energyInputTexture, energyOutputTexture;
    final int textY;

    FixedRecipeLayout(String directory, int height, int gridRows, int textRows) {
        this.height = height;
        this.gridRows = gridRows;
        this.textRows = textRows;
        int gridHeight = gridRows * FixedRecipeGrid.STEP;
        textY = GRID_TOP + gridHeight + 2;
        transfer = new ScreenPosition(149, height - 21);
        energyBar = new ScreenRectangle(8, GRID_TOP, 13, gridHeight);
        String path = "textures/gui/jei/recipe/" + directory + "/";
        energyInputTexture = MMCR.id(path + "energy_bar_input.png");
        energyOutputTexture = MMCR.id(path + "energy_bar_output.png");
        background = JeiRecipeBackground.fixed(MMCR.id(path + "layout.png"), WIDTH, height);
    }

    public static @Nullable FixedRecipeLayout forPool(Identifier poolId) {
        return switch (JeiRecipeLayouts.forPool(poolId)) {
            case SMALL -> SMALL;
            case MEDIUM -> MEDIUM;
            case BIG -> null;
        };
    }

    public int height() { return height; }
    public int textRows() { return textRows; }
    public IScalableDrawable background() { return background; }

    private List<FixedRecipeGrid> grids(MachineRecipeDisplay recipe) {
        var entries = recipe.entries();
        return List.of(new FixedRecipeGrid(25, GRID_TOP, 3, gridRows, true, MachineRecipeLayout.entries(entries, RecipeIngredientRole.INPUT)),
                new FixedRecipeGrid(107, GRID_TOP, 2, gridRows, false, MachineRecipeLayout.entries(entries, RecipeIngredientRole.OUTPUT)));
    }

    public void setRecipe(IRecipeLayoutBuilder builder, MachineRecipeDisplay recipe, BiConsumer<MachineRecipeLayout.SlotPlan, Boolean> bind) {
        for (var grid : grids(recipe)) grid.bindSlots(bind);
        builder.moveRecipeTransferButton(transfer.x(), transfer.y());
    }

    int rowRight(int row) {
        return textY + ROW_HEIGHT * (row + 1) > transfer.y() ? transfer.x() - 2 : WIDTH - TEXT_X;
    }

    int textWidth(int row) {
        return (int) ((rowRight(row) - TEXT_X) / RecipeText.SCALE);
    }

    public void addExtras(IRecipeExtrasBuilder builder, MachineRecipeDisplay recipe, IGuiHelper guiHelper,
                          IIngredientManager ingredients, List<JeiRecipeLine> lines) {
        builder.addWidget(new FixedRecipePage(this, recipe, grids(recipe), guiHelper.getSlotDrawable(), ingredients, lines));
        for (int row = 0; row < lines.size(); row++) {
            if (lines.get(row) instanceof EnvironmentRecipeLine environment) {
                environment.addTooltip(builder, new ScreenRectangle(TEXT_X, textY + row * ROW_HEIGHT, rowRight(row) - TEXT_X, ROW_HEIGHT));
            } else if (lines.get(row) instanceof LevelRecipeLine level) {
                level.addTextTooltip(builder, guiHelper, Minecraft.getInstance().font, TEXT_X, textY + row * ROW_HEIGHT, textWidth(row));
            }
        }
        builder.addAnimatedRecipeArrowWidget(200).setPosition(82, GRID_TOP + (gridRows * FixedRecipeGrid.STEP - 16) / 2);
    }
}
