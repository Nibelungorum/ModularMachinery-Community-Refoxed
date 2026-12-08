package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.OutputExpectation;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport.Sampling;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.DoubleSupplier;

/** Quantities keyed by finish-rule index, not by physical slot. No output store is read while pricing.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class FrozenFinishBatch extends Sampling {
    private final long[] amounts;

    public FrozenFinishBatch(long[] amounts) { this.amounts = amounts.clone(); }
    public long[] amounts() { return amounts.clone(); }

    public static FrozenFinishBatch price(List<MachineRequirement> finish, long parallelism, DoubleSupplier random) {
        long[] amounts = new long[finish.size()];
        for (int i = 0; i < amounts.length; i++) {
            MachineOutput output = OutputRegistry.fromRequirement(finish.get(i));
            amounts[i] = output == null ? -1 : OutputExpectation.sample(output.chance(), random)
                    .amount(MachineOutput.scaledAmount(output), parallelism);
        }
        return new FrozenFinishBatch(amounts);
    }

    @Nullable FinishOutputAmount at(int index) {
        return index >= 0 && index < amounts.length && amounts[index] >= 0 ? new Fixed(amounts[index]) : null;
    }

    private record Fixed(long total) implements FinishOutputAmount {
        public long amount(long perCraft, long parallelism) { return total; }
        public long maximum(long perCraft, long requested, long capacity, boolean partial) {
            return total <= capacity || partial && capacity > 0 ? requested : 0;
        }
    }
}
