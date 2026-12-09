package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;
import java.util.List;
import java.util.Map;

/** Formed-machine predicate: checked against the structure, never paid or polled as port IO.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface StructureCondition extends MachineRequirement {
    @Override default boolean countsForSpecificity() { return false; }
    @Override default boolean displaysIngredientSlot() { return false; }
    @Override default boolean participatesInSearch() { return false; } // firstFailure checks it directly, without ports.
    default void validateReferences(Identifier recipeId, Map<Identifier, MachineLevel> levels) {}
    @Nullable FailureReason checkStructure(ControllerRuntimeSnapshot snapshot);
    default int checkOrder(boolean discovery) { return 0; }
    /** Non-null for conditions reported before live IO planning, with their own trace and details. */
    default @Nullable FailurePhase preflightPhase() { return null; }
    default Map<String, String> failureDetails(ControllerRuntimeSnapshot snapshot) { return Map.of(); }

    record Rejection(FailureReason reason, FailurePhase phase) {}

    static @Nullable Rejection firstFailure(ControllerRuntimeSnapshot snapshot, List<MachineRequirement> requirements,
                                            boolean discovery) {
        Rejection failure = null;
        int order = Integer.MAX_VALUE;
        for (var requirement : requirements) {
            if (!(requirement instanceof StructureCondition condition)) continue;
            int priority = condition.checkOrder(discovery);
            if (failure != null && priority >= order) continue;
            var reason = condition.checkStructure(snapshot);
            if (reason != null) {
                var phase = condition.preflightPhase();
                failure = new Rejection(reason, phase == null ? FailurePhase.RECIPE_SEARCH : phase);
                order = priority;
            }
        }
        return failure;
    }
}
