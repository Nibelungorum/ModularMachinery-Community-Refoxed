package cn.howxu.mmcr.api.machine.definition;

import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;

import java.util.AbstractList;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.Objects;

/**
 * Context supplied before a recipe's per-tick input plan.
 *
 * @author howxu <dev@howxu.cn>
 */
public record RecipeTickContext(MachineBehaviorContext machineContext, MachineRecipe recipe, int currentTick,
                                int totalTick, long parallelism, List<MachineRequirement> requirements,
                                List<MachineOutput> outputs, CapabilitySnapshot capabilitySnapshot) {
    public RecipeTickContext(MachineRecipe recipe, int currentTick, int totalTick, long parallelism) {
        this(MachineBehaviorContext.empty(), recipe,
                currentTick, totalTick, parallelism,
                MachineRequirement.copyList(recipe.runtimeRequirements()), recipe.runtimeMachineOutputs(),
                new CapabilitySnapshot(List.of()));
    }

    public RecipeTickContext(MachineBehaviorContext machineContext, MachineRecipe recipe, int currentTick,
                             int totalTick, long parallelism,
                             List<MachineRequirement> requirements,
                             List<MachineOutput> outputs) {
        this(machineContext, recipe, currentTick, totalTick, parallelism, requirements, outputs,
                new CapabilitySnapshot(List.of()));
    }

    public RecipeTickContext(MachineBehaviorContext machineContext, MachineRecipe recipe, int currentTick,
                             int totalTick, long parallelism,
                             List<MachineRequirement> requirements,
                             List<MachineOutput> outputs, CapabilitySnapshot capabilitySnapshot) {
        this.machineContext = Objects.requireNonNull(machineContext, "machineContext");
        this.recipe = Objects.requireNonNull(recipe, "recipe");
        if (currentTick < 0) throw new IllegalArgumentException("currentTick must not be negative");
        if (totalTick <= 0) throw new IllegalArgumentException("totalTick must be positive");
        if (parallelism <= 0) throw new IllegalArgumentException("parallelism must be positive");
        this.currentTick = currentTick;
        this.totalTick = totalTick;
        this.parallelism = parallelism;
        this.requirements = Collections.unmodifiableList(readOnlyRequirements(requirements));
        this.outputs = Collections.unmodifiableList(readOnlyOutputs(outputs));
        this.capabilitySnapshot = Objects.requireNonNull(capabilitySnapshot, "capabilitySnapshot");
    }
    public static List<MachineRequirement> readOnlyRequirements(List<MachineRequirement> values) {
        return values instanceof FrozenValues<?> ? values : new FrozenValues<>(MachineRequirement.copyList(values), MachineRequirement::copyOf);
    }

    public static List<MachineOutput> readOnlyOutputs(List<MachineOutput> values) {
        return values instanceof FrozenValues<?> ? values : new FrozenValues<>(MachineOutput.copyList(values), MachineOutput::copyOf);
    }

    private static final class FrozenValues<T> extends AbstractList<T> {
        private final List<T> values;
        private final UnaryOperator<T> copy;
        FrozenValues(List<T> values, UnaryOperator<T> copy) { this.values = values; this.copy = copy; }
        @Override public T get(int index) { return copy.apply(values.get(index)); }
        @Override public int size() { return values.size(); }
    }
}
