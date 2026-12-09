package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.recipe.CraftingContext;

/** A continuous condition that can wake a paid process when its validity changes.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface WatchedCondition extends MachineRequirement {
    /** Subscribe to threshold crossings for this execution; return the action that removes the subscription. */
    Runnable watch(CraftingContext context, Runnable changed);
}
