package cn.howxu.mmcr.internal.recipe;


import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.capability.facet.EnergyOutputAdmissionFacet;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.facet.ItemHandlerFacet;
import cn.howxu.mmcr.api.capability.facet.FluidHandlerFacet;
import cn.howxu.mmcr.api.capability.plan.InputRoutingIndex;
import cn.howxu.mmcr.internal.capability.NativeReservationAccess;
import cn.howxu.mmcr.internal.capability.NativeStackSync;
import cn.howxu.mmcr.internal.storage.LongItemStorage;
import cn.howxu.mmcr.internal.storage.LongFluidStorage;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.recipe.EffectiveRecipe;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirement;
import cn.howxu.mmcr.internal.capability.NativeAsyncResourceValues;
import cn.howxu.mmcr.internal.diagnostic.FactorySearchTrace;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Candidate;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Kind;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Overlap;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Port;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Rule;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Scope;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Server-thread capture of native search rules, resource predicates and slot-specific output policies.
 *
 * @author howxu <dev@howxu.cn>
 */
final class RecipeSearchCapture {
    private final List<MachineCapability> capabilities;
    private final ConditionCapture.Ports conditionPorts;
    private final @Nullable InputRoutingFacet routing;
    private static final Overlap NO_PAIR = new Overlap(Set.of(), false, false, false, Set.of());
    private @Nullable InputRoutingIndex routingIndex;
    private final Set<Integer> routedSources;
    private final Map<Boolean, List<Scope>> scopeCache = new HashMap<>();
    private final Map<MatchingKey, List<Integer>> matchingCapabilities = new HashMap<>();
    private final Map<LiveKey, Boolean> liveMatches = new HashMap<>();
    private final Map<MachineRequirement, MachineRequirement> projections = new IdentityHashMap<>();
    private final Map<MachineRequirement, Boolean> nativeHandlers = new IdentityHashMap<>();
    private final Map<Object, Map<OutputPolicy, long[]>> outputCapacities = new IdentityHashMap<>();
    private final List<AsyncCapabilitySnapshot> pools = new ArrayList<>();
    private final Map<Integer, AsyncCapabilitySnapshot> snapshots = new HashMap<>();
    private final Map<Object, Map<Object, Integer>> resourceCells = new IdentityHashMap<>();
    private final Map<Object, Integer> valueCells = new IdentityHashMap<>();
    private final Map<Object, Set<AsyncResourceValue>> matchingResources = new HashMap<>();
    private final Map<Object, Boolean> resourceValidity = new HashMap<>();
    private final Map<MachineRequirement, OutputResource> outputResources = new IdentityHashMap<>();
    private final RecipeSearchResources resources = new RecipeSearchResources();
    private final Map<PortKey, CapturedPorts> portLayouts = new HashMap<>();
    private final Map<MachineRecipe, Overlap> overlaps = new IdentityHashMap<>();
    private final ResourcePort[] resourcePorts;
    private final boolean[] liveCapabilities;

    private RecipeSearchCapture(CapabilitySnapshot capabilities) {
        this.capabilities = capabilities.capabilities();
        conditionPorts = new ConditionCapture.Ports(this.capabilities, snapshots);
        resourcePorts = new ResourcePort[this.capabilities.size()];
        liveCapabilities = new boolean[this.capabilities.size()];
        routing = capabilities.facets(InputRoutingFacet.class).stream().findFirst().orElse(null);
        routedSources = routing == null ? Set.of() : routing.sources().stream()
                .map(InputRoutingFacet.Source::capabilityIndex).collect(Collectors.toUnmodifiableSet());
    }

    static RecipeSearchSnapshot capture(ControllerRuntimeSnapshot runtime, long catalogVersion,
                                         long maximumParallelism, List<EffectiveRecipe> recipes,
                                         CapabilitySnapshot capabilities, boolean routingOmitted) {
        return new RecipeSearchCapture(capabilities).capture(runtime, catalogVersion, maximumParallelism, recipes,
                routingOmitted);
    }

