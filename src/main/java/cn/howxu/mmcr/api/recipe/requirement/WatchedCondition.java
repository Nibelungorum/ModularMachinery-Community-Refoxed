package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.plan.LaneReservations;
import cn.howxu.mmcr.api.capability.status.FailureReason;

/** A retained condition can wake its own lane instead of being checked every tick.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface WatchedCondition {
    void watch(LaneReservations owner, Runnable changed);
    boolean retainsInputOn(FailureReason reason);
}
