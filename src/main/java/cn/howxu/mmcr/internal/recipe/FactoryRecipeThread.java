package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.recipe.ActiveMachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipeCatalog;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.internal.runtime.ControllerScreenTextState;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Factory recipe thread with optional core-thread recipe filtering.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class FactoryRecipeThread extends RecipeThread {
    private final boolean coreThread;
    private final boolean baseThread;
    private final String threadName;
    private final String laneId;
    private final ControllerScreenTextState laneText;
    private final Set<MachineRecipe> recipeSet = new LinkedHashSet<>();
    private @Nullable MachineRecipe lastRecipe;
    private long lastRecipeCatalogVersion = Long.MIN_VALUE;
    private Predicate<MachineRecipe> startEligibility = recipe -> true;
    private long recipeSetVersion;
    private List<MachineRecipe> filteredCandidateSource = List.of();
    private long filteredCandidateCatalogVersion = Long.MIN_VALUE;
    private long filteredCandidateRecipeSetVersion = Long.MIN_VALUE;
    private List<MachineRecipe> filteredCandidates = List.of();
    private @Nullable ResourceLocation filteredCandidatePool;
    private final long suppliedCandidateCatalogVersion;
    private final @Nullable ResourceLocation suppliedCandidatePool;
    private boolean suppliedCandidateCatalogCurrent = true;
    private long sourceCatalogVersion = Long.MIN_VALUE;
    private Map<ResourceLocation, MachineRecipe> catalogSources = Map.of();
    private final Map<MachineRecipe, MachineRecipe> resolvedCandidateSources = new IdentityHashMap<>();

    private FactoryRecipeThread(MachineControllerBlockEntity controller,
                                  boolean coreThread, boolean baseThread, String threadName) {
        this(controller, coreThread, baseThread, threadName, null);
    }

    private FactoryRecipeThread(MachineControllerBlockEntity controller,
                                  boolean coreThread, boolean baseThread, String threadName,
                                  @Nullable String explicitLaneId) {
        super(controller);
        this.coreThread = coreThread;
        this.baseThread = baseThread;
        this.threadName = threadName == null ? "" : threadName;
        this.laneId = explicitLaneId != null && !explicitLaneId.isBlank() ? explicitLaneId
                : baseThread ? "base" : coreThread ? "core-" + this.threadName
                : this.threadName.startsWith("factory-") ? this.threadName : "factory";
        laneText = controller.recipeScreenText(laneId);
        this.runtime.setScreenText(laneText);
        suppliedCandidatePool = currentRecipePoolId();
        suppliedCandidateCatalogVersion = currentRecipeCatalog().version();
    }

    public static FactoryRecipeThread simple(MachineControllerBlockEntity controller) {
        return simple(controller, "factory");
    }

    public static FactoryRecipeThread simple(MachineControllerBlockEntity controller, String laneId) {
        return new FactoryRecipeThread(controller, false, false, laneId, laneId);
    }

    public static FactoryRecipeThread base(MachineControllerBlockEntity controller) {
        return new FactoryRecipeThread(controller, false, true, "", "base");
    }

    public static FactoryRecipeThread core(MachineControllerBlockEntity controller,
                                           String threadName, Set<MachineRecipe> recipes) {
        return core(controller, threadName, recipes, null);
    }

    public static FactoryRecipeThread core(MachineControllerBlockEntity controller,
                                           String threadName, Set<MachineRecipe> recipes,
                                           @Nullable String laneId) {
        FactoryRecipeThread thread = new FactoryRecipeThread(controller, true, false, threadName, laneId);
        thread.recipeSet.addAll(recipes == null ? Set.of() : recipes);
        return thread;
    }

    public Set<MachineRecipe> recipeSet() { return Set.copyOf(recipeSet); }
    public List<MachineRecipe> candidatesFor(List<MachineRecipe> candidates) {
        return candidatesFor(candidates, Long.MIN_VALUE);
    }

    public List<MachineRecipe> candidatesFor(List<MachineRecipe> candidates, long catalogVersion) {
        ResourceLocation pool = currentRecipePoolId();
        if (pool == null) return List.of();
        MachineRecipeCatalog catalog = currentRecipeCatalog();
        List<MachineRecipe> sources = candidates == null ? catalog.recipes() : candidates;
        // Validate actual ownership, not the caller's catalog hint; also observe mutable supplied lists.
        if (Objects.equals(filteredCandidatePool, pool) && filteredCandidateCatalogVersion == catalog.version()
                && filteredCandidateRecipeSetVersion == recipeSetVersion && sameSources(filteredCandidateSource, sources)) {
            return filteredCandidates;
        }
        Map<ResourceLocation, List<MachineRecipe>> allowed = new HashMap<>();
        if (coreThread) {
            for (MachineRecipe source : recipeSet) {
                MachineRecipe current = resolveSearchCandidate(source, catalog);
                if (current != null) allowed.computeIfAbsent(current.id(), ignored -> new ArrayList<>()).add(current);
            }
        }
        Map<ResourceLocation, List<MachineRecipe>> seen = new HashMap<>();
        List<MachineRecipe> resolved = new ArrayList<>();
        for (MachineRecipe source : sources) {
            if (source == null || !Objects.equals(pool, source.recipePoolId())) continue;
            MachineRecipe current = resolveSearchCandidate(source, catalog);
            if (current == null || containsDefinition(seen, current)) continue;
            seen.computeIfAbsent(current.id(), ignored -> new ArrayList<>()).add(current);
            if (!coreThread || containsDefinition(allowed, current)) resolved.add(current);
        }
        filteredCandidateSource = Collections.unmodifiableList(new ArrayList<>(sources));
        filteredCandidateCatalogVersion = catalog.version();
        filteredCandidateRecipeSetVersion = recipeSetVersion;
        filteredCandidatePool = pool;
        filteredCandidates = List.copyOf(resolved);
        return filteredCandidates;
    }

    private static boolean sameSources(List<MachineRecipe> first, List<MachineRecipe> second) {
        if (first.size() != second.size()) return false;
        for (int index = 0; index < first.size(); index++) if (first.get(index) != second.get(index)) return false;
        return true;
    }

    private static boolean containsDefinition(Map<ResourceLocation, List<MachineRecipe>> definitions, MachineRecipe recipe) {
        for (MachineRecipe existing : definitions.getOrDefault(recipe.id(), List.of())) {
            if (existing == recipe || existing.equals(recipe)) return true;
        }
        return false;
    }

    private @Nullable MachineRecipe resolveSearchCandidate(MachineRecipe source, MachineRecipeCatalog catalog) {
        if (catalog.version() != suppliedCandidateCatalogVersion) suppliedCandidateCatalogCurrent = false;
        if (sourceCatalogVersion != catalog.version()) {
            Map<ResourceLocation, MachineRecipe> sources = new HashMap<>();
            for (MachineRecipe recipe : catalog.recipes()) sources.put(recipe.id(), recipe);
            catalogSources = Map.copyOf(sources);
            resolvedCandidateSources.clear();
            sourceCatalogVersion = catalog.version();
        }
        MachineRecipe current = catalogSources.get(source.id());
        if (current == source) return source;
        if (current != null) {
            if (!resolvedCandidateSources.containsKey(source)) {
                resolvedCandidateSources.put(source,
                        ActiveMachineRecipe.sameDefinition(source, current, registryAccess()) ? current : null);
            }
            return resolvedCandidateSources.get(source);
        }
        return suppliedCandidateCatalogCurrent && catalog.version() == suppliedCandidateCatalogVersion
                && Objects.equals(currentRecipePoolId(), suppliedCandidatePool) ? source : null;
    }

    public void replaceRecipeSet(Set<MachineRecipe> recipes) {
        if (!coreThread) return;
        Set<MachineRecipe> replacement = recipes == null ? Set.of() : Set.copyOf(recipes);
        if (recipeSet.equals(replacement)) return;
        recipeSet.clear();
        recipeSet.addAll(replacement);
        recipeSetVersion++;
        if (lastRecipe != null && resolveCurrentLastRecipe(List.copyOf(replacement)) == null) clearLastRecipe();
    }

    public boolean isCoreThread() { return coreThread; }
    public @Nullable ResourceLocation lastRecipeId() { return lastRecipe == null ? null : lastRecipe.id(); }
    public boolean isBaseThread() { return baseThread; }
    public String threadName() { return threadName; }
    @Override protected void clearLaneScreenText() { laneText.clearLane(); }

    @Override public String laneId() { return laneId; }
    public long coreRecipeSetVersion() { return recipeSetVersion; }

    public void setStartEligibility(Predicate<MachineRecipe> eligibility) {
        startEligibility = Objects.requireNonNull(eligibility, "eligibility");
    }

    @Override
    protected boolean isStartCandidateEligible(MachineRecipe recipe) {
        return acceptsPatternRecipe(recipe) && startEligibility.test(recipe);
    }

    public boolean acceptsPatternRecipe(MachineRecipe recipe) {
        return super.isStartCandidateEligible(recipe)
                && candidatesFor(List.of(recipe)).contains(recipe)
                && AsyncRequirementPlanner.capturedRequirementFailure(controller.executionRuntimeSnapshot(), recipe) == null;
    }

    public boolean canStartPatternRecipe(MachineRecipe recipe) {
        return isStartCandidateEligible(recipe);
    }

    public @Nullable MachineRecipe cachedPatternRecipe(ResourceLocation recipeId) {
        if (lastRecipe == null || !lastRecipe.id().equals(recipeId)) return null;
        MachineRecipe current = resolveCurrentLastRecipe(candidatesFor(List.of(lastRecipe)));
        return current != null && isStartCandidateEligible(current) ? current : null;
    }

    public void rememberPatternStartedRecipe() {
        onStarted();
    }

    @Override protected void onStarted() {
        lastRecipe = runtime.recipe();
        lastRecipeCatalogVersion = currentRecipeCatalog().version();
        if (lastRecipeCatalogVersion != suppliedCandidateCatalogVersion) suppliedCandidateCatalogCurrent = false;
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

    private void clearLastRecipe() {
        lastRecipe = null;
        lastRecipeCatalogVersion = Long.MIN_VALUE;
    }

    public void rebindCurrentVersions() {
        if (lastRecipe != null && !recipeBelongsToCurrentMachine(lastRecipe)) clearLastRecipe();
        runtime.rebindCurrentVersions();
    }

    @Override protected void onDiscardedForRecipePoolChange() { clearLastRecipe(); }

    public void save(CompoundTag output, HolderLookup.Provider registries) {
        output.putBoolean("core", coreThread);
        output.putBoolean("base", baseThread);
        output.putString("name", threadName);
        output.putString("lane_id", laneId);
        output.putBoolean("has_last", lastRecipe != null);
        if (lastRecipe != null) {
            output.putString("last_recipe", lastRecipe.id().toString());
            MachineRecipe.CODEC.codec().encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), lastRecipe)
                    .result().ifPresent(tag -> output.put("last_recipe_definition", tag));
        }
        CompoundTag runtimeOutput = new CompoundTag();
        runtime.save(runtimeOutput, registries);
        output.put("runtime", runtimeOutput);
    }

    public static FactoryRecipeThread load(CompoundTag input, MachineControllerBlockEntity controller,
                                           HolderLookup.Provider registries) {
        return load(input, controller, registries, null);
    }

    public static FactoryRecipeThread load(CompoundTag input, MachineControllerBlockEntity controller,
                                           HolderLookup.Provider registries, @Nullable List<MachineRecipe> candidates) {
        return load(input, controller, registries, candidates, null);
    }

    public static FactoryRecipeThread load(CompoundTag input, MachineControllerBlockEntity controller,
                                            HolderLookup.Provider registries, @Nullable List<MachineRecipe> candidates,
                                            @Nullable String fallbackLaneId) {
        String persistedLaneId = input.getString("lane_id");
        String laneId = persistedLaneId.isBlank() ? fallbackLaneId : persistedLaneId;
        FactoryRecipeThread thread = new FactoryRecipeThread(controller,
                input.getBoolean("core"), input.getBoolean("base"), input.getString("name"), laneId);
        List<MachineRecipe> availableCandidates = candidatesForMachine(controller, candidates);
        if (thread.coreThread) thread.recipeSet.addAll(availableCandidates);
        if (input.getBoolean("has_last")) {
            String recipeName = input.getString("last_recipe");
            ResourceLocation recipeId = recipeName.isEmpty() ? null : ResourceLocation.parse(recipeName);
            thread.lastRecipe = recipeId == null ? null : availableCandidates.stream()
                    .filter(candidate -> candidate != null && recipeId.equals(candidate.id()))
                    .findFirst().orElse(null);
            MachineRecipe savedDefinition = input.contains("last_recipe_definition") ? MachineRecipe.CODEC.codec()
                    .parse(registries.createSerializationContext(NbtOps.INSTANCE), input.get("last_recipe_definition"))
                    .result().orElse(null) : null;
            if (input.contains("last_recipe_definition") && (savedDefinition == null || thread.lastRecipe != null
                    && !ActiveMachineRecipe.sameDefinition(savedDefinition, thread.lastRecipe, thread.registryAccess()))) {
                thread.lastRecipe = null;
            }
            if (thread.lastRecipe != null) {
                thread.lastRecipeCatalogVersion = thread.currentRecipeCatalog().version();
            }
        }
        thread.runtime.load(input.getCompound("runtime"), controller.resourceDomain(), registries);
        MachineRecipe activeRecipe = thread.runtime.recipe();
        if (activeRecipe != null) {
            MachineRecipe current = availableCandidates.stream()
                    .filter(candidate -> candidate != null && activeRecipe.id().equals(candidate.id()))
                    .findFirst().orElse(null);
            if (current == null || !ActiveMachineRecipe.sameDefinition(activeRecipe, current,
                    thread.registryAccess())) {
                thread.clearLastRecipe();
            } else {
                thread.lastRecipe = current;
                thread.lastRecipeCatalogVersion = thread.currentRecipeCatalog().version();
            }
        }
        return thread;
    }

    private static List<MachineRecipe> candidatesForMachine(MachineControllerBlockEntity controller,
                                                             @Nullable List<MachineRecipe> candidates) {
        ResourceLocation recipePoolId = controller.currentRecipePoolId();
        if (recipePoolId == null) return List.of();
        List<MachineRecipe> source = candidates == null
                ? RecipeRegistry.catalogForPool(recipePoolId).recipes() : candidates;
        return source.stream().filter(recipe -> recipe != null
                && recipePoolId.equals(recipe.recipePoolId())).toList();
    }

    private boolean recipeBelongsToCurrentMachine(MachineRecipe recipe) {
        ResourceLocation recipePoolId = currentRecipePoolId();
        return recipePoolId != null && recipePoolId.equals(recipe.recipePoolId());
    }

    private @Nullable ResourceLocation currentRecipePoolId() {
        return controller.currentRecipePoolId();
    }

    private MachineRecipeCatalog currentRecipeCatalog() {
        return RecipeRegistry.catalogForPool(currentRecipePoolId());
    }

    private @Nullable Machine currentMachine() {
        ControllerRuntimeSnapshot snapshot = controller.executionRuntimeSnapshot();
        return snapshot.structure().machine() == null
                ? snapshot.structure().configuredMachine() : snapshot.structure().machine();
    }

    private @Nullable HolderLookup.Provider registryAccess() {
        return controller.getLevel() == null ? null : controller.getLevel().registryAccess();
    }
}
