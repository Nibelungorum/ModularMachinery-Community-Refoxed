package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeSearchResult;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Scheduling and event adapter for one crafting runtime.
 *
 * @author howxu <dev@howxu.cn>
 */
public abstract class RecipeThread {
    public enum Status { IDLE, WORKING, WAITING, FAILED }

    protected final MachineControllerBlockEntity controller;
    protected final CraftingRuntime runtime;
    private @Nullable Start pending;

    private record Start(MachineRecipe recipe, ControllerRuntimeSnapshot snapshot, long catalog,
                         long lifecycle, StructureClaimRegistry.ResourceDomain domain, long isolation,
                         InputRoutingFacet routing) { }

    protected RecipeThread(MachineControllerBlockEntity controller) {
        this(controller, new CraftingRuntime(controller, controller.componentRuntime()));
    }

    protected RecipeThread(MachineControllerBlockEntity controller, CraftingRuntime runtime) {
        if (controller == null) throw new IllegalArgumentException("controller must not be null");
        if (runtime == null) throw new IllegalArgumentException("runtime must not be null");
        this.controller = controller;
        this.runtime = runtime;
        runtime.bindSlot(this);
    }

    public void submitCandidate(RecipeSearchResult candidate, long maximum, Consumer<Boolean> completion) {
        submit(candidate.recipe(), maximum, candidate.planningResult().plan().inputScope(), completion);
    }

    public void submit(MachineRecipe next, long maximum, @Nullable InputScope scope, Consumer<Boolean> completion) {
        if (!isIdle() || !isStartCandidateEligible(next)) { completion.accept(false); return; }
        var start = new Start(next, controller.executionRuntimeSnapshot(), currentCatalogVersion(),
                controller.lifecycleEpoch(), controller.resourceDomain(), controller.componentRuntime().inputIsolationChangeVersion(),
                controller.componentRuntime().inputRouting());
        pending = start;
        controller.recipeRuntime().updateSlot(runtime, next.id());
        try {
            runtime.submitCandidate(next, maximum, scope, () -> current(start),
                    paid -> settle(start, paid, completion));
        } catch (RuntimeException exception) {
            MMCR.LOG.warn("Recipe start failed: controller={} lane={}", controller.getBlockPos(), laneId(), exception);
            if (pending == start) settle(start, runtime.active() && runtime.recipe() == next, completion);
        }
    }

    private void settle(Start start, boolean paid, Consumer<Boolean> completion) {
        if (pending != start) { completion.accept(false); return; }
        pending = null;
        try {
            if (paid) onStarted();
        } finally {
            controller.recipeRuntime().updateSlot(runtime, runtime.active() ? runtime.recipe().id() : runtime.pendingPatternRecipeId());
            controller.syncRecipeRuntimeFailure(runtime);
            completion.accept(paid);
        }
    }

    private boolean current(Start start) {
        if (pending != start || controller.isRemoved() || controller.isRedstonePaused()
                || start.lifecycle() != controller.lifecycleEpoch() || start.catalog() != currentCatalogVersion()
                || !Objects.equals(start.domain(), controller.resourceDomain()) || !isStartCandidateEligible(start.recipe())
                || controller.getLevel() instanceof ServerLevel level && !controller.recipeExecutionEligible(level)) return false;
        var snapshot = controller.executionRuntimeSnapshot();
        var expected = start.snapshot();
        return snapshot.structure().formed() && snapshot.structure().structureAreaLoaded()
                && snapshot.structure().version() == expected.structure().version()
                && snapshot.capabilityVersion() == expected.capabilityVersion()
                && snapshot.modifierVersion() == expected.modifierVersion()
                && (snapshot.stateVersion() == expected.stateVersion() || restoredInputRouting(start, snapshot))
                && snapshot.upgradeContentRevision() == expected.upgradeContentRevision();
    }

    private boolean restoredInputRouting(Start start, ControllerRuntimeSnapshot current) {
        var components = controller.componentRuntime();
        var routing = components.inputRouting();
        return current.stateVersion() - start.snapshot().stateVersion() == components.inputIsolationChangeVersion() - start.isolation()
                && routing.inputPorts().equals(start.routing().inputPorts()) && routing.sources().equals(start.routing().sources());
    }

    protected boolean isStartCandidateEligible(MachineRecipe recipe) {
        ResourceLocation pool = controller.currentRecipePoolId();
        return pool != null && pool.equals(recipe.recipePoolId());
    }

    private long currentCatalogVersion() { return RecipeRegistry.catalogForPool(controller.currentRecipePoolId()).version(); }

    public void invalidate() {
        cancelAsyncState();
        runtime.invalidate();
        clearLaneScreenText();
        onDiscardedForRecipePoolChange();
    }

    public void cancelAsyncState() {
        if (pending == null) return;
        pending = null;
        runtime.cancelUnpaidCandidate();
        controller.recipeRuntime().updateSlot(runtime, runtime.active() ? runtime.recipe().id() : null);
    }

    public void discardForRecipePoolChange() { invalidate(); }
    protected void onDiscardedForRecipePoolChange() { }
    public void invalidateForSmartInterfaceChange() {
        runtime.invalidateForSmartInterfaceChange();
        if (!runtime.active()) { cancelAsyncState(); clearLaneScreenText(); }
    }
    protected abstract void onStarted();
    protected void clearLaneScreenText() { controller.clearRecipeScreenText(laneId()); }
    protected String laneId() { return "base"; }
    public final String asyncLaneId() { return laneId(); }

    public Status getStatus() {
        if (runtime.active()) return runtime.failure() != null ? Status.WAITING : Status.WORKING;
        return runtime.failure() == null ? Status.IDLE : Status.FAILED;
    }
    public boolean isIdle() { return pending == null && !runtime.active(); }
    public boolean isStartPending() { return pending != null; }
    public @Nullable MachineRecipe getPendingStartRecipe() { return pending == null ? null : pending.recipe(); }
    public long usedParallelism() { return runtime.parallelism(); }
    public CraftingRuntime runtime() { return runtime; }

}
