package cn.howxu.mmcr.api.recipe;

import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilityPlanner;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilityRequest;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.api.capability.async.AsyncResourceAction;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.plan.CraftingPlan;
import cn.howxu.mmcr.api.capability.plan.OutputPolicy;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.PlanningResult;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.internal.recipe.ResourceSearch;
import cn.howxu.mmcr.internal.recipe.ConditionCapture;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.compat.mekanism.MekanismRecipeTypes;
import cn.howxu.mmcr.internal.capability.NativeAsyncResourceValues;
import cn.howxu.mmcr.internal.capability.BuiltinCapabilityDefinitions;
import cn.howxu.mmcr.internal.diagnostic.MachinePerfCapture;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.CompiledRecipeProgram.Stage;
import cn.howxu.mmcr.internal.recipe.ProgramStartCapture;
import cn.howxu.mmcr.internal.recipe.RequirementPlanner;
import cn.howxu.mmcr.internal.runtime.EnergyPrefetchLedger;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.Set;

/**
 * Plans recipe capability operations from an immutable capability snapshot.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class CraftingContext {
    private List<MachineCapability> capabilities;
    private List<RecipeModifier> modifiers;
    private @Nullable Object reservationOwner;
    private CapabilitySnapshot snapshot;
    private @Nullable InputRoutingFacet inputRouting;
    private @Nullable InputScope inputScope;
    private @Nullable RequirementHandlerSupport.Sampling sampling;

    public CraftingContext(CapabilitySnapshot snapshot) {
        this(snapshot, List.of());
    }

    public CraftingContext(CapabilitySnapshot snapshot, List<RecipeModifier> modifiers) {
        this(snapshot, modifiers, null);
    }

    public CraftingContext(CapabilitySnapshot snapshot, List<RecipeModifier> modifiers, @Nullable InputScope scope) {
        this(snapshot, modifiers, scope, null);
    }

    /** Shares one search proof's probability decisions across ordered scopes and feasibility checks. */
    public CraftingContext(CapabilitySnapshot snapshot, List<RecipeModifier> modifiers, @Nullable InputScope scope,
                           @Nullable RequirementHandlerSupport.Sampling sampling) {
        this.sampling = sampling;
        if (snapshot == null) throw new IllegalArgumentException("snapshot must not be null");
        this.snapshot = snapshot;
        capabilities = snapshot.capabilities();
        inputRouting = snapshot.facets(InputRoutingFacet.class).stream().findFirst().orElse(null);
        inputScope = scope;
        this.modifiers = modifiers == null ? List.of() : List.copyOf(modifiers);
    }

    public @Nullable InputScope inputScope() { return inputScope; }
    public @Nullable InputRoutingFacet inputRouting() { return inputRouting; }
    public CapabilitySnapshot capabilitySnapshot() { return snapshot; }

    /** Binds transient pattern material views exclusively to the actual requesting input port. */
    public CraftingContext forPatternStart(List<MachineCapability> requestCapabilities, BlockPos requestSource) {
        // Pay from entrusted inputs before equivalent ordinary bus inputs.
        List<MachineCapability> combined = new ArrayList<>(requestCapabilities);
        combined.addAll(capabilities);
        if (inputRouting == null) return new CraftingContext(new CapabilitySnapshot(combined,
                snapshot.additionalFacets()), modifiers, inputScope).withReservationOwner(reservationOwner);
        InputRoutingFacet.Port host = inputRouting.inputPorts().stream()
                .filter(port -> port.position().equals(requestSource)).findFirst().orElse(null);
        List<InputRoutingFacet.Source> sources = new ArrayList<>();
        for (InputRoutingFacet.Source source : inputRouting.sources()) {
            if (source.capabilityIndex() >= capabilities.size()) continue;
            MachineCapability capability = capabilities.get(source.capabilityIndex());
            // Physical inputs may supplement the request within its scope; return-only views may not.
            if (!RequirementPlanner.isMaterialInput(IOType.INPUT, capability.view().type().id()) || capability.view().directions().supports(IOType.INPUT)) {
                sources.add(new InputRoutingFacet.Source(requestCapabilities.size() + source.capabilityIndex(), source.position()));
            }
        }
        if (host != null) {
            for (int index = 0; index < requestCapabilities.size(); index++) {
                if (combined.get(index).view().directions().supports(IOType.INPUT)) {
                    sources.add(new InputRoutingFacet.Source(index, requestSource));
                }
            }
        }
        InputScope scope = inputScope != null ? inputScope : host != null && host.isolated()
                ? new InputScope(InputScope.Kind.ISOLATED, List.of(host.position()))
                : host == null ? new InputScope(InputScope.Kind.ORDINARY, List.of()) : inputRouting.ordinaryScope();
        List<CapabilityFacet> facets = new ArrayList<>(snapshot.additionalFacets());
        facets.removeIf(InputRoutingFacet.class::isInstance);
        facets.add(new InputRoutingFacet(inputRouting.revision(), sources, inputRouting.inputPorts()));
        return new CraftingContext(new CapabilitySnapshot(combined, facets), modifiers, scope)
                .withReservationOwner(reservationOwner);
    }

    public PlanningResult planInputs(MachineRecipe recipe, long parallelism) {
        return planInputs(recipe, parallelism, Set.of(), Set.of());
    }

    /**
     * Captures native capability values and prepares a worker-safe requirement descriptor.
     * This method must be called on the server thread when async-capable capabilities are present.
     */
    public AsyncRequirementPlanner.PreparedPlan planAsync(List<MachineRequirement> requirements, long parallelism) {
        if (requirements == null || parallelism <= 0L) {
            throw new IllegalArgumentException("requirements must not be null and parallelism must be positive");
        }
        return prepareAsyncPlan(requirements, parallelism, captureAsyncCapabilities(), inputRouting, inputScope);
    }

    public AsyncRequirementPlanner.PreparedPlan planAsync(List<MachineRequirement> requirements, long parallelism,
                                                         List<Integer> requirementIndexes) {
        if (requirements == null || requirementIndexes == null || requirements.size() != requirementIndexes.size()
                || parallelism <= 0L) {
            throw new IllegalArgumentException("requirements and indexes must match and parallelism must be positive");
        }
        return planAsync(requirements, parallelism).withIndexes(requirementIndexes);
    }

    public List<AsyncRequirementPlanner.Capability> captureAsyncCapabilities() {
        return captureAsyncCapabilities(null);
    }

    public List<AsyncRequirementPlanner.Capability> captureAsyncCapabilities(@Nullable Set<ResourceLocation> capabilityIds) {
        if (capabilityIds != null && capabilityIds.isEmpty()) return List.of();
        var capture = MachinePerfCapture.forProgramContext(this);
        List<AsyncRequirementPlanner.Capability> asyncCapabilities = new ArrayList<>();
        Map<Object, AsyncCapabilitySnapshot> snapshots = new IdentityHashMap<>();
        var selected = asyncCaptureFilter(capabilities, capabilityIds);
        for (int index = 0; index < capabilities.size(); index++) {
            MachineCapability capability = capabilities.get(index);
            if (!selected.test(capability)) continue;
            AsyncPlanningFacet facet = capability.facet(AsyncPlanningFacet.class).orElse(null);
            if (facet == null) continue;
            AsyncCapabilitySnapshot snapshot = snapshots.computeIfAbsent(facet.planningIdentity(),
                    ignored -> capture == null ? facet.captureSnapshot() : capture.snapshot(facet));
            AsyncCapabilityPlanner planner = facet.workerPlanner();
            asyncCapabilities.add(new AsyncRequirementPlanner.Capability(planner, snapshot,
                    capability.directions().values(), index));
        }
        return List.copyOf(asyncCapabilities);
    }

    /** Same family fallback as a real capture, but a descriptor-cache check must not read storage. */
    public static boolean hasAsyncCaptureSource(List<MachineCapability> ports, @Nullable Set<ResourceLocation> families) {
        if (families != null && families.isEmpty()) return false;
        var selected = asyncCaptureFilter(ports, families);
        return ports.stream().anyMatch(port -> selected.test(port) && port.facet(AsyncPlanningFacet.class).isPresent());
    }

    private static Predicate<MachineCapability> asyncCaptureFilter(List<MachineCapability> ports,
                                                                   @Nullable Set<ResourceLocation> families) {
        boolean chemicalFallback = (families == null || families.contains(MekanismRecipeTypes.CHEMICAL))
                && ProgramStartCapture.chemicalFallback(ports);
        boolean energyFallback = (families == null || families.contains(BuiltinCapabilityDefinitions.ENERGY_TYPE.id()))
                && ports.stream().anyMatch(port -> port.type().equals(BuiltinCapabilityDefinitions.ENERGY_TYPE)
                        && port.facet(AsyncPlanningFacet.class).isEmpty());
        return port -> (families == null || families.contains(port.type().id()))
                && !(chemicalFallback && port.type().id().equals(MekanismRecipeTypes.CHEMICAL))
                && !(energyFallback && port.type().equals(BuiltinCapabilityDefinitions.ENERGY_TYPE));
    }

    public static AsyncRequirementPlanner.PreparedPlan prepareAsyncPlan(List<MachineRequirement> requirements,
            long parallelism, List<AsyncRequirementPlanner.Capability> asyncCapabilities) {
        return prepareAsyncPlan(requirements, parallelism, asyncCapabilities, null, InputScope.legacy());
    }

    public static AsyncRequirementPlanner.PreparedPlan prepareAsyncPlan(List<MachineRequirement> requirements,
            long parallelism, List<AsyncRequirementPlanner.Capability> asyncCapabilities,
            @Nullable InputRoutingFacet routing, @Nullable InputScope scope) {
        if (requirements == null || parallelism <= 0L) {
            throw new IllegalArgumentException("requirements must not be null and parallelism must be positive");
        }
        // Multiple alternative sources require a synchronous selection before worker execution.
        InputScope selected = scope == null ? routing == null ? InputScope.legacy() : routing.ordinaryScope() : scope;
        boolean materialInputs = requirements.stream().anyMatch(requirement -> requirement.type().capabilityIds().stream()
                .anyMatch(id -> RequirementPlanner.isMaterialInput(IOType.valueOf(requirement.io().name()), id)));
        boolean unresolved = routing != null && scope == null && routing.scopes(materialInputs).size() > 1;
        List<AsyncRequirementPlanner.Requirement> preparedRequirements = new ArrayList<>();
        List<Integer> fallback = new ArrayList<>();
        Set<ResourceLocation> unknownInputs = new HashSet<>();
        if (!unresolved && selected.kind() != InputScope.Kind.LEGACY && materialInputs) {
            Set<Integer> known = new HashSet<>();
            if (routing != null) for (var source : routing.sources()) known.add(source.capabilityIndex());
            for (var capability : asyncCapabilities) {
                if (capability.directions().contains(IOType.INPUT) && !known.contains(capability.sourceCapabilityIndex())) {
                    unknownInputs.add(capability.capabilityId());
                }
            }
        }
        var resources = new CapturedResources(asyncCapabilities);
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            boolean unknownSource = requirement.io().isInput() && requirement.type().capabilityIds().stream()
                    .anyMatch(id -> RequirementPlanner.isMaterialInput(IOType.INPUT, id) && unknownInputs.contains(id));
            AsyncRequirementPlanner.Requirement prepared = unresolved || unknownSource || !requirement.tags().isEmpty()
                    ? null : prepareAsyncRequirement(index, requirement, parallelism, resources);
            if (prepared == null) fallback.add(index);
            else preparedRequirements.add(prepared);
        }
        return new AsyncRequirementPlanner.PreparedPlan(preparedRequirements, asyncCapabilities, fallback, routing, selected);
    }

    /** Captures pure stage rules on the main thread, discarding captured capability quantities. */
    public Stage captureCompiledStage(List<MachineRequirement> requirements, long parallelism,
                                      Map<Integer, OutputPolicy> outputPolicies) {
        return prepareCompiledStage(requirements, parallelism, captureAsyncCapabilities(), outputPolicies);
    }

    /** Converts already captured values to persistent rules; probability sampling remains live. */
    public static Stage prepareCompiledStage(List<MachineRequirement> requirements, long parallelism,
                                             List<AsyncRequirementPlanner.Capability> asyncCapabilities,
                                             Map<Integer, OutputPolicy> outputPolicies) {
        if (requirements == null || parallelism <= 0L) {
            throw new IllegalArgumentException("requirements must not be null and parallelism must be positive");
        }
        List<AsyncRequirementPlanner.Requirement> prepared = new ArrayList<>();
        List<Integer> fallback = new ArrayList<>();
        var resources = new CapturedResources(asyncCapabilities);
        List<OutputPolicy> policies = new ArrayList<>(requirements.size());
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            boolean probabilisticOutput = requirement.io() == RecipeModifier.IOType.OUTPUT
                    && (requirement instanceof ItemRequirement item && item.chance() != 1F
                    || requirement instanceof FluidRequirement fluid && fluid.chance() != 1F);
            AsyncRequirementPlanner.Requirement description = probabilisticOutput || !requirement.tags().isEmpty() ? null
                    : prepareAsyncRequirement(index, requirement, parallelism, resources);
            if (description == null) fallback.add(index);
            else prepared.add(description);
            policies.add(outputPolicies == null ? OutputPolicy.REQUIRE_FULL
                    : outputPolicies.getOrDefault(index, OutputPolicy.REQUIRE_FULL));
        }
        return new Stage(prepared, fallback, policies);
    }

    public PlanningResult planInputs(MachineRecipe recipe, long parallelism,
                                     Set<Integer> consumedAtStart, Set<Integer> retainedInputs) {
        IndexedRequirements requirements = startRequirements(recipe.runtimeRequirements(modifiers));
        return plan(requirements.requirements(), requirements.indexes(), parallelism, RecipeModifier.IOType.INPUT,
                consumedAtStart == null ? Set.of() : consumedAtStart,
                retainedInputs == null ? Set.of() : retainedInputs, Map.of());
    }

    public PlanningResult planInputs(List<MachineRequirement> requirements, long parallelism,
                                     Set<Integer> consumedAtStart, Set<Integer> retainedInputs) {
        return plan(requirements, parallelism, RecipeModifier.IOType.INPUT,
                consumedAtStart == null ? Set.of() : consumedAtStart,
                retainedInputs == null ? Set.of() : retainedInputs, Map.of());
    }

    public PlanningResult planOutputs(MachineRecipe recipe, long parallelism) {
        return plan(recipe, parallelism, RecipeModifier.IOType.OUTPUT, Set.of(), Set.of());
    }

    public PlanningResult planOutputs(List<MachineOutput> outputs, long parallelism) {
        if (outputs == null) throw new IllegalArgumentException("outputs must not be null");
        return planSelected(outputRequirements(outputs), parallelism, partialOutputPolicies(outputs.size()), indexes(outputs.size()));
    }

    public PlanningResult planOutputs(MachineRecipe recipe, List<MachineOutput> outputs, long parallelism) {
        if (recipe == null) throw new IllegalArgumentException("recipe must not be null");
        IndexedRequirements replacement = replaceOutputs(recipe.runtimeRequirements(modifiers), outputs);
        List<MachineRequirement> requirements = new ArrayList<>();
        List<Integer> requirementIndexes = new ArrayList<>();
        for (int index = 0; index < replacement.requirements().size(); index++) {
            MachineRequirement requirement = replacement.requirements().get(index);
            if (requirement.io() != RecipeModifier.IOType.OUTPUT) continue;
            requirements.add(requirement);
            requirementIndexes.add(replacement.indexes().get(index));
        }
        return planSelected(requirements, parallelism,
                outputPoliciesForIndexes(requirementIndexes, recipe.allowPartialOutputs()), requirementIndexes);
    }

    private static List<MachineRequirement> outputRequirements(List<MachineOutput> outputs) {
        if (outputs == null) throw new IllegalArgumentException("outputs must not be null");
        List<MachineRequirement> requirements = new ArrayList<>(outputs.size());
        for (MachineOutput output : outputs) {
            requirements.add(outputRequirement(output, null));
        }
        return requirements;
    }

    private static List<Integer> indexes(int size) {
        List<Integer> indexes = new ArrayList<>(size);
        for (int index = 0; index < size; index++) indexes.add(index);
        return indexes;
    }

    public CraftingPlan planStart(MachineRecipe recipe, long requestedParallelism) {
        PlanningResult result = planStartResult(recipe, requestedParallelism);
        return result.successful() ? result.plan() : null;
    }

    public PlanningResult planStartResult(MachineRecipe recipe, long requestedParallelism) {
        List<MachineRequirement> allRequirements = recipe.runtimeRequirements(modifiers);
        IndexedRequirements requirements = startRequirements(allRequirements);
        PlanningResult result = planSelected(requirements.requirements(), requestedParallelism,
                partialOutputPolicies(allRequirements, recipe.allowPartialOutputs()), requirements.indexes());
        if (!result.successful()) return result;
        List<RecipeModifier> durationModifiers = new ArrayList<>(recipe.modifiers());
        durationModifiers.addAll(modifiers);
        int duration = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, Math.round(
                IntegrationTypeHelper.applyDuration(durationModifiers, recipe.getRecipeTotalTickTime()))));
        PlanningResult prefetchFailure = validatePrefetch(allRequirements, duration, result.plan().parallelism());
        return prefetchFailure == null ? result : prefetchFailure;
    }

    private IndexedRequirements startRequirements(List<MachineRequirement> requirements) {
        boolean hasPrefetch = capabilities.stream()
                .anyMatch(capability -> capability.facet(RecipeEnergyPrefetchFacet.class).isPresent());
        if (!hasPrefetch) return new IndexedRequirements(requirements, indexes(requirements.size()));
        List<MachineRequirement> selected = new ArrayList<>();
        List<Integer> indexes = new ArrayList<>();
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            if (requirement instanceof EnergyRequirement && requirement.io() == RecipeModifier.IOType.INPUT) continue;
            selected.add(requirement);
            indexes.add(index);
        }
        return new IndexedRequirements(List.copyOf(selected), List.copyOf(indexes));
    }

    private @Nullable PlanningResult validatePrefetch(List<MachineRequirement> requirements, int duration,
                                                       long parallelism) {
        List<RecipeEnergyPrefetchFacet> facets = capabilities.stream()
                .map(capability -> capability.facet(RecipeEnergyPrefetchFacet.class).orElse(null))
                .filter(Objects::nonNull).toList();
        var allocation = EnergyPrefetchLedger.allocate(requirements, duration, parallelism, facets, true);
        return allocation.failureIndex() < 0 ? null : prefetchFailure(requirements, allocation.failureIndex());
    }

    private static PlanningResult prefetchFailure(List<MachineRequirement> requirements, int requirementIndex) {
        int index = Math.max(0, Math.min(requirementIndex, requirements.size() - 1));
        MachineRequirement requirement = requirements.get(index);
        return new PlanningResult(null,
                RequirementHandlerSupport.blocked(requirement, BuiltinFailureReasons.MISSING_ENERGY),
                List.of(), index);
    }

    public PlanningResult planStartRequirements(List<MachineRequirement> requirements, long requestedParallelism,
                                                 boolean allowPartialOutputs) {
        return planRequirements(requirements, requestedParallelism,
                partialOutputPolicies(requirements, allowPartialOutputs));
    }

    /** Plans a captured stage at its installed parallelism, preserving original requirement indices. */
    public PlanningResult planFixedRequirements(List<MachineRequirement> requirements, long parallelism,
                                                Map<Integer, OutputPolicy> outputPolicies,
                                                List<Integer> requirementIndexes) {
        return new RequirementPlanner().planFixed(requirements, capabilities,
                planningContext(parallelism, outputPolicies), requirementIndexes);
    }

    /** Shares only installed route matching; each attempt still owns fresh reservations and operations. */
    public PlanningResult planInstalledTick(RequirementPlanner planner, List<MachineRequirement> requirements,
                                            long parallelism, Map<Integer, OutputPolicy> outputPolicies,
                                            List<Integer> requirementIndexes) {
        return planner.planInstalledTick(requirements, snapshot, planningContext(parallelism, outputPolicies), requirementIndexes);
    }

    public PlanningResult planRequirements(List<MachineRequirement> requirements, long parallelism,
                                           Map<Integer, OutputPolicy> outputPolicies) {
        return plan(requirements, parallelism, null, Set.of(), Set.of(), outputPolicies);
    }

    public PlanningResult planRequirements(List<MachineRequirement> requirements, long parallelism,
                                           Map<Integer, OutputPolicy> outputPolicies, List<Integer> requirementIndexes) {
        return planSelected(requirements, parallelism, outputPolicies, requirementIndexes);
    }

    public CraftingContext withReservationOwner(Object owner) {
        reservationOwner = owner;
        return this;
    }

    public PlanningResult planInputRequirements(List<MachineRequirement> requirements, long parallelism,
                                                 Set<Integer> consumedAtStart, Set<Integer> retainedInputs) {
        return planInputs(requirements, parallelism, consumedAtStart, retainedInputs);
    }

    /** Completion must retain the effective parallelism whose inputs were already committed. */
    public PlanningResult planOutputRequirements(List<MachineRequirement> requirements, long parallelism,
                                                  boolean allowPartialOutputs) {
        if (requirements == null) throw new IllegalArgumentException("requirements must not be null");
        return planSelectedExact(requirements, indexes(requirements.size()), parallelism, RecipeModifier.IOType.OUTPUT,
                partialOutputPolicies(requirements, allowPartialOutputs));
    }

    public PlanningResult planOutputRequirements(List<MachineRequirement> requirements, List<MachineOutput> outputs,
                                                  long parallelism, boolean allowPartialOutputs) {
        IndexedRequirements replacement = replaceOutputs(requirements, outputs);
        return planSelectedExact(replacement.requirements(), replacement.indexes(), parallelism,
                RecipeModifier.IOType.OUTPUT,
                outputPoliciesForIndexes(replacement.indexes(), allowPartialOutputs));
    }

    public void setModifiers(List<RecipeModifier> modifiers) {
        this.modifiers = modifiers == null ? List.of() : List.copyOf(modifiers);
    }

    void resetFor(CapabilitySnapshot snapshot, List<RecipeModifier> modifiers) {
        if (snapshot == null) throw new IllegalArgumentException("snapshot must not be null");
        capabilities = snapshot.capabilities();
        this.snapshot = snapshot;
        inputRouting = snapshot.facets(InputRoutingFacet.class).stream().findFirst().orElse(null);
        inputScope = null;
        sampling = null;
        setModifiers(modifiers);
        reservationOwner = null;
    }

    private PlanningResult plan(MachineRecipe recipe, long parallelism, RecipeModifier.IOType direction,
                                Set<Integer> consumedAtStart, Set<Integer> retainedInputs) {
        if (recipe == null) throw new IllegalArgumentException("recipe must not be null");
        List<MachineRequirement> recipeRequirements = recipe.runtimeRequirements(modifiers);
        return plan(recipeRequirements, parallelism, direction, consumedAtStart, retainedInputs,
                partialOutputPolicies(recipeRequirements, recipe.allowPartialOutputs()));
    }

    private static AsyncRequirementPlanner.Requirement prepareAsyncRequirement(int index,
                                                                                MachineRequirement requirement,
                                                                                long parallelism,
                                                                                CapturedResources resources) {
        if (requirement instanceof ItemRequirement item) {
            if (item.io() == RecipeModifier.IOType.OUTPUT && item.chance() != 1F) return null;
            long amount = item.io() == RecipeModifier.IOType.INPUT
                    ? scaled(item.count(), parallelism) : scaled(item.stack(null).getCount(), parallelism);
            if (amount <= 0L || (item.io() == RecipeModifier.IOType.INPUT
                    && (item.item() == null || item.consumeChance() < 1F))) return null;
            List<AsyncCapabilityRequest> requests = new ArrayList<>();
            if (item.io() == RecipeModifier.IOType.INPUT) {
                for (AsyncResourceValue value : resources.inputs(item.type().id())) {
                    ItemStack resource;
                    try {
                        resource = NativeAsyncResourceValues.item(value);
                    } catch (IllegalArgumentException exception) {
                        continue;
                    }
                    ItemStack stack = resource.copyWithCount(1);
                    if (item.item().test(stack) && item.components().matches(stack)) {
                        requests.add(resourceRequest(item.type().id(), parallelism, value, amount, false));
                    }
                }
            } else if (!item.stack(null).isEmpty()) {
                requests.add(resourceRequest(item.type().id(), parallelism,
                        NativeAsyncResourceValues.item(item.stack(null)), amount, true));
            }
            return requests.isEmpty() ? null : new AsyncRequirementPlanner.Requirement(index, amount,
                    IOType.valueOf(item.io().name()), requests);
        }
        if (requirement instanceof FluidRequirement fluid) {
            if (fluid.io() == RecipeModifier.IOType.OUTPUT && fluid.chance() != 1F) return null;
            long amount = fluid.io() == RecipeModifier.IOType.INPUT
                    ? scaled(fluid.amount(), parallelism) : scaled(fluid.stack().getAmount(), parallelism);
            if (amount <= 0L || (fluid.io() == RecipeModifier.IOType.INPUT
                    && (fluid.fluid() == null || fluid.consumeChance() < 1F))) return null;
            List<AsyncCapabilityRequest> requests = new ArrayList<>();
            if (fluid.io() == RecipeModifier.IOType.INPUT) {
                for (AsyncResourceValue value : resources.inputs(fluid.type().id())) {
                    FluidStack resource;
                    try {
                        resource = NativeAsyncResourceValues.fluid(value);
                    } catch (IllegalArgumentException exception) {
                        continue;
                    }
                    if (fluid.fluid().test(resource.copyWithAmount(1))) {
                        requests.add(resourceRequest(fluid.type().id(), parallelism, value, amount, false));
                    }
                }
            } else if (!fluid.stack().isEmpty()) {
                requests.add(resourceRequest(fluid.type().id(), parallelism,
                        NativeAsyncResourceValues.fluid(fluid.stack()), amount, true));
            }
            return requests.isEmpty() ? null : new AsyncRequirementPlanner.Requirement(index, amount,
                    IOType.valueOf(fluid.io().name()), requests);
        }
        if (requirement instanceof ResourceSearch keyed) {
            var id = keyed.exactCommitInput();
            if (!requirement.io().isInput() || id == null || keyed.consumptionProbability() != 1F) return null;
            long amount = scaled(keyed.amount(), parallelism);
            if (amount <= 0L) return null;
            List<AsyncCapabilityRequest> requests = new ArrayList<>();
            for (AsyncResourceValue value : resources.inputs(requirement.type().id())) {
                if (id.equals(value.resourceId())) requests.add(resourceRequest(requirement.type().id(), parallelism, value, amount, false));
            }
            return requests.isEmpty() ? null : new AsyncRequirementPlanner.Requirement(index, amount, IOType.INPUT, requests);
        }
        var scalar = requirement.scalarRule();
        if (scalar != null) {
            boolean input = requirement.io().isInput();
            if (!scalar.supportsCommit() || scalar.amount() <= 0 || (input ? scalar.consumeChance() : scalar.outputChance()) != 1F)
                return null;
            long amount = scaled(scalar.amount(), parallelism);
            return new AsyncRequirementPlanner.Requirement(index, amount, IOType.valueOf(requirement.io().name()),
                    List.of(new AsyncCapabilityRequest.Scalar(scalar.capability(), parallelism, amount, !input)));
        }
        return requirement instanceof ConditionCapture condition ? condition.commitRequest(index, parallelism) : null;
    }

    private static AsyncCapabilityRequest.Resource resourceRequest(ResourceLocation capabilityId,
                                                                    long parallelism, AsyncResourceValue resource,
                                                                    long amount, boolean insert) {
        return new AsyncCapabilityRequest.Resource(capabilityId, parallelism,
                List.of(new AsyncResourceAction(resource, amount, insert)));
    }

    /** Ordered resource identities from one immutable capture; never retained between batches.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    private static final class CapturedResources {
        private final List<AsyncRequirementPlanner.Capability> capabilities;
        private Map<ResourceLocation, Set<AsyncResourceValue>> inputs;

        CapturedResources(List<AsyncRequirementPlanner.Capability> capabilities) { this.capabilities = capabilities; }

        Set<AsyncResourceValue> inputs(ResourceLocation id) {
            if (inputs == null) {
                inputs = new LinkedHashMap<>();
                for (var capability : capabilities) {
                    if (!capability.directions().contains(IOType.INPUT)
                            || !(capability.snapshot() instanceof AsyncCapabilitySnapshot.Resource resource)) continue;
                    var values = inputs.computeIfAbsent(resource.capabilityId(), ignored -> new LinkedHashSet<>());
                    for (var slot : resource.slots()) slot.resource().ifPresent(values::add);
                }
            }
            return inputs.getOrDefault(id, Set.of());
        }
    }

    private static long scaled(long amount, long parallelism) {
        if (amount <= 0L) return 0L;
        return amount > Long.MAX_VALUE / parallelism ? Long.MAX_VALUE : amount * parallelism;
    }

    private PlanningResult plan(List<MachineRequirement> source, long parallelism, RecipeModifier.IOType direction,
                                Set<Integer> consumedAtStart, Set<Integer> retainedInputs,
                                Map<Integer, OutputPolicy> outputPolicies) {
        if (source == null) throw new IllegalArgumentException("requirements must not be null");
        return plan(source, indexes(source.size()), parallelism, direction, consumedAtStart, retainedInputs, outputPolicies);
    }

    private PlanningResult plan(List<MachineRequirement> source, List<Integer> sourceIndexes, long parallelism,
                                RecipeModifier.IOType direction, Set<Integer> consumedAtStart,
                                Set<Integer> retainedInputs, Map<Integer, OutputPolicy> outputPolicies) {
        List<MachineRequirement> requirements = new ArrayList<>();
        List<Integer> requirementIndexes = new ArrayList<>();
        for (int index = 0; index < source.size(); index++) {
            MachineRequirement requirement = source.get(index);
            int originalIndex = sourceIndexes.get(index);
            if (direction != null && requirement.io() != direction) continue;
            if (consumedAtStart.contains(originalIndex)) continue;
            if (retainedInputs.contains(originalIndex) && requirement.execution().recordsStartPayment())
                requirement = requirement.asRetainedInput();
            requirements.add(requirement);
            requirementIndexes.add(originalIndex);
        }
        return planSelected(requirements, parallelism, outputPolicies, requirementIndexes);
    }

    private PlanningResult planSelected(List<MachineRequirement> requirements, long parallelism,
                                        Map<Integer, OutputPolicy> outputPolicies, List<Integer> requirementIndexes) {
        if (requirements == null || requirementIndexes == null || requirements.size() != requirementIndexes.size()) {
            throw new IllegalArgumentException("requirements and indexes must match");
        }
        return new RequirementPlanner().plan(requirements, capabilities,
                planningContext(parallelism, outputPolicies), requirementIndexes);
    }

    private PlanningContext planningContext(long parallelism, Map<Integer, OutputPolicy> policies) {
        return new PlanningContext(parallelism, 0, false, new PlanningReservations(),
                policies, inputRouting, inputScope, sampling, reservationOwner);
    }

    private PlanningResult planSelectedExact(List<MachineRequirement> source, List<Integer> sourceIndexes,
                                            long parallelism, RecipeModifier.IOType direction,
                                            Map<Integer, OutputPolicy> outputPolicies) {
        if (source == null || sourceIndexes == null || source.size() != sourceIndexes.size()) {
            throw new IllegalArgumentException("requirements and indexes must match");
        }
        List<MachineRequirement> requirements = new ArrayList<>();
        List<Integer> requirementIndexes = new ArrayList<>();
        for (int index = 0; index < source.size(); index++) {
            MachineRequirement requirement = source.get(index);
            if (direction != null && requirement.io() != direction) continue;
            requirements.add(requirement);
            requirementIndexes.add(sourceIndexes.get(index));
        }
        return new RequirementPlanner().planExact(requirements, capabilities,
                planningContext(parallelism, outputPolicies), requirementIndexes);
    }

    private static Map<Integer, OutputPolicy> partialOutputPolicies(int size) {
        return outputPoliciesForIndexes(indexes(size), true);
    }

    private static Map<Integer, OutputPolicy> partialOutputPolicies(List<MachineRequirement> requirements,
                                                                     boolean allowPartialOutputs) {
        if (requirements == null) throw new IllegalArgumentException("requirements must not be null");
        Map<Integer, OutputPolicy> policies = new LinkedHashMap<>();
        for (int index = 0; index < requirements.size(); index++) {
            if (requirements.get(index).io() == RecipeModifier.IOType.OUTPUT) {
                policies.put(index, allowPartialOutputs ? OutputPolicy.ALLOW_PARTIAL : OutputPolicy.REQUIRE_FULL);
            }
        }
        return Map.copyOf(policies);
    }

    private static Map<Integer, OutputPolicy> outputPoliciesForIndexes(List<Integer> indexes,
                                                                         boolean allowPartialOutputs) {
        Map<Integer, OutputPolicy> policies = new LinkedHashMap<>();
        for (Integer index : indexes) {
            policies.put(index, allowPartialOutputs ? OutputPolicy.ALLOW_PARTIAL : OutputPolicy.REQUIRE_FULL);
        }
        return Map.copyOf(policies);
    }

    private static IndexedRequirements replaceOutputs(List<MachineRequirement> base,
                                                     List<MachineOutput> outputs) {
        if (base == null) throw new IllegalArgumentException("requirements must not be null");
        List<MachineOutput> copiedOutputs = MachineOutput.copyList(
                Objects.requireNonNull(outputs, "outputs"));
        List<MachineRequirement> result = new ArrayList<>();
        List<Integer> indexes = new ArrayList<>();
        int outputIndex = 0;
        int extraOutputIndex = 0;
        for (int index = 0; index < base.size(); index++) {
            MachineRequirement requirement = base.get(index);
            if (!OutputRegistry.matchesOutputRequirement(requirement)) {
                result.add(requirement);
                indexes.add(index);
                continue;
            }
            if (outputIndex < copiedOutputs.size()) {
                result.add(outputRequirement(copiedOutputs.get(outputIndex++), requirement));
                indexes.add(index);
            } else {
                outputIndex++;
            }
        }
        while (outputIndex < copiedOutputs.size()) {
            result.add(outputRequirement(copiedOutputs.get(outputIndex++), null));
            indexes.add(base.size() + extraOutputIndex++);
        }
        return new IndexedRequirements(List.copyOf(result), List.copyOf(indexes));
    }

    private static MachineRequirement outputRequirement(MachineOutput output, MachineRequirement template) {
        if (output == null || !Float.isFinite(output.chance())) {
            throw new IllegalArgumentException("outputs must contain finite, non-null values");
        }
        List<String> tags = template == null ? List.of() : template.tags();
        MachineRequirement requirement = OutputRegistry.toRequirement(output, tags);
        if (requirement == null || requirement.io() != RecipeModifier.IOType.OUTPUT) {
            throw new IllegalArgumentException("Output type must produce an output requirement: " + output.outputType().id());
        }
        return requirement;
    }

    private record IndexedRequirements(List<MachineRequirement> requirements, List<Integer> indexes) {
    }

}
