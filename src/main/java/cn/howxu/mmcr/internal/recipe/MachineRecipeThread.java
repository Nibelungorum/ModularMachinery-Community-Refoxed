package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.recipe.ActiveMachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipeCatalog;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Recipe thread used by a normal machine controller.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class MachineRecipeThread extends RecipeThread {
    private final boolean controlsControllerRuntime;
    private @Nullable MachineRecipe lastRecipe;
    private long lastRecipeCatalogVersion = Long.MIN_VALUE;
    private boolean lastRecipeRequiresPatternRequest;
    public MachineRecipeThread(MachineControllerBlockEntity controller) {
        super(controller);
        controlsControllerRuntime = false;
    }

    public MachineRecipeThread(MachineControllerBlockEntity controller, CraftingRuntime runtime) {
        super(controller, runtime);
        controlsControllerRuntime = true;
    }

    @Override
    protected void onStarted() {
        rememberRecipe();
        if (controlsControllerRuntime) controller.onNormalRecipeThreadStarted();
    }

    public void rememberStartedRecipe() {
        if (runtime.recipe() == null) return;
        rememberRecipe();
    }

    private void rememberRecipe() {
        MachineRecipe recipe = runtime.recipe();
        if (recipe == null) return;
        lastRecipe = recipe;
        lastRecipeCatalogVersion = currentRecipeCatalog().version();
        lastRecipeRequiresPatternRequest = runtime.requiresPatternRequest();
    }

    /** Validated lastRecipe lookup for a new external request, not an automatic restart. */
    public @Nullable MachineRecipe cachedPatternRecipe(Identifier recipeId) {
        if (lastRecipe == null || !lastRecipe.id().equals(recipeId)) return null;
        resolveCurrentLastRecipe(List.of(lastRecipe));
        return lastRecipe;
    }

    public void savePatternMemory(ValueOutput output) {
        output.putBoolean("requires_pattern_request", lastRecipeRequiresPatternRequest);
        if (lastRecipe != null) output.store("recipe", MachineRecipe.CODEC.codec(), lastRecipe);
    }

    public void loadPatternMemory(ValueInput input) {
        clearLastRecipe();
        MachineRecipe saved = input.read("recipe", MachineRecipe.CODEC.codec()).orElse(null);
        if (saved == null || !recipeBelongsToCurrentMachine(saved)) return;
        MachineRecipe current = currentRecipeCatalog().recipes().stream()
                .filter(recipe -> recipe.id().equals(saved.id())).findFirst().orElse(null);
        if (current == null || !ActiveMachineRecipe.sameDefinition(saved, current, registryAccess())) return;
        lastRecipe = current;
        lastRecipeCatalogVersion = currentRecipeCatalog().version();
        lastRecipeRequiresPatternRequest = input.getBooleanOr("requires_pattern_request", false);
    }

    @Override
    protected void onDiscardedForRecipePoolChange() {
        clearLastRecipe();
    }

    private boolean recipeBelongsToCurrentMachine(MachineRecipe recipe) {
        Identifier recipePoolId = controller.currentRecipePoolId();
        return recipePoolId != null && recipePoolId.equals(recipe.recipePoolId());
    }

    private Machine currentMachine() {
        ControllerRuntimeSnapshot snapshot = controller.currentRuntimeSnapshot();
        return snapshot.structure().machine() == null
                ? snapshot.structure().configuredMachine() : snapshot.structure().machine();
    }

    private MachineRecipeCatalog currentRecipeCatalog() {
        return RecipeRegistry.catalogForPool(controller.currentRecipePoolId());
    }

    private @Nullable MachineRecipe resolveCurrentLastRecipe(List<MachineRecipe> candidates) {
        if (lastRecipe == null) return null;
        if (!recipeBelongsToCurrentMachine(lastRecipe)) {
            clearLastRecipe();
            return null;
        }
        MachineRecipeCatalog catalog = currentRecipeCatalog();
        if (lastRecipeCatalogVersion != catalog.version()) {
            MachineRecipe current = catalog.recipes().stream()
                    .filter(recipe -> lastRecipe.id().equals(recipe.id())).findFirst().orElse(null);
            if (current == null || !ActiveMachineRecipe.sameDefinition(lastRecipe, current, registryAccess())) {
                clearLastRecipe();
                return null;
            }
            lastRecipe = current;
            lastRecipeCatalogVersion = catalog.version();
        }
        return candidates.contains(lastRecipe) ? lastRecipe : null;
    }

    private @Nullable HolderLookup.Provider registryAccess() {
        return controller.getLevel() == null ? null : controller.getLevel().registryAccess();
    }

    private void clearLastRecipe() {
        lastRecipe = null;
        lastRecipeCatalogVersion = Long.MIN_VALUE;
        lastRecipeRequiresPatternRequest = false;
    }
}
