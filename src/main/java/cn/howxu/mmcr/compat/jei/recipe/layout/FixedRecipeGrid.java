package cn.howxu.mmcr.compat.jei.recipe.layout;

import cn.howxu.mmcr.compat.jei.JeiDisplayEntry;
import cn.howxu.mmcr.compat.jei.MachineRecipeLayout;

import cn.howxu.mmcr.compat.jei.MachineRecipeLayout.EntryPlan;
import cn.howxu.mmcr.compat.jei.MachineRecipeLayout.SlotPlan;
import cn.howxu.mmcr.util.ReadableNumber;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.List;
import java.util.function.BiConsumer;

/** One side of a fixed recipe page. Coordinates are slot-frame origins, not ingredient origins.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
record FixedRecipeGrid(int left, int top, int columns, int rows, boolean input, List<EntryPlan> entries) {
    static final int STEP = 18;

    private int x(int index) { return left + index % columns * STEP; }
    private int y(int index) { return top + index / columns * STEP; }
    private int capacity() { return columns * rows; }
    private int visibleCount() { return entries.size() > capacity() ? capacity() - 1 : entries.size(); }

    void bindSlots(BiConsumer<SlotPlan, Boolean> bind) {
        for (int i = 0; i < visibleCount(); i++) {
            var entry = entries.get(i);
            if (entry.kind() != MachineRecipeLayout.Kind.TEXT) {
                bind.accept(new SlotPlan(entry, x(i) + 1, y(i) + 1), input);
            }
        }
    }

    void drawExtras(GuiGraphicsExtractor graphics, IDrawable frame) {
        var font = Minecraft.getInstance().font;
        for (int i = 0; i < capacity(); i++) {
            if (i < visibleCount() && entries.get(i).kind() != MachineRecipeLayout.Kind.TEXT) continue;
            frame.draw(graphics, x(i), y(i));
            if (i >= entries.size()) continue;
            var label = i == visibleCount() ? CommonComponents.ELLIPSIS : (Component) entries.get(i).displayEntry().ingredient();
            var text = font.plainSubstrByWidth(label.getString(), 16);
            graphics.text(font, text, x(i) + (STEP - font.width(text)) / 2, y(i) + (STEP - font.lineHeight) / 2, 0xFF404040, false);
        }
    }

    void getTooltip(ITooltipBuilder tooltip, double mouseX, double mouseY, IIngredientManager ingredients) {
        if (mouseX < left || mouseY < top || mouseX >= left + columns * STEP || mouseY >= top + rows * STEP) return;
        int index = (int) (mouseY - top) / STEP * columns + (int) (mouseX - left) / STEP;
        if (index >= entries.size()) return;
        if (index == visibleCount()) {
            tooltip.add(Component.translatable(input ? "jei.mmcr.machine_recipe.input_overflow" : "jei.mmcr.machine_recipe.output_overflow"));
            for (var hidden : entries.subList(index, entries.size())) tooltip.add(describe(hidden.displayEntry(), ingredients));
        } else if (entries.get(index).kind() == MachineRecipeLayout.Kind.TEXT) {
            tooltip.add((Component) entries.get(index).displayEntry().ingredient());
        }
    }

    private static Component describe(JeiDisplayEntry entry, IIngredientManager ingredients) {
        Object value = entry.ingredient();
        if (value instanceof Component text) return text;
        if (value instanceof List<?> choices) value = choices.isEmpty() ? null : choices.getFirst();
        Component name = switch (value) {
            case null -> Component.literal(entry.typeId().toString());
            case ItemStack stack -> stack.getHoverName();
            case FluidStack fluid -> fluid.getHoverName();
            default -> Component.literal(ingredients.getIngredientHelper(value).getDisplayName(value));
        };
        if (entry.count() < 0) return name;
        String amount = ReadableNumber.formatExact(entry.count());
        if (value instanceof FluidStack) amount += "mB";
        return Component.translatable("jei.mmcr.machine_recipe.overflow_entry", name, amount);
    }
}
