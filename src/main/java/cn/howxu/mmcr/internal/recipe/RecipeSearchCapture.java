package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.capability.facet.EnergyOutputAdmissionFacet;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.plan.InputRoutingIndex;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.recipe.EffectiveRecipe;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnvironmentCondition;
import cn.howxu.mmcr.api.recipe.requirement.EnvironmentSnapshot;
import cn.howxu.mmcr.api.recipe.requirement.StructureCondition;
import cn.howxu.mmcr.api.recipe.requirement.ScalarRecipeRule;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Candidate;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Kind;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Port;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Rule;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Scope;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Server-thread capture of discovery inputs. Finish outputs and live payment do not use this snapshot.
 * @author howxu <dev@howxu.cn>
 */
final class RecipeSearchCapture implements RecipeSearchInput.Capture {
    private final List<MachineCapability> capabilities;
    private final ConditionCapture.Ports conditionPorts;
    private final @Nullable InputRoutingFacet routing;
    private @Nullable InputRoutingIndex routingIndex;
    private final Set<Integer> routedSources;
    private final Map<Boolean, List<Scope>> scopeCache = new HashMap<>();
    private final Map<Route, Matches> routes = new HashMap<>();
    private final Map<MachineRequirement, MachineRequirement> projections = new IdentityHashMap<>();
    private final Map<MachineRequirement, RecipeSearchInput> inputs = new IdentityHashMap<>();
    private final List<AsyncCapabilitySnapshot> pools = new ArrayList<>();
    private final Map<Integer, AsyncCapabilitySnapshot> snapshots = new HashMap<>();
    private final Map<Object, Map<Object, Integer>> resourceCells = new IdentityHashMap<>();
    private final Map<Object, Integer> valueCells = new IdentityHashMap<>();
    private final Map<Predicate, Set<AsyncResourceValue>> matchingResources = new HashMap<>();
    private final Map<Predicate, Boolean> resourceValidity = new HashMap<>();
    private final RecipeSearchResources resources = new RecipeSearchResources();
    private final Map<Layout, List<Port>> layouts = new HashMap<>();
    private final int[][] slotPools;
    private final boolean[] liveCapabilities;

    private RecipeSearchCapture(CapabilitySnapshot capabilities) {
        this.capabilities = capabilities.capabilities();
        conditionPorts = new ConditionCapture.Ports(this.capabilities, snapshots);
        slotPools = new int[this.capabilities.size()][];
        liveCapabilities = new boolean[this.capabilities.size()];
        routing = capabilities.facets(InputRoutingFacet.class).stream().findFirst().orElse(null);
        routedSources = routing == null ? Set.of() : routing.sources().stream()
                .map(InputRoutingFacet.Source::capabilityIndex).collect(Collectors.toUnmodifiableSet());
    }

    static boolean searchesInput(MachineRequirement requirement) {
        return requirement.io().isInput() && requirement.participatesInSearch();
    }

    static RecipeSearchSnapshot capture(ControllerRuntimeSnapshot runtime, long catalogVersion,
                                         long maximumParallelism, List<EffectiveRecipe> recipes,
                                         CapabilitySnapshot capabilities, boolean routingOmitted) {
        return capture(runtime, catalogVersion, maximumParallelism, recipes, capabilities, routingOmitted, null);
    }

    static RecipeSearchSnapshot capture(ControllerRuntimeSnapshot runtime, long catalogVersion,
                                         long maximumParallelism, List<EffectiveRecipe> recipes,
                                         CapabilitySnapshot capabilities, boolean routingOmitted, @Nullable EnvironmentSnapshot environment) {
        return new RecipeSearchCapture(capabilities).capture(runtime, catalogVersion, maximumParallelism, recipes,
                routingOmitted, environment);
    }

