package cn.howxu.mmcr.api.recipe.requirement;

/** FE rate that can be supplied by a recipe-energy prefetch port instead of a live debit.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface RecipeEnergyRate extends MachineRequirement {
    long fePerTick();

    static boolean isInput(MachineRequirement value) { return value.io().isInput() && value instanceof RecipeEnergyRate; }
    @Override default boolean participatesInSearch() { return false; }
}
