package cn.howxu.mmcr.client.gui;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.internal.menu.InputIsolationMenuState;
import cn.howxu.mmcr.test.TestBootstrap;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises selected rendering and synchronized tooltip state without a graphics device.
 * @author howxu <dev@howxu.cn>
 */
class IsolationToggleButtonTest {
    @BeforeAll
    static void bootstrap() throws Exception { TestBootstrap.bootstrap(); }

    @Test
    void isolation_uses_a_single_full_size_fill_behind_each_icon_even_when_focused() throws Exception {
        var state = InputIsolationMenuState.forPort(null);
        var button = new RecordingButton(state);
        for (boolean focused : List.of(false, true)) {
            button.setFocused(focused);
            for (boolean enabled : List.of(false, true)) {
                state.dataSlot().set(enabled ? 3 : 1);
                button.updateState(state, false);
                var graphics = graphics();
                button.extractContents(graphics, 0, 0, 0);
                assertThat(graphics.events).containsExactly(enabled ? 0xFF2E7D32 : 0xFF9A9FB4,
                        MMCR.id(enabled ? "textures/gui/button/isolation.png" : "textures/gui/button/no_isolation.png"));
            }
        }
    }

    @Test
    void structure_check_keeps_a_flat_gray_background_for_both_icons() throws Exception {
        var button = new StyledButton.FlatIcon(5, 7, Component.empty(), ignored -> {});
        button.setFocused(true);
        for (boolean formed : List.of(false, true)) {
            var icon = MachineControllerScreen.structureCheckIcon(formed);
            button.setIcon(icon);
            var graphics = graphics();
            button.extractContents(graphics, 0, 0, 0);
            assertThat(graphics.events).containsExactly(0xFF9A9FB4, icon);
        }
    }

    @Test
    void visibility_icon_and_tooltip_follow_support_and_confirmed_local_or_full_state() throws Exception {
        var state = InputIsolationMenuState.forPort(null);
        var button = new RecordingButton(state);
        button.updateState(state, false);
        assertThat(button.visible).isFalse();
        assertThat(button.active).isFalse();
        state.dataSlot().set(1);
        button.updateState(state, false);
        assertThat(button.visible).isTrue();
        assertThat(button.active).isTrue();
        assertThat(button).extracting("icon").isEqualTo(MMCR.id("textures/gui/button/no_isolation.png"));
        assertThat(tooltipMessage(button)).isEqualTo(Component.translatable("mmcr.input_isolation.port.tooltip",
                Component.translatable("mmcr.input_isolation.port.disabled",
                        Component.translatable("mmcr.input_isolation.disabled").withStyle(ChatFormatting.RED))));
        state.dataSlot().set(3);
        button.updateState(state, false);
        assertThat(button).extracting("icon").isEqualTo(MMCR.id("textures/gui/button/isolation.png"));
        assertThat(tooltipMessage(button)).isEqualTo(Component.translatable("mmcr.input_isolation.port.tooltip",
                Component.translatable("mmcr.input_isolation.port.enabled",
                        Component.translatable("mmcr.input_isolation.enabled").withStyle(ChatFormatting.GREEN))));
        button.updateState(state, true);
        assertThat(button).extracting("icon").isEqualTo(MMCR.id("textures/gui/button/isolation.png"));
        assertThat(tooltipMessage(button)).isEqualTo(Component.translatable("mmcr.input_isolation.full.tooltip",
                Component.translatable("mmcr.input_isolation.full.enabled",
                        Component.translatable("mmcr.input_isolation.enabled").withStyle(ChatFormatting.GREEN))));
        state.dataSlot().set(1);
        button.updateState(state, true);
        assertThat(button).extracting("icon").isEqualTo(MMCR.id("textures/gui/button/no_isolation.png"));
        assertThat(tooltipMessage(button)).isEqualTo(Component.translatable("mmcr.input_isolation.full.tooltip",
                Component.translatable("mmcr.input_isolation.full.disabled",
                        Component.translatable("mmcr.input_isolation.disabled").withStyle(ChatFormatting.RED))));
    }

    private static Component tooltipMessage(RecordingButton button) throws Exception {
        Field message = Tooltip.class.getDeclaredField("message");
        message.setAccessible(true);
        return (Component) message.get(button.lastTooltip);
    }

    private static RecordingGraphics graphics() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var graphics = (RecordingGraphics) ((Unsafe) field.get(null)).allocateInstance(RecordingGraphics.class);
        graphics.events = new ArrayList<>();
        return graphics;
    }

    /** @author howxu <dev@howxu.cn> */
    private static final class RecordingButton extends IsolationToggleButton {
        private Tooltip lastTooltip;
        private RecordingButton(InputIsolationMenuState state) {
            super(5, 7, Component.empty(), state::enabled, ignored -> {});
        }
        @Override public void setTooltip(Tooltip tooltip) {
            super.setTooltip(tooltip);
            lastTooltip = tooltip;
        }
    }

    /** @author howxu <dev@howxu.cn> */
    private static final class RecordingGraphics extends GuiGraphicsExtractor {
        private List<Object> events;
        private RecordingGraphics() { super(null, null, 0, 0); }
        @Override public void fill(int x0, int y0, int x1, int y1, int color) {
            assertThat(new int[]{x0, y0, x1, y1}).containsExactly(5, 7, 21, 23);
            events.add(color);
        }
        @Override public void blit(RenderPipeline pipeline, Identifier texture, int x, int y, float u, float v,
                                   int width, int height, int srcWidth, int srcHeight, int textureWidth, int textureHeight) {
            events.add(texture);
        }
    }
}
