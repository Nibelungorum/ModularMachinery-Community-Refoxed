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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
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

    /** Validated remembered candidate for a new request, never an automatic restart. */
    public @Nullable MachineRecipe cachedPatternRecipe(ResourceLocation recipeId) {
        if (lastRecipe == null || !lastRecipe.id().equals(recipeId)) return null;
        resolveCurrentLastRecipe(List.of(lastRecipe));
        return lastRecipe;
    }

    public void savePatternMemory(CompoundTag output, HolderLookup.Provider registries) {
        output.putBoolean("requires_pattern_request", lastRecipeRequiresPatternRequest);
        if (lastRecipe != null) MachineRecipe.CODEC.codec()
                .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), lastRecipe)
                .result().ifPresent(tag -> output.put("recipe", tag));
    }

    public void loadPatternMemory(CompoundTag input, HolderLookup.Provider registries) {
        clearLastRecipe();
        if (!input.contains("recipe")) return;
        MachineRecipe saved = MachineRecipe.CODEC.codec()
                .parse(registries.createSerializationContext(NbtOps.INSTANCE), input.get("recipe")).result().orElse(null);
        if (saved == null || !recipeBelongsToCurrentMachine(saved)) return;
        MachineRecipe current = currentRecipeCatalog().recipes().stream()
                .filter(recipe -> recipe.id().equals(saved.id())).findFirst().orElse(null);
        if (current == null || !ActiveMachineRecipe.sameDefinition(saved, current, registryAccess())) return;
        lastRecipe = current;
        lastRecipeCatalogVersion = currentRecipeCatalog().version();
        lastRecipeRequiresPatternRequest = input.getBoolean("requires_pattern_request");
    }

    @Override
    protected void onDiscardedForRecipePoolChange() {
        clearLastRecipe();
    }

    private boolean recipeBelongsToCurrentMachine(MachineRecipe recipe) {
        ResourceLocation recipePoolId = controller.currentRecipePoolId();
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
