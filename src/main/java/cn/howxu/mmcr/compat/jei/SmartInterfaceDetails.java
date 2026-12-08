package cn.howxu.mmcr.compat.jei;

import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.SmartInterfaceRequirement;
import net.minecraft.network.chat.Component;

/** Supplies the dedicated smart-interface range widget.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class SmartInterfaceDetails implements RecipeDetails {
    @Override public boolean handles(MachineRequirement value) { return value instanceof SmartInterfaceRequirement; }
    @Override public int order() { return 0; }
    @Override public void collect(MachineRequirement value, MachineRecipeDisplay.Parts parts) {
        var requirement = (SmartInterfaceRequirement) value;
        var type = Component.translatable("mmcr.smart_interface.type." + requirement.interfaceType());
        String min = Float.toString(requirement.minValue());
        String range = Float.compare(requirement.minValue(), requirement.maxValue()) == 0 ? min
                : "[" + min + ", " + requirement.maxValue() + "]";
        boolean input = requirement.io().isInput();
        var tooltip = Component.translatable(input ? "jei.mmcr.smart_interface.requirement.input"
                : "jei.mmcr.smart_interface.requirement.output", type, range);
        (input ? parts.smartInputs : parts.smartOutputs).add(new MachineRecipeDisplay.SmartInterfaceDisplay(type, range, input, tooltip));
    }
}
