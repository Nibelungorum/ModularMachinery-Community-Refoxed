package cn.howxu.mmcr.compat.jei.recipe;

import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.compat.jei.JeiRecipeLine;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.gui.widgets.IRecipeWidget;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Minimum-level text with a visible JEI slot on big pages or a text tooltip on compact pages.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public record LevelRecipeLine(Component label, List<ItemStack> candidates) implements JeiRecipeLine {
    private static final int STANDARD_SIZE = 16, GAP = 2;

    public static LevelRecipeLine of(LevelRequirement requirement) {
        var required = MachineLevelRegistry.getLevel(requirement.levelId());
        List<ItemStack> candidates = required == null ? List.of() : MachineLevelRegistry.levelsForType(requirement.typeId()).stream()
                .filter(level -> level.priority() >= required.priority())
                .sorted(Comparator.comparingInt(MachineLevel::priority).thenComparing(level -> level.id().toString()))
                .map(LevelRecipeLine::displayStack).filter(stack -> !stack.isEmpty()).toList();
        return new LevelRecipeLine(minimumLabel(requirement), candidates);
    }

    private static Component minimumLabel(LevelRequirement requirement) {
        var type = MachineLevelRegistry.getType(requirement.typeId());
        var required = MachineLevelRegistry.getLevel(requirement.levelId());
        var stack = required == null ? ItemStack.EMPTY : displayStack(required);
        return Component.translatable("jei.mmcr.machine_recipe.level_requirement",
                type == null ? Component.literal(requirement.typeId().toString()) : type.displayName(),
                stack.isEmpty() ? Component.literal(requirement.levelId().toString()) : stack.getHoverName());
    }

    private static ItemStack displayStack(MachineLevel level) {
        var stack = level.representative();
        return !stack.isEmpty() ? new ItemStack(stack.getItem().builtInRegistryHolder(), 1, stack.getComponentsPatch()) : level.statePredicate().preferredState()
                .map(state -> new ItemStack(state.getBlock().asItem())).orElse(ItemStack.EMPTY);
    }

    public void bind(IRecipeLayoutBuilder builder, int left, int right, int y, int labelWidth) {
        if (candidates.isEmpty()) return;
        int x = Math.min(left + (int) Math.ceil(labelWidth * RecipeText.SCALE) + GAP, right - STANDARD_SIZE);
        var slot = builder.addSlot(RecipeIngredientRole.RENDER_ONLY, x, y);
        slot.setStandardSlotBackground();
        slot.addItemStacks(candidates);
    }

    public void addTextTooltip(IRecipeExtrasBuilder builder, IGuiHelper guiHelper, Font font, int x, int y, int width) {
        if (candidates.isEmpty()) return;
        var visible = font.substrByWidth(label, width);
        int hoverWidth = (int) Math.ceil(font.width(visible) * RecipeText.SCALE);
        if (hoverWidth == 0) return;
        // Keep the slot detached: JEI supplies its full tooltip without drawing or indexing an icon.
        var slot = guiHelper.createRecipeSlotDrawable(RecipeIngredientRole.RENDER_ONLY,
                acceptor -> acceptor.addItemStacks(candidates), Set.of(), 0);
        builder.addTooltipArea(x, y, hoverWidth, (int) Math.ceil(font.lineHeight * RecipeText.SCALE))
                .setTooltip(slot::getTooltip);
    }

    @Override public void draw(GuiGraphicsExtractor graphics, int x, int y, int width) {
        var font = Minecraft.getInstance().font;
        graphics.text(font, Language.getInstance().getVisualOrder(font.substrByWidth(label, width)), x, y, 0xFF404040, false);
    }

    public static IRecipeWidget bigLabel(LevelRequirement requirement, int left, int right, int slotY) {
        var font = Minecraft.getInstance().font;
        int width = (int) ((right - left - STANDARD_SIZE - GAP) / RecipeText.SCALE);
        var text = Language.getInstance().getVisualOrder(font.substrByWidth(minimumLabel(requirement), width));
        var position = new ScreenPosition(left, slotY + (STANDARD_SIZE - font.lineHeight) / 2 + 2);
        return new IRecipeWidget() {
            @Override public ScreenPosition getPosition() { return position; }
            @Override public void drawWidget(GuiGraphicsExtractor graphics, double mouseX, double mouseY) {
                graphics.pose().pushMatrix();
                graphics.pose().scale(RecipeText.SCALE);
                graphics.text(font, text, 0, 0, 0xFF404040, false);
                graphics.pose().popMatrix();
            }
        };
    }
}
