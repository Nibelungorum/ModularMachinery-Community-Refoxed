package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;

/** An unpaid simulation can size its output; an admitted batch delivers only its fixed amount.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface FinishOutputAmount {
    long amount(long perCraft, long parallelism);
    long maximum(long perCraft, long requested, long capacity, boolean partial);

    static FinishOutputAmount forRequirement(float chance, PlanningContext context) {
        if (context.sampling() instanceof FrozenFinishBatch batch) {
            var fixed = batch.at(context.requirementIndex());
            if (fixed != null) return fixed;
        }
        return RequirementHandlerSupport.outputExpectation(chance, context);
    }
}
