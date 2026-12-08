package cn.howxu.mmcr.compat.create;

import cn.howxu.mmcr.api.capability.plan.LaneReservations;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.compat.create.StressFacet;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.compat.create.StressState;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.Collections;
import java.util.IdentityHashMap;

/** Persistent main-thread owner of one crafting lane's transient Create contributions.
 * @author howxu <dev@howxu.cn>
 */
public final class StressSession implements LaneReservations.Holding {
    private final List<Tracked> tracked = new ArrayList<>();
    private final Set<StressFacet> finishedOutputs = Collections.newSetFromMap(new IdentityHashMap<>());
    private Integer committingIndex;
    private boolean cancelled;
    private Runnable conditionChanged;
    private final Map<Integer, Double> minimumRpm = new HashMap<>();

    public void whenConditionChanges(Runnable listener) { conditionChanged = listener; }
    void setMinimumRpm(int index, double minimum) { minimumRpm.put(index, minimum); }

    public void rotationChanged(int index, StressState before, StressState after, boolean networkChanged) {
        if (conditionChanged == null || cancelled || !minimumRpm.containsKey(index)) return;
        double minimum = minimumRpm.get(index);
        if (networkChanged || satisfies(before, minimum) != satisfies(after, minimum)) conditionChanged.run();
    }

    private static boolean satisfies(StressState state, double minimum) {
        return state != null && state.connected() && !state.overstressed() && state.actualRpm() != 0
                && Math.abs(state.actualRpm()) >= minimum;
    }

    public boolean cancelled() { return cancelled; }

    /** Ends this owner identity before releases can reenter a replacement recipe. */
    public void cancel() {
        cancelled = true;
        conditionChanged = null;
        Set<StressFacet> facets = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Tracked value : tracked) facets.add(value.facet());
        facets.addAll(finishedOutputs);
        tracked.clear();
        finishedOutputs.clear();
        for (StressFacet facet : facets) {
            try {
                facet.release(this);
            } catch (RuntimeException exception) {
                MMCR.LOG.warn("Failed to cancel old recipe stress contribution", exception);
            }
        }
    }

    /** Native facets may trust the handler's aggregate network preflight during this main-thread batch. */
    public boolean committing(int requirementIndex) {
        return committingIndex != null && committingIndex == requirementIndex;
    }

    void beginCommit(int requirementIndex) {
        if (committingIndex != null) throw new IllegalStateException("Nested stress contribution commit");
        committingIndex = requirementIndex;
    }

    void endCommit() {
        committingIndex = null;
    }

    public void track(StressFacet facet, RecipeModifier.IOType io) {
        track(facet, -1, io);
    }

    public void track(StressFacet facet, int requirementIndex, RecipeModifier.IOType io) {
        Objects.requireNonNull(facet, "facet");
        Objects.requireNonNull(io, "io");
        if (io == RecipeModifier.IOType.OUTPUT) finishedOutputs.remove(facet);
        if (tracked.stream().noneMatch(value -> value.facet() == facet && value.index() == requirementIndex
                && value.io() == io)) tracked.add(new Tracked(facet, requirementIndex, io));
    }

    public List<StressFacet> facets(int requirementIndex) {
        return tracked.stream().filter(value -> value.index() == requirementIndex).map(Tracked::facet).toList();
    }

    /** Release an entire failed requirement without touching another index in this lane. */
    public void release(int requirementIndex) {
        for (Tracked value : List.copyOf(tracked)) {
            if (value.index() == requirementIndex) {
                value.facet().release(this, requirementIndex);
                tracked.removeIf(candidate -> candidate == value);
            }
        }
    }

    /** Remove superseded locations only after every new allocation has committed. */
    public void retain(int requirementIndex, List<StressFacet> retained) {
        for (Tracked value : List.copyOf(tracked)) {
            if (value.index() == requirementIndex && retained.stream().noneMatch(facet -> facet == value.facet())) {
                value.facet().release(this, requirementIndex);
                tracked.removeIf(candidate -> candidate == value);
            }
        }
    }

    public void releaseOutputs() {
        for (StressFacet facet : finishedOutputs) facet.release(this);
        finishedOutputs.clear();
        for (Tracked value : List.copyOf(tracked)) {
            if (value.io() != RecipeModifier.IOType.OUTPUT) continue;
            if (value.index() < 0) value.facet().release(this);
            else value.facet().release(this, value.index());
            tracked.removeIf(candidate -> candidate == value);
        }
    }

    public void releaseAll() {
        for (Tracked value : List.copyOf(tracked)) value.facet().release(this);
        for (StressFacet facet : finishedOutputs) facet.release(this);
        finishedOutputs.clear();
        tracked.clear();
    }

    public void onRecipeFinished() {
        for (Tracked value : List.copyOf(tracked)) {
            value.facet().onRecipeFinished(this);
            if (value.io() == RecipeModifier.IOType.OUTPUT) finishedOutputs.add(value.facet());
        }
        conditionChanged = null;
        minimumRpm.clear();
        // Keep output references so pause, failure and invalidation can also revoke coasting output.
        tracked.clear();
    }

    /** Indexed tracking keeps lifecycle cleanup separate from requirement reallocation.
     * @author howxu <dev@howxu.cn>
     */
    private record Tracked(StressFacet facet, int index, RecipeModifier.IOType io) {
    }
}