    private RecipeSearchSnapshot capture(ControllerRuntimeSnapshot runtime, long catalogVersion, long maximumParallelism,
                                          List<EffectiveRecipe> recipes, boolean routingOmitted, @Nullable EnvironmentSnapshot environment) {
        Set<ResourceLocation> needed = new HashSet<>();
        for (EffectiveRecipe recipe : recipes) for (MachineRequirement declared : recipe.requirements()) {
            var requirement = projections.computeIfAbsent(declared, MachineRequirement::searchProjection);
            if (!searchesInput(requirement) || inputs.containsKey(requirement)) continue;
            var input = RecipeSearchInput.forRequirement(requirement);
            inputs.put(requirement, input);
            if (input != null && input.usesPorts()) needed.addAll(requirement.type().capabilityIds());
        }
        try (var ignored = AsyncPlanningFacet.beginCaptureScope()) {
            for (int index = 0; index < capabilities.size(); index++) {
                var port = capabilities.get(index);
                var view = port.view();
                if (!view.directions().supports(IOType.INPUT) || !needed.contains(view.type().id())) continue;
                var facet = port.facet(AsyncPlanningFacet.class).orElse(null);
                if (facet == null) continue;
                var snapshot = facet.captureSnapshot();
                snapshots.put(index, snapshot);
                // The capture scope may share a snapshot across aliases. Never label another family's cells as ours.
                if (snapshot instanceof AsyncCapabilitySnapshot.Resource resource && !view.type().id().equals(resource.capabilityId())) {
                    liveCapabilities[index] = true;
                    continue;
                }
                var access = snapshot instanceof AsyncCapabilitySnapshot.Resource ? ResourceSearch.Access.of(port) : null;
                liveCapabilities[index] = access != null && access.requiresLiveSearch()
                        || port.facet(RecipeEnergyPrefetchFacet.class).isPresent() || port.facet(EnergyOutputAdmissionFacet.class).isPresent();
                if (access != null && access.searchStorage() != null && snapshot instanceof AsyncCapabilitySnapshot.Resource resource) {
                    var cells = resourceCells.computeIfAbsent(access.searchIdentity(), ignoredIdentity -> new HashMap<>());
                    int[] slots = slotPools[index] = new int[resource.slots().size()];
                    for (int slot = 0; slot < slots.length; slot++) {
                        var value = resource.slots().get(slot);
                        // An empty projection must not claim another family's occupied physical slot.
                        if (value.resource().isEmpty()) { slots[slot] = -1; continue; }
                        slots[slot] = cells.computeIfAbsent(access.searchSlot(slot), ignoredSlot -> {
                            pools.add(new AsyncCapabilitySnapshot.Resource(resource.capabilityId(), List.of(
                                    new AsyncCapabilitySnapshot.ResourceSlot(value.resource(), value.amount(), Long.MAX_VALUE))));
                            return pools.size() - 1;
                        });
                        resources.add(resource.capabilityId(), value.resource().get());
                    }
                }
            }
        }
        boolean single = recipes.size() == 1;
        List<Candidate> candidates = new ArrayList<>(recipes.size());
        for (EffectiveRecipe recipe : recipes) {
            MachineRecipe source = recipe.source();
            var staticFailure = runtime.moduleConnectionStatus().canRunRecipe(source.requiredHostIds())
                    ? StructureCondition.firstFailure(runtime, source.requirements(), true)
                    : new StructureCondition.Rejection(BuiltinFailureReasons.MODULE_CONNECTION, FailurePhase.RECIPE_SEARCH);
            var failure = staticFailure == null ? EnvironmentCondition.firstFailure(environment, source.environmentRequirements())
                    : staticFailure.reason();
            List<Rule> rules = new ArrayList<>();
            RecipeSearchProof.Reason proof = null;
            int proofIndex = -1;
            boolean material = false;
            for (int index = 0; index < recipe.requirements().size(); index++) {
                var declared = recipe.requirements().get(index);
                var requirement = projections.get(declared);
                if (!searchesInput(requirement)) continue;
                boolean materialRule = requirement.type().capabilityIds().stream().anyMatch(id -> RequirementPlanner.isMaterialInput(IOType.INPUT, id));
                material |= materialRule;
                if (materialRule && routingOmitted) { proof = RecipeSearchProof.Reason.INCOMPLETE_ROUTING; proofIndex = index; }
                if (single && proof != null) continue;
                var input = inputs.get(requirement);
                if (input == null) {
                    if (proof == null) { proof = RecipeSearchProof.Reason.OPAQUE_REQUIREMENT; proofIndex = index; }
                    continue;
                }
                var matching = matches(requirement, input);
                if (materialRule && routing != null && matching.occurrences().stream().anyMatch(i -> !routedSources.contains(i)) && proof == null) {
                    proof = RecipeSearchProof.Reason.INCOMPLETE_ROUTING; proofIndex = index;
                }
                if (matching.live()) {
                    if (proof == null) { proof = RecipeSearchProof.Reason.LIVE_CAPABILITY; proofIndex = index; }
                    continue;
                }
                rules.add(input.captureInput(index, requirement, matching.occurrences(), this).forSource(declared.type().id(), materialRule,
                        materialRule && declared.execution().recordsStartPayment() && declared.consumptionProbability() == 0F,
                        input.missingScopeReason()));
            }
            var scopes = single && proof != null ? inputs(material).stream().map(scope -> new Scope(scope, Set.of())).toList() : scopes(material);
            candidates.add(new Candidate(source.id(), source.priority(), source.inputRequirementCount(),
                    Math.min(maximumParallelism, recipe.parallelismLimit()), failure == null ? null : failure.id(),
                    rules, scopes, proof, proofIndex, staticFailure == null ? FailurePhase.RECIPE_SEARCH : staticFailure.phase()));
        }
        return new RecipeSearchSnapshot(new RecipeSearchSnapshot.Stamp(catalogVersion, runtime.structure().version(),
                runtime.capabilityVersion(), runtime.modifierVersion(), runtime.stateVersion(), runtime.upgradeContentRevision(),
                routing == null ? -1L : routing.revision(), runtime.maxParallelism(), runtime.factory().laneLimit()), pools, candidates);
    }

