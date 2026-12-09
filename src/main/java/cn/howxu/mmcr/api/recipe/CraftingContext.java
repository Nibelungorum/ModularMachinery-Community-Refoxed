package cn.howxu.mmcr.api.recipe;

import java.util.stream.Collectors;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.TickCapture;
import cn.howxu.mmcr.internal.recipe.ProgramStartCapture;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilityPlanner;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilityRequest;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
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
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.CompiledRecipeProgram.Stage;
import cn.howxu.mmcr.internal.recipe.RequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EnergyPrefetchPlanner;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.Identifier;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Plans recipe capability operations from an immutable capability snapshot.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class CraftingContext {
    private List<MachineCapability> capabilities;
    private List<RecipeModifier> modifiers;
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
                snapshot.additionalFacets()), modifiers, inputScope);
        InputRoutingFacet.Port host = inputRouting.inputPorts().stream()
                .filter(port -> port.position().equals(requestSource)).findFirst().orElse(null);
        List<InputRoutingFacet.Source> sources = new ArrayList<>();
        for (InputRoutingFacet.Source source : inputRouting.sources()) {
            if (source.capabilityIndex() >= capabilities.size()) continue;
            MachineCapability capability = capabilities.get(source.capabilityIndex());
            // Physical inputs may supplement the request within its scope; return-only views may not.
            if (!capability.scopedMaterialEndpoint() || capability.view().directions().supports(IOType.INPUT)) {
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
        return new CraftingContext(new CapabilitySnapshot(combined, facets), modifiers, scope);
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

    public List<AsyncRequirementPlanner.Capability> captureAsyncCapabilities() {
        return captureAsyncCapabilities(null);
    }

    public List<AsyncRequirementPlanner.Capability> captureAsyncCapabilities(@Nullable Set<Identifier> capabilityIds) {
        List<AsyncRequirementPlanner.Capability> asyncCapabilities = new ArrayList<>();
        for (int index = 0; index < capabilities.size(); index++) {
            MachineCapability capability = capabilities.get(index);
            if (capabilityIds != null && !capabilityIds.contains(capability.type().id())) continue;
            AsyncPlanningFacet facet = capability.facet(AsyncPlanningFacet.class).orElse(null);
            if (facet == null) continue;
            AsyncCapabilitySnapshot snapshot = facet.captureSnapshot();
            AsyncCapabilityPlanner planner = facet.workerPlanner();
            asyncCapabilities.add(new AsyncRequirementPlanner.Capability(planner, snapshot,
                    capability.directions().values(), index));
        }
        return List.copyOf(asyncCapabilities);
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
        boolean materialInputs = requirements.stream().anyMatch(MachineRequirement::usesInputScope);
        boolean unresolved = routing != null && scope == null && routing.scopes(materialInputs).size() > 1;
        List<AsyncRequirementPlanner.Requirement> preparedRequirements = new ArrayList<>();
        List<Integer> fallback = new ArrayList<>();
        var resources = capturedResources(asyncCapabilities);
        Set<Identifier> unknownInputs = new HashSet<>();
        if (!unresolved && materialInputs && selected.kind() != InputScope.Kind.LEGACY) {
            Set<Integer> known = new HashSet<>();
            if (routing != null) for (var source : routing.sources()) known.add(source.capabilityIndex());
            for (var port : asyncCapabilities) {
                if (port.directions().contains(IOType.INPUT) && !known.contains(port.sourceCapabilityIndex()))
                    unknownInputs.add(port.capabilityId());
            }
        }
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            boolean unknownSource = requirement.usesInputScope()
                    && requirement.type().capabilityIds().stream().anyMatch(unknownInputs::contains);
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
        return describeStage(requirements, parallelism, new ProgramStartCapture(this), outputPolicies);
    }

    /** Converts already captured values to persistent rules; probability sampling remains live. */
    public static Stage prepareCompiledStage(List<MachineRequirement> requirements, long parallelism,
                                             List<AsyncRequirementPlanner.Capability> asyncCapabilities,
                                             Map<Integer, OutputPolicy> outputPolicies) {
        return describeStage(requirements, parallelism, capturedResources(asyncCapabilities), outputPolicies);
    }

    public static Stage describeStage(List<MachineRequirement> requirements, long parallelism, TickCapture resources,
                                      Map<Integer, OutputPolicy> outputPolicies) {
        if (requirements == null || parallelism <= 0L) {
            throw new IllegalArgumentException("requirements must not be null and parallelism must be positive");
        }
        List<AsyncRequirementPlanner.Requirement> prepared = new ArrayList<>();
        List<Integer> fallback = new ArrayList<>();
        List<OutputPolicy> policies = new ArrayList<>(requirements.size());
        for (int index = 0; index < requirements.size(); index++) {
            MachineRequirement requirement = requirements.get(index);
            AsyncRequirementPlanner.Requirement description = !requirement.tags().isEmpty() ? null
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
        return plan(startRequirements(recipe), parallelism, RecipeModifier.IOType.INPUT,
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
        List<MachineRequirement> requirements = startRequirements(allRequirements);
        PlanningResult result = plan(requirements, requestedParallelism, null, Set.of(), Set.of(),
                partialOutputPolicies(requirements, recipe.allowPartialOutputs()));
        if (!result.successful()) return result;
        List<RecipeModifier> durationModifiers = new ArrayList<>(recipe.modifiers());
        durationModifiers.addAll(modifiers);
        int duration = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, Math.round(
                IntegrationTypeHelper.applyDuration(durationModifiers, recipe.getRecipeTotalTickTime()))));
        PlanningResult prefetchFailure = validatePrefetch(allRequirements, duration, result.plan().parallelism());
        return prefetchFailure == null ? result : prefetchFailure;
    }

    private List<MachineRequirement> startRequirements(MachineRecipe recipe) {
        return startRequirements(recipe.runtimeRequirements(modifiers));
    }

    private List<MachineRequirement> startRequirements(List<MachineRequirement> requirements) {
        boolean hasPrefetch = capabilities.stream()
                .anyMatch(capability -> capability.facet(RecipeEnergyPrefetchFacet.class).isPresent());
        return EnergyPrefetchPlanner.startRequirements(requirements, hasPrefetch);
    }

    private @Nullable PlanningResult validatePrefetch(List<MachineRequirement> requirements, int duration,
                                                       long parallelism) {
        List<RecipeEnergyPrefetchFacet> facets = capabilities.stream()
                .map(capability -> capability.facet(RecipeEnergyPrefetchFacet.class).orElse(null))
                .filter(Objects::nonNull).toList();
        var reserved = EnergyPrefetchPlanner.reserve(requirements, duration, parallelism, facets);
        if (reserved.failedIndex() >= 0) return prefetchFailure(requirements, reserved.failedIndex());
        EnergyPrefetchPlanner.discard(reserved.allocations());
        return null;
    }

    private static PlanningResult prefetchFailure(List<MachineRequirement> requirements, int requirementIndex) {
        int index = Math.max(0, Math.min(requirementIndex, requirements.size() - 1));
        MachineRequirement requirement = requirements.get(index);
        return new PlanningResult(null,
                RequirementHandlerSupport.blocked(requirement, BuiltinFailureReasons.MISSING_ENERGY),
                List.of(), index);
    }

    /** Preserve the restart's full feasibility check and the initial start's input-only payment plan. */
    public PlanningResult planAdmission(RequirementPlanner planner, List<MachineRequirement> requirements,
                                        long parallelism, boolean restart, boolean partialOutputs) {
        List<Integer> indexes = indexes(requirements.size());
        if (!restart) indexes.removeIf(i -> !requirements.get(i).io().isInput());
        return planner.plan(indexes.stream().map(requirements::get).toList(), capabilities,
                planningContext(parallelism, restart ? partialOutputPolicies(requirements, partialOutputs) : Map.of()), indexes);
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

    public PlanningResult planInputRequirements(List<MachineRequirement> requirements, long parallelism,
                                                 Set<Integer> consumedAtStart, Set<Integer> retainedInputs) {
        return planInputs(requirements, parallelism, consumedAtStart, retainedInputs);
    }

    public PlanningResult planOutputRequirements(List<MachineRequirement> requirements, long parallelism,
                                                  boolean allowPartialOutputs) {
        return plan(requirements, parallelism, RecipeModifier.IOType.OUTPUT, Set.of(), Set.of(),
                partialOutputPolicies(requirements, allowPartialOutputs));
    }

    public PlanningResult planOutputRequirements(List<MachineRequirement> requirements, List<MachineOutput> outputs,
                                                  long parallelism, boolean allowPartialOutputs) {
        IndexedRequirements replacement = replaceOutputs(requirements, outputs);
        return planSelected(replacement.requirements(), replacement.indexes(), parallelism,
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
                                                                                TickCapture resources) {
        var demand = RequirementHandlerRegistry.captureTick(requirement, parallelism, resources);
        if (demand == null) return null;
        var scoped = demand.requests().stream().map(AsyncCapabilityRequest::capabilityId)
                .filter(requirement::usesInputScope).collect(Collectors.toUnmodifiableSet());
        return new AsyncRequirementPlanner.Requirement(index, demand.amount(), IOType.valueOf(requirement.io().name()),
                demand.requests(), scoped);
    }

    /** Ordered distinct keys, scoped to one immutable set of snapshots. */
    public static TickCapture capturedResources(List<AsyncRequirementPlanner.Capability> capabilities) {
        record Route(Identifier family, IOType direction) {}
        Map<Route, List<AsyncResourceValue>> cache = new HashMap<>();
        return (family, direction) -> cache.computeIfAbsent(new Route(family, direction), route -> {
            var values = new LinkedHashSet<AsyncResourceValue>();
            for (var port : capabilities) {
                if (port.directions().contains(direction) && port.snapshot() instanceof AsyncCapabilitySnapshot.Resource resource
                        && family.equals(resource.capabilityId())) {
                    for (var slot : resource.slots()) slot.resource().ifPresent(values::add);
                }
            }
            return List.copyOf(values);
        });
    }

    private PlanningResult plan(List<MachineRequirement> source, long parallelism, RecipeModifier.IOType direction,
                                Set<Integer> consumedAtStart, Set<Integer> retainedInputs,
                                Map<Integer, OutputPolicy> outputPolicies) {
        if (source == null) throw new IllegalArgumentException("requirements must not be null");
        List<MachineRequirement> requirements = new ArrayList<>();
        List<Integer> requirementIndexes = new ArrayList<>();
        for (int index = 0; index < source.size(); index++) {
            MachineRequirement requirement = source.get(index);
            if (direction != null && requirement.io() != direction) continue;
            if (consumedAtStart.contains(index)) continue;
            if (retainedInputs.contains(index)) requirement = requirement.retainedInput();
            requirements.add(requirement);
            requirementIndexes.add(index);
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
                policies, inputRouting, inputScope, sampling);
    }

    private PlanningResult planSelected(List<MachineRequirement> source, List<Integer> sourceIndexes,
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
        return planSelected(requirements, parallelism, outputPolicies, requirementIndexes);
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


    public PlanningResult planRequirements(List<MachineRequirement> requirements, long parallelism,
                                           Map<Integer, OutputPolicy> outputPolicies, List<Integer> requirementIndexes) {
        return new RequirementPlanner().plan(requirements, capabilities, planningContext(parallelism, outputPolicies), requirementIndexes);
    }
}
