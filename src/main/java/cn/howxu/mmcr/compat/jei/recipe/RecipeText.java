package cn.howxu.mmcr.compat.jei.recipe;

import cn.howxu.mmcr.compat.jei.EnergyIngredient;
import cn.howxu.mmcr.compat.jei.JeiRecipeLine;
import cn.howxu.mmcr.util.ReadableNumber;
import cn.howxu.mmcr.util.SaturatingLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/** Labels shared by machine recipe pages, whether presented as text rows or tooltips.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public record RecipeText(Supplier<Component> label, @Nullable Component hint) implements JeiRecipeLine {
    public static final float SCALE = 0.85F;

    public RecipeText(Component label) { this(() -> label, null); }

    public static Component duration(int ticks) {
        return Component.translatable("jei.mmcr.machine_recipe.duration", ticks, String.format(Locale.ROOT, "%.1f", ticks / 20.0F));
    }

    public static Component energy(EnergyIngredient energy, int duration) {
        String rate = ReadableNumber.format(energy.fePerTick());
        return energy.input() ? Component.translatable("jei.mmcr.machine_recipe.energy_in", rate,
                ReadableNumber.format(SaturatingLong.multiply(energy.fePerTick(), duration)))
                : Component.translatable("jei.mmcr.machine_recipe.energy_out", rate);
    }

    @Override public void draw(GuiGraphicsExtractor graphics, int x, int y, int width) {
        graphics.text(Minecraft.getInstance().font, label.get(), x, y, 0xFF404040, false);
    }

    @Override public Optional<Component> tooltip() { return Optional.ofNullable(hint); }
}