    private RecipeSearchSnapshot capture(ControllerRuntimeSnapshot runtime, long catalogVersion,
                                          long maximumParallelism, List<EffectiveRecipe> recipes, boolean routingOmitted) {
        var trace = FactorySearchTrace.preparing();
        Set<ResourceLocation> needed = new HashSet<>();
        boolean hasEnergyInput = false;
        for (EffectiveRecipe recipe : recipes) {
            for (MachineRequirement declared : recipe.requirements()) {
                var requirement = projections.computeIfAbsent(declared, MachineRequirement::searchProjection);
                if (requirement instanceof EnergyRequirement && requirement.io().isInput()) hasEnergyInput = true;
                if (!nativeHandlers.computeIfAbsent(requirement, RecipeSearchCapture::nativeHandler)) continue;
                needed.addAll(requirement.type().capabilityIds());
                if (!outputResources.containsKey(requirement)) {
                    OutputResource output = nativeOutput(requirement);
                    if (output != null) {
                        outputResources.put(requirement, output);
                        resources.add(requirement.type().id(), output.value());
                    }
                }
            }
        }
        boolean hasPrefetch = hasEnergyInput && capabilities.stream()
                .anyMatch(capability -> capability.facet(RecipeEnergyPrefetchFacet.class).isPresent());
        try (var ignored = AsyncPlanningFacet.beginCaptureScope()) {
            for (int index = 0; index < capabilities.size(); index++) {
                MachineCapability capability = capabilities.get(index);
                if (!needed.contains(capability.view().type().id())) continue;
                AsyncPlanningFacet facet = capability.facet(AsyncPlanningFacet.class).orElse(null);
                if (facet == null) continue;
                long readStart = trace == null ? 0 : System.nanoTime();
                AsyncCapabilitySnapshot snapshot = facet.captureSnapshot();
                if (trace != null) trace.timing("physicalSnapshot", readStart);
                snapshots.put(index, snapshot);
                Object storage = resourceStorage(capability);
                var physical = storage instanceof ResourceSearch.Access custom ? custom.searchStorage() : storage;
                liveCapabilities[index] = physical instanceof NativeReservationAccess access && access.requiresServerOutputPlanning()
                        || capability.facet(RecipeEnergyPrefetchFacet.class).isPresent()
                        || capability.facet(EnergyOutputAdmissionFacet.class).isPresent();
                if (snapshot instanceof AsyncCapabilitySnapshot.Resource resource && storage != null) {
                    ItemHandlerFacet items = capability.facet(ItemHandlerFacet.class).orElse(null);
                    var view = trace != null && items != null && capability.view().directions().supports(IOType.INPUT)
                            ? new FactorySearchTrace.Inventory(resource.slots().size()) : null;
                    int[] slotPools = new int[resource.slots().size()];
                    for (int slot = 0; slot < slotPools.length; slot++) {
                        if (view != null) {
                            var observed = resource.slots().get(slot);
                            observed.resource().ifPresent(value -> view.slot(value.resourceId(), observed.amount()));
                        }
                        int pool = resourceCell(storage, resource, slot);
                        slotPools[slot] = pool;
                        ((AsyncCapabilitySnapshot.Resource) pools.get(pool)).slots().getFirst().resource()
                                .ifPresent(value -> resources.add(capability.view().type().id(), value));
                    }
                    if (view != null) trace.input(view);
                    resourcePorts[index] = new ResourcePort(storage, slotPools, items != null && items.supportsLargeStacks(),
                            outputCapacities.computeIfAbsent(storage, ignoredStorage -> new HashMap<>()));
                }
            }
        }
        long candidateStart = trace == null ? 0 : System.nanoTime();
        boolean single = recipes.size() == 1;
        List<Candidate> candidates = new ArrayList<>(recipes.size());
        for (EffectiveRecipe recipe : recipes) {
            MachineRecipe source = recipe.source();
            FailureReason staticFailure = !runtime.moduleConnectionStatus().canRunRecipe(source.requiredHostIds())
                    ? BuiltinFailureReasons.MODULE_CONNECTION : source.stageRequirements().stream()
                    .anyMatch(stage -> Math.max(1, runtime.structure().matchedStage()) < stage.minStage())
                    ? BuiltinFailureReasons.STAGE_INSUFFICIENT : AsyncRequirementPlanner.capturedRequirementFailure(runtime, source);
            List<Rule> rules = new ArrayList<>();
            RecipeSearchProof.Reason proof = null;
            int proofIndex = -1;
            boolean material = false;
            for (int index = 0; index < recipe.requirements().size(); index++) {
                var declared = recipe.requirements().get(index);
                MachineRequirement requirement = projections.get(declared);
                boolean input = requirement.io() == RecipeModifier.IOType.INPUT;
                boolean materialRule = input && requirement.type().capabilityIds().stream()
                        .anyMatch(id -> RequirementPlanner.isMaterialInput(IOType.INPUT, id));
                material |= materialRule;
                if (materialRule && routingOmitted) { proof = RecipeSearchProof.Reason.INCOMPLETE_ROUTING; proofIndex = index; }
                // A proof owns the entire candidate. Keep classifying material scopes (and omitted routing),
                // but no worker will execute a later rule or compare a sibling in this search.
                if (single && proof != null) continue;
                if (requirement instanceof EnergyRequirement energy && energy.io() == RecipeModifier.IOType.INPUT
                        && hasPrefetch
                        && proof == null) { proof = RecipeSearchProof.Reason.LIVE_CAPABILITY; proofIndex = index; }
                if (!nativeHandlers.computeIfAbsent(requirement, RecipeSearchCapture::nativeHandler)) {
                    if (proof == null) { proof = RecipeSearchProof.Reason.OPAQUE_REQUIREMENT; proofIndex = index; }
                    continue;
                }
                List<Integer> matching = matching(requirement);
                if (materialRule && (routingOmitted || routing != null && matching.stream().anyMatch(occurrence ->
                        !routedSources.contains(occurrence)))) {
                    if (proof == null) { proof = RecipeSearchProof.Reason.INCOMPLETE_ROUTING; proofIndex = index; }
                }
                boolean live = liveMatches.computeIfAbsent(new LiveKey(requirement.type().id(), matching),
                        ignored -> matching.stream().anyMatch(occurrence -> {
                    AsyncCapabilitySnapshot snapshot = snapshots.get(occurrence);
                    boolean shapeMatches = requirement instanceof ConditionCapture condition ? condition.supportsPort(capabilities.get(occurrence), snapshot)
                            : requirement.scalarRule() != null ? snapshot instanceof AsyncCapabilitySnapshot.Scalar
                            : snapshot instanceof AsyncCapabilitySnapshot.Resource;
                    return !shapeMatches || requirement.scalarRule() != null && !requirement.acceptsScalarPort(capabilities.get(occurrence))
                            || snapshot instanceof AsyncCapabilitySnapshot.Resource && resourcePorts[occurrence] == null
                            || liveCapabilities[occurrence];
                }));
                if (live && !(requirement instanceof LevelRequirement) && !(requirement instanceof StageRequirement)) {
                    if (proof == null) { proof = RecipeSearchProof.Reason.LIVE_CAPABILITY; proofIndex = index; }
                    continue;
                }
                var captured = rule(index, requirement, source.allowPartialOutputs(), matching);
                rules.add(captured.forSource(declared.type().id(), materialRule,
                        materialRule && declared.execution().recordsStartPayment() && declared.consumptionProbability() == 0F,
                        requirement instanceof ResourceSearch resource ? resource.missingScopeReason() : null));
            }
            boolean proofOnly = single && proof != null;
            List<Scope> scopes = proofOnly ? inputs(material).stream().map(scope -> new Scope(scope, Set.of())).toList()
                    : scopes(material);
            if (proofOnly && trace != null) trace.count("singleCandidateProof", 1);
            candidates.add(new Candidate(source.id(), source.priority(), source.inputRequirementCount(),
                    Math.min(maximumParallelism, recipe.parallelismLimit()), staticFailure == null ? null : staticFailure.id(),
                    rules, scopes, single ? NO_PAIR : overlaps.computeIfAbsent(source, RecipeSearchCapture::overlap), proof, proofIndex));
        }
        if (trace != null) trace.timing("candidateRulesAndOverlapDescriptors", candidateStart);
        return new RecipeSearchSnapshot(new RecipeSearchSnapshot.Stamp(catalogVersion, runtime.structure().version(),
                runtime.capabilityVersion(), runtime.modifierVersion(), runtime.stateVersion(), runtime.upgradeContentRevision(),
                routing == null ? -1L : routing.revision(), runtime.maxParallelism(), runtime.factory().laneLimit()), pools, candidates);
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

    private List<Integer> matching(MachineRequirement requirement) {
        MatchingKey key = new MatchingKey(requirement.type().id(), requirement.io(), requirement.tags(),
                predicate(requirement));
        return matchingCapabilities.computeIfAbsent(key, ignored -> findMatching(requirement));
    }

    private List<Integer> findMatching(MachineRequirement requirement) {
        List<Integer> matching = new ArrayList<>();
        // Keep occurrence indexes, including repeated references to the very same capability object.
        var ids = requirement.type().capabilityIds();
        IOType direction = IOType.valueOf(requirement.io().name());
        for (int index = 0; index < capabilities.size(); index++) {
            MachineCapability capability = capabilities.get(index);
            if (!ids.contains(capability.view().type().id())
                    || !capability.view().directions().supports(direction)
                    || !requirement.tags().isEmpty() && requirement.tags().stream().noneMatch(capability.view()::matchesTag)) continue;
            if (requirement instanceof ResourceSearch resource && !resource.matchesPort(capability)
                    || requirement instanceof ConditionCapture condition && !condition.matchesPort(capability)) continue;
            matching.add(index);
        }
        if (direction == IOType.OUTPUT) matching.sort(Comparator.comparingInt(
                (Integer index) -> capabilities.get(index).outputPriority()).reversed());
        return matching;
    }

    private Rule rule(int index, MachineRequirement requirement, boolean partial, List<Integer> matching) {
        IOType direction = IOType.valueOf(requirement.io().name());
        boolean output = direction == IOType.OUTPUT;
        Kind kind = Kind.NOOP;
        long amount = 0L;
        double heat = 0D;
        float chance = 1F;
        float consume = 1F;
        boolean valid = true;
        Set<AsyncResourceValue> accepted = Set.of();
        OutputResource capturedOutput = outputResources.get(requirement);
        Object nativeOutput = capturedOutput == null ? null : capturedOutput.resource();
        AsyncResourceValue outputValue = capturedOutput == null ? null : capturedOutput.value();
        ResourceLocation reason = (output ? BuiltinFailureReasons.MISSING_OUTPUT : BuiltinFailureReasons.MISSING_INPUT).id();
        if (requirement instanceof ConditionCapture condition)
            return condition.captureRule(index, partial, matching, conditionPorts);
        if (requirement instanceof ItemRequirement item) {
            kind = Kind.RESOURCE;
            amount = output ? capturedOutput == null ? 0L : capturedOutput.amount() : item.count();
            chance = item.chance();
            consume = item.consumeChance();
            valid = output ? !partial || nativeOutput != null : item.item() != null;
            if (!output && valid) accepted = matchingResources.computeIfAbsent(
                    new ItemPredicate(item.item(), item.components()), ignored -> resources.matching(item));
        } else if (requirement instanceof FluidRequirement fluid) {
            kind = Kind.RESOURCE;
            amount = output ? capturedOutput == null ? 0L : capturedOutput.amount() : fluid.amount();
            chance = fluid.chance();
            consume = fluid.consumeChance();
            valid = output ? !partial || nativeOutput != null : fluid.fluid() != null;
            if (!output && valid) accepted = matchingResources.computeIfAbsent(fluid.fluid(), ignored -> resources.matching(fluid));
        } else if (requirement instanceof ResourceSearch resource) {
            kind = Kind.RESOURCE;
            amount = resource.amount();
            chance = resource.chance();
            consume = resource.consumptionProbability();
            var predicate = predicate(requirement);
            valid = resourceValidity.computeIfAbsent(predicate, ignored -> resource.validResource());
            if (valid && !output) accepted = matchingResources.computeIfAbsent(predicate,
                    ignored -> resource.accepted(resources.all(requirement.type().id())));
            reason = resource.failure(valid, matching.isEmpty());
        } else if (requirement.scalarRule() != null) {
            var scalar = requirement.scalarRule();
            kind = scalar.rateLimited() ? Kind.SCALAR : Kind.QUANTITY;
            amount = scalar.amount();
            chance = scalar.outputChance();
            consume = scalar.consumeChance();
            reason = scalar.failure();
        }
        Kind capturedKind = kind;
        CapturedPorts capturedPorts = portLayouts.computeIfAbsent(new PortKey(kind, direction, matching, outputValue,
                predicate(requirement)),
                ignored -> capturePorts(requirement, capturedKind, matching, nativeOutput, outputValue));
        List<Port> ports = capturedPorts.ports();
        if (valid && output && capturedPorts.rejected() != null && ports.stream().noneMatch(port -> {
            var slot = ((AsyncCapabilitySnapshot.Resource) pools.get(port.pool())).slots().getFirst();
            return (slot.resource().isEmpty() || slot.resource().get().equals(outputValue)) && port.capacity() > slot.amount();
        })) reason = capturedPorts.rejected();
        return new Rule(index, requirement.type().id(), kind, direction, Math.max(0L, amount), heat, chance, consume,
                output && partial, valid, accepted, outputValue, ports, reason);
    }

    private CapturedPorts capturePorts(MachineRequirement requirement, Kind kind, List<Integer> matching,
                                       @Nullable Object nativeOutput, @Nullable AsyncResourceValue outputValue) {
        boolean output = requirement.io() == RecipeModifier.IOType.OUTPUT;
        List<Port> ports = new ArrayList<>();
        ResourceLocation rejected = null;
        for (int occurrence : matching) {
            MachineCapability capability = capabilities.get(occurrence);
            AsyncCapabilitySnapshot snapshot = snapshots.get(occurrence);
            if (kind == Kind.RESOURCE) {
                ResourcePort port = resourcePorts[occurrence];
                if (port == null) continue;
                var resource = requirement instanceof ResourceSearch keyed ? keyed : null;
                long[] capacities = !output || nativeOutput == null || resource != null ? null : outputCapacities(port, nativeOutput, outputValue);
                for (int slot = 0; slot < port.pools().length; slot++) {
                    var policy = resource == null ? null : resource.limits(capability, slot);
                    if (policy != null && policy.rejected() != null) rejected = policy.rejected();
                    int pool = port.pools()[slot];
                    long capacity = !output || nativeOutput == null ? 0L
                            : policy != null ? policy.capacity() : capacities[slot];
                    ports.add(new Port(pool, occurrence, capacity, policy == null ? Long.MAX_VALUE : policy.inputLimit()));
                }
            } else if ((kind == Kind.SCALAR || kind == Kind.QUANTITY) && snapshot instanceof AsyncCapabilitySnapshot.Scalar) {
                Object identity = capability.facet(AsyncPlanningFacet.class).orElseThrow().planningIdentity();
                int pool = valueCells.computeIfAbsent(identity, ignored -> {
                    pools.add(snapshot);
                    return pools.size() - 1;
                });
                AsyncCapabilitySnapshot.Scalar scalar = (AsyncCapabilitySnapshot.Scalar) pools.get(pool);
                if (kind != Kind.QUANTITY
                        || ports.stream().noneMatch(port -> port.pool() == pool)) {
                    ports.add(new Port(pool, occurrence, scalar.capacity(), scalar.transferLimit()));
                }
            }
        }
        return new CapturedPorts(List.copyOf(ports), rejected);
    }

    private long[] outputCapacities(ResourcePort port, Object resource, AsyncResourceValue value) {
        return port.outputCapacities().computeIfAbsent(new OutputPolicy(value, port.largeStacks()), ignored -> {
            long[] capacities = new long[port.pools().length];
            long stackLimit = resource instanceof ItemStack item && !port.largeStacks() ? item.getMaxStackSize() : Long.MAX_VALUE;
            for (int slot = 0; slot < capacities.length; slot++) {
                long capacity;
                if (port.storage() instanceof IItemHandler handler && resource instanceof ItemStack item) {
                    if (!handler.isItemValid(slot, item)) continue;
                    capacity = handler instanceof NativeStackSync.Item sync ? sync.capacity(slot, item)
                            : handler instanceof LongItemStorage local ? local.capacity(slot) : handler.getSlotLimit(slot);
                } else if (port.storage() instanceof IFluidHandler handler && resource instanceof FluidStack fluid) {
                    if (!handler.isFluidValid(slot, fluid)) continue;
                    capacity = handler instanceof NativeStackSync.Fluid sync ? sync.capacity(slot)
                            : handler instanceof LongFluidStorage local ? local.capacity(slot) : handler.getTankCapacity(slot);
                } else continue;
                capacities[slot] = Math.max(0L, Math.min(capacity, stackLimit));
            }
            return capacities;
        });
    }

    private static @Nullable Object resourceStorage(MachineCapability capability) {
        ItemHandlerFacet item = capability.facet(ItemHandlerFacet.class).orElse(null);
        if (item != null) return item.itemHandler();
        FluidHandlerFacet fluid = capability.facet(FluidHandlerFacet.class).orElse(null);
        if (fluid != null) return fluid.fluidHandler();
        return capability instanceof ResourceSearch.Access ? capability : null;
    }

    private int resourceCell(Object storage, AsyncCapabilitySnapshot.Resource snapshot, int slot) {
        var physical = storage instanceof ResourceSearch.Access custom ? custom.searchStorage() : storage;
        Object identity = physical instanceof NativeReservationAccess access ? access.reservationIdentity()
                : storage instanceof ResourceSearch.Access custom ? custom.searchIdentity() : storage;
        Object key = physical instanceof NativeReservationAccess access ? access.reservationSlot(slot)
                : storage instanceof ResourceSearch.Access custom ? custom.searchSlot(slot) : slot;
        Map<Object, Integer> cells = resourceCells.computeIfAbsent(identity, ignored -> new HashMap<>());
        return cells.computeIfAbsent(key, ignored -> {
            var value = snapshot.slots().get(slot);
            pools.add(new AsyncCapabilitySnapshot.Resource(snapshot.capabilityId(), List.of(
                    new AsyncCapabilitySnapshot.ResourceSlot(value.resource(), value.amount(), Long.MAX_VALUE))));
            return pools.size() - 1;
        });
    }


    private static boolean nativeHandler(MachineRequirement requirement) {
        Object handler = RequirementHandlerRegistry.handlerFor(requirement.type());
        return requirement instanceof ItemRequirement && handler instanceof ItemRequirementHandler
                || requirement instanceof FluidRequirement && handler instanceof FluidRequirementHandler
                || requirement instanceof EnergyRequirement && handler instanceof EnergyRequirementHandler
                || requirement instanceof LevelRequirement && handler instanceof LevelRequirementHandler
                || requirement instanceof StageRequirement && handler instanceof StageRequirementHandler
                || requirement instanceof ConditionCapture condition && handler == requirement.type().handler() && condition.searchAvailable()
                || requirement.scalarRule() != null && handler == requirement.type().handler()
                    && requirement.derivationVersion() != null
                || requirement instanceof ResourceSearch resource && handler == requirement.type().handler() && resource.searchAvailable();
    }

    private static @Nullable OutputResource nativeOutput(MachineRequirement requirement) {
        if (requirement.io() != RecipeModifier.IOType.OUTPUT) return null;
        Object resource;
        long amount;
        if (requirement instanceof ItemRequirement item) {
            ItemStack stack = item.stack(null);
            if (stack.isEmpty()) return null;
            resource = stack.copyWithCount(1);
            amount = stack.getCount();
        } else if (requirement instanceof FluidRequirement fluid) {
            FluidStack stack = fluid.stack();
            if (stack.isEmpty()) return null;
            resource = stack.copyWithAmount(1);
            amount = stack.getAmount();
        } else if (requirement instanceof ResourceSearch keyed) {
            var value = keyed.outputValue();
            return value == null ? null : new OutputResource(value, value, keyed.amount());
        } else return null;
        return new OutputResource(resource, resource instanceof ItemStack item ? NativeAsyncResourceValues.item(item)
                : NativeAsyncResourceValues.fluid((FluidStack) resource), amount);
    }

    private record MatchingKey(ResourceLocation type, RecipeModifier.IOType direction, List<String> tags,
                               @Nullable Object chemical) { }

    /** @author howxu <dev@howxu.cn> */
    private record LiveKey(ResourceLocation type, List<Integer> occurrences) { }

    /** Capture-local slot mapping; native storage never enters the worker snapshot.
     * @author howxu <dev@howxu.cn>
     */
    private record ResourcePort(Object storage, int[] pools, boolean largeStacks,
                                Map<OutputPolicy, long[]> outputCapacities) { }
    /** @author howxu <dev@howxu.cn> */
    private record OutputPolicy(AsyncResourceValue resource, boolean largeStacks) { }
    /** @author howxu <dev@howxu.cn> */
    private record OutputResource(Object resource, AsyncResourceValue value, long amount) { }
    /** @author howxu <dev@howxu.cn> */
    private record PortKey(Kind kind, IOType direction, List<Integer> occurrences, @Nullable AsyncResourceValue output,
                           @Nullable Object chemical) { }
    /** @author howxu <dev@howxu.cn> */
    private record CapturedPorts(List<Port> ports, @Nullable ResourceLocation rejected) { }

    private static Overlap overlap(MachineRecipe recipe) {
        Set<ResourceLocation> items = new HashSet<>();
        Set<ResourceLocation> lightning = new HashSet<>();
        Set<ResourceLocation> scalarInputs = new HashSet<>();
        boolean anyItem = false;
        boolean hasItem = false;
        boolean custom = false;
        for (MachineRequirement requirement : recipe.requirements()) {
            if (requirement.io() != RecipeModifier.IOType.INPUT) continue;
            if (!nativeHandler(requirement)) { custom = true; continue; }
            if (requirement instanceof ResourceSearch resource && resource.overlapIdentity() != null) lightning.add(resource.overlapIdentity());
            if (requirement.scalarRule() != null && !requirement.scalarRule().rateLimited()) {
                scalarInputs.add(requirement.type().id());
            }
            if (!(requirement instanceof ItemRequirement item) || item.item() == null) continue;
            hasItem = true;
            try { for (ItemStack stack : item.item().getItems()) items.add(BuiltInRegistries.ITEM.getKey(stack.getItem())); }
            catch (UnsupportedOperationException ignored) { anyItem = true; }
        }
        return new Overlap(items, anyItem, hasItem, custom, lightning, scalarInputs);
    }

    private static @Nullable Object predicate(MachineRequirement requirement) {
        return requirement instanceof ResourceSearch resource ? List.of(requirement.type().id(), resource.predicateKey()) : null;
    }

    private record ItemPredicate(Object ingredient, Object components) {}
}
