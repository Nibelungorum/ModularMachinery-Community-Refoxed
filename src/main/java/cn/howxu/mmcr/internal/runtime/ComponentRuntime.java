package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.api.capability.CapabilityHost;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.api.capability.facet.TickFacet;
import cn.howxu.mmcr.api.capability.facet.ValueFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.storage.CapabilityStorage;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.StatusSeverity;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickContext;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickResult;
import cn.howxu.mmcr.api.capability.storage.LongValueStorage;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.machine.modifier.ModifierTarget;
import cn.howxu.mmcr.api.machine.modifier.ModifierStacking;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.internal.capability.CapabilityFactories;
import cn.howxu.mmcr.internal.capability.FixedExecutionFacets;
import cn.howxu.mmcr.internal.capability.EnergyHatchCapability;
import cn.howxu.mmcr.internal.capability.FluidHatchCapability;
import cn.howxu.mmcr.internal.capability.ItemBusCapability;
import cn.howxu.mmcr.api.recipe.MachineComponent;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.api.recipe.modifier.ModifierRegistry;
import cn.howxu.mmcr.internal.multiblock.ModuleConnectionStatus;
import cn.howxu.mmcr.internal.storage.LongFluidStorage;
import cn.howxu.mmcr.internal.storage.LongItemStorage;
import cn.howxu.mmcr.internal.storage.LongEnergyHandler;
import cn.howxu.mmcr.internal.recipe.RequirementPlanner;
import cn.howxu.mmcr.internal.recipe.RecipeInputPorts;
import cn.howxu.mmcr.api.port.InputIsolationHost;
import cn.howxu.mmcr.internal.tile.FactorySchedulerBlockEntity;
import cn.howxu.mmcr.internal.tile.ParallelControllerBlockEntity;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.MMCR;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Owns the effective component, modifier, level, link, module, and capability state of a controller.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class ComponentRuntime {
    private static final ExecutionStatus UNSPECIFIED_TICK_OPERATION_FAILURE = new ExecutionStatus(
            MMCR.id("capability_tick_operation_failure"), StatusSeverity.FAILURE,
            MMCR.id("capability_tick"),
            FailureOccurrence.at(BuiltinFailureReasons.OPERATION_FAILED_WITHOUT_STATUS,
                    MMCR.id("capability_tick"),
                    FailurePhase.CAPABILITY_COMMIT, null, null,
                    Map.of("raw_reason_id", "operation_failed_without_status")));
    private RecipeInputPorts recipeInputPorts = new RecipeInputPorts(List.of(), List.of());
    private List<ProcessingComponent> components = List.of();
    private List<FactorySchedulerBlockEntity> factorySchedulers = List.of();
    private List<ParallelControllerBlockEntity> parallelControllers = List.of();
    private boolean simpleFactoryCapacity;
    private List<MachineCapability> capabilities = List.of();
    private List<MachineCapability> inputRoutingCandidates = List.of();
    private List<MachineCapability> tickFacetCandidates = List.of();
    private List<CapabilityIdentity> capabilityIdentity = List.of();
    private List<CapabilityPresentationSegment> capabilityPresentationSegments = List.of();
    private Map<BlockPos, List<Integer>> capabilitySourceIndices = Map.of();
    private Map<MachineCapability, List<Integer>> capabilityAliasIndices = Map.of();
    private List<Integer> capabilityProviderIndices = List.of();
    private long capabilityVersion;
    private long modifierVersion;
    private long stateVersion;
    private long inputIsolationChangeVersion;
    private InputRoutingFacet inputRouting = new InputRoutingFacet(0L, List.of(), List.of());
    private @Nullable InputRoutingFacet indexedInputRouting;
    private Set<BlockPos> inputSourcePositions = Set.of();
    private Map<BlockPos, Boolean> inputIsolationSettings = Map.of();
    private Map<BlockPos, InputIsolationHost> inputPortHosts = Map.of();
    private Set<BlockPos> legacyCapabilitySources = Set.of();
    private boolean fullyInputIsolated;
    private long componentPresentationEpoch;
    private long capabilityPresentationEpoch;
    private long capabilityContentRevision;
    private final Set<BlockPos> pendingCapabilitySources = new LinkedHashSet<>();
    private @Nullable BlockPos lastPendingSource;
    private long levelVersion;
    private long cachedComponentPresentationEpoch = Long.MIN_VALUE;
    private List<ControllerRuntimeSnapshot.ComponentPresentation> cachedComponentPresentations = List.of();
    private long cachedCapabilityPresentationEpoch = Long.MIN_VALUE;
    private List<ControllerRuntimeSnapshot.CapabilityPresentation> cachedCapabilityPresentations = List.of();
    private Map<String, List<MachineModifier>> foundModifiers = Map.of();
    private List<MachineModifier> flattenedModifiers = List.of();
    private Map<ResourceLocation, MachineLevel> foundLevels = Map.of();
    private Set<BlockPos> linkedPortPositions = Set.of();
    private ModuleConnectionStatus moduleConnectionStatus = ModuleConnectionStatus.disconnected();
    private int installedModuleCount;
    private List<UpgradeBusSnapshot> upgradeBuses = List.of();
    private List<ItemStack> upgradeItems = List.of();
    private Map<ResourceLocation, Long> upgradeModifierUnits = Map.of();
    private Map<ResourceLocation, List<MachineModifier>> upgradeModifiers = Map.of();
    private List<MachineModifier> smartInterfaceModifiers = List.of();
    private long upgradeContentRevision;
    private Set<ResourceLocation> allowedModifierIds = Set.of();

    public boolean replaceComponents(List<ProcessingComponent> components) {
        List<ProcessingComponent> nextComponents = List.copyOf(components == null ? List.of() : components);
        CapabilityState capabilityState = capabilityStateFor(nextComponents);
        List<MachineCapability> nextCapabilities = capabilityState.capabilities();
        List<CapabilityIdentity> nextIdentity = capabilityState.identity();
        boolean componentsChanged = !this.components.equals(nextComponents);
        boolean capabilitiesChanged = !capabilityIdentity.equals(nextIdentity);
        Map<BlockPos, InputIsolationHost> nextInputPorts = new LinkedHashMap<>();
        Set<BlockPos> nextLegacySources = new LinkedHashSet<>();
        List<FactorySchedulerBlockEntity> schedulers = new ArrayList<>();
        List<ParallelControllerBlockEntity> parallel = new ArrayList<>();
        for (ProcessingComponent component : nextComponents) {
            if (component.getContainer() instanceof FactorySchedulerBlockEntity scheduler) schedulers.add(scheduler);
            if (component.getContainer() instanceof ParallelControllerBlockEntity port) parallel.add(port);
            BlockPos position = component.getPos().immutable();
            if (component.getContainer() instanceof InputIsolationHost port) {
                if (port.supportsInputIsolation()) nextInputPorts.put(position, port);
            } else {
                nextLegacySources.add(position);
            }
        }
        List<CapabilityPresentationSegment> nextSegments = new ArrayList<>(capabilityState.segments());
        boolean presentationsChanged = nextSegments.size() != capabilityPresentationSegments.size();
        Map<BlockPos, List<Integer>> nextSources = new LinkedHashMap<>();
        Map<MachineCapability, List<Integer>> nextAliases = new IdentityHashMap<>();
        Map<MachineCapability, Integer> representatives = new IdentityHashMap<>();
        List<Integer> nextProviders = new ArrayList<>();
        for (int index = 0; index < nextSegments.size(); index++) {
            CapabilityPresentationSegment segment = nextSegments.get(index);
            if (index < capabilityPresentationSegments.size()
                    && capabilityPresentationSegments.get(index).sameSource(segment)) {
                segment = capabilityPresentationSegments.get(index);
                nextSegments.set(index, segment);
            } else {
                presentationsChanged = true;
            }
            Integer representative = representatives.get(segment.capability);
            if (representative == null) {
                representative = index;
                representatives.put(segment.capability, representative);
                nextProviders.add(representative);
            }
            List<Integer> sourceProviders = nextSources.computeIfAbsent(segment.sourcePos, ignored -> new ArrayList<>());
            if (!sourceProviders.contains(representative)) sourceProviders.add(representative);
            nextAliases.computeIfAbsent(segment.capability, ignored -> new ArrayList<>()).add(index);
        }
        this.components = nextComponents;
        factorySchedulers = List.copyOf(schedulers);
        parallelControllers = List.copyOf(parallel);
        simpleFactoryCapacity = schedulers.size() == 1 && schedulers.getFirst().getClass() == FactorySchedulerBlockEntity.class
                && (parallel.isEmpty() || parallel.size() == 1 && parallel.getFirst().getClass() == ParallelControllerBlockEntity.class);
        if (componentsChanged) {
            stateVersion++;
            componentPresentationEpoch++;
        }
        if (presentationsChanged || capabilitiesChanged || componentsChanged) {
            recipeInputPorts = new RecipeInputPorts(nextCapabilities, nextSegments.stream().map(s -> s.sourcePos).toList());
        }
        this.capabilities = nextCapabilities;
        inputPortHosts = immutableMap(nextInputPorts);
        legacyCapabilitySources = Set.copyOf(nextLegacySources);
        // Only verified fixed providers may skip queries. Unknown providers remain live and ordered.
        inputRoutingCandidates = nextCapabilities.stream()
                .filter(capability -> mayExposeExecutionFacet(capability, InputRoutingFacet.class)).toList();
        tickFacetCandidates = nextCapabilities.stream()
                .filter(capability -> mayExposeExecutionFacet(capability, TickFacet.class)).toList();
        indexedInputRouting = null;
        inputSourcePositions = Set.of();
        this.capabilityIdentity = nextIdentity;
        capabilityPresentationSegments = List.copyOf(nextSegments);
        capabilitySourceIndices = nextSources;
        capabilityAliasIndices = nextAliases;
        capabilityProviderIndices = List.copyOf(nextProviders);
        if (!pendingCapabilitySources.isEmpty()) {
            // Removed facets need not be readable. Conservatively retain all historical/current alias invalidation.
            for (CapabilityPresentationSegment segment : capabilityPresentationSegments) segment.dirty = true;
            pendingCapabilitySources.clear();
            lastPendingSource = null;
            cachedCapabilityPresentationEpoch = Long.MIN_VALUE;
        }
        if (presentationsChanged) {
            capabilityPresentationEpoch++;
            cachedCapabilityPresentations = List.of();
        }
        if (capabilitiesChanged) {
            capabilityVersion++;
        }
        refreshInputRouting();
        return componentsChanged;
    }

    public boolean hasFactoryScheduler() { return !factorySchedulers.isEmpty(); }

    public List<FactorySchedulerBlockEntity> factorySchedulers() { return factorySchedulers; }

    /** Lossless pair of live port settings; custom or multi-port layouts must use the general calculation. */
    long simpleFactoryCapacitySettings() {
        if (!simpleFactoryCapacity) return -1L;
        int parallel = parallelControllers.isEmpty() ? 0 : parallelControllers.getFirst().currentParallelism();
        return (long) factorySchedulers.getFirst().threadCount() << 32 | Integer.toUnsignedLong(parallel);
    }

    public List<ProcessingComponent> components() {
        return components;
    }

    public List<MachineCapability> capabilities() {
        return capabilities;
    }

    public RecipeInputPorts recipeInputPorts() { return recipeInputPorts; }

    public CapabilitySnapshot capabilitySnapshot() {
        return new CapabilitySnapshot(capabilities, List.of(inputRouting));
    }

    boolean inputRoutingProvidersAbsent() {
        return inputRoutingCandidates.isEmpty();
    }

    /** Resolves the same first facet as a snapshot without collecting all matches. */
    public InputRoutingFacet inputRouting() {
        for (int index = 0; index < inputRoutingCandidates.size(); index++) {
            InputRoutingFacet routing = inputRoutingCandidates.get(index).facet(InputRoutingFacet.class).orElse(null);
            if (routing != null) return routing;
        }
        return inputRouting;
    }

    /** Routing values are immutable; every lane shares this controller's current position index. */
    Set<BlockPos> inputSourcePositions(InputRoutingFacet routing) {
        if (indexedInputRouting != routing) {
            Set<BlockPos> positions = new HashSet<>();
            for (InputRoutingFacet.Port port : routing.inputPorts()) positions.add(port.position());
            inputSourcePositions = Collections.unmodifiableSet(positions);
            indexedInputRouting = routing;
        }
        return inputSourcePositions;
    }

    public long inputRoutingRevision() {
        return inputRouting.revision();
    }

    public long inputIsolationChangeVersion() {
        return inputIsolationChangeVersion;
    }

    /** Updates only routing/search state; paid executions retain their capability identity. */
    public void refreshInputRouting() {
        refreshInputRouting(fullyInputIsolated);
    }

    /** Applies this controller's policy without mutating any shared port's local setting. */
    public void refreshInputRouting(boolean fullyIsolated) {
        List<InputRoutingFacet.Source> sources = new ArrayList<>(capabilities.size());
        Map<BlockPos, Boolean> localSettings = new LinkedHashMap<>();
        inputPortHosts.forEach((position, port) -> localSettings.put(position, port.isInputIsolated()));
        Map<BlockPos, Boolean> effectiveSettings = new LinkedHashMap<>();
        localSettings.forEach((position, isolated) -> effectiveSettings.put(position, fullyIsolated || isolated));
        for (int index = 0; index < capabilityPresentationSegments.size(); index++) {
            CapabilityPresentationSegment segment = capabilityPresentationSegments.get(index);
            sources.add(new InputRoutingFacet.Source(index, segment.sourcePos));
            MachineCapability capability = segment.capability;
            if (legacyCapabilitySources.contains(segment.sourcePos) && capability.type() != null
                    && capability.view().directions().supports(IOType.INPUT)
                    && RequirementPlanner.isMaterialInput(IOType.INPUT, capability.type().id())) {
                effectiveSettings.putIfAbsent(segment.sourcePos, false);
            }
        }
        List<InputRoutingFacet.Port> ports = effectiveSettings.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(ComponentRuntime::comparePositions))
                .map(entry -> new InputRoutingFacet.Port(entry.getKey(), entry.getValue())).toList();
        boolean routingChanged = !inputRouting.sources().equals(sources) || !inputRouting.inputPorts().equals(ports);
        boolean configurationChanged = fullyInputIsolated != fullyIsolated || !inputIsolationSettings.equals(localSettings);
        if (!routingChanged && !configurationChanged) return;
        fullyInputIsolated = fullyIsolated;
        inputIsolationSettings = immutableMap(localSettings);
        if (routingChanged) inputRouting = new InputRoutingFacet(inputRouting.revision() + 1L, sources, ports);
        if (configurationChanged) inputIsolationChangeVersion++;
        stateVersion++;
    }

    private static boolean mayExposeExecutionFacet(MachineCapability capability, Class<? extends CapabilityFacet> facet) {
        boolean fixed = capability instanceof FixedExecutionFacets || capability.getClass() == ItemBusCapability.class
                || capability.getClass() == FluidHatchCapability.class || capability.getClass() == EnergyHatchCapability.class;
        return !fixed || capability.view().facets().contains(facet);
    }

    /** Only verified fixed providers can guarantee that later live queries cannot expose a tick facet. */
    boolean tickFacetsKnownAbsent() {
        return tickFacetCandidates.isEmpty();
    }

    /** Candidate membership is refreshed on every replacement; custom facets are queried live. */
    public boolean hasTickFacets() {
        for (MachineCapability capability : tickFacetCandidates) {
            if (capability.facet(TickFacet.class).isPresent()) return true;
        }
        return false;
    }

    /**
     * Plans each tick facet in snapshot order and commits the resulting native operations.
     */
    public CapabilityTickResult executeTickPhase(CapabilityTickContext context) {
        return executeTickPhase(context, () -> true);
    }

    /** Stops invalidated execution work between native operations; completed effects remain applied. */
    public CapabilityTickResult executeTickPhase(CapabilityTickContext context, BooleanSupplier executionValid) {
        return executeTickPhase(context, executionValid, () -> { });
    }

    /** The runtime records uncertainty before a native callback can save or replace its execution. */
    public CapabilityTickResult executeTickPhase(CapabilityTickContext context, BooleanSupplier executionValid,
                                                Runnable beforeNativeExecution) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(executionValid, "executionValid");
        Objects.requireNonNull(beforeNativeExecution, "beforeNativeExecution");
        List<CapabilityOperation> operations = new ArrayList<>();
        boolean stateChanged = false;
        for (MachineCapability capability : context.capabilitySnapshot().capabilities()) {
            if (!executionValid.getAsBoolean()) return CapabilityTickResult.empty();
            TickFacet facet = capability.facet(TickFacet.class).orElse(null);
            if (facet == null) continue;
            if (!executionValid.getAsBoolean()) return CapabilityTickResult.empty();
            CapabilityTickResult result = Objects.requireNonNull(facet.plan(context), "tick facet result");
            if (!executionValid.getAsBoolean()) return CapabilityTickResult.empty();
            operations.addAll(result.operations());
            stateChanged |= result.stateChanged();
            if (result.failure() != null) {
                return new CapabilityTickResult(operations, result.failure(), stateChanged);
            }
        }
        if (!executionValid.getAsBoolean()) return CapabilityTickResult.empty();
        if (operations.isEmpty()) {
            if (stateChanged) markCapabilityPresentationChanged();
            return new CapabilityTickResult(operations, null, stateChanged);
        }
        {
            for (CapabilityOperation operation : operations) {
                if (!executionValid.getAsBoolean()) return CapabilityTickResult.empty();
                beforeNativeExecution.run();
                CapabilityResult result = operation.commit();
                if (!executionValid.getAsBoolean()) return CapabilityTickResult.empty();
                if (result == null || !result.success()) {
                    ExecutionStatus failure = result == null || result.status() == null
                            ? UNSPECIFIED_TICK_OPERATION_FAILURE : result.status();
                    return new CapabilityTickResult(operations, failure, stateChanged);
                }
            }
            if (!executionValid.getAsBoolean()) return CapabilityTickResult.empty();
        }
        if (!executionValid.getAsBoolean()) return CapabilityTickResult.empty();
        if (stateChanged) markCapabilityPresentationChanged();
        return new CapabilityTickResult(operations, null, stateChanged);
    }

    public List<ControllerRuntimeSnapshot.ComponentPresentation> componentPresentations() {
        if (cachedComponentPresentationEpoch == componentPresentationEpoch) return cachedComponentPresentations;
        List<ControllerRuntimeSnapshot.ComponentPresentation> snapshots = new ArrayList<>(components.size());
        for (ProcessingComponent component : components) {
            MachineComponent machineComponent = component.getComponent();
            snapshots.add(new ControllerRuntimeSnapshot.ComponentPresentation(
                    component.getPos(),
                    machineComponent == null || machineComponent.kind() == null ? null : machineComponent.kind().id(),
                    machineComponent == null || machineComponent.kind() == null ? null : machineComponent.kind().ioType(),
                    component.tags()));
        }
        cachedComponentPresentations = List.copyOf(snapshots);
        cachedComponentPresentationEpoch = componentPresentationEpoch;
        return cachedComponentPresentations;
    }

    public List<ControllerRuntimeSnapshot.CapabilityPresentation> capabilityPresentations() {
        if (cachedCapabilityPresentationEpoch == capabilityPresentationEpoch) return cachedCapabilityPresentations;
        long epoch = capabilityPresentationEpoch;
        invalidatePendingCapabilitySources();
        List<ControllerRuntimeSnapshot.CapabilityPresentation> snapshots = new ArrayList<>(capabilities.size());
        for (CapabilityPresentationSegment segment : capabilityPresentationSegments) {
            if (segment.dirty) segment.refresh();
            snapshots.addAll(segment.rows);
        }
        cachedCapabilityPresentations = List.copyOf(snapshots);
        cachedCapabilityPresentationEpoch = epoch;
        return cachedCapabilityPresentations;
    }

    public long capabilityVersion() {
        return capabilityVersion;
    }

    public long modifierVersion() {
        return modifierVersion;
    }

    public long stateVersion() {
        return stateVersion;
    }

    public long levelVersion() {
        return levelVersion;
    }

    public long capabilityPresentationEpoch() {
        return capabilityPresentationEpoch;
    }

    /** Advances only for committed source content, never for presentation requests or rollback. */
    public long capabilityContentRevision() {
        return capabilityContentRevision;
    }

    /** Cheap immediate invalidation; current and historical storage aliases resolve on demand. */
    public void markCapabilitySourceChanged(BlockPos sourcePos) {
        capabilityContentRevision++;
        capabilityPresentationEpoch++;
        if (lastPendingSource != null && sourcePos == lastPendingSource) return;
        BlockPos immutable = sourcePos.immutable();
        pendingCapabilitySources.add(immutable);
        lastPendingSource = immutable;
    }

    private void invalidatePendingCapabilitySources() {
        if (pendingCapabilitySources.isEmpty()) return;
        List<BlockPos> sources = List.copyOf(pendingCapabilitySources);
        pendingCapabilitySources.clear();
        lastPendingSource = null;
        try {
            for (BlockPos source : sources) invalidateCapabilitySource(source);
        } catch (RuntimeException exception) {
            pendingCapabilitySources.addAll(sources);
            throw exception;
        }
    }

    public boolean replaceModifiers(Map<String, List<MachineModifier>> modifiers) {
        Map<String, List<MachineModifier>> next = new LinkedHashMap<>();
        if (modifiers != null) {
            modifiers.forEach((key, value) -> next.put(key, List.copyOf(value == null ? List.of() : value)));
        }
        if (foundModifiers.size() == next.size()) {
            var current = foundModifiers.entrySet().iterator();
            var candidate = next.entrySet().iterator();
            boolean orderedEqual = true;
            while (current.hasNext()) {
                if (!Objects.equals(current.next(), candidate.next())) {
                    orderedEqual = false;
                    break;
                }
            }
            if (orderedEqual) return false;
        }
        foundModifiers = immutableMap(next);
        rebuildModifierList();
        modifierVersion++;
        stateVersion++;
        return true;
    }

    public Map<String, List<MachineModifier>> foundModifiers() {
        return foundModifiers;
    }

    public List<MachineModifier> modifierList() {
        return flattenedModifiers;
    }

    public boolean replaceUpgradeBuses(List<UpgradeBusSnapshot> buses) {
        return replaceUpgradeBuses(buses, false);
    }

    public void refreshUpgradeBuses(List<UpgradeBusSnapshot> buses) {
        replaceUpgradeBuses(buses, true);
    }

    public List<UpgradeBusSnapshot> upgradeBuses() {
        return upgradeBuses;
    }

    public Set<BlockPos> upgradeBusPositions() {
        return upgradeBuses.stream().map(UpgradeBusSnapshot::position).collect(Collectors.toUnmodifiableSet());
    }

    public List<ItemStack> upgradeItems() {
        return copyStacks(upgradeItems);
    }

    public Map<ResourceLocation, Long> upgradeModifierUnits() {
        return upgradeModifierUnits;
    }

    public long upgradeContentRevision() {
        return upgradeContentRevision;
    }

    public boolean replaceSmartInterfaceModifiers(List<MachineModifier> modifiers) {
        List<MachineModifier> next = List.copyOf(modifiers == null ? List.of() : modifiers);
        if (smartInterfaceModifiers.equals(next)) return false;
        smartInterfaceModifiers = next;
        rebuildModifierList();
        modifierVersion++;
        stateVersion++;
        return true;
    }

    public void setAllowedModifierIds(Set<ResourceLocation> ids) {
        if (allowedModifierIds.equals(ids)) return;
        allowedModifierIds = Set.copyOf(ids);
        rebuildUpgradeModifiers();
        rebuildModifierList();
        modifierVersion++;
        stateVersion++;
    }

    public boolean replaceLevels(Map<ResourceLocation, MachineLevel> levels) {
        Map<ResourceLocation, MachineLevel> next = new LinkedHashMap<>(levels == null ? Map.of() : levels);
        if (foundLevels.equals(next)) return false;
        foundLevels = immutableMap(next);
        rebuildModifierList();
        modifierVersion++;
        levelVersion++;
        stateVersion++;
        return true;
    }

    public Map<ResourceLocation, MachineLevel> foundLevels() {
        return foundLevels;
    }

    public boolean replaceLinkedPortPositions(Set<BlockPos> positions) {
        Set<BlockPos> next = Set.copyOf(positions == null ? Set.of() : positions);
        if (linkedPortPositions.equals(next)) return false;
        linkedPortPositions = next;
        stateVersion++;
        return true;
    }

    public Set<BlockPos> linkedPortPositions() {
        return linkedPortPositions;
    }

    public boolean hasLinkedPort(BlockPos position) {
        return position != null && linkedPortPositions.contains(position);
    }

    public boolean replaceModuleConnectionState(ModuleConnectionStatus status, int installedModuleCount) {
        if (status == null) status = ModuleConnectionStatus.disconnected();
        if (installedModuleCount < 0) throw new IllegalArgumentException("installedModuleCount must not be negative");
        if (moduleConnectionStatus.equals(status) && this.installedModuleCount == installedModuleCount) return false;
        moduleConnectionStatus = status;
        this.installedModuleCount = installedModuleCount;
        stateVersion++;
        return true;
    }

    public ModuleConnectionStatus moduleConnectionStatus() {
        return moduleConnectionStatus;
    }

    public int installedModuleCount() {
        return installedModuleCount;
    }

    public Optional<ResourceLocation> connectedHostId() {
        return moduleConnectionStatus.connected()
                ? Optional.of(moduleConnectionStatus.connectedHostId())
                : Optional.empty();
    }

    public void markCapabilityPresentationChanged() {
        capabilityPresentationEpoch++;
        for (CapabilityPresentationSegment segment : capabilityPresentationSegments) segment.dirty = true;
    }

    /** Invalidates the occurrences at an absolute source position, including aliases at other hosts. */
    public void markCapabilityPresentationChanged(@Nullable BlockPos sourcePos) {
        capabilityPresentationEpoch++;
        // Input retry and availability notifications must not expand the same committed source eagerly.
        if ((sourcePos != null && sourcePos == lastPendingSource) || pendingCapabilitySources.contains(sourcePos)) return;
        invalidateCapabilitySource(sourcePos);
    }

    private void invalidateCapabilitySource(@Nullable BlockPos sourcePos) {
        List<Integer> indices = sourcePos == null ? null : capabilitySourceIndices.get(sourcePos);
        if (indices == null) {
            for (CapabilityPresentationSegment segment : capabilityPresentationSegments) segment.dirty = true;
            return;
        }
        if (indices.size() == 1) {
            CapabilityPresentationSegment seed = capabilityPresentationSegments.get(indices.getFirst());
            CapabilityStorage publishedStorage = seed.storage;
            Object publishedResourceStorage = seed.resourceStorage;
            List<Integer> aliases = capabilityAliasIndices.get(seed.capability);
            boolean sameBacking = true;
            for (int alias = 0; alias < aliases.size(); alias++) {
                CapabilityPresentationSegment segment = capabilityPresentationSegments.get(aliases.get(alias));
                segment.dirty = true;
                if (segment.storage != publishedStorage || segment.resourceStorage != publishedResourceStorage) sameBacking = false;
            }
            if (sameBacking) {
                CapabilityStorage currentStorage = CapabilityFactories.valueStorage(seed.capability, CapabilityStorage.class);
                Object currentResourceStorage = presentationStorage(seed.capability);
                markCapabilitiesSharingStorage(publishedStorage, publishedResourceStorage, currentStorage, currentResourceStorage,
                        null, seed.capability);
                return;
            }
        }
        Set<Object> changedStorage = Collections.newSetFromMap(new IdentityHashMap<>(indices.size() * 4));
        for (int index = 0; index < indices.size(); index++) {
            MachineCapability capability = capabilityPresentationSegments.get(indices.get(index)).capability;
            List<Integer> aliases = capabilityAliasIndices.get(capability);
            for (int alias = 0; alias < aliases.size(); alias++) {
                CapabilityPresentationSegment segment = capabilityPresentationSegments.get(aliases.get(alias));
                segment.dirty = true;
                changedStorage.add(segment.storage);
                changedStorage.add(segment.resourceStorage);
            }
            changedStorage.add(CapabilityFactories.valueStorage(capability, CapabilityStorage.class));
            changedStorage.add(presentationStorage(capability));
        }
        markCapabilitiesSharingStorage(null, null, null, null, changedStorage, null);
    }

    private void markCapabilitiesSharingStorage(Object first, Object second, Object third, Object fourth,
                                               @Nullable Set<Object> others, @Nullable MachineCapability seed) {
        for (int provider = 0; provider < capabilityProviderIndices.size(); provider++) {
            MachineCapability capability = capabilityPresentationSegments.get(capabilityProviderIndices.get(provider)).capability;
            if (capability == seed) continue;
            List<Integer> aliases = capabilityAliasIndices.get(capability);
            boolean resolved = false;
            boolean currentMatches = false;
            for (int alias = 0; alias < aliases.size(); alias++) {
                CapabilityPresentationSegment segment = capabilityPresentationSegments.get(aliases.get(alias));
                if (matchesStorage(segment.storage, first, second, third, fourth, others)
                        || matchesStorage(segment.resourceStorage, first, second, third, fourth, others)) {
                    segment.dirty = true;
                    continue;
                }
                if (!resolved) {
                    resolved = true;
                    ValueFacet<?> valueFacet = capability.facet(ValueFacet.class).orElse(null);
                    CapabilityStorage currentStorage = valueFacet == null ? null : valueFacet.storage();
                    Object currentResourceStorage = presentationStorage(capability);
                    currentMatches = matchesStorage(currentStorage, first, second, third, fourth, others)
                            || matchesStorage(currentResourceStorage, first, second, third, fourth, others);
                }
                if (currentMatches) segment.dirty = true;
            }
        }
        // A custom facet may have published rows while the dependency scan was still in progress.
        cachedCapabilityPresentationEpoch = Long.MIN_VALUE;
    }

    private static boolean matchesStorage(Object storage, Object first, Object second, Object third, Object fourth,
                                          @Nullable Set<Object> others) {
        return storage != null && (storage == first || storage == second || storage == third || storage == fourth
                || (others != null && others.contains(storage)));
    }

    private static Object presentationStorage(MachineCapability capability) {
        IItemHandler items = CapabilityFactories.itemHandler(capability);
        if (items != null) return items;
        IFluidHandler fluids = CapabilityFactories.fluidHandler(capability);
        return fluids != null ? fluids : CapabilityFactories.energyStorage(capability);
    }

    public long maxParallelism(Machine machine) {
        if (machine == null || !machine.parallelizable()) {
            return 1L;
        }
        long max = 0L;
        for (ParallelControllerBlockEntity parallel : parallelControllers) {
            max = saturatingAdd(max, parallel.currentParallelism());
        }
        long effective = boundedLong(MachineModifier.apply(flattenedModifiers, ModifierTarget.PARALLELISM,
                Math.max(1L, max), false), 1L, Long.MAX_VALUE);
        return Math.min(Math.max(1L, machine.maxParallelism()), Math.max(1L, effective));
    }

    private static long saturatingAdd(long first, long second) {
        if (second > 0L && first > Long.MAX_VALUE - second) return Long.MAX_VALUE;
        if (second < 0L && first < Long.MIN_VALUE - second) return Long.MIN_VALUE;
        return first + second;
    }

    public void clear() {
        replaceComponents(List.of());
        cachedComponentPresentations = List.of();
        cachedCapabilityPresentations = List.of();
        replaceModifiers(Map.of());
        replaceLevels(Map.of());
        replaceSmartInterfaceModifiers(List.of());
        replaceLinkedPortPositions(Set.of());
        replaceModuleConnectionState(ModuleConnectionStatus.disconnected(), 0);
        replaceUpgradeBuses(List.of());
    }

    private static CapabilityState capabilityStateFor(List<ProcessingComponent> components) {
        List<MachineCapability> result = new ArrayList<>();
        List<CapabilityIdentity> identities = new ArrayList<>();
        List<CapabilityPresentationSegment> segments = new ArrayList<>();
        for (ProcessingComponent component : components) {
            if (component.getContainer() instanceof CapabilityHost host) {
                try {
                    for (MachineCapability capability : host.capabilities()) {
                        List<CapabilityIdentity> occurrenceIdentity = new ArrayList<>();
                        for (IOType direction : capability.view().directions().values()) {
                            occurrenceIdentity.add(CapabilityIdentity.of(component.getPos(), capability, direction));
                        }
                        CapabilityPresentationSegment segment = new CapabilityPresentationSegment(
                                component.getPos().immutable(), capability, List.copyOf(occurrenceIdentity));
                        identities.addAll(occurrenceIdentity);
                        result.add(capability);
                        segments.add(segment);
                    }
                } catch (RuntimeException ignored) {
                    // A partially initialized port must not invalidate the controller runtime snapshot.
                }
            }
        }
        return new CapabilityState(List.copyOf(result), List.copyOf(identities), List.copyOf(segments));
    }

    private static <K, V> Map<K, V> immutableMap(Map<K, V> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    private boolean replaceUpgradeBuses(List<UpgradeBusSnapshot> buses, boolean forceRefresh) {
        List<UpgradeBusSnapshot> next = new ArrayList<>();
        if (buses != null) next.addAll(buses);
        next.sort(Comparator.comparing(UpgradeBusSnapshot::position, ComponentRuntime::comparePositions));
        next = List.copyOf(next);
        if (!forceRefresh && upgradeBuses.equals(next)) return false;

        upgradeBuses = next;
        List<ItemStack> items = new ArrayList<>();
        for (UpgradeBusSnapshot bus : next) {
            List<ItemStack> stacks = bus.stacks();
            for (int slot = 0; slot < stacks.size(); slot++) {
                ItemStack stack = stacks.get(slot);
                if (stack.isEmpty()) continue;
                items.add(stack.copy());
            }
        }
        upgradeItems = List.copyOf(items);
        rebuildUpgradeModifiers();
        upgradeContentRevision++;
        rebuildModifierList();
        modifierVersion++;
        stateVersion++;
        return true;
    }

    private void rebuildUpgradeModifiers() {
        if (allowedModifierIds.isEmpty() || upgradeItems.isEmpty()) {
            upgradeModifierUnits = Map.of();
            upgradeModifiers = Map.of();
            return;
        }
        Map<ResourceLocation, Long> units = new LinkedHashMap<>();
        for (ItemStack stack : upgradeItems) {
            ResourceLocation id = ModifierRegistry.modifierFor(stack);
            if (id != null && allowedModifierIds.contains(id)) units.merge(id, (long) stack.getCount(), Long::sum);
        }
        upgradeModifierUnits = immutableMap(units);
        Map<ResourceLocation, List<MachineModifier>> result = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, Long> entry : units.entrySet()) {
            ResourceLocation id = entry.getKey();
            ModifierDefinition definition = ModifierRegistry.get(id);
            if (definition == null) continue;
            long count = ModifierRegistry.cappedItemCount(id, entry.getValue());
            result.put(id, ModifierRegistry.stacking(id).items(definition.modifiers(), count));
        }
        upgradeModifiers = immutableMap(result);
    }

    private void rebuildModifierList() {
        List<MachineModifier> modifiers = new ArrayList<>();
        foundLevels.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(ResourceLocation::toString)))
                .map(Map.Entry::getValue)
                .map(MachineLevel::modifier)
                .forEach(definition -> modifiers.addAll(definition.modifiers()));
        if (!allowedModifierIds.isEmpty()) {
            Map<ResourceLocation, List<MachineModifier>> remaining = upgradeModifiers;
            for (var block : foundModifiers.entrySet()) {
                ResourceLocation id = ResourceLocation.tryParse(block.getKey());
                if (id == null || !allowedModifierIds.contains(id)) continue;
                List<MachineModifier> item = remaining.get(id);
                if (item != null && ModifierRegistry.stacking(id) == ModifierStacking.UNIQUE) {
                    modifiers.addAll(MachineModifier.bestOf(block.getValue(), item));
                    if (remaining == upgradeModifiers) remaining = new LinkedHashMap<>(upgradeModifiers);
                    remaining.remove(id);
                } else {
                    modifiers.addAll(block.getValue());
                }
            }
            remaining.values().forEach(modifiers::addAll);
        }
        modifiers.addAll(smartInterfaceModifiers);
        flattenedModifiers = List.copyOf(modifiers);
    }

    private static long boundedLong(double value, long minimum, long maximum) {
        if (value <= minimum) return minimum;
        if (value >= maximum) return maximum;
        return Math.round(value);
    }

    private static int comparePositions(BlockPos first, BlockPos second) {
        int x = Integer.compare(first.getX(), second.getX());
        if (x != 0) return x;
        int y = Integer.compare(first.getY(), second.getY());
        return y != 0 ? y : Integer.compare(first.getZ(), second.getZ());
    }

    private static List<ItemStack> copyStacks(List<ItemStack> stacks) {
        return List.copyOf(stacks.stream().map(ItemStack::copy).toList());
    }

    /** Immutable content snapshot for one bound Upgrade Bus. */
    public record UpgradeBusSnapshot(BlockPos position, List<ItemStack> stacks) {
        public UpgradeBusSnapshot {
            position = position == null ? BlockPos.ZERO : position.immutable();
            stacks = copyStacks(stacks == null ? List.of() : stacks);
        }
    }

    private static ControllerRuntimeSnapshot.CapabilityPresentation itemPresentation(
            MachineCapability capability, IItemHandler handler, IOType direction) {
        List<ControllerRuntimeSnapshot.StorageSlot> slots = new ArrayList<>(handler.getSlots());
        long amount = 0L;
        long capacity = 0L;
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            var stack = handler.getStackInSlot(slot);
            long slotAmount = handler instanceof LongItemStorage storage ? storage.amount(slot) : stack.getCount();
            long slotCapacity = handler instanceof LongItemStorage storage ? storage.capacity(slot) : handler.getSlotLimit(slot);
            slots.add(new ControllerRuntimeSnapshot.StorageSlot(stack.isEmpty() ? "" : String.valueOf(stack.getItem()),
                    slotAmount, slotCapacity));
            amount = saturatedAdd(amount, slotAmount);
            capacity = saturatedAdd(capacity, slotCapacity);
        }
        return new ControllerRuntimeSnapshot.CapabilityPresentation(
                capability.type() == null ? null : capability.type().id(), direction, amount, capacity, slots);
    }

    private static ControllerRuntimeSnapshot.CapabilityPresentation fluidPresentation(
            MachineCapability capability, IFluidHandler handler, IOType direction) {
        List<ControllerRuntimeSnapshot.StorageSlot> slots = new ArrayList<>(handler.getTanks());
        long amount = 0L;
        long capacity = 0L;
        for (int tank = 0; tank < handler.getTanks(); tank++) {
            var stack = handler.getFluidInTank(tank);
            long tankAmount = handler instanceof LongFluidStorage storage ? storage.amount(tank) : stack.getAmount();
            long tankCapacity = handler instanceof LongFluidStorage storage ? storage.capacity(tank) : handler.getTankCapacity(tank);
            slots.add(new ControllerRuntimeSnapshot.StorageSlot(stack.isEmpty() ? "" : String.valueOf(stack.getFluid()),
                    tankAmount, tankCapacity));
            amount = saturatedAdd(amount, tankAmount);
            capacity = saturatedAdd(capacity, tankCapacity);
        }
        return new ControllerRuntimeSnapshot.CapabilityPresentation(
                capability.type() == null ? null : capability.type().id(), direction, amount, capacity, slots);
    }

    private static long saturatedAdd(long current, long value) {
        return value > 0L && current > Long.MAX_VALUE - value ? Long.MAX_VALUE : current + value;
    }

    /**
     * Owns immutable rows for one capability occurrence in the current component order.
     *
     * @author howxu <dev@howxu.cn>
     */
    private static final class CapabilityPresentationSegment {
        private final BlockPos sourcePos;
        private final MachineCapability capability;
        private CapabilityStorage storage;
        private Object resourceStorage;
        private List<CapabilityIdentity> identity;
        private List<ControllerRuntimeSnapshot.CapabilityPresentation> rows = List.of();
        private boolean dirty = true;

        private CapabilityPresentationSegment(BlockPos sourcePos, MachineCapability capability,
                                              List<CapabilityIdentity> identity) {
            this.sourcePos = sourcePos;
            this.capability = capability;
            this.storage = CapabilityFactories.valueStorage(capability, CapabilityStorage.class);
            this.resourceStorage = presentationStorage(capability);
            this.identity = identity;
        }

        private boolean sameSource(CapabilityPresentationSegment other) {
            return capability == other.capability && storage == other.storage && resourceStorage == other.resourceStorage
                    && sourcePos.equals(other.sourcePos) && identity.equals(other.identity);
        }

        private void refresh() {
            CapabilityStorage currentStorage = CapabilityFactories.valueStorage(capability, CapabilityStorage.class);
            LongValueStorage currentValue = currentStorage instanceof LongValueStorage value ? value : null;
            Object currentResourceStorage = presentationStorage(capability);
            List<ControllerRuntimeSnapshot.CapabilityPresentation> snapshots = new ArrayList<>(identity.size());
            List<CapabilityIdentity> currentIdentity = new ArrayList<>(identity.size());
            for (IOType direction : capability.view().directions().values()) {
                currentIdentity.add(CapabilityIdentity.of(sourcePos, capability, direction));
                if (currentValue != null) {
                    snapshots.add(new ControllerRuntimeSnapshot.CapabilityPresentation(
                            capability.type() == null ? null : capability.type().id(), direction,
                            currentValue.amount(), currentValue.capacity(), List.of()));
                } else if (currentResourceStorage instanceof IItemHandler items) {
                    snapshots.add(itemPresentation(capability, items, direction));
                } else if (currentResourceStorage instanceof IFluidHandler fluids) {
                    snapshots.add(fluidPresentation(capability, fluids, direction));
                } else if (currentResourceStorage instanceof IEnergyStorage energy) {
                    long amount = energy instanceof LongEnergyHandler handler ? handler.getAmountAsLong() : energy.getEnergyStored();
                    long capacity = energy instanceof LongEnergyHandler handler ? handler.getCapacityAsLong() : energy.getMaxEnergyStored();
                    snapshots.add(new ControllerRuntimeSnapshot.CapabilityPresentation(
                            capability.type() == null ? null : capability.type().id(), direction, amount, capacity, List.of()));
                } else {
                    snapshots.add(new ControllerRuntimeSnapshot.CapabilityPresentation(
                            capability.type() == null ? null : capability.type().id(), direction, 0L, 0L, List.of()));
                }
            }
            rows = List.copyOf(snapshots);
            storage = currentStorage;
            resourceStorage = currentResourceStorage;
            identity = List.copyOf(currentIdentity);
            dirty = false;
        }
    }

    /**
     * Captures execution identity and presentation sources from the complete host capability view.
     *
     * @author howxu <dev@howxu.cn>
     */
    private record CapabilityState(List<MachineCapability> capabilities, List<CapabilityIdentity> identity,
                                   List<CapabilityPresentationSegment> segments) { }

    private record CapabilityIdentity(BlockPos componentPos, ResourceLocation type, IOType ioType, List<String> tags,
        String storageType, Object storageIdentity) {
        private static CapabilityIdentity of(BlockPos componentPos, MachineCapability capability, IOType direction) {
            CapabilityStorage storage = CapabilityFactories.valueStorage(capability, CapabilityStorage.class);
            return new CapabilityIdentity(componentPos.immutable(), capability.type().id(), direction,
                    List.copyOf(capability.view().tags()), storage == null
                            ? capability.getClass().getName() : storage.getClass().getName(),
                    storage == null ? capability : storage);
        }
    }
}
