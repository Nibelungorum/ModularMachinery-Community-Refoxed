package cn.howxu.mmcr.compat.jei;

import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RecipeEnergyRate;

/** Supplies the dedicated FE/t rows rather than a transferable ingredient.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class EnergyDetails implements RecipeDetails {
    @Override public boolean handles(MachineRequirement value) { return value instanceof RecipeEnergyRate; }
    @Override public int order() { return 0; }
    @Override public void collect(MachineRequirement value, MachineRecipeDisplay.Parts parts) {
        var rate = (RecipeEnergyRate) value;
        var ingredient = new EnergyIngredient(rate.fePerTick(), rate.io().isInput());
        (ingredient.input() ? parts.energyInputs : parts.energyOutputs).add(ingredient);
    }
}
