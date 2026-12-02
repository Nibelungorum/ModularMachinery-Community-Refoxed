package cn.howxu.mmcr.api.recipe;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.registry.ModRecipeTypes;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.ListBuilder;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.RecordBuilder;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.mojang.datafixers.util.Pair;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.PlacementInfo;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeBookCategory;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.HashSet;
import java.util.Set;
import java.util.Objects;
import java.util.LinkedHashSet;
import java.util.stream.Stream;

public final class MachineRecipe implements Recipe<RecipeInput> {

    static final int MAX_LIST_ENTRIES = 4096;
    static final int MAX_CHILD_PAYLOAD = 1_000_000;

    /** Stored definitions and network snapshots preserve quotas of recipes constructed by integrations. */
    public static final MapCodec<MachineRecipe> CODEC = codec(Codec.INT.optionalFieldOf("max_threads", 1));
    static final MapCodec<MachineRecipe> DATAPACK_CODEC = codec(MapCodec.unit(1));

    private static MapCodec<MachineRecipe> codec(MapCodec<Integer> threads) {
        MapCodec<MachineRecipe> canonical = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Identifier.CODEC.optionalFieldOf("id", MMCR.id("generated_recipe")).forGetter(MachineRecipe::id),
                Identifier.CODEC.fieldOf("recipe_pool").forGetter(MachineRecipe::recipePoolId),
                Codec.INT.fieldOf("tick_time").forGetter(MachineRecipe::tickTime),
                boundedList(MachineOutput.CODEC, "outputs").optionalFieldOf("outputs", List.of()).forGetter(MachineRecipe::outputsWithoutDerivedRequirements),
                boundedList(RecipeModifier.CODEC, "modifiers").optionalFieldOf("modifiers", Collections.emptyList()).forGetter(MachineRecipe::modifiers),
                Codec.INT.optionalFieldOf("priority", 0).forGetter(MachineRecipe::priority),
                threads.forGetter(MachineRecipe::maxThreads),
                Codec.BOOL.optionalFieldOf("cancelIfPerTickFails", false).forGetter(MachineRecipe::doesCancelRecipeOnPerTickFailure),
                boundedList(MachineRequirement.CODEC, "requirements").fieldOf("requirements").forGetter(MachineRecipe::requirements),
                Codec.BOOL.optionalFieldOf("parallelized", false).forGetter(MachineRecipe::isParallelized),
                Codec.BOOL.optionalFieldOf("allow_partial_outputs", false).forGetter(MachineRecipe::allowPartialOutputs),
                boundedList(Identifier.CODEC, "required_host_ids").xmap(MachineRecipe::copyHostIds, List::copyOf)
                .optionalFieldOf("required_host_ids", Set.of()).forGetter(MachineRecipe::requiredHostIds)
        ).apply(instance, MachineRecipe::create));

        return new MapCodec<>() {
            @Override
            public <T> DataResult<MachineRecipe> decode(DynamicOps<T> ops, MapLike<T> input) {
                if (input.get("machine") != null) {
                    return DataResult.error(() -> "Legacy field 'machine' is not supported; use 'recipe_pool'");
                }
                if (input.get("level_requirements") != null) {
                    return DataResult.error(() -> "Legacy field 'level_requirements' is not supported; use 'requirements'");
                }
                return canonical.decode(ops, input);
            }

            @Override
            public <T> RecordBuilder<T> encode(MachineRecipe input, DynamicOps<T> ops, RecordBuilder<T> prefix) {
                return canonical.encode(input, ops, prefix);
            }

            @Override
            public <T> Stream<T> keys(DynamicOps<T> ops) {
                return canonical.keys(ops);
            }
        };
    }

    private final Identifier id;
    private final Identifier recipePoolId;
    private final int tickTime;
    private final List<MachineRequirement> requirements;
    private volatile List<StageRequirement> cachedStageRequirements;
    private final int inputRequirementCount;
    private final List<MachineOutput> outputs;
    private final List<RecipeModifier> modifiers;
    private final int priority;
    private final int maxThreads;
    private final boolean cancelRecipeOnPerTickFailure;
    private final boolean parallelized;
    private final boolean allowPartialOutputs;
    private final Set<Identifier> requiredHostIds;

    public MachineRecipe(Identifier id,
                           Identifier recipePoolId,
                           int tickTime,
                           List<MachineRequirement> requirements,
                          List<MachineOutput> outputs,
                          List<RecipeModifier> modifiers,
                          int priority,
                          int maxThreads,
                           boolean cancelRecipeOnPerTickFailure,
                           boolean parallelized,
                           boolean allowPartialOutputs,
                          Set<Identifier> requiredHostIds) {
        if (id == null) {
            throw new IllegalArgumentException("Recipe id must not be null");
        }
        if (recipePoolId == null) {
            throw new IllegalArgumentException("Recipe recipePoolId must not be null");
        }
        if (tickTime < 1) {
            throw new IllegalArgumentException("Recipe tick time must be >= 1");
        }
        this.id = id;
        this.recipePoolId = recipePoolId;
        this.tickTime = tickTime;
        this.requirements = MachineRequirement.copyList(requirements == null ? List.of() : requirements);
        this.inputRequirementCount = countInputs(this.requirements);
        validateLevelRequirements(this.requirements);
        this.outputs = MachineOutput.copyList(outputs == null ? List.of() : outputs);
        validateRecipe(runtimeRequirementSource());
        this.modifiers = modifiers == null ? Collections.emptyList() : List.copyOf(modifiers);
        this.priority = priority;
        this.maxThreads = maxThreads;
        this.cancelRecipeOnPerTickFailure = cancelRecipeOnPerTickFailure;
        this.parallelized = parallelized;
        this.allowPartialOutputs = allowPartialOutputs;
        this.requiredHostIds = copyHostIds(requiredHostIds);
    }

    private MachineRecipe(MachineRecipe recipe, List<MachineOutput> additionalOutputs) {
        this.id = recipe.id;
        this.recipePoolId = recipe.recipePoolId;
        this.tickTime = recipe.tickTime;
        this.modifiers = recipe.modifiers;
        this.priority = recipe.priority;
        this.maxThreads = recipe.maxThreads;
        this.cancelRecipeOnPerTickFailure = recipe.cancelRecipeOnPerTickFailure;
        this.parallelized = recipe.parallelized;
        this.allowPartialOutputs = recipe.allowPartialOutputs;
        this.requiredHostIds = recipe.requiredHostIds;
        List<MachineOutput> copiedAdditionalOutputs = MachineOutput.copyList(additionalOutputs == null
                ? List.of() : additionalOutputs);
        List<MachineOutput> newOutputs = copiedAdditionalOutputs.stream()
                .filter(output -> recipe.outputs.stream().noneMatch(existing -> sameOutputResource(existing, output)))
                .toList();
        this.outputs = appendOutputs(recipe.outputs, newOutputs);
        List<MachineRequirement> newRequirements = new ArrayList<>(recipe.requirements);
        for (MachineOutput output : newOutputs) {
            MachineRequirement requirement = OutputRegistry.tryToRequirement(output, List.of());
            boolean represented = newRequirements.stream()
                    .anyMatch(existing -> OutputRegistry.matchesOutputRequirement(output, existing));
            if (requirement != null && !represented) newRequirements.add(requirement);
        }
        this.requirements = List.copyOf(newRequirements);
        this.inputRequirementCount = countInputs(this.requirements);
        validateRecipe(runtimeRequirementSource());
    }

    private MachineRecipe(Identifier id, MachineRecipe recipe) {
        this.id = Objects.requireNonNull(id, "id");
        this.recipePoolId = recipe.recipePoolId;
        this.tickTime = recipe.tickTime;
        this.requirements = recipe.requirements;
        this.inputRequirementCount = recipe.inputRequirementCount;
        this.outputs = recipe.outputs;
        this.modifiers = recipe.modifiers;
        this.priority = recipe.priority;
        this.maxThreads = recipe.maxThreads;
        this.cancelRecipeOnPerTickFailure = recipe.cancelRecipeOnPerTickFailure;
        this.parallelized = recipe.parallelized;
        this.allowPartialOutputs = recipe.allowPartialOutputs;
        this.requiredHostIds = recipe.requiredHostIds;
    }

    /** Adds registered extension outputs to a canonical recipe. */
    public static MachineRecipe withAdditionalOutputs(MachineRecipe recipe, List<MachineOutput> additionalOutputs) {
        Objects.requireNonNull(recipe, "recipe");
        Objects.requireNonNull(additionalOutputs, "additionalOutputs");
        return additionalOutputs.isEmpty() ? recipe : new MachineRecipe(recipe, additionalOutputs);
    }

    public static MachineRecipe fromCanonical(Identifier id,
                                         Identifier recipePoolId,
                                        int tickTime,
                                       List<MachineRequirement> requirements,
                                       List<MachineOutput> outputs,
                                       List<RecipeModifier> modifiers,
                                       int priority,
                                       int maxThreads,
                                        boolean cancelRecipeOnPerTickFailure,
                                        boolean parallelized,
                                        boolean allowPartialOutputs,
                                        Set<Identifier> requiredHostIds) {
        List<MachineOutput> effectiveOutputs = appendOutputs(outputs, outputsFromRequirements(requirements));
        return new MachineRecipe(id, recipePoolId, tickTime, requirements, effectiveOutputs, modifiers, priority, maxThreads,
                cancelRecipeOnPerTickFailure, parallelized, allowPartialOutputs, requiredHostIds);
    }

    private static List<MachineOutput> outputsFromRequirements(List<MachineRequirement> requirements) {
        if (requirements == null || requirements.isEmpty()) return List.of();
        return requirements.stream()
                .map(OutputRegistry::fromRequirement)
                .filter(Objects::nonNull)
                .toList();
    }

    private static MachineRecipe create(Identifier id,
                                         Identifier recipePoolId,
                                         int tickTime,
                                         List<MachineOutput> outputs,
                                         List<RecipeModifier> modifiers,
                                         int priority,
                                         int maxThreads,
                                         boolean cancelRecipeOnPerTickFailure,
                                          List<MachineRequirement> requirements,
                                          boolean parallelized,
                                          boolean allowPartialOutputs,
                                         Set<Identifier> requiredHostIds) {
        return fromCanonical(id, recipePoolId, tickTime, requirements, outputs, modifiers,
                 priority, maxThreads, cancelRecipeOnPerTickFailure, parallelized,
                 allowPartialOutputs, requiredHostIds);
    }

    public static void validateRecipe(List<MachineRequirement> requirements) {
        requirements.stream().map(MachineRequirement::type).distinct().forEach(type -> type.validateRecipe(requirements));
    }

    private static Set<Identifier> copyHostIds(List<Identifier> ids) {
        return copyHostIds(ids == null ? Set.of() : new LinkedHashSet<>(ids));
    }

    private static Set<Identifier> copyHostIds(Set<Identifier> ids) {
        if (ids == null || ids.isEmpty()) return Set.of();
        LinkedHashSet<Identifier> copy = new LinkedHashSet<>();
        for (Identifier id : ids) {
            if (id == null) throw new IllegalArgumentException("Required host id must not be null");
            copy.add(id);
        }
        return Collections.unmodifiableSet(copy);
    }

    private static List<MachineOutput> appendOutputs(List<MachineOutput> first, List<MachineOutput> second) {
        List<MachineOutput> result = new ArrayList<>(first == null ? List.of() : first);
        if (second != null) {
            for (MachineOutput output : second) {
                if (result.stream().noneMatch(existing -> sameOutput(existing, output))) result.add(output);
            }
        }
        return List.copyOf(result);
    }

    private static boolean sameOutput(MachineOutput first, MachineOutput second) {
        if (first instanceof MachineOutput.ItemOutput firstItem && second instanceof MachineOutput.ItemOutput secondItem) {
            return firstItem.chance() == secondItem.chance() && MachineOutput.sameItemOutputResource(firstItem, secondItem);
        }
        if (first instanceof MachineOutput.FluidOutput(FluidStack stack1, float chance1) && second instanceof MachineOutput.FluidOutput(
                FluidStack stack, float chance
        )) {
            return chance1 == chance
                    && stack1.getAmount() == stack.getAmount()
                    && FluidStack.isSameFluidSameComponents(stack1, stack);
        }
        return first.equals(second);
    }

    private static boolean sameOutputResource(MachineOutput first, MachineOutput second) {
        if (first instanceof MachineOutput.ItemOutput firstItem && second instanceof MachineOutput.ItemOutput secondItem) {
            return MachineOutput.sameItemOutputResource(firstItem, secondItem);
        }
        if (first instanceof MachineOutput.FluidOutput firstFluid && second instanceof MachineOutput.FluidOutput secondFluid) {
            return firstFluid.stack().getAmount() == secondFluid.stack().getAmount()
                    && FluidStack.isSameFluidSameComponents(firstFluid.stack(), secondFluid.stack());
        }
        return first.equals(second);
    }

    static void validateLevelRequirements(List<MachineRequirement> requirements) {
        long levelRequirementCount = requirements.stream().filter(LevelRequirement.class::isInstance).count();
        if (levelRequirementCount > 64) {
            throw new IllegalArgumentException("A recipe may require at most 64 machine levels");
        }
        var typeIds = new HashSet<Identifier>();
        for (MachineRequirement requirement : requirements) {
            if (!(requirement instanceof LevelRequirement levelRequirement)) continue;
            if (!typeIds.add(levelRequirement.typeId())) {
                throw new IllegalArgumentException("Duplicate machine level requirement type: " + levelRequirement.typeId());
            }
            var level = MachineLevelRegistry.getLevel(levelRequirement.levelId());
            if (level == null) {
                throw new IllegalArgumentException("Unknown machine level: " + levelRequirement.levelId());
            }
            if (!level.typeId().equals(levelRequirement.typeId())) {
                throw new IllegalArgumentException("Machine level " + levelRequirement.levelId()
                        + " does not belong to type " + levelRequirement.typeId());
            }
        }
    }

    public Identifier id() {
        return id;
    }

    public Identifier recipePoolId() {
        return recipePoolId;
    }

    public int tickTime() {
        return tickTime;
    }

    public List<MachineOutput> machineOutputs() {
        return outputs;
    }

    public List<MachineOutput> outputsWithoutDerivedRequirements() {
        return outputs.stream().filter(output -> requirements.stream()
                .map(OutputRegistry::fromRequirement)
                .noneMatch(requirementOutput -> requirementOutput != null && sameOutput(output, requirementOutput)))
                .toList();
    }

    private List<MachineRequirement> runtimeRequirementSource() {
        if (outputs.isEmpty()) return requirements;
        List<MachineRequirement> source = new ArrayList<>(requirements);
        List<MachineRequirement> availableOutputRequirements = new ArrayList<>();
        for (MachineRequirement requirement : requirements) {
            if (OutputRegistry.matchesOutputRequirement(requirement)) availableOutputRequirements.add(requirement);
        }
        for (MachineOutput machineOutput : outputs) {
            MachineRequirement output = OutputRegistry.tryToRequirement(machineOutput, List.of());
            if (output != null) {
                boolean represented = false;
                for (int index = 0; index < availableOutputRequirements.size(); index++) {
                    if (OutputRegistry.matchesOutputRequirement(machineOutput, availableOutputRequirements.get(index))) {
                        availableOutputRequirements.remove(index);
                        represented = true;
                        break;
                    }
                }
                if (!represented) source.add(output);
            }
        }
        return List.copyOf(source);
    }

    public List<MachineRequirement> runtimeRequirements() {
        return runtimeRequirements(List.of());
    }

    /**
     * Returns derived requirements after applying this recipe's own modifiers and the supplied extra modifiers.
     * The argument must contain only structure/runtime modifiers; recipe-local modifiers are added here.
     */
    public List<MachineRequirement> runtimeRequirements(List<RecipeModifier> extraModifiers) {
        return runtimeRequirements(extraModifiers, 1D, 1D);
    }

    /**
     * Returns runtime requirements after applying independent machine-level multipliers before normal modifiers.
     */
    public List<MachineRequirement> runtimeRequirements(List<RecipeModifier> extraModifiers,
                                                        double energyMultiplier, double outputMultiplier) {
        return deriveRequirements(extraModifiers, energyMultiplier, outputMultiplier, ignored -> {});
    }

    /** Records the actual source and intermediate types, including requirements introduced by outputs. */
    public List<MachineRequirement> deriveRequirements(List<RecipeModifier> extraModifiers, double energyMultiplier,
            double outputMultiplier, Consumer<MachineRequirement> dependency) {
        List<RecipeModifier> effective = combineModifiers(extraModifiers);
        List<MachineRequirement> derived = new ArrayList<>();
        for (MachineRequirement requirement : runtimeRequirementSource()) {
            dependency.accept(requirement);
            var adjusted = RequirementHandlerRegistry.applyLevelModifiers(requirement, energyMultiplier, outputMultiplier);
            if (adjusted.type() != requirement.type()) dependency.accept(adjusted);
            var result = RequirementHandlerRegistry.applyModifiers(adjusted, effective);
            if (result.type() != adjusted.type()) dependency.accept(result);
            derived.add(result);
        }
        validateRecipe(derived);
        return List.copyOf(derived);
    }

    public List<MachineOutput> runtimeMachineOutputs() {
        return runtimeMachineOutputs(List.of());
    }

    /**
     * Returns derived outputs after applying this recipe's own modifiers and the supplied extra modifiers.
     * The argument must contain only structure/runtime modifiers; recipe-local modifiers are added here.
     */
    public List<MachineOutput> runtimeMachineOutputs(List<RecipeModifier> extraModifiers) {
        List<RecipeModifier> effective = combineModifiers(extraModifiers);
        if (effective.isEmpty()) return outputs;
        return outputs.stream()
                .map(output -> output.applyModifiers(effective))
                .toList();
    }

    private List<RecipeModifier> combineModifiers(List<RecipeModifier> extraModifiers) {
        if (extraModifiers == null || extraModifiers.isEmpty()) return modifiers;
        ArrayList<RecipeModifier> combined = new ArrayList<>(modifiers.size() + extraModifiers.size());
        combined.addAll(modifiers);
        combined.addAll(extraModifiers);
        return List.copyOf(combined);
    }

    public List<MachineRequirement> requirements() {
        return requirements;
    }

    public MachineRecipe withId(String id) {
        return withId(Identifier.parse(id));
    }

    public MachineRecipe withId(Identifier id) {
        return new MachineRecipe(id, this);
    }

    public List<LevelRequirement> levelRequirements() {
        return requirements.stream()
                .filter(LevelRequirement.class::isInstance)
                .map(LevelRequirement.class::cast)
                .toList();
    }

    public List<StageRequirement> stageRequirements() {
        List<StageRequirement> cached = cachedStageRequirements;
        if (cached == null) {
            cached = requirements.stream().filter(StageRequirement.class::isInstance)
                    .map(StageRequirement.class::cast).toList();
            cachedStageRequirements = cached;
        }
        return cached;
    }

    public Set<Identifier> requiredHostIds() {
        return requiredHostIds;
    }

    public boolean canRunOnConnectedHost(String hostId) {
        return canRunOnConnectedHost(hostId == null ? null : Identifier.parse(hostId));
    }

    public boolean canRunOnConnectedHost(Identifier hostId) {
        return hostId != null && (requiredHostIds.isEmpty() || requiredHostIds.contains(hostId));
    }

    public int inputRequirementCount() {
        return inputRequirementCount;
    }

    private static int countInputs(List<MachineRequirement> requirements) {
        int count = 0;
        for (MachineRequirement requirement : requirements) {
            if (requirement.io() == RecipeModifier.IOType.INPUT
                    && !(requirement instanceof LevelRequirement)
                    && !(requirement instanceof StageRequirement)) {
                count++;
            }
        }
        return count;
    }

    public boolean hasOverlappingInputs(MachineRecipe other) {
        if (other == null) return false;
        for (MachineRequirement requirement : requirements) {
            if (requirement.io() != RecipeModifier.IOType.INPUT) continue;
            for (MachineRequirement otherRequirement : other.requirements) {
                if (otherRequirement.io() == RecipeModifier.IOType.INPUT
                        && RequirementHandlerRegistry.overlaps(requirement, otherRequirement)) return true;
            }
        }
        return false;
    }

    public List<RecipeModifier> modifiers() {
        return modifiers;
    }

    public int priority() {
        return priority;
    }

    public int maxThreads() {
        return maxThreads;
    }

    public boolean doesCancelRecipeOnPerTickFailure() {
        return cancelRecipeOnPerTickFailure;
    }

    public boolean isParallelized() {
        return parallelized;
    }

    public boolean allowPartialOutputs() {
        return allowPartialOutputs;
    }

    public Identifier getRegistryName() {
        return id;
    }

    public int getRecipeTotalTickTime() {
        return tickTime;
    }

    public int getConfiguredPriority() {
        return priority;
    }

    @Override
    public boolean matches(RecipeInput input, Level level) {
        return true;
    }

    @Override
    public ItemStack assemble(RecipeInput input) {
        List<ItemStack> outputs = OutputRegistry.itemStacks(machineOutputs());
        return outputs.isEmpty() ? ItemStack.EMPTY : outputs.getFirst().copy();
    }

    @Override
    public boolean showNotification() {
        return false;
    }

    @Override
    public String group() {
        return "";
    }

    @Override
    public RecipeSerializer<? extends Recipe<RecipeInput>> getSerializer() {
        return ModRecipeTypes.MACHINE_RECIPE_SERIALIZER.get();
    }

    @Override
    public RecipeType<? extends Recipe<RecipeInput>> getType() {
        return ModRecipeTypes.MACHINE_RECIPE_TYPE.get();
    }

    @Override
    public PlacementInfo placementInfo() {
        return PlacementInfo.NOT_PLACEABLE;
    }

    @Override
    public boolean isSpecial() {
        return true;
    }

    @Override
    public RecipeBookCategory recipeBookCategory() {
        return new RecipeBookCategory();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MachineRecipe that)) return false;
        return tickTime == that.tickTime
                && priority == that.priority
                && maxThreads == that.maxThreads
                && id.equals(that.id)
                && recipePoolId.equals(that.recipePoolId)
                && requirements.equals(that.requirements)
                && outputs.equals(that.outputs)
                && requiredHostIds.equals(that.requiredHostIds)
                && modifiers.equals(that.modifiers)
                && cancelRecipeOnPerTickFailure == that.cancelRecipeOnPerTickFailure
                && parallelized == that.parallelized
                && allowPartialOutputs == that.allowPartialOutputs;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, recipePoolId, tickTime, requirements, outputs, modifiers, priority, maxThreads,
                cancelRecipeOnPerTickFailure, parallelized, allowPartialOutputs, requiredHostIds);
    }

    private static <E> Codec<List<E>> boundedList(Codec<E> elementCodec, String field) {
        return new Codec<>() {
            @Override
            public <T> DataResult<T> encode(List<E> values, DynamicOps<T> ops, T prefix) {
                    if (values.size() > MAX_LIST_ENTRIES) {
                        return DataResult.error(() -> field + " contains too many entries: " + values.size());
                    }
                    ListBuilder<T> builder = ops.listBuilder();
                    for (E value : values) builder.add(elementCodec.encodeStart(ops, value));
                    return builder.build(prefix);
            }

            @Override
            public <T> DataResult<Pair<List<E>, T>> decode(DynamicOps<T> ops, T input) {
                return ops.getList(input).flatMap(stream -> {
                    List<T> rawValues = new ArrayList<>();
                    stream.accept(rawValues::add);
                    if (rawValues.size() > MAX_LIST_ENTRIES) {
                        return DataResult.error(() -> field + " contains too many entries: " + rawValues.size());
                    }
                    for (int index = 0; index < rawValues.size(); index++) {
                        if (payloadSize(ops, rawValues.get(index)) > MAX_CHILD_PAYLOAD) {
                            int payloadIndex = index;
                            return DataResult.error(() -> field + "[" + payloadIndex + "] payload exceeds limit");
                        }
                    }
                    DataResult<List<E>> decoded = DataResult.success(new ArrayList<>(rawValues.size()));
                    for (T rawValue : rawValues) {
                        decoded = decoded.apply2((values, value) -> {
                            values.add(value);
                            return values;
                        }, elementCodec.parse(ops, rawValue));
                    }
                    return decoded.map(values -> Pair.of(List.copyOf(values), ops.emptyList()));
                });
            }
        };
    }

    private static <T> int payloadSize(DynamicOps<T> ops, T value) {
        try {
            return ops.convertTo(JsonOps.INSTANCE, value).toString().length();
        } catch (RuntimeException ignored) {
            return MAX_CHILD_PAYLOAD + 1;
        }
    }
}
