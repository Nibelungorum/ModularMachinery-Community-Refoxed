package cn.howxu.mmcr.compat.jei.recipe;

import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.compat.jei.JeiRecipeLine;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.widgets.IRecipeWidget;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.Comparator;
import java.util.List;

/** A fixed minimum-level label next to a JEI slot containing every eligible representative.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public record LevelRecipeLine(Component label, List<ItemStack> candidates) implements JeiRecipeLine {
    public static final int MINI_SIZE = 8;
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

    public void bind(IRecipeLayoutBuilder builder, int left, int right, int y, int labelWidth, boolean compact) {
        if (candidates.isEmpty()) return;
        int size = compact ? MINI_SIZE : STANDARD_SIZE;
        int x = Math.min(left + (int) Math.ceil(labelWidth * RecipeText.SCALE) + GAP, right - size);
        var slot = builder.addSlot(RecipeIngredientRole.RENDER_ONLY, x, y);
        if (compact) slot.setCustomRenderer(VanillaTypes.ITEM_STACK, MINI_RENDERER);
        else slot.setStandardSlotBackground();
        slot.addItemStacks(candidates);
    }

    @Override public void draw(GuiGraphicsExtractor graphics, int x, int y, int width) {
        int reserve = candidates.isEmpty() ? 0 : (int) Math.ceil((MINI_SIZE + GAP) / RecipeText.SCALE);
        var font = Minecraft.getInstance().font;
        graphics.text(font, Language.getInstance().getVisualOrder(font.substrByWidth(label, width - reserve)), x, y, 0xFF404040, false);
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

    private static final IIngredientRenderer<ItemStack> MINI_RENDERER = new IIngredientRenderer<>() {
        @Override public int getWidth() { return MINI_SIZE; }
        @Override public int getHeight() { return MINI_SIZE; }

        @Override public void render(GuiGraphicsExtractor graphics, ItemStack stack) {
            graphics.pose().pushMatrix();
            graphics.pose().scale((float) MINI_SIZE / STANDARD_SIZE);
            graphics.fakeItem(stack, 0, 0);
            graphics.pose().popMatrix();
        }

        @Override @SuppressWarnings("removal")
        public List<Component> getTooltip(ItemStack stack, TooltipFlag flag) {
            var minecraft = Minecraft.getInstance();
            return stack.getTooltipLines(Item.TooltipContext.of(minecraft.level), minecraft.player, flag);
        }
    };
}
