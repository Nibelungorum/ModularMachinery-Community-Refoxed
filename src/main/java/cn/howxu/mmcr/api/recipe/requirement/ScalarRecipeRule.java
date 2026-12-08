package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilityRequest;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.RecipeSearchInput;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.ResourceLocation;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.Objects;

/** Value-only description of a scalar requirement. Rate-limited IO and stored quantities have distinct budgets.
 * @author howxu <dev@howxu.cn>
 */
public record ScalarRecipeRule(ResourceLocation capability, long amount, float outputChance, float consumeChance,
                               boolean rateLimited, ResourceLocation failure, boolean supportsCommit) implements RecipeSearchInput {
    @Override public boolean collectDescriptorFamilies(MachineRequirement requirement, Set<ResourceLocation> families) { return true; }
    @Override public boolean availableFor(MachineRequirement requirement) { return requirement.derivationVersion() != null; }
    @Override public boolean supportsSnapshot(MachineRequirement requirement, MachineCapability port, AsyncCapabilitySnapshot snapshot) {
        return snapshot instanceof AsyncCapabilitySnapshot.Scalar value && capability.equals(value.capabilityId())
                && requirement.acceptsScalarPort(port);
    }
    @Override public RecipeSearchSnapshot.Rule captureInput(int index, MachineRequirement requirement, List<Integer> matching, Capture capture) {
        return capture.scalar(index, requirement, this, matching);
    }
    @Override public AsyncRequirementPlanner.Requirement prepareCommit(int index, MachineRequirement requirement,
            long parallelism, Function<ResourceLocation, Set<AsyncResourceValue>> inputs) {
        boolean insert = !requirement.io().isInput();
        if (!supportsCommit || amount <= 0L || (insert ? outputChance : consumeChance) != 1F) return null;
        long total = RequirementHandlerSupport.scaled(amount, parallelism);
        return new AsyncRequirementPlanner.Requirement(index, total, insert ? IOType.OUTPUT : IOType.INPUT,
                List.of(new AsyncCapabilityRequest.Scalar(capability, parallelism, total, insert)));
    }

    public ScalarRecipeRule {
        Objects.requireNonNull(capability);
        Objects.requireNonNull(failure);
        if (amount < 0 || !Float.isFinite(outputChance) || !Float.isFinite(consumeChance)
                || outputChance < 0F || outputChance > 1F || consumeChance < 0F || consumeChance > 1F)
            throw new IllegalArgumentException("Invalid scalar planning rule");
    }
}
