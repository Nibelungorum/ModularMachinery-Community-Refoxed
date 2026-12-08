package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import net.minecraft.resources.ResourceLocation;
import java.util.Set;
import java.util.function.Function;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Server-side capture protocol for immutable, non-scalar worker budgets.
 * @author howxu <dev@howxu.cn>
 */
public interface ConditionCapture extends MachineRequirement, RecipeSearchInput {
    @Override default boolean participatesInSearch() { return io().isInput() && execution().recordsStartPayment(); }
    @Override default RecipeSearchInput searchInput() { return this; }
    @Override default boolean supportsSnapshot(MachineRequirement requirement, MachineCapability port, AsyncCapabilitySnapshot snapshot) {
        return supportsPort(port, snapshot);
    }
    @Override default RecipeSearchSnapshot.Rule captureInput(int index, MachineRequirement requirement, List<Integer> matching, Capture capture) {
        return captureRule(index, false, matching, capture.conditions());
    }
    @Override default AsyncRequirementPlanner.Requirement prepareCommit(int index, MachineRequirement requirement,
            long parallelism, Function<ResourceLocation, Set<AsyncResourceValue>> inputs) { return commitRequest(index, parallelism); }
    boolean searchAvailable();
    default AsyncRequirementPlanner.Requirement commitRequest(int index, long parallelism) { return null; }
    default boolean matchesPort(MachineCapability port) { return true; }
    boolean supportsPort(MachineCapability port, AsyncCapabilitySnapshot value);
    RecipeSearchSnapshot.Rule captureRule(int index, boolean partial, List<Integer> matching, Ports ports);

    final class Ports {
        private final List<MachineCapability> capabilities;
        private final Map<Object, Integer> identities = new IdentityHashMap<>();
        private final Map<Class<?>, Map<Integer, Object>> snapshots = new HashMap<>();
        private final Map<Integer, AsyncCapabilitySnapshot> values;
        Ports(List<MachineCapability> capabilities, Map<Integer, AsyncCapabilitySnapshot> values) {
            this.capabilities = capabilities;
            this.values = values;
        }
        public AsyncCapabilitySnapshot value(int index) { return values.get(index); }
        public MachineCapability get(int index) { return capabilities.get(index); }
        public int identity(Object identity) { return identities.computeIfAbsent(identity, ignored -> identities.size()); }
        public <T> T snapshot(Class<T> type, int index, Supplier<T> capture) {
            return type.cast(snapshots.computeIfAbsent(type, ignored -> new HashMap<>()).computeIfAbsent(index, ignored -> capture.get()));
        }
    }
}