    private Matches matches(MachineRequirement requirement, RecipeSearchInput input) {
        if (!input.usesPorts()) return Matches.NONE;
        Object filter = input.portKey();
        return filter == null ? findMatches(requirement, input) : routes.computeIfAbsent(
                new Route(requirement.type().id(), requirement.tags(), filter), ignored -> findMatches(requirement, input));
    }

    private Matches findMatches(MachineRequirement requirement, RecipeSearchInput input) {
        List<Integer> result = new ArrayList<>();
        var families = requirement.type().capabilityIds();
        boolean live = false;
        for (int i = 0; i < capabilities.size(); i++) {
            var port = capabilities.get(i);
            var view = port.view();
            if (!families.contains(view.type().id()) || !view.directions().supports(IOType.INPUT)
                    || !requirement.tags().isEmpty() && requirement.tags().stream().noneMatch(view::matchesTag)
                    || !input.matchesPort(port)) continue;
            result.add(i);
            var snapshot = snapshots.get(i);
            live = live || liveCapabilities[i] || !input.supportsSnapshot(requirement, port, snapshot)
                    || snapshot instanceof AsyncCapabilitySnapshot.Resource && slotPools[i] == null;
        }
        return new Matches(List.copyOf(result), live);
    }

    @Override public ConditionCapture.Ports conditions() { return conditionPorts; }

    @Override public Rule resource(int index, RecipeSearchInput.Resource input, List<Integer> matching) {
        var id = input.type().id();
        var key = new Predicate(id, input.predicateKey());
        boolean valid = resourceValidity.computeIfAbsent(key, ignored -> input.validResource());
        var accepted = valid ? matchingResources.computeIfAbsent(key, ignored -> resources.matching(input)) : Set.<AsyncResourceValue>of();
        Object filter = input.portKey();
        var ports = filter == null ? resourcePorts(input, matching) : layouts.computeIfAbsent(
                new Layout(Kind.RESOURCE, id, matching, filter), ignored -> resourcePorts(input, matching));
        return new Rule(index, id, Kind.RESOURCE, IOType.INPUT, Math.max(0L, input.searchAmount()), 0D, input.chance(),
                input.consumptionProbability(), false, valid, accepted, null, ports, input.failure(valid, matching.isEmpty()));
    }

    private List<Port> resourcePorts(RecipeSearchInput.Resource input, List<Integer> matching) {
        List<Port> result = new ArrayList<>();
        for (int i : matching) {
            var slots = slotPools[i];
            for (int slot = 0; slot < slots.length; slot++) if (slots[slot] >= 0) {
                result.add(new Port(slots[slot], i, 0L, input.inputLimit(capabilities.get(i), slot)));
            }
        }
        return List.copyOf(result);
    }

    @Override public Rule scalar(int index, MachineRequirement requirement, ScalarRecipeRule rule, List<Integer> matching) {
        Kind kind = rule.rateLimited() ? Kind.SCALAR : Kind.QUANTITY;
        var ports = layouts.computeIfAbsent(new Layout(kind, requirement.type().id(), matching, null), ignored -> {
            List<Port> result = new ArrayList<>();
            for (int i : matching) {
                var identity = capabilities.get(i).facet(AsyncPlanningFacet.class).orElseThrow().planningIdentity();
                int pool = valueCells.computeIfAbsent(identity, ignoredIdentity -> { pools.add(snapshots.get(i)); return pools.size() - 1; });
                var value = (AsyncCapabilitySnapshot.Scalar) pools.get(pool);
                if (kind != Kind.QUANTITY || result.stream().noneMatch(port -> port.pool() == pool)) {
                    result.add(new Port(pool, i, value.capacity(), value.transferLimit()));
                }
            }
            return List.copyOf(result);
        });
        return new Rule(index, requirement.type().id(), kind, IOType.INPUT, rule.amount(), 0D, rule.outputChance(),
                rule.consumeChance(), false, true, Set.of(), null, ports, rule.failure());
    }

    private List<InputScope> inputs(boolean material) {
        return routing == null ? List.of(InputScope.legacy()) : routing.scopes(material);
    }

    private List<Scope> scopes(boolean material) {
        return scopeCache.computeIfAbsent(material, ignored -> inputs(material).stream().map(scope -> {
            if (routing == null || scope.kind() == InputScope.Kind.LEGACY) return new Scope(scope, Set.of());
            if (routingIndex == null) routingIndex = InputRoutingIndex.capture(routing);
            var predicate = routingIndex.allowed(scope);
            Set<Integer> allowed = new HashSet<>();
            for (int index = 0; index < capabilities.size(); index++) if (predicate.test(index)) allowed.add(index);
            return new Scope(scope, allowed);
        }).toList());
    }

    private record Matches(List<Integer> occurrences, boolean live) {
        static final Matches NONE = new Matches(List.of(), false);
    }
    private record Route(ResourceLocation type, List<String> tags, Object filter) {}
    private record Layout(Kind kind, ResourceLocation type, List<Integer> occurrences, @Nullable Object filter) {}
    private record Predicate(ResourceLocation type, @Nullable Object key) {}
}
