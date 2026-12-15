package cn.howxu.mmcr.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Shared button presentation for MMCR screens.
 *
 * @author howxu <dev@howxu.cn>
 */
public class StyledButton extends Button {
    @Nullable
    private ResourceLocation icon;

    public StyledButton(int x, int y, int width, int height, Component message, OnPress onPress) {
        super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
    }

    public void setIcon(ResourceLocation icon) {
        this.icon = icon;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        drawBackground(graphics);
        if (icon != null) {
            graphics.blit(icon, getX(), getY(), getWidth(), getHeight(), 0, 0, 16, 16, 16, 16);
        } else {
            renderString(graphics, Minecraft.getInstance().font, getFGColor());
        }
    }

    protected int backgroundColor() {
        return active ? 0xFF9A9FB4 : 0xFF8E92A2;
    }

    protected void drawBackground(GuiGraphics graphics) {
        int borderColor = isHoveredOrFocused() ? 0xFFF2F3F3 : 0xFFCBCCD4;
        graphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), borderColor);
        graphics.fill(getX() + 1, getY() + 1, getX() + getWidth() - 1, getY() + getHeight() - 1, backgroundColor());
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    static class FlatIcon extends StyledButton {
        FlatIcon(int x, int y, Component message, OnPress onPress) {
            super(x, y, 16, 16, message, onPress);
        }

        @Override
        protected void drawBackground(GuiGraphics graphics) {
            graphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), backgroundColor());
        }
    }
}
