package cn.howxu.mmcr.api.recipe.requirement;

/** FE rate for execution and presentation. The registered handler decides whether prefetch is available.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface RecipeEnergyRate extends MachineRequirement {
    long fePerTick();
    @Override default boolean participatesInSearch() { return false; }
    @Override default boolean preflightInput() { return io().isInput(); }
    @Override default boolean displaysIngredientSlot() { return false; }
}
