package cn.howxu.mmcr.compat.jei.screen;

import cn.howxu.mmcr.client.gui.AbstractScrollableTextScreen;
import cn.howxu.mmcr.client.gui.BlueprintScreen;
import cn.howxu.mmcr.client.gui.RecipePoolScreen;
import mezz.jei.api.registration.IGuiHandlerRegistration;

/** Connects MMCR screens to JEI's ingredient sidebar and recipe navigation.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class JeiScreenHandlers {
    private JeiScreenHandlers() {}

    public static void register(IGuiHandlerRegistration registration) {
        registration.addGenericGuiContainerHandler(AbstractScrollableTextScreen.class, new SidebarGuiHandler());
        registration.addGuiScreenHandler(BlueprintScreen.class, new BlueprintScreenJeiHandler());
        registration.addGuiScreenHandler(RecipePoolScreen.class, screen -> new ScreenProperties(screen, screen.guiBounds()));
    }
}
