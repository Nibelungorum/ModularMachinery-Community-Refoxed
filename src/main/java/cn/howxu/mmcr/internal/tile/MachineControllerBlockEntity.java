package cn.howxu.mmcr.internal.tile;


import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickResult;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockArrayCache;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.CompiledMachinePattern;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.MachineAppearanceSpec;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.MachinePatternCompiler;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.StructureMatcher;
import cn.howxu.mmcr.api.machine.BlockRotator;
import cn.howxu.mmcr.api.machine.MachineStructureDefinition;
import cn.howxu.mmcr.api.machine.MachineStructureRegistry;
import cn.howxu.mmcr.api.machine.MachineStructureStage;
import cn.howxu.mmcr.api.network.MachineReference;
import cn.howxu.mmcr.api.machine.level.LevelMismatch;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.machine.modifier.ModifierStacking;
import cn.howxu.mmcr.api.machine.modifier.ModifierTarget;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.type.CapabilityBinding;
import cn.howxu.mmcr.api.data.DataStorage;
import cn.howxu.mmcr.api.data.DataValue;
import cn.howxu.mmcr.internal.menu.ControllerUiMenu;
import cn.howxu.mmcr.api.recipe.MachineComponentTile;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineOutputAmount;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.EffectiveRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipeCatalog;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.RecipeSearchResult;
import cn.howxu.mmcr.api.recipe.RecipeSearchTask;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.api.recipe.modifier.ModifierRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.modifier.SingleBlockModifierReplacement;
import cn.howxu.mmcr.api.sound.MachineSoundRegistry;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.async.AsyncContinuation;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.async.MainThreadStep;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.event.ControllerSyncEvents;
import cn.howxu.mmcr.internal.assembly.MultiblockAssemblyService;
import cn.howxu.mmcr.internal.assembly.PlayerInventoryStructureItemSink;
import cn.howxu.mmcr.internal.multiblock.ComponentClaimPolicy;
import cn.howxu.mmcr.internal.multiblock.DataStorageBindingCoordinator;
import cn.howxu.mmcr.internal.multiblock.ModuleConnectionCoordinator;
import cn.howxu.mmcr.internal.multiblock.NetworkInterfaceBindingCoordinator;
import cn.howxu.mmcr.internal.multiblock.ModuleConnectionStatus;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.multiblock.SmartInterfaceBindingCoordinator;
import cn.howxu.mmcr.api.machine.SmartInterfaceModifier;
import cn.howxu.mmcr.internal.multiblock.StatusBlockCoordinator;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.network.PktMachineStatePayload;
import cn.howxu.mmcr.internal.network.MachineReferenceHasher;
import cn.howxu.mmcr.internal.network.PktMultiblockMismatchHighlightPayload;
import cn.howxu.mmcr.internal.network.PktMultiblockPreviewPayload;
import cn.howxu.mmcr.internal.port.IOPortKind;
import cn.howxu.mmcr.internal.port.MachinePort;
import cn.howxu.mmcr.internal.port.PortFamilyDescriptor;
import cn.howxu.mmcr.internal.preview.MultiblockPreviewBuilder;
import cn.howxu.mmcr.internal.preview.MultiblockPreviewPredicates;
import cn.howxu.mmcr.internal.preview.MultiblockPreviewSnapshot;
import cn.howxu.mmcr.internal.recipe.MachineRecipeThread;
import cn.howxu.mmcr.internal.recipe.RecipeThread.StartOrigin;
import cn.howxu.mmcr.internal.recipe.RecipeThread.StartResult;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.RecipeStartDelay;
import cn.howxu.mmcr.internal.recipe.FactorySearchContext;
import cn.howxu.mmcr.internal.sync.RuntimeContentVersion;
import cn.howxu.mmcr.registry.ModBlockEntities;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.util.SaturatingLong;

import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import cn.howxu.mmcr.api.controller.ControllerScreenText;
import cn.howxu.mmcr.api.machine.definition.MachineBehavior;
import cn.howxu.mmcr.api.machine.definition.MachineBehaviorContext;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.definition.TickBehavior;
import cn.howxu.mmcr.api.machine.definition.TickBehaviorContext;
import cn.howxu.mmcr.internal.menu.MachineControllerMenu;
import cn.howxu.mmcr.internal.menu.FactoryControllerMenu;
import cn.howxu.mmcr.internal.network.PktFactoryControllerStatePayload;
import cn.howxu.mmcr.internal.network.PktControllerScreenTextPayload;
import cn.howxu.mmcr.internal.recipe.FactoryRecipeScheduler;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.internal.runtime.ControllerSyncRuntime;
import cn.howxu.mmcr.internal.runtime.ComponentRuntime;
import cn.howxu.mmcr.internal.runtime.ControllerScreenTextState;
import cn.howxu.mmcr.internal.runtime.ControllerScreenTextSnapshot;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.runtime.FactoryRuntime;
import cn.howxu.mmcr.internal.runtime.FactorySnapshot;
import cn.howxu.mmcr.internal.runtime.FactoryTickResult;
import cn.howxu.mmcr.internal.runtime.JadeTextSnapshot;
import cn.howxu.mmcr.internal.runtime.MachineWorkMode;
import cn.howxu.mmcr.internal.diagnostic.FactorySearchTrace;
import cn.howxu.mmcr.internal.diagnostic.FactoryTickerTimings.Method;
import cn.howxu.mmcr.internal.diagnostic.FactoryTickerTimings.Phase;
import cn.howxu.mmcr.internal.diagnostic.FactoryTickerTimings.SafetyCheck;
import cn.howxu.mmcr.internal.runtime.PatternStartReservation;
import cn.howxu.mmcr.internal.runtime.PatternStartBatchReservation;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier;
import cn.howxu.mmcr.internal.runtime.StructureSnapshot;
import cn.howxu.mmcr.internal.tile.StructureRuntime.StructureWorkSnapshot;
import cn.howxu.mmcr.api.recipe.helper.CraftingStatus;
import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.network.PacketDistributor;

import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.Comparator;
import java.util.OptionalInt;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.function.LongFunction;

public class MachineControllerBlockEntity extends BlockEntity {

    private static final Logger LOG = LoggerFactory.getLogger(MachineControllerBlockEntity.class);
    private static final AtomicInteger INSTANCE_COUNTER = new AtomicInteger();
    private static final Map<ServerLevel, Map<ChunkPos, Set<MachineControllerBlockEntity>>> FORMED_CONTROLLER_INDEX = new ConcurrentHashMap<>();
    private static final Set<MachineControllerBlockEntity> ACTIVE_STRUCTURE_SCANS = ConcurrentHashMap.newKeySet();
    private static final Map<ServerLevel, Set<MachineControllerBlockEntity>> ASYNC_RUNTIME_STATE_SYNC_QUEUE = new ConcurrentHashMap<>();
    private static final Set<ServerLevel> ASYNC_RUNTIME_STATE_BATCH_LEVELS = ConcurrentHashMap.newKeySet();
    private static final String STRUCTURE_SCAN_LANE = "structure-scan";
    private static final String SHARED_COMPONENT_CONFLICT = "shared_component_conflict";
    private static final int PREVIEW_RECEIVER_WINDOW_TICKS = 8 * 20;
    private static final ControllerSyncRuntime SYNC_RUNTIME = new ControllerSyncRuntime();
    private static Consumer<MachineControllerBlockEntity> clientLoadedListener = controller -> { };
    private static Consumer<MachineControllerBlockEntity> clientRemovedListener = controller -> { };
    private final int instanceId = INSTANCE_COUNTER.incrementAndGet();
    private boolean chunkUnloaded;

    private @Nullable Runnable structureDiagnosticCallbackForTesting;
    private int matcherInvocationCountForTesting;
    private int scanBatchCountForTesting;
    private int structureSafetyCheckCountForTesting;
    private @Nullable Map<Long, Integer> scanBatchesPerTickForTesting;
    private @Nullable Integer structureCheckIntervalOverrideForTesting;
    private @Nullable Integer structureScanBatchesOverrideForTesting;
    private @Nullable Integer buildBlocksPerTickOverrideForTesting;
    private boolean clientActive;
    private @Nullable ResourceLocation clientRecipeId;
    private final Map<ServerPlayer, PktMachineStatePayload> stateReceivers = new IdentityHashMap<>();
    private final Set<ServerPlayer> currentStateReceivers = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<ServerPlayer> stateRecipients = new ArrayList<>();
    private @Nullable ControllerRuntimeSnapshot cachedStatePacketSnapshot;
    private @Nullable ResourceLocation cachedStatePacketRecipePool;
    private @Nullable PktMachineStatePayload cachedStatePacket;
    private boolean clientStateBaseline;
    private @Nullable ExecutionStatus lastFailure;
    private @Nullable ServerLevel queuedRuntimeStateLevel;
    private @Nullable ResourceLocation selectedRecipePoolId;
    private @Nullable List<ResourceLocation> immutableRecipePoolIds;
    private @Nullable ResourceLocation poolMappingMachineId;
    private long poolMappingVersion;
    private @Nullable ResourceLocation validatedRecipePoolId;
    private boolean redstonePaused;
    private final DirectSignalPosition directSignalPosition;
    private @Nullable BlockState orientationCheckedState;
    private long orientationCheckedEpoch;
    private boolean runtimePersistenceChanged;
    private @Nullable MachineWorkMode activeWorkMode;
    private @Nullable MachineAsyncCoordinator.TaskKey pendingStructureScanTask;
    private long lifecycleEpoch;
    private @Nullable FactoryRecipeScheduler factoryScheduler;
    private int recipeSearchRetryCounter;
    private long recipeSearchAttemptCounter;
    private long lastRecipeSearchRegistryVersion = Long.MIN_VALUE;
    private @Nullable ResourceLocation lastRecipeSearchPoolId;
    private @Nullable ResourceLocation cachedCandidatesMachineId;
    private long cachedCandidatesCatalogVersion = Long.MIN_VALUE;
    private List<MachineRecipe> cachedCandidates = List.of();
    private @Nullable ResourceLocation cachedCandidatesRecipePoolId;
    private @Nullable MachineReference cachedMachineReference;
    private long cachedMachineReferenceStructureVersion = Long.MIN_VALUE;
    private RecipeStartDelay recipeStartDelay = new RecipeStartDelay();
    private boolean sharedStartPending;
    private transient StartOrigin pendingSharedStartOrigin = StartOrigin.SEARCH;
    private transient long pendingSharedStartLifecycleEpoch = Long.MIN_VALUE;
    private @Nullable MachineRecipe pendingSharedStartRecipe;
    private @Nullable StructureClaimRegistry.ResourceDomain pendingSharedStartDomain;
    private long pendingSharedStartStructureVersion = Long.MIN_VALUE;
    private long pendingSharedStartCapabilityVersion = Long.MIN_VALUE;
    private long pendingSharedStartModifierVersion = Long.MIN_VALUE;
    private long pendingSharedStartComponentStateVersion = Long.MIN_VALUE;
    private long pendingSharedStartCatalogVersion = Long.MIN_VALUE;
    private @Nullable ResourceLocation pendingSharedStartRecipePoolId;
    private long nextSharedStartToken;
    private long pendingSharedStartToken;
    private boolean sharedTickPending;
    private @Nullable StructureClaimRegistry.ResourceDomain pendingSharedTickDomain;
    private long nextSharedTickToken;
    private long pendingSharedTickToken;
    private boolean syncedRuntimeActive;
    private long lastSentControllerScreenTextRevision = -1L;
    private final Map<String, Long> lastSentRecipeScreenTextRevisions = new LinkedHashMap<>();
    private final Map<String, Long> removedRecipeScreenTextRevisions = new LinkedHashMap<>();
    private boolean runtimeStateBroadcastPending;
    private boolean factoryMenuSyncPending;
    private Map<UUID, Long> previewReceivers = new LinkedHashMap<>();
    private @Nullable Runnable factoryCapacityInvalidationCallbackForTesting;
    private @Nullable Runnable structureCheckCallbackForTesting;
    private final ResourceAvailabilityNotifier resourceAvailabilityNotifier = this::notifyResourceAvailability;
    private long resourceAvailabilityEpoch;
    private long lastResourceAvailabilityTick = Long.MIN_VALUE;
    private @Nullable CompoundTag pendingFactoryRuntimeInput;
    private @Nullable CompoundTag pendingCraftingRuntimeInput;
    private @Nullable CompoundTag pendingNormalPatternMemory;
    private @Nullable HolderLookup.Provider pendingRuntimeRegistries;
    private boolean pendingRuntimeRequiresTopology;
    private boolean runtimeTopologyReady;
    private boolean loadingRuntime;
    private boolean restoringFactoryRuntime;
    private @Nullable MultiblockAssemblyService.BuildTaskRegistry buildTasks;
    private @Nullable ServerPlayer buildTaskOwner;
    private int buildTaskAge;
    private final Map<Long, Integer> buildTaskPlacementsPerTickForTesting = new LinkedHashMap<>();
    private final transient MachineControllerRuntime runtime;
    private final transient MachineRecipeThread normalRecipeThread;
    private List<UpgradeBusBlockEntity> boundUpgradeBuses = List.of();
    private Set<BlockPos> activeNetworkInterfacePositions = Set.of();
    private transient Set<BlockPos> pendingStructureChanges = new HashSet<>();
    private transient @Nullable ServerLevel indexedFormedLevel;
    private transient Set<ChunkPos> indexedFormedChunks = Set.of();
    private transient @Nullable CandidatePatternCache cachedStructureCandidates;
    private transient @Nullable List<CandidatePattern> indexedCandidatePatterns;
    private transient Set<ChunkPos> indexedCriticalChunks = Set.of();
    private transient @Nullable StructureClaimRegistry cachedStructureClaimRegistry;
    private transient long cachedCouplerPositionsVersion = Long.MIN_VALUE;
    private transient Set<BlockPos> cachedCouplerWorldPositions = Set.of();
    private final Runnable upgradeBusChangeListener = this::onUpgradeBusContentsChanged;
    private final Set<ServerPlayer> trackingObservers = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<ServerPlayer, AbstractContainerMenu> menuObservers = new IdentityHashMap<>();
    private @Nullable MachineRecipe broadcastRecipe;
    private @Nullable ExecutionStatus broadcastFailure;
    private @Nullable ExecutionStatus broadcastFactoryFailure;
    private boolean broadcastActive;
    private boolean broadcastPaused;
    private int broadcastFactoryActiveCount;
    private int broadcastFactoryLaneCount;
    private long broadcastFactoryEpoch = Long.MIN_VALUE;
    private @Nullable ServerLevel tickingLevel;
    private boolean fullyInputIsolated;
    private long inputIsolationChangeVersion;

    public MachineControllerBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.controllerFor(machineIdFromState(state)).get(), pos, state);
        directSignalPosition = new DirectSignalPosition(worldPosition);
        runtime = new MachineControllerRuntime(this);
        normalRecipeThread = new MachineRecipeThread(this, runtime.craftingRuntime());
    }

    public ControllerRuntimeSnapshot runtimeSnapshot() {
        ensureFactoryRuntimeLoaded();
        return runtime.snapshot();
    }

    public ControllerRuntimeSnapshot currentRuntimeSnapshot() {
        ensureFactoryRuntimeLoaded();
        return runtime.currentSnapshot();
    }

    /** Internal execution bindings; does not project changing progress or port contents on a stable definition. */
    public ControllerRuntimeSnapshot executionRuntimeSnapshot() {
        ensureFactoryRuntimeLoaded();
        return runtime.executionSnapshot();
    }

    /** Effective recipe resolution also consumes the factory lane limit; version-only validation does not. */
    public ControllerRuntimeSnapshot recipeExecutionSnapshot() {
        ControllerRuntimeSnapshot snapshot = executionRuntimeSnapshot();
        return snapshot.factory().laneLimit() == runtime.factoryRuntime().laneLimit() ? snapshot : currentRuntimeSnapshot();
    }

    public ComponentRuntime componentRuntime() {
        return runtime.componentRuntime();
    }

    public boolean isFullyInputIsolated() {
        return fullyInputIsolated;
    }

    public void setFullyInputIsolated(boolean enabled) {
        if (fullyInputIsolated == enabled) return;
        fullyInputIsolated = enabled;
        componentRuntime().refreshInputRouting(enabled);
        inputIsolationConfigurationChanged();
    }

    public void onInputIsolationChanged() {
        long previousStateVersion = componentRuntime().stateVersion();
        componentRuntime().refreshInputRouting(fullyInputIsolated);
        if (componentRuntime().stateVersion() != previousStateVersion) inputIsolationConfigurationChanged();
    }

    private void inputIsolationConfigurationChanged() {
        inputIsolationChangeVersion++;
        recipeSearchRetryCounter = 0;
        resourceAvailabilityEpoch++;
        clearPendingConflictStart();
        setChanged();
        publishRuntimeState();
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    private void tracePatternRequest(String route) {
        var trace = FactorySearchTrace.of(this);
        if (trace != null) {
            trace.count("patternRequest", 1);
            trace.count(route, 1);
        }
    }

    private PatternStartReservation tracePatternRejected(String reason) {
        var trace = FactorySearchTrace.of(this);
        if (trace != null) trace.count(reason, 1);
        return PatternStartReservation.unavailable();
    }

    /**
     * Admits one AE2 pattern request against this controller without creating an intermediate inventory.
     */
    public PatternStartReservation reservePatternStart(BlockPos sourcePort, List<MachineOutput> patternOutputs,
                                                       List<MachineCapability> requestCapabilities) {
        tracePatternRequest("pattern.direct");
        ControllerRuntimeSnapshot snapshot = currentRuntimeSnapshot();
        if (sourcePort == null || patternOutputs == null || requestCapabilities == null
                || !snapshot.structure().formed() || !snapshot.structure().structureAreaLoaded()
                || redstonePaused || !snapshot.linkedPortPositions().contains(sourcePort)) {
            return tracePatternRejected("patternReject.ineligible");
        }
        for (MachineRecipe recipe : recipesForMachine()) {
            if (!patternOutputsMatch(recipe, snapshot, patternOutputs)) continue;
            if (!hasFactoryController()) {
                CraftingRuntime crafting = runtime.craftingRuntime();
                CraftingRuntime.PreparedStart prepared = crafting.preparePatternStart(recipe, 1L, requestCapabilities, sourcePort);
                if (prepared == null || !crafting.reservePatternStart()) continue;
                return PatternStartReservation.reserved(recipe, "", crafting, prepared,
                        () -> crafting.releasePatternStart(prepared));
            }
            FactoryRecipeScheduler scheduler = factoryScheduler();
            scheduler.setThreadLimit(effectiveFactoryThreadLimit());
            FactoryRuntime factory = runtime.factoryRuntime();
            Machine machine = snapshot.structure().machine() == null
                    ? snapshot.structure().configuredMachine() : snapshot.structure().machine();
            factory.syncCoreLanes(this, machine, recipesForMachine());
            FactoryRuntime.PatternLane lane = factory.reservePatternStart(recipe, 1L, requestCapabilities, sourcePort);
            if (lane == null) continue;
            return PatternStartReservation.reserved(recipe, lane.laneId(), lane.runtime(), lane.preparedStart(),
                    () -> factory.releasePatternStart(lane));
        }
        return tracePatternRejected("patternReject.noAdmissibleMatch");
    }

    /** Reserves one runtime/lane for a pending prefix without requiring the whole request to fit. */
    public PatternStartReservation reservePendingPatternStart(BlockPos sourcePort, List<MachineOutput> patternOutputs,
                                                               long requestedParallelism,
                                                               LongFunction<List<MachineCapability>> capabilitiesForParallelism) {
        return reservePendingPatternStart(sourcePort, patternOutputs, requestedParallelism,
                capabilitiesForParallelism, () -> true, new PendingPatternCursor());
    }

    /** Shares a preparation budget across pending groups/controllers; failed candidates retain rotation. */
    public PatternStartReservation reservePendingPatternStart(BlockPos sourcePort, List<MachineOutput> patternOutputs,
                                                               long requestedParallelism,
                                                               LongFunction<List<MachineCapability>> capabilitiesForParallelism,
                                                               BooleanSupplier preparationAllowed, PendingPatternCursor cursor) {
        tracePatternRequest("pattern.pending");
        if (requestedParallelism <= 0L || capabilitiesForParallelism == null || preparationAllowed == null || cursor == null) {
            return tracePatternRejected("patternReject.arguments");
        }
        ControllerRuntimeSnapshot snapshot = currentRuntimeSnapshot();
        if (sourcePort == null || patternOutputs == null || !snapshot.structure().formed()
                || !snapshot.structure().structureAreaLoaded() || redstonePaused
                || !snapshot.linkedPortPositions().contains(sourcePort)) return tracePatternRejected("patternReject.ineligible");
        List<MachineRecipe> candidates = recipesForMachine();
        if (candidates.isEmpty()) return tracePatternRejected("patternReject.emptyPool");
        long catalog = RecipeRegistry.catalogForPool(currentRecipePoolId()).version();
        if (cursor.catalog != catalog) {
            cursor.catalog = catalog;
            cursor.next = 0;
        }
        int first = Math.floorMod(cursor.next, candidates.size());
        for (int offset = 0; offset < candidates.size(); offset++) {
            int index = (first + offset) % candidates.size();
            MachineRecipe recipe = candidates.get(index);
            if (!patternOutputsMatch(recipe, snapshot, patternOutputs)) continue;
            if (!preparationAllowed.getAsBoolean()) return tracePatternRejected("patternReject.budget");
            cursor.next = (index + 1) % candidates.size();
            if (!hasFactoryController()) {
                CraftingRuntime crafting = runtime.craftingRuntime();
                CraftingRuntime.PreparedStart prepared = crafting.preparePendingPatternStart(recipe, requestedParallelism,
                        capabilitiesForParallelism, sourcePort);
                if (prepared == null) continue;
                if (!crafting.reservePatternStart()) {
                    crafting.releasePatternStart(prepared);
                    continue;
                }
                return PatternStartReservation.reserved(recipe, "", crafting, prepared,
                        () -> crafting.releasePatternStart(prepared));
            }
            FactoryRecipeScheduler scheduler = factoryScheduler();
            scheduler.setThreadLimit(effectiveFactoryThreadLimit());
            FactoryRuntime factory = runtime.factoryRuntime();
            Machine machine = snapshot.structure().machine() == null
                    ? snapshot.structure().configuredMachine() : snapshot.structure().machine();
            factory.syncCoreLanes(this, machine, recipesForMachine());
            FactoryRuntime.PatternLane lane = factory.reservePendingPatternStart(recipe, requestedParallelism,
                    capabilitiesForParallelism, sourcePort);
            if (lane == null) continue;
            return PatternStartReservation.reserved(recipe, lane.laneId(), lane.runtime(), lane.preparedStart(),
                    () -> factory.releasePatternStart(lane));
        }
        return tracePatternRejected("patternReject.noAdmissibleMatch");
    }

    /** Progress belongs to one queued request search, never to every caller of a controller.
     * @author howxu <dev@howxu.cn>
     */
    public static final class PendingPatternCursor {
        private long catalog = Long.MIN_VALUE;
        private int next;
    }

    /** Current candidate limits and duration; never invokes beforeStart or reserves capacity. */
    public @Nullable EffectiveRecipe effectivePatternRecipe(MachineRecipe recipe) {
        return runtime.craftingRuntime().effectivePatternRecipe(recipe);
    }

    /** Read-only eligibility for one lane, independent of temporary occupancy. */
    public boolean supportsPatternRecipe(MachineRecipe recipe) {
        ControllerRuntimeSnapshot snapshot = currentRuntimeSnapshot();
        if (recipe == null || !Objects.equals(currentRecipePoolId(), recipe.recipePoolId())
                || !snapshot.structure().formed() || !snapshot.structure().structureAreaLoaded()
                || !snapshot.moduleConnectionStatus().canRunRecipe(recipe.requiredHostIds())) return false;
        if (AsyncRequirementPlanner.capturedRequirementFailure(snapshot, recipe) != null) return false;
        return !hasFactoryController() || runtime.factoryRuntime().supportsPatternRecipe(this, recipe,
                effectiveFactoryThreadLimit());
    }

    /** One controller's current offer, never a reservation or a promise to another controller.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    public record PatternProbe(ResourceLocation recipeId, long laneLimit, long payable) {}

    public @Nullable PatternProbe probeHostedPattern(BlockPos port, List<MachineOutput> hints,
            @Nullable List<MachineCapability> inputs, Set<ResourceLocation> excluded) {
        return probeHostedPattern(port, hints, inputs, excluded, null, false);
    }

    public @Nullable PatternProbe previewHostedPattern(BlockPos port, List<MachineOutput> hints,
            List<MachineCapability> inputs, Set<ResourceLocation> excluded, @Nullable ResourceLocation onlyRecipe) {
        if (!canPreviewHostedPatterns()) return null;
        return probeHostedPattern(port, hints, inputs, excluded, onlyRecipe, true);
    }

    public boolean canPreviewHostedPatterns() {
        return pendingFactoryRuntimeInput == null && pendingCraftingRuntimeInput == null && !restoringFactoryRuntime
                && level instanceof ServerLevel server && SharedIoCoordinator.permitsHostedPreview(server, worldPosition);
    }

    private @Nullable PatternProbe probeHostedPattern(BlockPos port, List<MachineOutput> hints,
            @Nullable List<MachineCapability> inputs, Set<ResourceLocation> excluded, @Nullable ResourceLocation onlyRecipe, boolean preview) {
        ControllerRuntimeSnapshot snapshot = currentRuntimeSnapshot();
        if (isRemoved() || redstonePaused || !snapshot.structure().formed() || !snapshot.structure().structureAreaLoaded()
                || !snapshot.linkedPortPositions().contains(port)) return null;
        if (!preview && inputs != null && level instanceof ServerLevel server) {
            var coordinator = SharedIoCoordinator.get(server);
            long round = coordinator.executionRoundId();
            if (round != 0 && !coordinator.controllerPermit(getBlockPos()).eligible(round,
                    server.getGameTime(), server.tickRateManager().runsNormally())) return null;
        }
        boolean factory = hasFactoryController();
        if (!factory && (runtime.craftingRuntime().active() || runtime.craftingRuntime().pendingPatternRecipeId() != null
                || sharedStartPending || normalRecipeThread.isStartPending() || normalRecipeThread.hasPendingAsyncSearch())) return null;
        if (factory && preview) {
            if (runtime.factoryRuntime().laneLimit() != effectiveFactoryThreadLimit()
                    || !runtime.factoryRuntime().hostedLanesCurrent(this, snapshot.structure().machine())) return null;
        } else if (factory) {
            factoryScheduler().setThreadLimit(effectiveFactoryThreadLimit());
            runtime.factoryRuntime().syncCoreLanesIfNeeded(this, snapshot.structure().machine(), recipesForMachine());
        }
        for (MachineRecipe recipe : recipesForMachine()) {
            if (onlyRecipe != null && !onlyRecipe.equals(recipe.id()) || excluded.contains(recipe.id())
                    || !snapshot.moduleConnectionStatus().canRunRecipe(recipe.requiredHostIds())
                    || factory && !runtime.factoryRuntime().hasHostedPatternLane(recipe)) continue;
            EffectiveRecipe effective = effectivePatternRecipe(recipe);
            if (effective == null || !patternOutputsMatch(effective.outputs(), hints)) continue;
            var crafting = runtime.craftingRuntime();
            long payable = inputs == null ? 0 : preview ? crafting.previewHostedPattern(effective, inputs, port)
                    : crafting.probeHostedPattern(effective, inputs, port);
            if (inputs == null || payable > 0) return new PatternProbe(recipe.id(), effective.parallelismLimit(), payable);
        }
        return null;
    }

    public PatternStartReservation reserveHostedPatternStart(BlockPos sourcePort, ResourceLocation recipeId,
            List<MachineOutput> hints, long parallelism, List<MachineCapability> inputs) {
        var reservation = reserveSelectedPatternStart(sourcePort, recipeId, hints, parallelism, inputs, false);
        if (reservation.status() == PatternStartReservation.Status.RESERVED
                && !patternOutputsMatch(reservation.effectiveOutputs(), hints)) {
            reservation.close();
            return tracePatternRejected("patternReject.outputHints");
        }
        return reservation;
    }

    /** Exact external starts share runtime planning, but never split across lanes or reduce the request. */
    public PatternStartReservation reserveExactPatternStart(BlockPos sourcePort, ResourceLocation recipeId,
                                                             List<MachineOutput> unitRecipeOutputs,
                                                             long recipeParallelism,
                                                             List<MachineCapability> requestCapabilities) {
        return reserveSelectedPatternStart(sourcePort, recipeId, unitRecipeOutputs, recipeParallelism, requestCapabilities, true);
    }

    private PatternStartReservation reserveSelectedPatternStart(BlockPos sourcePort, ResourceLocation recipeId,
            List<MachineOutput> unitRecipeOutputs, long recipeParallelism, List<MachineCapability> requestCapabilities,
            boolean exact) {
        tracePatternRequest(exact ? "pattern.exact" : "pattern.hosted");
        ControllerRuntimeSnapshot snapshot = currentRuntimeSnapshot();
        if (sourcePort == null || recipeId == null || unitRecipeOutputs == null || requestCapabilities == null
                || recipeParallelism <= 0L || !snapshot.structure().formed() || !snapshot.structure().structureAreaLoaded()
                || redstonePaused || isRemoved() || !snapshot.linkedPortPositions().contains(sourcePort)) {
            return tracePatternRejected("patternReject.ineligible");
        }
        FactoryRuntime factory = runtime.factoryRuntime();
        if (hasFactoryController()) {
            factoryScheduler().setThreadLimit(effectiveFactoryThreadLimit());
            Machine machine = snapshot.structure().machine() == null
                    ? snapshot.structure().configuredMachine() : snapshot.structure().machine();
            factory.syncCoreLanesIfNeeded(this, machine, recipesForMachine());
        }
        MachineRecipe recipe = hasFactoryController() ? factory.cachedPatternRecipe(recipeId)
                : normalRecipeThread.cachedPatternRecipe(recipeId);
        PatternStartReservation.RecipeSelection selection = recipe == null ? PatternStartReservation.RecipeSelection.CATALOG
                : PatternStartReservation.RecipeSelection.LAST_RECIPE;
        if (recipe == null) recipe = RecipeRegistry.catalogForPool(currentRecipePoolId()).recipes().stream()
                .filter(candidate -> recipeId.equals(candidate.id())).findFirst().orElse(null);
        if (recipe == null || !supportsPatternRecipe(recipe)) return tracePatternRejected("patternReject.unsupportedRecipe");
        EffectiveRecipe effective = effectivePatternRecipe(recipe);
        if (effective == null || recipeParallelism > effective.parallelismLimit()
                || !(exact ? CraftingRuntime.samePromisedOutputs(unitRecipeOutputs, effective.outputs(), recipeParallelism)
                : patternOutputsMatch(effective.outputs(), unitRecipeOutputs))) {
            return tracePatternRejected("patternReject.limitsOrOutputs");
        }
        if (hasFactoryController()) {
            FactoryRuntime.PatternLane lane = factory.reserveSelectedPatternStart(recipe, recipeParallelism,
                    requestCapabilities, sourcePort, exact);
            if (lane == null) return tracePatternRejected("patternReject.noLane");
            return PatternStartReservation.reserved(recipe, lane.laneId(), lane.runtime(), lane.preparedStart(),
                    () -> factory.releasePatternStart(lane)).withRecipeSelection(selection)
                    .guard(() -> factory.patternStartCurrent(lane))
                    .afterCommit(() -> factory.rememberPatternStartedRecipe(lane));
        }
        if (hasPendingNormalThreadSearchOrStart()) {
            return tracePatternRejected("patternReject.pendingSearch");
        }
        CraftingRuntime crafting = runtime.craftingRuntime();
        CraftingRuntime.PreparedStart prepared = exact
                ? crafting.prepareExactPatternStart(recipe, recipeParallelism, requestCapabilities, sourcePort)
                : crafting.prepareHostedPatternStart(recipe, recipeParallelism, requestCapabilities, sourcePort);
        if (prepared == null) return tracePatternRejected("patternReject.prepare");
        if (!crafting.reservePatternStart()) {
            crafting.releasePatternStart(prepared);
            return tracePatternRejected("patternReject.busy");
        }
        return PatternStartReservation.reserved(recipe, "", crafting, prepared,
                () -> crafting.releasePatternStart(prepared)).withRecipeSelection(selection)
                .guard(() -> supportsPatternRecipe(prepared.recipe().source()));
    }

    private PatternStartBatchReservation traceBatchRejected(String reason) {
        var trace = FactorySearchTrace.of(this);
        if (trace != null) trace.count(reason, 1);
        return PatternStartBatchReservation.unavailable();
    }

    /** Admits as many pattern starts as this controller can reserve for a single external batch. */
    public PatternStartBatchReservation reservePatternStarts(BlockPos sourcePort, List<MachineOutput> patternOutputs,
                                                             long requestedParallelism,
                                                             LongFunction<List<MachineCapability>> capabilitiesForParallelism) {
        tracePatternRequest("pattern.batch");
        if (requestedParallelism <= 0L || capabilitiesForParallelism == null) {
            return traceBatchRejected("patternReject.arguments");
        }
        ControllerRuntimeSnapshot snapshot = currentRuntimeSnapshot();
        if (sourcePort == null || patternOutputs == null || !snapshot.structure().formed()
                || !snapshot.structure().structureAreaLoaded() || redstonePaused
                || !snapshot.linkedPortPositions().contains(sourcePort)) {
            return traceBatchRejected("patternReject.ineligible");
        }
        for (MachineRecipe recipe : recipesForMachine()) {
            if (!patternOutputsMatch(recipe, snapshot, patternOutputs)) continue;
            if (!hasFactoryController()) {
                long parallelism = Math.min(requestedParallelism, snapshot.maxParallelism());
                CraftingRuntime crafting = runtime.craftingRuntime();
                CraftingRuntime.PreparedStart prepared = crafting.preparePatternStart(recipe, parallelism,
                        capabilitiesForParallelism.apply(parallelism), sourcePort);
                if (prepared == null || !crafting.reservePatternStart()) {
                    return traceBatchRejected("patternReject.prepareOrBusy");
                }
                PatternStartReservation reservation = PatternStartReservation.reserved(recipe, "", crafting, prepared,
                        () -> crafting.releasePatternStart(prepared));
                return reservation.status() == PatternStartReservation.Status.RESERVED
                        ? PatternStartBatchReservation.reserved(List.of(reservation))
                        : traceBatchRejected("patternReject.notReserved");
            }
            FactoryRecipeScheduler scheduler = factoryScheduler();
            scheduler.setThreadLimit(effectiveFactoryThreadLimit());
            FactoryRuntime factory = runtime.factoryRuntime();
            Machine machine = snapshot.structure().machine() == null
                    ? snapshot.structure().configuredMachine() : snapshot.structure().machine();
            factory.syncCoreLanes(this, machine, recipesForMachine());
            List<PatternStartReservation> reservations = new ArrayList<>();
            long remaining = requestedParallelism;
            try {
                while (remaining > 0L) {
                    long parallelism = Math.min(remaining, snapshot.maxParallelism());
                    FactoryRuntime.PatternLane lane = factory.reservePatternStart(recipe, parallelism,
                            capabilitiesForParallelism.apply(parallelism), sourcePort);
                    if (lane == null) break;
                    reservations.add(PatternStartReservation.reserved(recipe, lane.laneId(), lane.runtime(),
                            lane.preparedStart(), () -> factory.releasePatternStart(lane)));
                    remaining -= lane.preparedStart().plan().parallelism();
                }
            } catch (RuntimeException exception) {
                releaseFailedPatternProposals(reservations, exception);
                throw exception;
            }
            return reservations.isEmpty() ? traceBatchRejected("patternReject.noLane")
                    : PatternStartBatchReservation.reserved(reservations);
        }
        return traceBatchRejected("patternReject.noAdmissibleMatch");
    }

    /**
     * Rotates only the already selected linked-controller group; AE2 remains responsible for provider priority.
     */
    public static PatternStartReservation reserveNextPatternStart(List<MachineControllerBlockEntity> controllers,
                                                                   AtomicInteger nextController,
                                                                   BlockPos sourcePort,
                                                                   List<MachineOutput> patternOutputs,
                                                                   List<MachineCapability> requestCapabilities) {
        if (controllers == null || controllers.isEmpty() || nextController == null) {
            return PatternStartReservation.unavailable();
        }
        int first = Math.floorMod(nextController.get(), controllers.size());
        for (int offset = 0; offset < controllers.size(); offset++) {
            int index = (first + offset) % controllers.size();
            MachineControllerBlockEntity controller = controllers.get(index);
            if (controller == null) continue;
            PatternStartReservation reservation = controller.reservePatternStart(sourcePort, patternOutputs,
                    requestCapabilities);
            if (reservation.status() != PatternStartReservation.Status.RESERVED) continue;
            int successor = (index + 1) % controllers.size();
            return reservation.afterCommit(() -> nextController.set(successor));
        }
        return PatternStartReservation.unavailable();
    }

    /** Reserves one batch across linked controllers and advances rotation only after it commits. */
    public static PatternStartBatchReservation reserveNextPatternStarts(List<MachineControllerBlockEntity> controllers,
                                                                         AtomicInteger nextController,
                                                                         BlockPos sourcePort,
                                                                         List<MachineOutput> patternOutputs,
                                                                         long requestedParallelism,
                                                                         LongFunction<List<MachineCapability>> capabilitiesForParallelism) {
        if (controllers == null || controllers.isEmpty() || nextController == null || requestedParallelism <= 0L
                || capabilitiesForParallelism == null) return PatternStartBatchReservation.unavailable();
        int first = Math.floorMod(nextController.get(), controllers.size());
        List<PatternStartReservation> reservations = new ArrayList<>();
        long remaining = requestedParallelism;
        int lastIndex = -1;
        try {
            for (int offset = 0; offset < controllers.size() && remaining > 0L; offset++) {
                int index = (first + offset) % controllers.size();
                MachineControllerBlockEntity controller = controllers.get(index);
                if (controller == null) continue;
                PatternStartBatchReservation batch = controller.reservePatternStarts(sourcePort, patternOutputs, remaining,
                        capabilitiesForParallelism);
                if (batch.status() != PatternStartBatchReservation.Status.RESERVED) continue;
                reservations.addAll(batch.reservations());
                remaining -= batch.parallelism();
                lastIndex = index;
            }
        } catch (RuntimeException exception) {
            releaseFailedPatternProposals(reservations, exception);
            throw exception;
        }
        if (remaining > 0L) {
            reservations.forEach(PatternStartReservation::rollback);
            return PatternStartBatchReservation.unavailable();
        }
        int successor = (lastIndex + 1) % controllers.size();
        reservations.get(reservations.size() - 1).afterCommit(() -> nextController.set(successor));
        return PatternStartBatchReservation.reserved(reservations);
    }

    /** Releases admission-only proposals; no native resource payment is reversed. */
    private static void releaseFailedPatternProposals(List<PatternStartReservation> reservations,
                                                     RuntimeException failure) {
        for (PatternStartReservation reservation : reservations) {
            try {
                reservation.rollback();
            } catch (RuntimeException exception) {
                if (exception != failure) failure.addSuppressed(exception);
            }
        }
    }

    public void onPatternStartCommitted() {
        var trace = FactorySearchTrace.of(this);
        if (trace != null) trace.count("patternActivated", 1);
        if (runtime.craftingRuntime().active()) normalRecipeThread.rememberStartedRecipe();
        setActiveState(true);
        syncRuntimeStateIfChanged();
        publishRuntimeState();
        setChanged();
    }

    public void onNormalRecipeThreadStarted() {
        setActiveState(true);
        recipeSearchRetryCounter = 0;
        lastFailure = runtime.craftingRuntime().failure();
        syncRuntimeStateIfChanged();
        setChanged();
    }

    public void onNormalRecipeThreadFinished(boolean restarting, boolean completedSuccessfully) {
        lastFailure = runtime.craftingRuntime().failure();
        if (completedSuccessfully) playFinishSound();
        if (!restarting && !runtime.craftingRuntime().active()) {
            setActiveState(false);
        }
        if (!restarting || runtime.craftingRuntime().active()) syncRuntimeStateIfChanged();
        setChanged();
    }

    public void onNormalRecipeThreadFinished(boolean restarting) {
        onNormalRecipeThreadFinished(restarting, runtime.craftingRuntime().failure() == null
                && runtime.craftingRuntime().ledger().state().outputPaid());
    }

    public void onNormalRecipeThreadSearchFailed() {
        recipeSearchRetryCounter++;
        if (!runtime.craftingRuntime().active() && !normalRecipeThread.isStartPending()) {
            setActiveState(false);
        }
        lastFailure = runtime.craftingRuntime().failure();
        syncRuntimeStateIfChanged();
    }

    public <T> T hookInstance(Supplier<T> registration) {
        return runtime.hookInstance(registration);
    }

    public MachineBehaviorContext behaviorContext() {
        return runtime.behaviorContext();
    }

    /** A physical, unformed controller can expose UI protocols before structure binding.
     * Its context has actual server/text identity and no linked storage or IO until configured.
     */
    public MachineBehaviorContext controllerUiBehaviorContext(ControllerRuntimeSnapshot state) {
        if (state.structure().machine() != null || state.structure().configuredMachine() != null) {
            return runtime.behaviorContext();
        }
        return new MachineBehaviorContext(this, (ServerLevel) level, getBlockPos(),
                ((MachineControllerBlock) getBlockState().getBlock()).machineId(), level.getGameTime(), runtime.screenText());
    }

    public DataStorage dataStorageForNetwork() {
        Object storage = runtime.behaviorContext().dataStorageForRuntime();
        return storage instanceof DataStorage dataStorage ? dataStorage : null;
    }

    public MachineBehaviorContext behaviorContext(ControllerScreenText screenText) {
        return runtime.behaviorContext(screenText);
    }

    public MachineBehaviorContext behaviorContext(CapabilitySnapshot capabilities) {
        return runtime.behaviorContext(capabilities);
    }

    public MachineBehaviorContext behaviorContext(CapabilitySnapshot capabilities,
                                                  ControllerScreenText screenText) {
        return runtime.behaviorContext(capabilities, screenText);
    }

    public long countStructureBlocks(Block block) {
        return runtime.countStructureBlocks(block);
    }

    public JadeTextSnapshot jadeTextSnapshot() {
        return runtime.jadeTextSnapshot();
    }

    public ControllerScreenTextState recipeScreenText(String laneId) {
        return runtime.recipeScreenText(laneId);
    }

    public void clearRecipeScreenText(String laneId) {
        runtime.clearRecipeScreenText(laneId);
    }

    int snapshotBuildCountForTesting() {
        return runtime.snapshotBuildCountForTesting();
    }

    void ensureFactoryRuntimeLoaded() {
        if (loadingRuntime) return;
        if (pendingFactoryRuntimeInput == null && pendingCraftingRuntimeInput == null && pendingNormalPatternMemory == null) return;
        StructureSnapshot structure = runtime.currentStructureSnapshot();
        if (structure.machine() == null && structure.configuredMachine() == null) return;
        boolean topologyReady = runtimeTopologyReady && structure.formed()
                && structure.structureAreaLoaded() && isStructureAreaLoaded(structure);
        if (pendingRuntimeRequiresTopology && !topologyReady) return;
        // Remembered recipe NBT alone is not loadable work before discovery completes.
        if (!topologyReady && pendingFactoryRuntimeInput == null && pendingCraftingRuntimeInput == null) return;
        HolderLookup.Provider registries = Objects.requireNonNull(pendingRuntimeRegistries,
                "pending runtime registries");
        loadingRuntime = true;
        try {
            if (pendingNormalPatternMemory != null && topologyReady) {
                normalRecipeThread.loadPatternMemory(pendingNormalPatternMemory, registries);
                pendingNormalPatternMemory = null;
            }
            if (pendingFactoryRuntimeInput != null) {
                if (!runtimeTopologyReady || hasFactoryControllerCurrent()) {
                    runtime.factoryRuntime().load(pendingFactoryRuntimeInput, this, registries);
                } else {
                    // Deferred native-prefetch restoration first sees the final hardware here.
                    runtime.factoryRuntime().clear();
                }
                pendingFactoryRuntimeInput = null;
                restoringFactoryRuntime = true;
            }
            if (pendingCraftingRuntimeInput != null) {
                runtime.craftingRuntime().load(pendingCraftingRuntimeInput, resourceDomain(), registries);
                pendingCraftingRuntimeInput = null;
            }
            if (runtimeTopologyReady) {
                runtime.craftingRuntime().rebindCurrentVersions();
                runtime.factoryRuntime().rebindCurrentVersions();
            }
            if (pendingNormalPatternMemory == null) pendingRuntimeRegistries = null;
            pendingRuntimeRequiresTopology = false;
        } finally {
            loadingRuntime = false;
        }
    }

    /** True only after discovery and both normal/factory restoration decisions have completed. */
    public boolean runtimeRestorationComplete() {
        ensureFactoryRuntimeLoaded();
        StructureSnapshot structure = runtime.currentStructureSnapshot();
        return runtimeTopologyReady && !loadingRuntime
                && pendingFactoryRuntimeInput == null && pendingCraftingRuntimeInput == null && pendingNormalPatternMemory == null
                && structure.formed() && structure.structureAreaLoaded() && isStructureAreaLoaded(structure);
    }

    public StructureSnapshot structureSnapshot() {
        return runtime.currentStructureSnapshot();
    }

    public StructureSnapshot currentStructureSnapshot() {
        return runtime.currentStructureSnapshot();
    }

    /** Raw execution metadata, independent of presentation snapshot invalidation. */
    public long currentStructureVersion() {
        return runtime.structureVersion();
    }

    public boolean executionStructureCurrent(long version) {
        return runtime.executionStructureCurrent(version);
    }

    public boolean executionStructureCurrent(Machine matchedMachine, long version) {
        return runtime.executionStructureCurrent(matchedMachine, version);
    }

    private StructureWorkSnapshot structureWorkSnapshot() {
        return runtime.structureWorkSnapshot();
    }

    private void publishStructureWork(UnaryOperator<StructureWorkSnapshot> update) {
        runtime.publishStructureWork(update.apply(structureWorkSnapshot()));
    }

    public void tickStructure(ServerLevel level, BlockPos controllerPos) {
        validateRuntimeBoundary(level, controllerPos);
        if (level.isClientSide() || isRemoved()) return;
        var timings = FactorySearchTrace.tickerOf(this);
        long from = timings == null ? 0 : System.nanoTime();
        BlockState state = getBlockState();
        long epoch = runtime.structureStateEpoch();
        if (orientationCheckedState != state || orientationCheckedEpoch != epoch) {
            StructureSnapshot current = runtime.currentStructureSnapshot();
            if (current.configuredMachine() == null) {
                bindDefaultMachine();
                state = getBlockState();
                epoch = runtime.structureStateEpoch();
                current = runtime.currentStructureSnapshot();
            }
            if (invalidateForControllerRotation(current, state) || current.configuredMachine() == null) {
                orientationCheckedState = null;
            } else {
                orientationCheckedState = state;
                orientationCheckedEpoch = epoch;
            }
        }
        if (timings != null) from = timings.lap(Phase.STRUCTURE_ORIENTATION, from);
        boolean due = shouldCheckStructure();
        long body = timings == null ? 0 : timings.lap(Phase.STRUCTURE_DUE, from);
        if (due) {
            Phase phase = timings == null ? null : switch (runtime.currentCheckReason()) {
                case SAFETY_CHECK -> Phase.CHECK_SAFETY;
                case SCAN_CONTINUATION -> Phase.CHECK_CONTINUATION;
                case DIRTY_EVENT -> Phase.CHECK_DIRTY;
                case DIAGNOSTIC -> Phase.CHECK_DIAGNOSTIC;
            };
            SafetyCheck safety = phase == Phase.CHECK_SAFETY ? timings.beginSafetyCheck(level.getGameTime()) : null;
            runStructureCheckPass(safety);
            if (timings != null) timings.elapsed(phase, body);
        }
        if (timings != null) timings.elapsed(Phase.STRUCTURE_CHECK, from);
    }

    private void publishRuntimeState() {
        if (level != null && level.isClientSide()) return;
        StructureSnapshot structure = runtime.currentStructureSnapshot();
        CraftingRuntime craftingRuntime = runtime.craftingRuntime();
        var publishedCrafting = runtime.craftingState();
        if (publishedCrafting.recipeId() != null || publishedCrafting.failure() != null
                || craftingRuntime.active() || craftingRuntime.failure() != null) {
            ExecutionStatus runtimeFailure = craftingRuntime.failure();
            lastFailure = runtimeFailure;
        }
        boolean tickMachine = hasTickBehavior(structure);
        int factoryActiveCount = tickMachine ? 0 : runtime.factoryRuntime().activeLaneCount();
        boolean activeState = craftingRuntime.active() || factoryActiveCount > 0;
        boolean tickPaused = redstonePaused && tickMachine;
        ResourceLocation recipeId = tickMachine || craftingRuntime.recipe() == null ? null : craftingRuntime.recipe().id();
        CraftingStatus status = !structure.formed()
                ? CraftingStatus.MISSING_STRUCTURE
                : !structure.structureAreaLoaded() ? CraftingStatus.CHUNK_UNLOADED
                : activeState
                ? redstonePaused ? CraftingStatus.paused() : CraftingStatus.working()
                : tickPaused ? CraftingStatus.paused()
                : lastFailure == null ? CraftingStatus.IDLE : CraftingStatus.failure(failureUnloc(lastFailure));
        runtime.publishRuntimeState(structure.structureAreaLoaded(), structure.formed(),
                structure.configuredMachine(), structure.matchedStage(), recipeId, status,
                craftingFailureStatus(), craftingRuntime.tickCount(),
                craftingRuntime.totalTick(), craftingRuntime.parallelism(), craftingRuntime.maxParallelism());
        rememberDiscreteRuntimeState();
        if (runtime.updateBatchActive()) {
            runtimeStateBroadcastPending = true;
            if (hasFactoryControllerCurrent()) factoryMenuSyncPending = true;
        } else {
            broadcastStateIfChanged();
        }
    }

    void publishRuntimeStateAfterSnapshotBatch() {
        if (runtimeStateBroadcastPending) {
            runtimeStateBroadcastPending = false;
            broadcastStateIfChanged();
        }
        if (factoryMenuSyncPending) {
            factoryMenuSyncPending = false;
            syncOpenFactoryControllerMenus();
        }
    }

    private @Nullable ExecutionStatus craftingFailureStatus() {
        return lastFailure;
    }

    private void syncCraftingFailure() {
        runtime.refreshCraftingState();
        lastFailure = runtime.craftingRuntime().failure();
    }

    public void syncFactoryFailure(@Nullable ExecutionStatus factoryFailure) {
        lastFailure = factoryFailure;
    }

    public void syncRecipeRuntimeFailure(CraftingRuntime recipeRuntime) {
        if (recipeRuntime == runtime.craftingRuntime()) {
            syncCraftingFailure();
            if (!runtime.factoryRuntime().contains(recipeRuntime)) {
                syncRuntimeStateIfChanged();
                markRuntimePersistenceChanged();
                return;
            }
        }
        if (!runtime.factoryRuntime().contains(recipeRuntime)) return;
        runtime.factoryRuntime().markLaneRuntimeChanged(recipeRuntime);
        syncRecipeRuntimeState();
    }

    /** Progress only: lifecycle, failure and quota changes still use syncRecipeRuntimeFailure. */
    public void syncRecipeRuntimeProgress(CraftingRuntime recipeRuntime) {
        if (recipeRuntime == runtime.craftingRuntime()) {
            syncCraftingFailure();
            if (!runtime.factoryRuntime().contains(recipeRuntime)) {
                syncRuntimeStateIfChanged();
                markRuntimePersistenceChanged();
                return;
            }
        }
        if (!runtime.factoryRuntime().markLaneProgressChanged(recipeRuntime)) return;
        syncRecipeRuntimeState();
    }

    private void syncRecipeRuntimeState() {
        if (level instanceof ServerLevel serverLevel
                && (queuedRuntimeStateLevel == serverLevel || ASYNC_RUNTIME_STATE_BATCH_LEVELS.contains(serverLevel)
                || MachineAsyncCoordinator.get(serverLevel).isCompletingFence())) {
            if (queuedRuntimeStateLevel != serverLevel) {
                queuedRuntimeStateLevel = serverLevel;
                ASYNC_RUNTIME_STATE_SYNC_QUEUE.computeIfAbsent(serverLevel, ignored -> ConcurrentHashMap.newKeySet()).add(this);
            }
            return;
        }
        runtime.factoryRuntime().recomputeFailureIfDirty();
        syncRuntimeStateIfChanged();
        markRuntimePersistenceChanged();
    }

    /** Coalesces factory publication while lane state and epochs remain immediately live. */
    public static void runWithBatchedAsyncRuntimeState(ServerLevel level, Runnable work) {
        boolean owner = ASYNC_RUNTIME_STATE_BATCH_LEVELS.add(level);
        try {
            work.run();
        } finally {
            if (owner) {
                ASYNC_RUNTIME_STATE_BATCH_LEVELS.remove(level);
                flushQueuedAsyncRuntimeState(level);
            }
        }
    }

    public static void flushQueuedAsyncRuntimeState(ServerLevel level) {
        Set<MachineControllerBlockEntity> controllers = removeQueuedAsyncRuntimeState(level);
        if (controllers == null) return;
        for (MachineControllerBlockEntity controller : controllers) {
            controller.runtime.factoryRuntime().recomputeFailureIfDirty();
            controller.syncRuntimeStateIfChanged();
            controller.markRuntimePersistenceChanged();
        }
    }

    private static @Nullable Set<MachineControllerBlockEntity> removeQueuedAsyncRuntimeState(ServerLevel level) {
        Set<MachineControllerBlockEntity> controllers = ASYNC_RUNTIME_STATE_SYNC_QUEUE.remove(level);
        if (controllers != null) for (MachineControllerBlockEntity controller : controllers) {
            if (controller.queuedRuntimeStateLevel == level) controller.queuedRuntimeStateLevel = null;
        }
        return controllers;
    }

    private void markRuntimePersistenceChanged() {
        if (runtime.updateBatchActive()) {
            runtimePersistenceChanged = true;
            return;
        }
        persistRuntimeChanges();
    }

    void flushRuntimePersistenceChanges() {
        if (!runtimePersistenceChanged) return;
        runtimePersistenceChanged = false;
        persistRuntimeChanges();
    }

    protected void persistRuntimeChanges() {
        if (level != null) level.blockEntityChanged(worldPosition);
    }

    void onSmartInterfaceValueChanged() {
        if (level == null || level.isClientSide()) return;
        refreshSmartInterfaceModifiers();
        CraftingRuntime craftingRuntime = runtime.craftingRuntime();
        craftingRuntime.invalidateForSmartInterfaceChange();
        runtime.factoryRuntime().invalidateForSmartInterfaceChange();
        if (!craftingRuntime.active()) {
            clearPendingSharedStart();
            clearSharedTickPending();
        }
        if (craftingRuntime.failure() != null) syncCraftingFailure();
        setActiveState(craftingRuntime.active() || runtime.factoryRuntime().activeLaneCount() > 0);
        syncRuntimeStateIfChanged();
        setChanged();
    }

    private void validateRuntimeBoundary(ServerLevel runtimeLevel, BlockPos runtimePos) {
        if (runtimeLevel == null || runtimePos == null) {
            throw new IllegalArgumentException("Controller runtime requires a level and controller position");
        }
        if (level != null && level != runtimeLevel) {
            throw new IllegalArgumentException("Controller runtime level does not match the controller");
        }
        if (getBlockPos() != null && !getBlockPos().equals(runtimePos)) {
            throw new IllegalArgumentException("Controller runtime position does not match the controller");
        }
    }

    private static ResourceLocation machineIdFromState(BlockState state) {
        if (state.getBlock() instanceof MachineControllerBlock controller) {
            return controller.machineId();
        }
        throw new IllegalArgumentException("MachineControllerBlockEntity requires a MachineControllerBlock state");
    }

    public @Nullable ResourceLocation machineId() {
        Machine currentMachine = runtimeSnapshot().structure().configuredMachine();
        return currentMachine == null ? null : currentMachine.registryName();
    }

    public @Nullable MachineReference machineReference() {
        StructureSnapshot structure = runtime.currentStructureSnapshot();
        if (!(level instanceof ServerLevel serverLevel) || !structure.formed() || structure.machine() == null) {
            cachedMachineReference = null;
            cachedMachineReferenceStructureVersion = Long.MIN_VALUE;
            return null;
        }
        Machine machine = structure.machine();
        long structureVersion = structure.version();
        if (cachedMachineReference != null
                && cachedMachineReferenceStructureVersion == structureVersion
                && cachedMachineReference.type().equals(machine.registryName())) {
            return cachedMachineReference;
        }
        ResourceLocation type = machine.registryName();
        cachedMachineReference = new MachineReference(type,
                MachineReferenceHasher.hashForController(serverLevel.dimension().location(), type, getBlockPos()));
        cachedMachineReferenceStructureVersion = structureVersion;
        return cachedMachineReference;
    }

    public Set<BlockPos> activeNetworkInterfacePositions() {
        return activeNetworkInterfacePositions;
    }

    public boolean hasActiveNetworkInterface(BlockPos position) {
        return position != null && activeNetworkInterfacePositions.contains(position);
    }

    public void setMachine(Machine m) {
        if (runtime.currentStructureSnapshot().configuredMachine() != m) {
            runtime.clearHookInstances();
            if (level instanceof ServerLevel serverLevel) invalidateAsyncLifecycle(serverLevel);
        }
        StructureSnapshot current = currentStructureSnapshot();
        runtimeTopologyReady = false;
        boolean bindingRestoredMachine = (restoringFactoryRuntime || pendingFactoryRuntimeInput != null)
                && current.configuredMachine() == null
                && m != null;
        if (m == null) runtime.clearAllText();
        if (!bindingRestoredMachine) {
            releaseStressContributions();
            stopFactoryController();
        }
        invalidateStructureScan(StructureMatcher.InvalidationReason.PATTERN);
        clearFoundModifiers();
        runtime.setAllowedModifierIds(allowedModifierIds(m));
        current = currentStructureSnapshot();
        runtime.publishStructureState(isStructureAreaLoaded(current), current.formed(), m, current.matchedStage());
        runtime.publishComponentState(runtime.components(), runtime.componentRuntime().foundModifiers(), Map.of(),
                runtime.componentRuntime().linkedPortPositions());
        refreshModuleConnectionState();
        setChanged();
        // Resolve pool changes before publishing, independently of network recipients.
        currentRecipePoolId();
        publishRuntimeState();
        syncOpenControllerScreenText();
    }

    public void invalidateFormedStructure() {
        resetMachine();
        publishRuntimeState();
    }

    public void requestImmediateStructureCheck() {
        requestImmediateStructureCheck(null);
    }

    public void requestImmediateStructureCheck(@Nullable ServerPlayer diagnosticPlayer) {
        if (diagnosticPlayer != null) clearStructureScan();
        runtime.requestStructureCheck(diagnosticPlayer == null
                ? StructureRuntime.CheckReason.DIRTY_EVENT : StructureRuntime.CheckReason.DIAGNOSTIC);
        if (diagnosticPlayer != null) {
            publishStructureWork(state -> state.withDiagnostic(true, diagnosticPlayer.getUUID(),
                    level instanceof ServerLevel serverLevel ? serverLevel.dimension() : null));
        }
        publishRuntimeState();
    }

    public void verifyStage(@Nullable ServerPlayer diagnosticPlayer, int stageNumber) {
        Machine machine = boundMachine().orElse(null);
        if (machine == null || level == null) return;
        BlockArray pattern;
        try {
            pattern = assemblyPattern(machine, stageNumber);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        Direction facing = getBlockState().getValue(MachineControllerBlock.FACING);
        CompiledMachinePattern stageCompiled = MachineRegistry.getCompiledStages(machine.registryName())
                .stream().filter(s -> s != null && s.stageNumber() == stageNumber).findFirst().orElse(null);
        Direction rollFacing = stageCompiled == null || !facing.getAxis().isVertical() ? Direction.SOUTH
                : BlockRotator.normalizedRoll(facing, getBlockState().getValue(MachineControllerBlock.ROLL_FACING));
        var replacements = replacementsFor(machine, stageCompiled, facing, pattern, rollFacing);
        boolean stateSensitive = stageCompiled != null && stageCompiled.stateSensitive();
        matcherInvocationCountForTesting++;
        boolean matches = hasCompiledFacing(stageCompiled, facing)
                ? StructureMatcher.matchesCompiled(stageCompiled, facing, rollFacing, level,
                getBlockPos(), replacements, stateSensitive)
                : StructureMatcher.matchesRotated(pattern, level, getBlockPos(), replacements, stateSensitive);
        if (matches) {
            if (diagnosticPlayer != null && availableStructureStages().size() > 1) {
                diagnosticPlayer.sendSystemMessage(Component.translatable("message.mmcr.terminal.stage_check_formed",
                        Component.literal(String.valueOf(stageNumber)).withStyle(ChatFormatting.GREEN)));
            }
            return;
        }
        StructureMatcher.Mismatch firstMismatch = StructureMatcher.firstMismatch(pattern, level, getBlockPos(),
                replacements, stateSensitive).orElse(null);
        if (diagnosticPlayer != null) {
            publishStructureWork(state -> state.withDiagnostic(true, diagnosticPlayer.getUUID(),
                    level instanceof ServerLevel serverLevel ? serverLevel.dimension() : null));
        }
        sendRequestedStructureDiagnostic(firstMismatch);
    }

    public int matcherInvocationCountForTesting() { return matcherInvocationCountForTesting; }
    public int scanBatchCountForTesting() { return scanBatchCountForTesting; }
    public int structureSafetyCheckCountForTesting() { return structureSafetyCheckCountForTesting; }
    public Map<Long, Integer> scanBatchesPerTickForTesting() {
        return scanBatchesPerTickForTesting == null ? Map.of() : Map.copyOf(scanBatchesPerTickForTesting);
    }
    public void setScanBatchTrackingForTesting(boolean enabled) {
        scanBatchesPerTickForTesting = enabled ? new LinkedHashMap<>() : null;
    }
    public boolean isStructureDiagnosticRequestedForTesting() { return structureWorkSnapshot().diagnosticRequested(); }
    public void setStructureDiagnosticCallbackForTesting(@Nullable Runnable callback) {
        structureDiagnosticCallbackForTesting = callback;
    }
    public boolean isPendingStructureInvalidationForTesting() { return structureWorkSnapshot().pendingInvalidation(); }
    StructureWorkSnapshot structureWorkSnapshotForTesting() { return structureWorkSnapshot(); }
    public int structureScanCursorForTesting() {
        StructureWorkSnapshot work = structureWorkSnapshot();
        return work.scan() == null ? -1 : work.scan().cursor();
    }
    public void setStructureCheckIntervalForTesting(@Nullable Integer interval) {
        structureCheckIntervalOverrideForTesting = interval;
    }
    public void setStructureScanBatchesForTesting(@Nullable Integer batches) {
        structureScanBatchesOverrideForTesting = batches;
    }
    public void setBuildBlocksPerTickForTesting(@Nullable Integer budget) {
        buildBlocksPerTickOverrideForTesting = budget;
    }
    public int buildBlocksPerTick() {
        if (buildBlocksPerTickOverrideForTesting != null) return buildBlocksPerTickOverrideForTesting;
        return ServerConfig.BUILD_BLOCKS_PER_TICK.get();
    }

    public void onMachineDestroyed() {
        runtime.clearHookInstances();
        notifyPreviewReceiversCleared();
        resetMachine(true, false);
    }

    public void setFormed(boolean f) {
        boolean before = physicalFormed();
        StructureSnapshot current = currentStructureSnapshot();
        runtime.publishStructureState(isStructureAreaLoaded(current), f, current.configuredMachine(), current.matchedStage());
        if (f) {
            registerFormedController();
            if (level instanceof ServerLevel server && current.pattern() != null) {
                StatusBlockCoordinator.get(server).formed(worldPosition, current.pattern(), getBlockState().getValue(MachineControllerBlock.ACTIVE), false);
            }
        } else {
            if (level instanceof ServerLevel server) StatusBlockCoordinator.get(server).remove(worldPosition);
            unregisterFormedController();
            runtime.clearAllText();
        }
        if (before == f) {
            publishRuntimeState();
            if (!f) syncOpenControllerScreenText();
            return;
        }
        updatePhysicalFormedState(f);
        if (f) notifyPreviewReceiversStructureFormed();
        publishRuntimeState();
        if (!f) syncOpenControllerScreenText();
    }

    public void handleStructureChunkChanged(ServerLevel changedLevel, BlockPos controllerPos) {
        validateRuntimeBoundary(changedLevel, controllerPos);
        onStructureChunkStateChanged();
    }

    public void onStructureChunkChanged(ServerLevel changedLevel) {
        validateRuntimeBoundary(changedLevel, getBlockPos());
        runtime.onStructureChunkChanged(changedLevel, getBlockPos());
    }

    public void onStructureChunkUnloaded(ServerLevel changedLevel, ChunkPos unloadedChunk) {
        validateRuntimeBoundary(changedLevel, getBlockPos());
        onStructureChunkStateChanged(unloadedChunk);
    }

    private boolean physicalFormed() {
        BlockState state = getBlockState();
        return state != null && state.hasProperty(MachineControllerBlock.FORMED)
                && state.getValue(MachineControllerBlock.FORMED);
    }

    private void updatePhysicalFormedState(boolean formed) {
        if (level == null || getBlockPos() == null) return;
        BlockState state = getBlockState();
        if (state != null && state.hasProperty(MachineControllerBlock.FORMED)
                && state.getValue(MachineControllerBlock.FORMED) != formed) {
            level.setBlock(getBlockPos(), state.setValue(MachineControllerBlock.FORMED, formed), 3);
        }
    }

    public @Nullable PortRequirementSpec.Failure getLastFormationFailure() {
        return structureSnapshot().lastFormationFailure();
    }

    public @Nullable StructureClaimRegistry.ResourceDomain resourceDomain() {
        if (!(level instanceof ServerLevel serverLevel)) return null;
        StructureClaimRegistry registry = cachedStructureClaimRegistry;
        if (registry == null || registry.isDiscarded()) {
            registry = StructureClaimRegistry.get(serverLevel);
            cachedStructureClaimRegistry = registry;
        }
        return registry.domainFor(getBlockPos());
    }

    public ResourceAvailabilityNotifier resourceAvailabilityNotifier() {
        return resourceAvailabilityNotifier;
    }

    public long resourceAvailabilityEpoch() {
        return resourceAvailabilityEpoch;
    }

    public void notifyResourceAvailability(ResourceAvailabilityNotifier.Reason reason, @Nullable Object resource) {
        notifyResourceAvailability(reason, resource, null);
    }

    public void notifyResourceAvailability(ResourceAvailabilityNotifier.Reason reason, @Nullable Object resource,
                                          @Nullable BlockPos sourcePos) {
        if (reason == null) return;
        var trace = FactorySearchTrace.of(this);
        if (trace != null) trace.count("wake." + reason, 1);
        runtime.componentRuntime().markCapabilityPresentationChanged(sourcePos);
        long gameTime = level == null ? Long.MIN_VALUE : level.getGameTime();
        if (lastResourceAvailabilityTick != gameTime) {
            lastResourceAvailabilityTick = gameTime;
            resourceAvailabilityEpoch++;
        }
        runtime.factoryRuntime().wakeSearches(reason, resource);
    }

    public void notifyCapabilityPresentationChanged() {
        runtime.componentRuntime().markCapabilityPresentationChanged();
    }

    public void notifyCapabilityPresentationChanged(BlockPos sourcePos) {
        runtime.componentRuntime().markCapabilityPresentationChanged(sourcePos);
    }

    public void refreshModuleConnectionState() {
        ModuleConnectionStatus beforeStatus = runtime.componentRuntime().moduleConnectionStatus();
        int beforeInstalledModuleCount = runtime.componentRuntime().installedModuleCount();
        runtime.refreshModuleConnectionState();
        ModuleConnectionStatus afterStatus = runtime.componentRuntime().moduleConnectionStatus();
        int afterInstalledModuleCount = runtime.componentRuntime().installedModuleCount();
        if (!beforeStatus.equals(afterStatus) || beforeInstalledModuleCount != afterInstalledModuleCount) {
            notifyResourceAvailability(ResourceAvailabilityNotifier.Reason.MODULE_CONNECTION,
                    afterStatus);
        }
    }

    public void onStructureBlockChanged(BlockPos changedPos) {
        runtime.onStructureBlockChanged(changedPos);
    }

    public void handleStructureBlockChanged(BlockPos changedPos) {
        if (changedPos == null) return;
        pendingStructureChanges.remove(changedPos);
        handleStructureBlockChanges(Set.of(changedPos));
    }

    private void handleStructureBlockChanges(Set<BlockPos> changedPositions) {
        if (changedPositions.isEmpty()) return;
        if (changedPositions.stream().allMatch(getBlockPos()::equals)) return;
        StructureSnapshot structure = currentStructureSnapshot();
        StructureWorkSnapshot work = structureWorkSnapshot();
        if (structure.formed() && structure.pattern() != null && structure.facing() != null) {
            boolean relevant = changedPositions.stream()
                    .filter(changedPos -> !getBlockPos().equals(changedPos))
                    .anyMatch(changedPos -> isInsideCompiledBounds(changedPos)
                            || work.scan() != null && (!(work.scan().pattern() instanceof BlockArray scanPattern)
                            || contains(boundingBox(scanPattern), changedPos.subtract(getBlockPos()))));
            if (!relevant) return;
        }
        if (work.scan() != null) {
            cancelPendingStructureScan();
            runtime.invalidateStructureScan(StructureMatcher.InvalidationReason.VERSION);
            publishStructureWork(state -> state.withPendingInvalidation(true));
        }
        if (!structure.formed()) {
            if (structure.configuredMachine() != null) requestImmediateStructureCheck();
            return;
        }
        if (structure.pattern() == null || structure.facing() == null) {
            return;
        }
        runtime.requestStructureCheck(StructureRuntime.CheckReason.DIRTY_EVENT);
        publishStructureWork(state -> state.withPendingInvalidation(state.scan() != null)
                .withComponentRefreshRequired(true));
        if (level instanceof ServerLevel serverLevel) {
            StatusBlockCoordinator.get(serverLevel).membersChanged(serverLevel, worldPosition, changedPositions);
            ModuleConnectionCoordinator.enqueueCouplers(serverLevel, this);
        }
        setChanged();
        publishRuntimeState();
    }

    public void queueStructureBlockChanged(BlockPos changedPos) {
        if (changedPos != null && !isRemoved()) pendingStructureChanges.add(changedPos.immutable());
    }

    void flushPendingStructureChanges() {
        if (pendingStructureChanges.isEmpty()) return;
        Set<BlockPos> changes = pendingStructureChanges;
        pendingStructureChanges = new HashSet<>();
        handleStructureBlockChanges(changes);
    }

    public static void markStructureDirty(LevelAccessor level, BlockPos changedPos) {
        if (!(level instanceof ServerLevel serverLevel) || changedPos == null) return;
        Map<ChunkPos, Set<MachineControllerBlockEntity>> byChunk = FORMED_CONTROLLER_INDEX.get(serverLevel);
        if (byChunk == null) return;
        ChunkPos changedChunk = new ChunkPos(changedPos.getX() >> 4, changedPos.getZ() >> 4);
        Set<MachineControllerBlockEntity> controllers = byChunk.get(changedChunk);
        if (controllers == null) return;
        controllers.removeIf(controller -> controller.isRemoved() || controller.level != serverLevel);
        for (MachineControllerBlockEntity controller : controllers) controller.queueStructureBlockChanged(changedPos);
        if (controllers.isEmpty()) byChunk.remove(changedChunk);
        if (byChunk.isEmpty()) FORMED_CONTROLLER_INDEX.remove(serverLevel);
    }

    public static void markStructureChunkDirty(LevelAccessor level, ChunkPos chunkPos) {
        markStructureChunkDirty(level, chunkPos, false);
    }

    public static void markStructureChunkUnloaded(LevelAccessor level, ChunkPos chunkPos) {
        markStructureChunkDirty(level, chunkPos, true);
    }

    private static void markStructureChunkDirty(LevelAccessor level, ChunkPos chunkPos, boolean unloading) {
        if (level == null || level.isClientSide()) return;
        ACTIVE_STRUCTURE_SCANS.removeIf(controller -> controller.isRemoved() || controller.level == null);
        if (!(level instanceof ServerLevel serverLevel)) return;
        Map<ChunkPos, Set<MachineControllerBlockEntity>> byChunk = FORMED_CONTROLLER_INDEX.get(serverLevel);
        Set<MachineControllerBlockEntity> controllers = byChunk == null ? null : byChunk.get(chunkPos);
        if (controllers != null) {
            controllers.removeIf(controller -> controller.isRemoved() || controller.level != serverLevel);
            for (MachineControllerBlockEntity controller : controllers) {
                if (!controller.currentStructureSnapshot().criticalChunks().contains(chunkPos)) continue;
                if (unloading) controller.onStructureChunkUnloaded(serverLevel, chunkPos);
                else controller.onStructureChunkChanged(serverLevel);
            }
        }
        for (MachineControllerBlockEntity controller : ACTIVE_STRUCTURE_SCANS) {
            if (controller.indexedFormedLevel != serverLevel && controller.level == level
                    && controller.isChunkRelevantToActiveStructureScan(chunkPos)) {
                if (unloading) controller.onStructureChunkUnloaded(serverLevel, chunkPos);
                else controller.onStructureChunkChanged(serverLevel);
            }
        }
    }

    public Set<BlockPos> couplerWorldPositions() {
        StructureSnapshot structure = currentStructureSnapshot();
        long version = structure.version();
        if (cachedCouplerPositionsVersion == version) return cachedCouplerWorldPositions;
        if (structure.compiledPattern() == null || structure.facing() == null) {
            cachedCouplerWorldPositions = Set.of();
        } else {
            Set<BlockPos> positions = new HashSet<>();
            for (BlockPos relative : structure.compiledPattern().couplerPositions(structure.facing())) {
                positions.add(getBlockPos().offset(relative));
            }
            cachedCouplerWorldPositions = Set.copyOf(positions);
        }
        cachedCouplerPositionsVersion = version;
        return cachedCouplerWorldPositions;
    }

    private void registerFormedController() {
        if (!(level instanceof ServerLevel serverLevel)) {
            unregisterFormedController();
            return;
        }
        StructureSnapshot structure = currentStructureSnapshot();
        Machine candidate = structure.machine() == null ? structure.configuredMachine() : structure.machine();
        List<CandidatePattern> patterns = candidate != null && structure.facing() != null
                ? candidatePatterns(candidate, structure.facing()) : List.of();
        if (indexedFormedLevel == serverLevel && indexedCandidatePatterns == patterns
                && indexedCriticalChunks.equals(structure.criticalChunks())) return;
        Set<ChunkPos> chunks = indexChunks(structure, patterns);
        if (chunks.isEmpty()) {
            chunks = Set.of(new ChunkPos(getBlockPos().getX() >> 4, getBlockPos().getZ() >> 4));
        }
        if (indexedFormedLevel != serverLevel || !indexedFormedChunks.equals(chunks)) {
            unregisterFormedController();
            Map<ChunkPos, Set<MachineControllerBlockEntity>> byChunk = FORMED_CONTROLLER_INDEX
                    .computeIfAbsent(serverLevel, ignored -> new ConcurrentHashMap<>());
            for (ChunkPos chunk : chunks) {
                byChunk.computeIfAbsent(chunk, ignored -> ConcurrentHashMap.newKeySet()).add(this);
            }
            indexedFormedLevel = serverLevel;
            indexedFormedChunks = Set.copyOf(chunks);
        }
        indexedCandidatePatterns = patterns;
        indexedCriticalChunks = structure.criticalChunks();
    }

    private void unregisterFormedController() {
        if (indexedFormedLevel == null) return;
        Map<ChunkPos, Set<MachineControllerBlockEntity>> byChunk = FORMED_CONTROLLER_INDEX.get(indexedFormedLevel);
        if (byChunk != null) {
            for (ChunkPos chunk : indexedFormedChunks) {
                Set<MachineControllerBlockEntity> controllers = byChunk.get(chunk);
                if (controllers == null) continue;
                controllers.remove(this);
                if (controllers.isEmpty()) byChunk.remove(chunk);
            }
            if (byChunk.isEmpty()) FORMED_CONTROLLER_INDEX.remove(indexedFormedLevel);
        }
        indexedFormedLevel = null;
        indexedFormedChunks = Set.of();
        indexedCandidatePatterns = null;
        indexedCriticalChunks = Set.of();
    }

    public static void clearFormedControllerIndex(ServerLevel level) {
        removeQueuedAsyncRuntimeState(level);
        ASYNC_RUNTIME_STATE_BATCH_LEVELS.remove(level);
        Map<ChunkPos, Set<MachineControllerBlockEntity>> byChunk = FORMED_CONTROLLER_INDEX.remove(level);
        if (byChunk == null) return;
        for (Set<MachineControllerBlockEntity> controllers : byChunk.values()) {
            for (MachineControllerBlockEntity controller : controllers) {
                if (controller.indexedFormedLevel == level) {
                    controller.indexedFormedLevel = null;
                    controller.indexedFormedChunks = Set.of();
                    controller.indexedCandidatePatterns = null;
                    controller.indexedCriticalChunks = Set.of();
                }
            }
        }
    }

    private Set<ChunkPos> indexChunks(StructureSnapshot structure, List<CandidatePattern> patterns) {
        Set<ChunkPos> chunks = new HashSet<>(structure.criticalChunks());
        for (CandidatePattern pattern : patterns) {
            addIndexChunks(chunks, boundingBox(pattern.pattern()));
        }
        return Set.copyOf(chunks);
    }

    private void addIndexChunks(Set<ChunkPos> chunks, BoundingBox box) {
        int minChunkX = (getBlockPos().getX() + box.minX()) >> 4;
        int maxChunkX = (getBlockPos().getX() + box.maxX()) >> 4;
        int minChunkZ = (getBlockPos().getZ() + box.minZ()) >> 4;
        int maxChunkZ = (getBlockPos().getZ() + box.maxZ()) >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                chunks.add(new ChunkPos(chunkX, chunkZ));
            }
        }
    }

    private boolean isChunkRelevantToActiveStructureScan(ChunkPos chunkPos) {
        StructureWorkSnapshot work = structureWorkSnapshot();
        if (work.scan() == null) return false;
        if (!(work.scan().pattern() instanceof BlockArray pattern)) return true;
        BoundingBox box = boundingBox(pattern);
        int minChunkX = (getBlockPos().getX() + box.minX()) >> 4;
        int maxChunkX = (getBlockPos().getX() + box.maxX()) >> 4;
        int minChunkZ = (getBlockPos().getZ() + box.minZ()) >> 4;
        int maxChunkZ = (getBlockPos().getZ() + box.maxZ()) >> 4;
        return chunkPos.x >= minChunkX && chunkPos.x <= maxChunkX
                && chunkPos.z >= minChunkZ && chunkPos.z <= maxChunkZ;
    }

    public void setLastFailure(@Nullable ExecutionStatus failure) {
        this.lastFailure = failure;
    }

    public void clearLastFailureOnRecipeStart() {
        this.lastFailure = null;
    }

    public boolean isRedstonePaused() { return redstonePaused; }

    public void applyClientState(String recipeName, boolean formed, boolean active, List<String> foundLevelIds,
                                 @Nullable ResourceLocation machineId, int controllerRole, int installedModuleCount,
                                 boolean moduleConnected, @Nullable ResourceLocation connectedHostId,
                                 CraftingStatus craftingStatus,
                                  @Nullable ExecutionStatus failure, boolean structureAreaLoaded,
                                   int tick, int totalTick, long parallelism, long maxParallelism,
                                   Map<String, DataValue> dataStorageValues) {
        if (level == null || !level.isClientSide()) return;
        if (physicalFormed() != formed) {
            level.setBlock(getBlockPos(), getBlockState().setValue(MachineControllerBlock.FORMED, formed), 3);
        }
        if (getBlockState().getValue(MachineControllerBlock.ACTIVE) != active) {
            level.setBlock(getBlockPos(), getBlockState().setValue(MachineControllerBlock.ACTIVE, active), 3);
        }
        this.clientActive = active;
        this.clientRecipeId = recipeName == null || recipeName.isEmpty() ? null : ResourceLocation.parse(recipeName);
        Map<ResourceLocation, MachineLevel> levels = new LinkedHashMap<>();
        for (String id : foundLevelIds) {
            MachineLevel foundLevel = MachineLevelRegistry.getLevel(ResourceLocation.parse(id));
            if (foundLevel != null) levels.put(foundLevel.typeId(), foundLevel);
        }
        Machine resolvedMachine = machineId == null ? null : MachineRegistry.effectiveSnapshot().get(machineId);
        runtime.publishClientStructureState(resolvedMachine, formed, structureAreaLoaded);
        boolean module = controllerRole == 2 || (resolvedMachine != null && resolvedMachine.isModule());
        ModuleConnectionStatus moduleStatus = module
                ? (moduleConnected && connectedHostId != null
                ? ModuleConnectionStatus.connected(connectedHostId)
                : ModuleConnectionStatus.disconnected())
                : ModuleConnectionStatus.notRequired();
        runtime.publishClientComponentState(levels, moduleStatus, installedModuleCount);
        runtime.publishClientDataStorageState(dataStorageValues);
        runtime.publishCraftingState(clientRecipeId, craftingStatus, failure,
                tick, totalTick, parallelism, maxParallelism);
        clientStateBaseline = true;
    }

    public void applyClientProgress(String recipeName, int tick, int totalTick) {
        if (level == null || !level.isClientSide() || isRemoved() || !clientStateBaseline) return;
        String currentRecipe = clientRecipeId == null ? "" : clientRecipeId.toString();
        if (!currentRecipe.equals(recipeName) || runtime.snapshot().crafting().totalTick() != totalTick) return;
        runtime.publishClientProgress(tick, totalTick);
    }

    public boolean hasClientActiveRecipe() { return clientActive; }

    public boolean isRuntimeActive() {
        if (level != null && level.isClientSide()) return clientActive || getBlockState().getValue(MachineControllerBlock.ACTIVE);
        StructureSnapshot structure = runtime.currentStructureSnapshot();
        if (!structure.formed() || !structure.structureAreaLoaded()
                || redstonePaused || runtime.factoryRuntime().isPaused()) return false;
        return runtime.craftingRuntime().active() || runtime.factoryRuntime().activeLaneCount() > 0
                || hasTickBehavior(structure);
    }

    private boolean isRuntimeActive(ControllerRuntimeSnapshot state) {
        return SYNC_RUNTIME.active(state);
    }

    public long currentParallelism() {
        ControllerRuntimeSnapshot state = runtimeSnapshot();
        return SYNC_RUNTIME.machineState(state).parallelism();
    }

    public List<MachineOutputAmount> recipeOutputs() {
        MachineControllerRuntime controllerRuntime = this.runtime;
        if (controllerRuntime == null) return List.of();
        List<MachineOutputAmount> aggregated = aggregateFactoryLaneOutputs(controllerRuntime.factoryRuntime());
        if (!aggregated.isEmpty()) return aggregated;
        CraftingRuntime crafting = controllerRuntime.craftingRuntime();
        return crafting == null ? List.of() : scaleOutputs(crafting.activeOutputs(), crafting.parallelism());
    }

    private static List<MachineOutputAmount> aggregateFactoryLaneOutputs(FactoryRuntime factory) {
        record Group(Object type, Object identity) {}
        Map<Object, Aggregate> aggregates = new LinkedHashMap<>();
        for (CraftingRuntime lane : factory.activeRuntimes()) {
            for (MachineOutputAmount output : scaleOutputs(lane.activeOutputs(), lane.parallelism())) {
                MachineOutput owned = output.output();
                Object identity = owned.aggregationIdentity();
                Object key = identity == null ? new Object() : new Group(owned.outputType(), identity);
                aggregates.computeIfAbsent(key, k -> new Aggregate(owned))
                        .absorb(owned, output.amount());
            }
        }
        List<MachineOutputAmount> merged = new ArrayList<>(aggregates.size());
        for (Aggregate aggregate : aggregates.values()) merged.add(aggregate.materialize());
        return List.copyOf(merged);
    }

    private static List<MachineOutputAmount> scaleOutputs(List<MachineOutput> outputs, long parallelism) {
        return outputs.stream().map(output -> scaleOutput(output, parallelism)).toList();
    }

    private static MachineOutputAmount scaleOutput(MachineOutput output, long parallelism) {
        long amount = MachineOutput.scaledAmount(output);
        return new MachineOutputAmount(output, SaturatingLong.multiply(amount, parallelism));
    }

    private static final class Aggregate {
        private final MachineOutput template;
        private long amount;
        private float minChance = Float.POSITIVE_INFINITY;

        Aggregate(MachineOutput output) {
            this.template = output;
        }

        void absorb(MachineOutput output, long outputAmount) {
            amount = SaturatingLong.add(amount, outputAmount);
            minChance = Math.min(minChance, output.chance());
        }

        MachineOutputAmount materialize() {
            float chance = Float.isInfinite(minChance) ? template.chance() : minChance;
            return new MachineOutputAmount(template.withChance(chance), amount);
        }
    }

    public int activeFactoryThreadCount() {
        ControllerRuntimeSnapshot state = runtimeSnapshot();
        return SYNC_RUNTIME.machineState(state).activeFactoryThreadCount();
    }

    public boolean isPortUsedByActiveRecipe(BlockPos pos) {
        return (runtime.craftingRuntime().active() || !runtime.factoryRuntime().activeRuntimes().isEmpty())
                && runtime.components().stream().anyMatch(component -> component.getPos().equals(pos));
    }

    public void resetLinkedPortAppearances() {
        unlinkLinkedPorts();
    }

    public long getMaxParallelism() {
        StructureSnapshot structure = runtime.currentStructureSnapshot();
        return runtime.maxParallelism(structure.machine() == null ? structure.configuredMachine() : structure.machine());
    }

    public int parallelControllerCount() {
        return SYNC_RUNTIME.machineState(runtimeSnapshot()).parallelControllerCount();
    }

    public long maxParallelControllerCount() {
        return SYNC_RUNTIME.machineState(runtimeSnapshot()).maxParallelControllerCount();
    }

    public @Nullable FactorySchedulerBlockEntity getFactoryController() {
        Machine configuredMachine = runtime.currentStructureSnapshot().configuredMachine();
        if (configuredMachine == null || !configuredMachine.hasFactory()
                || configuredMachine.behavior() instanceof TickBehavior) return null;
        return factoryComponents().stream().findFirst().orElse(null);
    }

    public boolean hasFactoryController() {
        return level != null && level.isClientSide() ? isFactoryController(currentRuntimeSnapshot())
                : hasFactoryControllerCurrent();
    }

    private static boolean isFactoryController(ControllerRuntimeSnapshot state) {
        return SYNC_RUNTIME.factoryControllerPresent(state);
    }

    public int effectiveFactoryThreadLimit() {
        FactorySearchTrace.called(this, Method.effectiveFactoryThreadLimit);
        Machine machine = runtime.recipeMachine();
        if (machine == null || !machine.hasFactory()) return 1;
        int aggregatedThreads = factorySchedulerThreadCount();
        long extraThreads = Math.max(0L, (long) aggregatedThreads - 1L);
        double effective = MachineModifier.apply(runtime.componentRuntime().modifierList(),
                ModifierTarget.FACTORY_THREADS,
                Math.max(1L, machine.factoryThreadLimit()) + extraThreads, false);
        return (int) Math.max(1D, Math.min(FactoryRuntime.MAX_LANES, Math.round(effective)));
    }

    public FactoryRecipeScheduler factoryScheduler() {
        FactoryRecipeScheduler scheduler = factorySchedulerBinding();
        runtime.factoryRuntime().ensureBaseLane(this);
        Machine configuredMachine = runtime.currentStructureSnapshot().configuredMachine();
        if (configuredMachine != null && configuredMachine.hasFactory()) {
            scheduler.setThreadLimit(effectiveFactoryThreadLimit());
        }
        return scheduler;
    }

    private FactoryRecipeScheduler factorySchedulerBinding() {
        if (hasTickBehavior(runtime.currentStructureSnapshot())) {
            throw new IllegalStateException("Factory scheduler requested for tick machine");
        }
        ensureFactoryRuntimeLoaded();
        if (factoryScheduler == null && !hasFactoryControllerCurrent()) {
            throw new IllegalStateException("Factory scheduler requested without a formed factory controller");
        }
        if (factoryScheduler == null) {
            factoryScheduler = new FactoryRecipeScheduler(1, runtime.factoryRuntime());
        }
        return factoryScheduler;
    }

    private boolean hasFactoryControllerCurrent() {
        StructureSnapshot structure = runtime.currentStructureSnapshot();
        Machine machine = structure.machine() == null ? structure.configuredMachine() : structure.machine();
        if (machine == null || !machine.hasFactory() || machine.behavior() instanceof TickBehavior) return false;
        return runtime.componentRuntime().hasFactoryScheduler();
    }

    public List<FactoryRuntime.ThreadSnapshot> factoryThreadSnapshots() {
        ControllerRuntimeSnapshot state = runtimeSnapshot();
        return isFactoryController(state)
                ? state.factory().presentationLanes()
                : List.of(FactoryRuntime.ThreadSnapshot.idleBase());
    }

    public void sendMachineControllerState(@Nullable ServerPlayer player) {
        if (player == null) return;
        runtime.publishSnapshot();
        player.connection.send(new ClientboundCustomPayloadPacket(machineStatePacket()));
        sendControllerScreenTextOnMenuOpen(player);
    }

    private static String failureUnloc(@Nullable ExecutionStatus failure) {
        if (failure == null) return "";
        var reason = failure.reason();
        return (reason == null ? BuiltinFailureReasons.UNKNOWN : reason).translationKey();
    }

    public void sendFactoryControllerState(@Nullable ServerPlayer player) {
        if (player != null && !hasActiveUiMenu(player)) {
            ControllerRuntimeSnapshot state = runtimeSnapshot();
            player.connection.send(new ClientboundCustomPayloadPacket(
                    new PktFactoryControllerStatePayload(getBlockPos(),
                            SYNC_RUNTIME.factoryState(state, currentRecipePoolId()))));
            sendControllerScreenTextOnMenuOpen(player);
            sendFactoryControllerScreenText(player);
        }
    }

    public void sendControllerScreenText(ServerPlayer player) {
        if (player == null || hasActiveUiMenu(player)) return;
        ControllerScreenTextSnapshot snapshot = runtime.screenText().snapshot();
        player.connection.send(new ClientboundCustomPayloadPacket(new PktControllerScreenTextPayload(
                getBlockPos(), snapshot.revision(), snapshot.lines())));
        lastSentControllerScreenTextRevision = snapshot.revision();
        if (player.containerMenu instanceof FactoryControllerMenu menu
                && menu.controllerPos().equals(getBlockPos())) {
            sendFactoryControllerScreenText(player);
        }
    }

    private void sendFactoryControllerScreenText(ServerPlayer player) {
        if (hasActiveUiMenu(player)) return;
        Map<String, ControllerScreenTextSnapshot> laneSnapshots = runtime.factoryRuntime().screenTextSnapshots();
        for (Map.Entry<String, ControllerScreenTextSnapshot> entry : laneSnapshots.entrySet()) {
            ControllerScreenTextSnapshot laneSnapshot = entry.getValue();
            player.connection.send(new ClientboundCustomPayloadPacket(new PktControllerScreenTextPayload(
                    getBlockPos(), entry.getKey(), laneSnapshot.revision(), laneSnapshot.lines())));
            lastSentRecipeScreenTextRevisions.put(entry.getKey(), laneSnapshot.revision());
        }
        for (Map.Entry<String, Long> entry : removedRecipeScreenTextRevisions.entrySet()) {
            if (laneSnapshots.containsKey(entry.getKey())) continue;
            player.connection.send(new ClientboundCustomPayloadPacket(new PktControllerScreenTextPayload(
                    getBlockPos(), entry.getKey(), entry.getValue(), List.of())));
        }
    }

    public void markRecipeScreenTextRemoved(String laneId, long revision) {
        if (laneId == null || laneId.isEmpty()) return;
        Long published = lastSentRecipeScreenTextRevisions.get(laneId);
        long tombstoneRevision = Math.max(revision, published == null ? -1L : published) + 1L;
        runtime.retireRecipeScreenText(laneId, tombstoneRevision);
        if (published != null) removedRecipeScreenTextRevisions.merge(laneId, tombstoneRevision, Math::max);
    }

    private void sendControllerScreenTextOnMenuOpen(ServerPlayer player) {
        if ((player.containerMenu instanceof MachineControllerMenu menu
                && menu.controllerPos().equals(getBlockPos()))
                || (player.containerMenu instanceof FactoryControllerMenu factoryMenu
                && factoryMenu.controllerPos().equals(getBlockPos()))) {
            return;
        }
        sendControllerScreenText(player);
    }

    public int factorySchedulerThreadCount() {
        FactorySearchTrace.called(this, Method.factorySchedulerThreadCount);
        long total = 0;
        for (FactorySchedulerBlockEntity scheduler : factoryComponents()) {
            total += scheduler.threadCount();
            if (total >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
        }
        return (int) total;
    }

    List<FactorySchedulerBlockEntity> factoryComponents() {
        return runtime.componentRuntime().factorySchedulers();
    }

    void setFactoryCapacityInvalidationCallbackForTesting(Runnable callback) {
        factoryCapacityInvalidationCallbackForTesting = callback;
    }

    void setStructureCheckCallbackForTesting(Runnable callback) {
        structureCheckCallbackForTesting = callback;
    }

    void invalidateFactoryCapacity() {
        if (factoryComponents().isEmpty() || hasTickBehavior(runtime.currentStructureSnapshot())) return;
        int threadLimit = effectiveFactoryThreadLimit();
        factoryScheduler().setThreadLimit(threadLimit);
        setChanged();
        syncRuntimeStateIfChanged();
        syncOpenFactoryControllerMenus();
        if (factoryCapacityInvalidationCallbackForTesting != null) {
            factoryCapacityInvalidationCallbackForTesting.run();
        }
    }

    public void serverTick() {
        if (level == null || level.isClientSide() || isRemoved() || chunkUnloaded) {
            return;
        }
        if (level instanceof ServerLevel serverLevel) {
            var trace = FactorySearchTrace.of(this);
            long start = trace == null ? 0 : trace.beginTicker(runtime.factoryRuntime().activeLaneCount(), serverLevel.getGameTime());
            var timings = FactorySearchTrace.tickerOf(this);
            long from = timings == null ? 0 : System.nanoTime();
            SharedIoCoordinator sharedIo = SharedIoCoordinator.get(serverLevel);
            if (timings != null) from = timings.lap(Phase.IO_LOOKUP, from);
            sharedIo.markControllerEligible(this, serverLevel.getGameTime(), timings, false);
            if (timings != null) timings.elapsed(Phase.IO_BEFORE, from);
            ServerLevel previousTickingLevel = tickingLevel;
            tickingLevel = serverLevel;
            try {
                if (timings != null) from = System.nanoTime();
                try {
                    runtime.serverTick(serverLevel, getBlockPos());
                } finally {
                    if (timings != null) from = timings.lap(Phase.RUNTIME, from);
                }
                // A work-mode transition may cancel the old permit during this real ticker call.
                if (!isRemoved() && !chunkUnloaded && level == serverLevel) {
                    sharedIo.markControllerEligible(this, serverLevel.getGameTime(), timings, true);
                    if (timings != null) timings.elapsed(Phase.IO_AFTER, from);
                }
            } finally {
                tickingLevel = previousTickingLevel;
                if (trace != null) trace.ticker(start, runtime.factoryRuntime().laneCount(),
                        runtime.factoryRuntime().laneLimit(), runtime.factoryRuntime().activeLaneCount());
            }
        }
    }

    public void tickRuntimeWork(ServerLevel runtimeLevel, BlockPos controllerPos) {
        validateRuntimeBoundary(runtimeLevel, controllerPos);
        if (level == null || level.isClientSide() || isRemoved()) {
            return;
        }
        var timings = FactorySearchTrace.tickerOf(this);
        long from = timings == null ? 0 : System.nanoTime();
        StructureSnapshot tickStructure = runtime.currentStructureSnapshot();
        Machine machine = tickStructure.machine() == null ? tickStructure.configuredMachine() : tickStructure.machine();
        boolean factoryController = machine != null && machine.behavior() instanceof RecipeBehavior
                && machine.hasFactory() && runtime.componentRuntime().hasFactoryScheduler();
        if (timings != null) from = timings.lap(Phase.DISPATCH_STRUCTURE, from);
        boolean structureStateChanged = runtime.structureStateChangedSincePublication();
        boolean tickMachine = hasTickBehavior(tickStructure);
        int initialFactoryActiveLaneCount = factoryController ? runtime.factoryRuntime().activeLaneCount() : 0;
        boolean hadActiveWork = hasActiveRuntimeWork(tickMachine, initialFactoryActiveLaneCount);
        boolean hadActiveOperation = hasActiveOperation(tickMachine);
        boolean wasRedstonePaused = redstonePaused;
        ExecutionStatus previousFailure = lastFailure;
        ExecutionStatus previousCraftingFailure = runtime.craftingRuntime().failure();
        if (timings != null) timings.elapsed(Phase.INITIAL_STATE, from);
        try {
            if (!advanceBuildTask()) {
                // 1.21+ exposes the old strong-power query through SignalGetter's direct signal helper.
                if (timings != null) from = System.nanoTime();
                boolean powered = directSignalPosition.powered(runtimeLevel, timings, tickingLevel == runtimeLevel);
                if (timings != null) {
                    timings.elapsed(Phase.REDSTONE, from);
                    FactorySearchTrace.of(this).recordPower(powered, wasRedstonePaused);
                }
                if (powered) {
                    if (!redstonePaused) invalidateAsyncLifecycle(runtimeLevel);
                    redstonePaused = true;
                    runtime.pauseCrafting();
                    setActiveState(false);
                    setChanged();
                } else {
                    if (timings != null) from = System.nanoTime();
                    redstonePaused = false;
                    runtime.resumeCrafting();
                    if (runtime.craftingRuntime().active()
                            || (!factoryController && initialFactoryActiveLaneCount > 0)) setActiveState(true);
                    if (timings != null) timings.elapsed(Phase.RESUME, from);
                    if (tickStructure.formed() && tickStructure.structureAreaLoaded()) {
                        MachineBehavior behavior = machine == null ? null : machine.behavior();
                        if (behavior instanceof TickBehavior tickBehavior) {
                            setActiveState(true);
                            try {
                                boolean hasCapabilityTick = runtime.componentRuntime().hasTickFacets();
                                TickBehaviorContext context = hasCapabilityTick || tickBehavior.hasServerTick()
                                        ? runtime.tickBehaviorContext() : null;
                                var tickResult = hasCapabilityTick
                                        ? runtime.componentRuntime().executeTickPhase(
                                                context.capabilityTickContext(tickBehavior.capabilityTickPhase()))
                                        : CapabilityTickResult.empty();
                                runtime.craftingRuntime().handleCapabilityTickResult(tickResult);
                                if (tickResult.failure() == null && tickBehavior.hasServerTick()) {
                                    tickBehavior.serverTick().accept(context);
                                } else if (tickResult.failure() != null) {
                                    setActiveState(false);
                                }
                            } catch (RuntimeException exception) {
                                logBehaviorCallbackFailure("serverTick", machine, exception);
                            }
                        } else {
                            RecipeBehavior recipeBehavior = behavior instanceof RecipeBehavior recipe ? recipe : null;
                            if (recipeBehavior != null && recipeBehavior.hasPreServerTick()) {
                                invokeServerTickCallback("preServerTick", recipeBehavior.preServerTick(), machine);
                            }
                            try {
                                if (recipeBehavior != null && recipeBehavior.hasIdleStart() && !hasActiveOperation()) {
                                    invokeIdleCallback("idleStart", recipeBehavior.idleStart(), machine);
                                }
                                long waitStart = timings == null ? 0 : System.nanoTime();
                                boolean waiting = factoryController && canReuseFactoryDeadline()
                                        && activeWorkMode == configuredWorkMode()
                                        && runtime.factoryRuntime().reuseVerifiedBaseWait(runtimeLevel.getGameTime(), selectedRecipePoolId);
                                if (timings != null && factoryController) timings.elapsed(Phase.OUTER_WAIT, waitStart);
                                if (waiting) setActiveState(false);
                                else dispatchRuntimeRecipeWork(runtimeLevel, factoryController);
                                if (recipeBehavior != null && recipeBehavior.hasIdleEnd() && !hasActiveOperation()) {
                                    invokeIdleCallback("idleEnd", recipeBehavior.idleEnd(), machine);
                                }
                            } finally {
                                if (recipeBehavior != null && recipeBehavior.hasPostServerTick()) {
                                    invokeServerTickCallback("postServerTick", recipeBehavior.postServerTick(), machine);
                                }
                            }
                        }
                    }
                }
            }
            if (timings != null) from = System.nanoTime();
            runtime.applyControllerScreenText(timings);
            if (timings != null) timings.elapsed(Phase.SCREEN_TEXT, from);
        } finally {
            if (timings != null) from = System.nanoTime();
            // Dispatch and screen-text handlers may have changed the structure since tickStructure was read.
            boolean finalTickMachine = hasTickBehavior(runtime.currentStructureSnapshot());
            boolean activeOperation = hasActiveOperation(finalTickMachine);
            if (hadActiveOperation && !activeOperation) runtime.clearOperationText();
            boolean mayBeActive = finalTickMachine || activeOperation;
            boolean publish = structureStateChanged || runtime.structureStateChangedSincePublication()
                    || hadActiveWork != (mayBeActive || hasActiveBuildTask())
                    || hadActiveOperation != activeOperation
                    || wasRedstonePaused != redstonePaused
                    || !Objects.equals(previousFailure, lastFailure)
                    || !Objects.equals(previousCraftingFailure, runtime.craftingRuntime().failure())
                    || discreteRuntimeStateChanged(mayBeActive);
            long finishPart = timings == null ? 0 : timings.lap(Phase.FINAL_COMPARE, from);
            if (publish) {
                publishRuntimeState();
                if (factoryController && !runtime.updateBatchActive()) syncOpenFactoryControllerMenus();
            }
            if (timings != null && publish) finishPart = timings.lap(Phase.FINAL_PUBLISH, finishPart);
            syncOpenControllerScreenText();
            runtime.acknowledgeTickStructureState();
            if (timings != null) timings.elapsed(Phase.FINAL_MENU, finishPart);
            if (timings != null) timings.elapsed(Phase.CONTROLLER_FINISH, from);
        }
    }

    public boolean hasActiveBuildTask() {
        return buildTasks != null && buildTasks.hasActiveTask(getBlockPos());
    }

    private boolean hasActiveRuntimeWork(boolean tickMachine, int activeFactoryLaneCount) {
        return tickMachine || activeFactoryLaneCount > 0 || runtime.craftingRuntime().active() || hasActiveBuildTask();
    }

    private void dispatchRuntimeRecipeWork(ServerLevel runtimeLevel, boolean factoryController) {
        var timings = FactorySearchTrace.tickerOf(this);
        long modeFrom = timings == null ? 0 : System.nanoTime();
        MachineWorkMode mode = configuredWorkMode();
        boolean modeChanged = activeWorkMode != null && activeWorkMode != mode;
        if (modeChanged) {
            invalidateAsyncLifecycle(runtimeLevel);
        }
        activeWorkMode = mode;
        // The new mode may consume inside dispatch, before the wrapper's final qualification.
        // Debug/runtime-only ticks must never replace the cancelled permit with synthetic eligibility.
        if (modeChanged && tickingLevel == runtimeLevel && level == runtimeLevel && !isRemoved() && !chunkUnloaded) {
            SharedIoCoordinator.get(runtimeLevel).markControllerEligible(this, runtimeLevel.getGameTime());
        }
        if (timings != null) timings.elapsed(Phase.DISPATCH_MODE, modeFrom);
        if (!factoryController) {
            tickSingleActiveRecipe();
            return;
        }
        if (timings == null) {
            tickFactoryRecipes();
            return;
        }
        long from = System.nanoTime();
        try {
            tickFactoryRecipes();
        } finally {
            timings.elapsed(Phase.FACTORY, from);
        }
    }

    public MachineWorkMode activeWorkMode() {
        return activeWorkMode == null ? configuredWorkMode() : activeWorkMode;
    }

    public long lifecycleEpoch() {
        return lifecycleEpoch;
    }

    private void invalidateAsyncLifecycle(ServerLevel serverLevel) {
        lifecycleEpoch++;
        MachineAsyncCoordinator.get(serverLevel).cancel(getBlockPos(), pendingStructureScanTask);
        SharedIoCoordinator.get(serverLevel).cancel(getBlockPos());
        normalRecipeThread.cancelAsyncState();
        runtime.factoryRuntime().cancelAsyncState();
        clearPendingSharedStart();
        clearSharedTickPending();
    }

    private MachineWorkMode configuredWorkMode() {
        return ServerConfig.machineWorkMode();
    }

    private boolean hasTickBehavior(StructureSnapshot structure) {
        FactorySearchTrace.called(this, Method.hasTickBehavior);
        if (!structure.formed() || !structure.structureAreaLoaded()) return false;
        Machine machine = structure.machine() == null ? structure.configuredMachine() : structure.machine();
        return machine != null && machine.behavior() instanceof TickBehavior;
    }

    private boolean hasActiveOperation() {
        return hasActiveOperation(hasTickBehavior(runtime.currentStructureSnapshot()));
    }

    private boolean hasActiveOperation(boolean tickMachine) {
        FactorySearchTrace.called(this, Method.hasActiveOperation);
        if (tickMachine) return false;
        return runtime.craftingRuntime().active() || runtime.factoryRuntime().activeLaneCount() > 0;
    }

    private void invokeIdleCallback(String phase, MachineBehavior.MachineCallback callback, Machine machine) {
        invokeServerTickCallback(phase, callback, machine);
    }

    private void invokeServerTickCallback(String phase, MachineBehavior.MachineCallback callback, Machine machine) {
        try {
            callback.accept(runtime.behaviorContext());
        } catch (RuntimeException exception) {
            logBehaviorCallbackFailure(phase, machine, exception);
        }
    }

    private void logBehaviorCallbackFailure(String phase, Machine machine, RuntimeException exception) {
        MMCR.LOG.warn("Machine behavior callback failed: phase={} machine={} controller={}", phase,
                machine.registryName(), getBlockPos(), exception);
    }

    public boolean startBuildTask(MultiblockAssemblyService.BuildTask task, ServerPlayer owner) {
        if (!buildTaskRegistry().submit(task)) return false;
        buildTaskOwner = owner;
        buildTaskAge = 0;
        buildTaskPlacementsPerTickForTesting.clear();
        return true;
    }

    public Map<Long, Integer> buildTaskPlacementsPerTickForTesting() {
        return Map.copyOf(buildTaskPlacementsPerTickForTesting);
    }

    public int behaviorContextBuildCountForTesting() {
        return runtime.behaviorContextBuildCountForTesting();
    }

    private boolean advanceBuildTask() {
        if (!hasActiveBuildTask()) return false;
        buildTaskAge++;
        ServerPlayer owner = buildTaskOwner;
        if (owner == null || owner.isRemoved() || owner.level() != level
                || buildTaskAge > ServerConfig.BUILD_TASK_TIMEOUT_TICKS.get()) {
            buildTaskPlacementsPerTickForTesting.merge(level.getGameTime(), 0, Integer::sum);
            cancelBuildTask();
            return true;
        }
        int placedBefore = buildTaskRegistry().placedCount(getBlockPos());
        buildTaskRegistry().advance(getBlockPos(), placement -> MultiblockAssemblyService.canReplace(level.getBlockState(placement.pos()))
                && level.setBlock(placement.pos(), placement.state(), 3));
        int placedThisTick = buildTaskRegistry().placedCount(getBlockPos()) - placedBefore;
        buildTaskPlacementsPerTickForTesting.merge(level.getGameTime(), placedThisTick, Integer::sum);
        var task = buildTaskRegistry().cancel(getBlockPos());
        if (task != null && !task.isComplete()) {
            buildTaskRegistry().submit(task);
        } else if (task != null) {
            task.refundRequirements().forEach(stack -> new PlayerInventoryStructureItemSink(owner).accept(stack));
            if (owner.connection != null) task.takeCompletionReport().ifPresent(owner::sendSystemMessage);
            int builtStage = task.stage();
            buildTaskOwner = null;
            buildTaskAge = 0;
            verifyStage(owner, builtStage);
            requestImmediateStructureCheck(null);
        }
        return true;
    }

    private void cancelBuildTask() {
        var task = buildTaskRegistry().cancel(getBlockPos());
        if (task == null) return;
        ServerPlayer owner = buildTaskOwner;
        if (owner != null && !owner.isRemoved() && owner.level() == level) {
            PlayerInventoryStructureItemSink sink = new PlayerInventoryStructureItemSink(owner);
            task.refundRequirements().forEach(sink::accept);
        } else {
            task.refundRequirements().forEach(stack -> {
                if (!stack.isEmpty()) level.addFreshEntity(new ItemEntity(
                        level, worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5, stack));
            });
        }
        buildTaskOwner = null;
        buildTaskAge = 0;
    }

    private MultiblockAssemblyService.BuildTaskRegistry buildTaskRegistry() {
        if (buildTasks == null) buildTasks = new MultiblockAssemblyService.BuildTaskRegistry();
        return buildTasks;
    }

    private void tickSingleActiveRecipe() {
        if (activeWorkMode() != MachineWorkMode.SYNC) {
            tickSingleAsyncRecipe();
            return;
        }
        boolean startedThisTick = false;
        if (sharedStartPending && !isPendingSharedStart(pendingSharedStartToken,
                pendingSharedStartRecipe, pendingSharedStartDomain)) {
            clearPendingSharedStart();
        }
        if (!runtime.craftingRuntime().active() && !sharedStartPending) {
            startedThisTick = tryStartNewRecipe();
        }
        if (runtime.craftingRuntime().active() && !startedThisTick) tickActiveRecipe();
        if (!runtime.craftingRuntime().active()) runtime.craftingRuntime().tickIdle();
    }

    private void tickSingleAsyncRecipe() {
        boolean startedThisTick = false;
        if (!runtime.craftingRuntime().active() && !hasPendingNormalThreadSearchOrStart()) {
            ControllerRuntimeSnapshot snapshot = currentRuntimeSnapshot();
            StartResult restart = normalRecipeThread.tryRestartLastRecipe(recipesForMachine(), getMaxParallelism(),
                    snapshot.structure().version());
            startedThisTick = restart.ownsStart();
            if (!startedThisTick && restart != StartResult.DEFERRED && restart != StartResult.CANCELLED
                    && (normalRecipeThread.hasFullSearchPending() || shouldSearchRecipe())) {
                recipeSearchAttemptCounter++;
                long epoch = lifecycleEpoch();
                StartResult searched = activeWorkMode() == MachineWorkMode.ASYNC
                        ? normalRecipeThread.searchAndStartAsyncRecipe(recipesForMachine(), getMaxParallelism(),
                        snapshot.structure().version())
                        : normalRecipeThread.searchAndStartRecipe(recipesForMachine(), getMaxParallelism(),
                        snapshot.structure().version());
                if (epoch == lifecycleEpoch()) normalRecipeThread.onFullSearchResult(searched);
                startedThisTick = searched.ownsStart();
            }
        }
        if (runtime.craftingRuntime().active() && !startedThisTick) {
            normalRecipeThread.tick();
        } else if (!normalRecipeThread.isStartPending()) {
            runtime.craftingRuntime().tickIdle();
        }
    }

    private boolean canReuseFactoryDeadline() {
        return getClass() == MachineControllerBlockEntity.class && factoryScheduler != null && pendingFactoryRuntimeInput == null
                && pendingCraftingRuntimeInput == null && pendingNormalPatternMemory == null;
    }

    private void tickFactoryRecipes() {
        FactoryRuntime factory = runtime.factoryRuntime();
        var timings = FactorySearchTrace.tickerOf(this);
        // A subclass can supply a live candidate list independent of the recipe catalog.
        if (canReuseFactoryDeadline()) {
            long from = timings == null ? 0 : System.nanoTime();
            FactoryTickResult waiting = factory.tryWaitForBaseRetry(level.getGameTime());
            if (timings != null) timings.elapsed(Phase.WAIT_CHECK, from);
            if (waiting != null) {
                setActiveState(false);
                return;
            }
        }
        long from = timings == null ? 0 : System.nanoTime();
        ControllerRuntimeSnapshot current = runtime.executionSnapshot();
        StructureSnapshot structure = current.structure();
        long maxParallelism = structure.machine() == null ? 1L : current.maxParallelism();
        List<MachineRecipe> candidates = recipesForMachine();
        FactoryRecipeScheduler scheduler = factorySchedulerBinding();
        boolean baseLaneChanged = factory.ensureBaseLane(this);
        scheduler.setThreadLimit(effectiveFactoryThreadLimit());
        boolean coreLanesChanged = factory.syncCoreLanesIfNeeded(this, structure.machine(), candidates);
        if (timings != null) timings.elapsed(Phase.FACTORY_PREPARE, from);
        FactoryTickResult result = factory.tick(current, candidates, maxParallelism, level.getGameTime(),
                this::playFinishSound);
        if (baseLaneChanged || coreLanesChanged || result.snapshotChanged() || result.laneStateChanged()) {
            markRuntimePersistenceChanged();
        }
        boolean active = result.activeLaneCount() > 0;
        setActiveState(active);
        if (active) {
            lastFailure = null;
        }
    }

    private void runStructureCheckPass(@Nullable SafetyCheck safety) {
        runtime.setStructureCheckActive(true);
        try {
            checkStructurePass(safety);
        } finally {
            if (safety != null) safety.lap(Phase.SAFETY_REMAINDER);
            runtime.setStructureCheckActive(false);
            publishRuntimeState();
            if (safety != null) safety.lap(Phase.SAFETY_PUBLISH);
        }
    }

    private StructureSnapshot structureForCheck() {
        // Preserve deferred restoration and subclass-provided snapshots without projecting factory state for a structure read.
        if (getClass() != MachineControllerBlockEntity.class) return currentRuntimeSnapshot().structure();
        ensureFactoryRuntimeLoaded();
        return runtime.currentStructureSnapshot();
    }

    private void checkStructurePass(@Nullable SafetyCheck safety) {
        StructureSnapshot structure = structureForCheck();
        if (structureCheckCallbackForTesting != null) structureCheckCallbackForTesting.run();
        StructureWorkSnapshot work = structureWorkSnapshot();
        if (work.scan() != null) {
            advanceStructureScan(work, safety);
            return;
        }
        if (work.checkReason() == StructureRuntime.CheckReason.SAFETY_CHECK && structure.formed()) {
            runtime.scheduleNextStructureCheck(nextStructureSafetyCheckTick(level.getGameTime()), false);
            if (safety != null) safety.lap(Phase.SAFETY_SETUP);
            runStructureSafetyCheck(structure, safety);
            return;
        }
        runtime.scheduleNextStructureCheck(level.getGameTime() + (structure.formed()
                ? ServerConfig.structureSafetyCheckIntervalTicks() : structureCheckIntervalTicks()), true);
        Direction facing = getBlockState().getValue(MachineControllerBlock.FACING);
        Machine configuredMachine = structure.configuredMachine();
        if (facing.getAxis().isVertical() && configuredMachine != null && !configuredMachine.controller().allowVerticalFacing()) {
            resetMachine();
            return;
        }
        Machine matchedMachine = structure.machine();
        if (matchedMachine != null && structure.pattern() != null && structure.facing() == facing) {
            boolean compiledAreaLoaded = !hasCompiledFacing(structure.compiledPattern(), facing)
                    || StructureMatcher.isAreaLoaded(structure.compiledPattern(), facing, level, getBlockPos());
            if (!compiledAreaLoaded) {
                pauseActiveForUnloadedStructure();
                return;
            }
            for (CandidatePattern candidatePattern : candidatePatterns(matchedMachine, facing)) {
                if (tryFormMachine(matchedMachine, facing, candidatePattern)) return;
                if (structureWorkSnapshot().scan() != null) return;
            }
            if (structure.formed()) {
                Machine retryMachine = matchedMachine != null ? matchedMachine : configuredMachine;
                resetMachine(true, true, false);
                if (retryMachine != null) tryFormMachine(retryMachine, facing);
            }
            return;
        }

        if (configuredMachine != null) {
            if (tryFormMachine(configuredMachine, facing)) {
                return;
            }
            if (structureWorkSnapshot().scan() != null) return;
            ResourceLocation stateMachineId = machineIdFromState(getBlockState());
            if (configuredMachine.registryName().equals(stateMachineId) || configuredMachine.controller().id().equals(stateMachineId)) {
                resetMachine(structureForCheck().lastFormationFailure() == null);
                return;
            }
        }
        checkAllPatterns(facing);
        if (structureWorkSnapshot().scan() != null) return;
        StructureSnapshot finalStructure = structureForCheck();
        if (!finalStructure.formed()) resetMachine(finalStructure.lastFormationFailure() == null);
    }

    private boolean shouldCheckStructure() {
        return runtime.shouldCheckStructure(level.getGameTime());
    }

    private long nextStructureSafetyCheckTick(long gameTime) {
        int interval = ServerConfig.structureSafetyCheckIntervalTicks();
        long dimensionHash = level == null || level.dimension() == null
                ? 0L : level.dimension().location().hashCode();
        long phase = Math.floorMod(getBlockPos().asLong() ^ dimensionHash, interval);
        long delay = Math.floorMod(phase - Math.floorMod(gameTime, interval), interval);
        return gameTime + (delay == 0L ? interval : delay);
    }

    private void runStructureSafetyCheck(StructureSnapshot structure) {
        runStructureSafetyCheck(structure, null);
    }

    private void runStructureSafetyCheck(StructureSnapshot structure, @Nullable SafetyCheck safety) {
        structureSafetyCheckCountForTesting++;
        if (!structureSentinelEnabled() || structureSentinelCount() <= 0) {
            runtime.requestStructureCheck(StructureRuntime.CheckReason.DIRTY_EVENT);
            return;
        }
        if (structure.pattern() == null || structure.facing() == null) return;
        Machine machine = structure.machine() == null ? structure.configuredMachine() : structure.machine();
        if (machine == null) return;
        CompiledMachinePattern compiled = structure.compiledPattern();
        CompiledMachinePattern.ScanPlan plan = hasCompiledFacing(compiled, structure.facing())
                ? compiled.scanPlan(structure.facing(), structureSentinelCount())
                : CompiledMachinePattern.ScanPlan.forPattern(structure.pattern(), structureSentinelCount());
        if (safety != null) safety.lap(Phase.SENTINEL_PLAN);
        Map<BlockPos, List<SingleBlockModifierReplacement>> replacements = replacementsFor(
                machine, compiled, structure.facing(), structure.pattern(), structure.rollFacing());
        if (safety != null) safety.lap(Phase.SENTINEL_REPLACEMENTS);
        Optional<StructureMatcher.Mismatch> mismatch = StructureMatcher.firstSentinelMismatch(
                structure.version(), structure.facing(), structure.rollFacing(), structure.matchedStage(),
                structure.pattern(), plan, replacements, compiled != null && compiled.stateSensitive(), level, getBlockPos());
        if (safety != null) safety.lap(Phase.SENTINEL_MATCH);
        if (mismatch.isPresent()) {
            if (safety != null) safety.outcome("sentinel_mismatch");
            publishStructureWork(state -> state.withPreviousMismatch(mismatch.get(), structure.pattern()));
            runtime.requestStructureCheck(StructureRuntime.CheckReason.DIRTY_EVENT);
            return;
        }
        boolean loaded = isPatternAreaLoaded(structure.pattern());
        if (safety != null) safety.lap(Phase.SAFETY_AREA);
        if (!loaded) {
            if (safety != null) safety.outcome("area_unloaded");
            return;
        }
        CandidatePattern candidatePattern = new CandidatePattern(compiled, structure.pattern(), structure.rollFacing());
        int batches = structure.pattern().pattern().size() < 80 ? 1 : structureSafetyScanBatches();
        StructureMatcher.ScanOptions options = StructureMatcher.ScanOptions.of(batches, false, 0);
        CompiledMachinePattern.ScanPlan scanPlan = hasCompiledFacing(compiled, structure.facing())
                ? compiled.scanPlan(structure.facing(), 0) : null;
        StructureMatcher.ScanState scan = StructureMatcher.beginScan(structure.version(), structure.facing(), structure.rollFacing(),
                structure.matchedStage(), structure.pattern(), structure.pattern(), replacements,
                compiled != null && compiled.stateSensitive(), options, null, scanPlan, runtime.structureChunkStateEpoch());
        runtime.startStructureScan(scan, machine, candidatePattern, level.getGameTime(), level.getGameTime());
        ACTIVE_STRUCTURE_SCANS.add(this);
        if (safety != null) safety.lap(Phase.SCAN_BEGIN);
        advanceStructureScan(structureWorkSnapshot(), safety);
    }

    private boolean invalidateForControllerRotation(StructureSnapshot structure, BlockState state) {
        FactorySearchTrace.called(this, Method.checkControllerOrientation);
        if (structure.facing() == null || level == null) return false;
        Direction facing = state.getValue(MachineControllerBlock.FACING);
        if (structure.facing() != facing || facing.getAxis().isVertical() && structure.rollFacing()
                != BlockRotator.normalizedRoll(facing, state.getValue(MachineControllerBlock.ROLL_FACING))) {
            invalidateStructureScan(StructureMatcher.InvalidationReason.ORIENTATION);
            runtime.requestStructureCheck();
            return true;
        }
        return false;
    }

    private int structureCheckIntervalTicks() {
        if (structureCheckIntervalOverrideForTesting != null) return structureCheckIntervalOverrideForTesting;
        try {
            return ServerConfig.MACHINE_CHECK_INTERVAL_TICKS.get();
        } catch (IllegalStateException ignored) {
            return ServerConfig.DEFAULT_MACHINE_CHECK_INTERVAL_TICKS;
        }
    }

    private void checkAllPatterns(Direction facing) {
        Machine configuredMachine = currentRuntimeSnapshot().structure().configuredMachine();
        for (Machine candidate : MachineRegistry.effectiveSnapshot().values()) {
            if (candidate == configuredMachine) continue;
            if (tryFormMachine(candidate, facing)) {
                return;
            }
        }
    }

    private boolean tryFormMachine(Machine candidate, Direction facing) {
        if (!facing.getAxis().isVertical() && candidate.controller().requireVerticalFacing()) return false;
        if (facing.getAxis().isVertical() && !candidate.controller().allowVerticalFacing()) return false;

        for (CandidatePattern candidatePattern : candidatePatterns(candidate, facing)) {
            if (tryFormMachine(candidate, facing, candidatePattern)) return true;
        }
        return false;
    }

    public boolean diagnoseFirstStructureMismatch(ServerPlayer player) {
        Machine configuredMachine = runtimeSnapshot().structure().configuredMachine();
        if (level == null || level.isClientSide() || runtimeSnapshot().structure().formed()) return false;
        if (configuredMachine == null) bindDefaultMachine();
        configuredMachine = runtimeSnapshot().structure().configuredMachine();
        if (configuredMachine == null) return false;

        Direction facing = getBlockState().getValue(MachineControllerBlock.FACING);
        for (CandidatePattern candidatePattern : candidatePatterns(configuredMachine, facing)) {
            BlockArray rotatedPattern = candidatePattern.pattern();
            CompiledMachinePattern compiled = compiledFor(configuredMachine, rotatedPattern, facing);
            Machine validationMachine = compiled == null ? configuredMachine : compiled.machine();
            Map<BlockPos, List<SingleBlockModifierReplacement>> replacements = replacementsFor(validationMachine, compiled, facing, rotatedPattern, candidatePattern.rollFacing());
            boolean stateSensitive = compiled != null && compiled.stateSensitive();
            matcherInvocationCountForTesting++;
            var mismatch = StructureMatcher.firstMismatch(rotatedPattern, level, getBlockPos(), replacements, stateSensitive);
            if (mismatch.isPresent()) {
                sendStructureMismatchDiagnostic(player, mismatch.get());
                return true;
            }
        }
        PortRequirementSpec.Failure formationFailure = runtimeSnapshot().structure().lastFormationFailure();
        if (formationFailure != null) {
            sendFormationFailureDiagnostic(player, formationFailure);
            return true;
        }
        return false;
    }

    public Optional<MultiblockPreviewSnapshot> createStructurePreviewSnapshot(int maxEntries) {
        Machine configuredMachine = runtimeSnapshot().structure().configuredMachine();
        if (level == null || level.isClientSide() || runtimeSnapshot().structure().formed()) return Optional.empty();
        if (configuredMachine == null) bindDefaultMachine();
        configuredMachine = runtimeSnapshot().structure().configuredMachine();
        if (configuredMachine == null) return Optional.empty();

        Direction facing = getBlockState().getValue(MachineControllerBlock.FACING);
        for (CandidatePattern candidatePattern : candidatePatterns(configuredMachine, facing).stream()
                .sorted(Comparator.comparingInt(CandidatePattern::stageNumber)).toList()) {
            MultiblockPreviewSnapshot snapshot = MultiblockPreviewBuilder.build(level, getBlockPos(), candidatePattern.pattern(), maxEntries);
            if (!snapshot.isEmpty()) return Optional.of(snapshot);
        }
        return Optional.empty();
    }

    public Optional<Machine> boundMachine() {
        if (runtime.currentStructureSnapshot().configuredMachine() == null) bindDefaultMachine();
        return Optional.ofNullable(runtime.currentStructureSnapshot().configuredMachine());
    }

    public BlockArray assemblyPattern(Machine candidate) {
        StructureSnapshot structure = currentRuntimeSnapshot().structure();
        if (structure.pattern() != null) return structure.pattern();
        return assemblyPattern(candidate, structure.formed() && structure.matchedStage() > 0
                ? structure.matchedStage() : 1);
    }

    public BlockArray assemblyPattern(Machine candidate, int stageNumber) {
        if (stageNumber < 1) throw new IllegalArgumentException("stageNumber must be >= 1");
        return assemblyCandidate(candidate, stageNumber).pattern();
    }

    private CandidatePattern assemblyCandidate(Machine candidate, int stageNumber) {
        Direction facing = getBlockState().getValue(MachineControllerBlock.FACING);
        return candidatePatterns(candidate, facing).stream()
                .filter(pattern -> pattern.stageNumber() == stageNumber)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown structure stage " + stageNumber
                        + " for machine " + candidate.registryName()));
    }

    public List<BlockPos> assemblyLevelSlots(Machine machine, MachineStructureStage stage, ResourceLocation type) {
        Direction facing = getBlockState().getValue(MachineControllerBlock.FACING);
        Direction roll = assemblyCandidate(machine, stage.number()).rollFacing();
        return stage.levelSlots().entrySet().stream()
                .filter(entry -> type.equals(entry.getValue()) && !entry.getKey().equals(BlockPos.ZERO))
                .map(entry -> getBlockPos().offset(BlockRotator.rotateSouthTo(entry.getKey(), facing, roll)))
                .toList();
    }

    public boolean assemblyStateSensitive(Machine candidate) {
        StructureSnapshot structure = runtimeSnapshot().structure();
        int stageNumber = structure.formed() && structure.matchedStage() > 0
                ? structure.matchedStage() : 1;
        return candidate.structureStages().stream()
                .filter(stage -> stage.number() == stageNumber)
                .findFirst()
                .map(MachineStructureStage::stateSensitive)
                .orElse(false);
    }

    public boolean sendStructurePreview(ServerPlayer player) {
        Optional<MultiblockPreviewSnapshot> snapshot = createStructurePreviewSnapshot(PktMultiblockPreviewPayload.maxEntries());
        if (snapshot.isEmpty()) return false;
        PacketDistributor.sendToPlayer(player, new PktMultiblockPreviewPayload(snapshot.get()));
        rememberPreviewReceiver(player.getUUID(), level.getGameTime(), PREVIEW_RECEIVER_WINDOW_TICKS);
        return true;
    }

    public boolean sendTerminalStructurePreview(ServerPlayer player, int stage,
            Map<ResourceLocation, ResourceLocation> selectedLevels) {
        if (level == null || level.isClientSide() || currentRuntimeSnapshot().structure().formed()) return false;
        Machine machine = boundMachine().orElse(null);
        if (machine == null) return false;
        BlockArray pattern;
        try {
            pattern = assemblyPattern(machine, stage);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
        MultiblockPreviewSnapshot snapshot = MultiblockPreviewBuilder.build(level, getBlockPos(), pattern,
                selectedLevelOverrides(machine, stage, pattern, selectedLevels), PktMultiblockPreviewPayload.maxEntries());
        if (snapshot.isEmpty()) return false;
        PacketDistributor.sendToPlayer(player, new PktMultiblockPreviewPayload(snapshot.dimension(), snapshot.controllerPos(),
                snapshot.entries(), PktMultiblockPreviewPayload.PERSISTENT_DURATION_TICKS));
        previewReceivers().put(player.getUUID(), Long.MAX_VALUE);
        return true;
    }

    private static Map<BlockPos, BlockPredicate> selectedLevelOverrides(Machine machine, int stage, BlockArray pattern,
            Map<ResourceLocation, ResourceLocation> selectedLevels) {
        Map<Character, ResourceLocation> levelTypes = machine.structureStages().stream()
                .filter(structureStage -> structureStage.number() == stage)
                .findFirst().map(structureStage -> structureStage.requirements().levelSlots()).orElse(Map.of());
        if (levelTypes.isEmpty() || selectedLevels.isEmpty()) return Map.of();
        Map<BlockPos, BlockPredicate> overrides = new LinkedHashMap<>();
        pattern.forSymbols(levelTypes::containsKey, (position, symbol) -> {
            ResourceLocation levelId = selectedLevels.get(levelTypes.get(symbol));
            MachineLevel selectedLevel = levelId == null ? null : MachineLevelRegistry.getLevel(levelId);
            if (selectedLevel == null) return;
            selectedLevel.statePredicate().preferredState()
                    .ifPresent(state -> overrides.put(position, new BlockPredicate.OfBlockState(state)));
        });
        return overrides;
    }

    public void clearStructurePreview(ServerPlayer player) {
        previewReceivers().remove(player.getUUID());
        if (level instanceof ServerLevel serverLevel) {
            PacketDistributor.sendToPlayer(player, PktMultiblockPreviewPayload.clear(serverLevel.dimension(), getBlockPos()));
        }
    }

    void rememberPreviewReceiverForTesting(UUID playerId, long now, int durationTicks) {
        rememberPreviewReceiver(playerId, now, durationTicks);
    }

    Set<UUID> consumeActivePreviewReceiverIdsForTesting(long now) {
        return consumeActivePreviewReceiverIds(now);
    }

    private void rememberPreviewReceiver(UUID playerId, long now, int durationTicks) {
        previewReceivers().put(playerId, now + Math.max(1, durationTicks));
    }

    private Set<UUID> consumeActivePreviewReceiverIds(long now) {
        Set<UUID> activeReceivers = new HashSet<>();
        Iterator<Map.Entry<UUID, Long>> iterator = previewReceivers().entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Long> entry = iterator.next();
            if (entry.getValue() > now) activeReceivers.add(entry.getKey());
            iterator.remove();
        }
        return activeReceivers;
    }

    private Map<UUID, Long> previewReceivers() {
        if (previewReceivers == null) previewReceivers = new LinkedHashMap<>();
        return previewReceivers;
    }

    private void notifyPreviewReceiversStructureFormed() {
        notifyPreviewReceiversCleared();
    }

    private void notifyPreviewReceiversCleared() {
        if (!(level instanceof ServerLevel serverLevel)) {
            previewReceivers().clear();
            return;
        }
        if (previewReceivers().isEmpty()) return;
        Set<UUID> receiverIds = consumeActivePreviewReceiverIds(serverLevel.getGameTime());
        if (receiverIds.isEmpty()) return;
        PktMultiblockPreviewPayload clearPayload = PktMultiblockPreviewPayload.clear(serverLevel.dimension(), getBlockPos());
        for (UUID receiverId : receiverIds) {
            ServerPlayer player = serverLevel.getServer().getPlayerList().getPlayer(receiverId);
            if (player != null) PacketDistributor.sendToPlayer(player, clearPayload);
        }
    }

    public void onBlockRemoved() {
        if (level instanceof ServerLevel serverLevel) invalidateAsyncLifecycle(serverLevel);
        invalidateStructureScan(StructureMatcher.InvalidationReason.REMOVED);
        if (level != null && !level.isClientSide()) notifyPreviewReceiversCleared();
    }

    private void sendStructureMismatchDiagnostic(ServerPlayer player, StructureMatcher.Mismatch mismatch) {
        BlockPos pos = mismatch.worldPos();
        player.sendSystemMessage(Component.translatable(
                "message.mmcr.multiblock_mismatch",
                styledPosition(pos),
                describeExpected(mismatch.expected()),
                mismatch.actualState().getBlock().getName().copy().withStyle(ChatFormatting.RED)));
        PacketDistributor.sendToPlayer(player, new PktMultiblockMismatchHighlightPayload(level.dimension(), pos));
    }

    private void sendFormationFailureDiagnostic(ServerPlayer player, PortRequirementSpec.Failure failure) {
        if (failure.portId().startsWith(SHARED_COMPONENT_CONFLICT)) {
            BlockPos componentPos = sharedConflictComponentPosition(failure.portId());
            Component componentName = componentPos == null || level == null
                    ? Component.literal("?").withStyle(ChatFormatting.RED)
                    : level.getBlockState(componentPos).getBlock().getName().copy().withStyle(ChatFormatting.RED);
            MutableComponent message = Component.empty();
            if (componentPos != null) message.append(styledPosition(componentPos)).append(" ");
            message.append(Component.translatable("message.mmcr.multiblock_shared_component_conflict", componentName));
            player.sendSystemMessage(message);
            return;
        }
        player.sendSystemMessage(describeFormationFailure(failure));
    }

    private static @Nullable BlockPos sharedConflictComponentPosition(String failureId) {
        String prefix = SHARED_COMPONENT_CONFLICT + " component=BlockPos{x=";
        if (!failureId.startsWith(prefix)) return null;
        int xEnd = failureId.indexOf(", y=", prefix.length());
        int yEnd = failureId.indexOf(", z=", xEnd + 4);
        int zEnd = failureId.indexOf('}', yEnd + 4);
        if (xEnd < 0 || yEnd < 0 || zEnd < 0) return null;
        try {
            return new BlockPos(Integer.parseInt(failureId.substring(prefix.length(), xEnd)),
                    Integer.parseInt(failureId.substring(xEnd + 4, yEnd)),
                    Integer.parseInt(failureId.substring(yEnd + 4, zEnd)));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Component describeFormationFailure(PortRequirementSpec.Failure failure) {
        Component port = describeRequiredPort(failure.portId());
        if (failure.reason() == PortRequirementSpec.FailureReason.TOO_MANY && failure.requiredMax().isPresent()) {
            return Component.translatable("message.mmcr.multiblock_requirement.maximum", failure.requiredMax().getAsInt(), port);
        }
        if (failure.requiredMax().isPresent() && failure.requiredMin() == failure.requiredMax().getAsInt()) {
            return Component.translatable("message.mmcr.multiblock_requirement.exact", failure.requiredMin(), port);
        }
        return Component.translatable("message.mmcr.multiblock_requirement.minimum", failure.requiredMin(), port);
    }

    private static Component describeRequiredPort(String portId) {
        String[] tierRequirement = portId.split(">=", 2);
        String baseId = tierRequirement[0];
        Component base = describePortBase(baseId);
        if (tierRequirement.length == 2) {
            return Component.translatable("message.mmcr.port_requirement.minimum_tier", describePortTier(tierRequirement[1]), base);
        }
        return base;
    }

    private static Component describePortBase(String portId) {
        if (portId.startsWith("item_input_bus")) return Component.translatable("message.mmcr.port_requirement.item_input");
        if (portId.startsWith("item_output_bus")) return Component.translatable("message.mmcr.port_requirement.item_output");
        if (portId.startsWith("fluid_input_hatch")) return Component.translatable("message.mmcr.port_requirement.fluid_input");
        if (portId.startsWith("fluid_output_hatch")) return Component.translatable("message.mmcr.port_requirement.fluid_output");
        if (portId.startsWith("energy_input_hatch")) return Component.translatable("message.mmcr.port_requirement.energy_input");
        if (portId.startsWith("energy_output_hatch")) return Component.translatable("message.mmcr.port_requirement.energy_output");
        if (portId.startsWith("chemical_input_hatch")) return Component.translatable("message.mmcr.port_requirement.chemical_input");
        if (portId.startsWith("chemical_output_hatch")) return Component.translatable("message.mmcr.port_requirement.chemical_output");
        if (portId.equals("radioactive_chemical_input_hatch")) return Component.translatable("block.mmcr.radioactive_chemical_input_hatch");
        if (portId.equals("radioactive_chemical_output_hatch")) return Component.translatable("block.mmcr.radioactive_chemical_output_hatch");
        if (portId.equals("heat_input_hatch")) return Component.translatable("block.mmcr.heat_input_hatch");
        if (portId.equals("heat_output_hatch")) return Component.translatable("block.mmcr.heat_output_hatch");
        if (portId.equals("create_stress_input_interface")) return Component.translatable("block.mmcr.create_stress_input_interface");
        if (portId.equals("create_stress_output_interface")) return Component.translatable("block.mmcr.create_stress_output_interface");
        if (portId.equals("pneumaticcraft_air_input_interface")) return Component.translatable("block.mmcr.pneumaticcraft_air_input_interface");
        if (portId.equals("pneumaticcraft_air_output_interface")) return Component.translatable("block.mmcr.pneumaticcraft_air_output_interface");
        if (portId.equals("source_input_interface") || portId.equals("ars_source_input_interface")) return Component.translatable("block.mmcr.ars_source_input_interface");
        if (portId.equals("source_output_interface") || portId.equals("ars_source_output_interface")) return Component.translatable("block.mmcr.ars_source_output_interface");
        if (portId.equals("mana_input_pool")) return Component.translatable("message.mmcr.port_requirement.mana_input");
        if (portId.equals("mana_output_pool")) return Component.translatable("message.mmcr.port_requirement.mana_output");
        if (portId.equals("factory_controller")) return Component.translatable("message.mmcr.port_requirement.factory_controller");
        return Component.literal(portId);
    }

    private static Component describePortTier(String tierId) {
        return switch (tierId) {
            case "tiny" -> Component.translatable("message.mmcr.port_tier.tiny");
            case "small" -> Component.translatable("message.mmcr.port_tier.small");
            case "normal" -> Component.translatable("message.mmcr.port_tier.normal");
            case "reinforced" -> Component.translatable("message.mmcr.port_tier.reinforced");
            case "big" -> Component.translatable("message.mmcr.port_tier.big");
            case "huge" -> Component.translatable("message.mmcr.port_tier.huge");
            case "ludicrous" -> Component.translatable("message.mmcr.port_tier.ludicrous");
            case "vacuum" -> Component.translatable("message.mmcr.port_tier.vacuum");
            case "ultimate" -> Component.translatable("message.mmcr.port_tier.ultimate");
            case "basic" -> Component.translatable("message.mmcr.port_tier.basic");
            case "advanced" -> Component.translatable("message.mmcr.port_tier.advanced");
            case "elite" -> Component.translatable("message.mmcr.port_tier.elite");
            default -> Component.literal(tierId);
        };
    }

    private static Component describeExpected(BlockPredicate expected) {
        return rawExpectedDescription(expected).copy().withStyle(ChatFormatting.GREEN);
    }

    private static Component rawExpectedDescription(BlockPredicate expected) {
        return switch (expected) {
            case BlockPredicate.OfBlock ofBlock -> ofBlock.block().getName();
            case BlockPredicate.DeferredBlock deferredBlock -> deferredBlock.supplier().get().getName();
            case BlockPredicate.OfBlockState ofState -> ofState.state().getBlock().getName();
            case BlockPredicate.OfTag ofTag -> Component.literal("#" + ofTag.tag().location());
            case BlockPredicate.AnyOf anyOf -> anyOf.children().isEmpty()
                    ? Component.literal("<empty>")
                    : MultiblockPreviewPredicates.representativeValue(expected,
                            predicate -> Optional.of(rawExpectedDescription(predicate)))
                    .orElseGet(() -> rawExpectedDescription(anyOf.children().getFirst()));
            case BlockPredicate.Air ignored -> Component.translatable("block.minecraft.air");
            case BlockPredicate.Any ignored -> Component.literal("any block");
            case BlockPredicate.MachineCoupler ignored -> Component.literal("machine coupler");
        };
    }

    private static Component styledPosition(BlockPos pos) {
        return Component.literal(pos.getX() + ", " + pos.getY() + ", " + pos.getZ()).withStyle(ChatFormatting.GREEN);
    }

    List<Integer> candidateStageNumbers(Machine candidate, Direction facing) {
        return candidatePatterns(candidate, facing).stream().map(CandidatePattern::stageNumber).toList();
    }

    public List<Integer> availableStructureStages() {
        return boundMachine().map(machine -> candidateStageNumbers(machine, getBlockState().getValue(MachineControllerBlock.FACING)).stream()
                .sorted().toList()).orElse(List.of(1));
    }

    private List<CandidatePattern> candidatePatterns(Machine candidate, Direction facing) {
        List<CompiledMachinePattern> stages = MachineRegistry.getCompiledStages(candidate.registryName());
        BlockArray source = candidate.pattern();
        Direction roll = BlockRotator.normalizedRoll(facing, getBlockState().getValue(MachineControllerBlock.ROLL_FACING));
        boolean symmetric = candidate.controller().fullyRotationallySymmetric();
        CandidatePatternCache cached = cachedStructureCandidates;
        if (cached != null && cached.machine() == candidate && cached.source() == source
                && cached.stages() == stages && cached.facing() == facing && cached.roll() == roll
                && cached.symmetric() == symmetric) return cached.patterns();
        List<CandidatePattern> patterns = List.copyOf(buildCandidatePatterns(candidate, facing, stages));
        cachedStructureCandidates = new CandidatePatternCache(candidate, source, stages, facing, roll, symmetric, patterns);
        return patterns;
    }

    private List<CandidatePattern> buildCandidatePatterns(Machine candidate, Direction facing,
                                                         List<CompiledMachinePattern> stages) {
        if (stages.isEmpty()) {
            if (!facing.getAxis().isVertical()) {
                return List.of(new CandidatePattern(null, BlockArrayCache.get(candidate.pattern(), facing), Direction.SOUTH));
            }
            Direction rollFacing = BlockRotator.normalizedRoll(facing, getBlockState().getValue(MachineControllerBlock.ROLL_FACING));
            if (!candidate.controller().fullyRotationallySymmetric()) {
                return List.of(new CandidatePattern(null, BlockArrayCache.get(candidate.pattern(), facing, rollFacing), rollFacing));
            }
            List<CandidatePattern> fallback = new ArrayList<>(4);
            for (Direction candidateRoll : Direction.Plane.HORIZONTAL) {
                fallback.add(new CandidatePattern(null,
                        BlockArrayCache.get(candidate.pattern(), facing, candidateRoll), candidateRoll));
            }
            return fallback;
        }
        List<CandidatePattern> patterns = new ArrayList<>();
        for (int index = stages.size() - 1; index >= 0; index--) {
            CompiledMachinePattern compiled = stages.get(index);
            if (compiled == null) continue;
            if (!facing.getAxis().isVertical()) {
                patterns.add(new CandidatePattern(compiled, compiled.rotatedPattern(facing), Direction.SOUTH));
                continue;
            }
            Direction rollFacing = BlockRotator.normalizedRoll(facing, getBlockState().getValue(MachineControllerBlock.ROLL_FACING));
            if (!candidate.controller().fullyRotationallySymmetric()) {
                patterns.add(new CandidatePattern(compiled, BlockArrayCache.get(compiled.machine().pattern(), facing, rollFacing), rollFacing));
            } else {
                for (Direction candidateRoll : Direction.Plane.HORIZONTAL) {
                    patterns.add(new CandidatePattern(compiled,
                            BlockArrayCache.get(compiled.machine().pattern(), facing, candidateRoll), candidateRoll));
                }
            }
        }
        return patterns;
    }

    private boolean tryFormMachine(Machine candidate, Direction facing, CandidatePattern candidatePattern) {
        BlockArray rotatedPattern = candidatePattern.pattern();
        // Initial direct matching otherwise reads blocks/BEs even before the entire saved topology is loaded.
        if (pendingRuntimeRequiresTopology && !isPatternAreaLoaded(rotatedPattern)) return false;
        CompiledMachinePattern stageCompiled = candidatePattern.compiled();
        Machine validationMachine = stageCompiled == null ? candidate : stageCompiled.machine();
        var replacements = replacementsFor(validationMachine, stageCompiled, facing, rotatedPattern, candidatePattern.rollFacing());
        boolean stateSensitive = stageCompiled != null && stageCompiled.stateSensitive();
        matcherInvocationCountForTesting++;
        boolean compiledFacing = hasCompiledFacing(stageCompiled, facing);
        BlockArray matchPattern = compiledFacing ? stageCompiled.rotatedPattern(facing) : rotatedPattern;
        var matchReplacements = compiledFacing && replacements.isEmpty()
                ? stageCompiled.modifierReplacements(facing, candidatePattern.rollFacing()) : replacements;
        StructureMatcher.Mismatch firstMismatch = StructureMatcher.firstMismatch(matchPattern, level, getBlockPos(),
                matchReplacements, stateSensitive).orElse(null);
        if (matchPattern.isEmpty() || firstMismatch != null) {
            // A rolled candidate may use a different diagnostic pattern than the compiled matcher.
            if (matchPattern != rotatedPattern) {
                firstMismatch = StructureMatcher.firstMismatch(rotatedPattern, level, getBlockPos(),
                        replacements, stateSensitive).orElse(null);
            }
            recordStructureMismatch(candidate, facing, rotatedPattern, replacements, stateSensitive, firstMismatch);
            sendRequestedStructureDiagnostic(firstMismatch);
            return false;
        }
        return validateAndFormMachine(candidate, facing, candidatePattern, validationMachine, rotatedPattern,
                stageCompiled, replacements);
    }

    private void advanceStructureScan(StructureWorkSnapshot work, @Nullable SafetyCheck safety) {
        if (pendingStructureScanTask != null) {
            if (level.getGameTime() - work.scanStartedTick() > structureScanTimeoutTicks(work)) {
                invalidateStructureScan(StructureMatcher.InvalidationReason.TIMEOUT);
            }
            return;
        }
        boolean identityChanged = invalidateActiveStructureScanIfIdentityChanged(work);
        if (!identityChanged && level.getGameTime() - work.scanStartedTick() > structureScanTimeoutTicks(work)) {
            invalidateStructureScan(StructureMatcher.InvalidationReason.TIMEOUT);
            work = structureWorkSnapshot();
        }
        if (identityChanged) work = structureWorkSnapshot();
        if (work.scan() == null) return;
        if (safety != null) safety.lap(Phase.SCAN_GUARDS);
        StructureMatcher.ScanBatch batch = runtime.captureStructureScan(serverLevel(), getBlockPos());
        if (safety != null) {
            safety.lap(Phase.SCAN_CAPTURE);
            safety.captured(batch.entries().size());
        }
        if (batch.invalidation() != null) {
            StructureMatcher.ScanResult scanResult = batch.match();
            runtime.applyStructureScanResult(batch.identity(), scanResult);
            applyStructureScanResult(scanResult, work);
            if (safety != null) {
                safety.lap(Phase.SCAN_LOCAL_RESULT);
                safety.outcome("local_invalidation");
            }
            return;
        }
        runtime.markStructureScanStepped(level.getGameTime());
        scanBatchCountForTesting++;
        if (scanBatchesPerTickForTesting != null) {
            scanBatchesPerTickForTesting.merge(level.getGameTime(), 1, Integer::sum);
        }
        MachineAsyncCoordinator.TaskKey taskKey = new MachineAsyncCoordinator.TaskKey(getBlockPos(), level.getGameTime(),
                MachineWorkMode.ASYNC, STRUCTURE_SCAN_LANE, lifecycleEpoch);
        Object candidateIdentity = work.scanCandidate();
        StructureRuntime.CheckReason checkReason = work.checkReason();
        pendingStructureScanTask = taskKey;
        if (safety != null) safety.lap(Phase.SCAN_TASK_BUILD);
        MachineAsyncCoordinator.SubmissionResult submission = MachineAsyncCoordinator.get(serverLevel()).submitDetailed(taskKey,
                ignored -> AsyncContinuation.Yield.mainThread(new MainThreadStep.StructureScan(
                        batch.identity(), candidateIdentity, batch.match()), result -> context -> AsyncContinuation.Yield.complete()),
                this::executeStructureScanStep,
                new MachineAsyncCoordinator.TaskHooks(
                        () -> Objects.equals(pendingStructureScanTask, taskKey),
                        (ignored, outcome) -> {
                            if (outcome instanceof MachineAsyncCoordinator.TaskOutcome.Succeeded
                                    || !Objects.equals(pendingStructureScanTask, taskKey)) return;
                            pendingStructureScanTask = null;
                            runtime.requestStructureCheck();
                        }));
        if (safety != null) {
            safety.lap(Phase.SCAN_SUBMIT);
            safety.outcome(submission.name());
        }
        if (submission != MachineAsyncCoordinator.SubmissionResult.ACCEPTED) {
            pendingStructureScanTask = null;
            runtime.invalidateStructureScan(StructureMatcher.InvalidationReason.TIMEOUT);
            clearStructureScan();
            publishStructureWork(state -> state.withPendingInvalidation(false));
            runtime.requestStructureCheck();
            return;
        }
        runtime.scheduleStructureScanContinuation(level.getGameTime() + 1L, checkReason);
    }

    private MainThreadStep.Result executeStructureScanStep(MachineAsyncCoordinator.TaskKey taskKey, MainThreadStep step) {
        if (!(step instanceof MainThreadStep.StructureScan scan)) {
            return MainThreadStep.Result.failure(new IllegalArgumentException("Unexpected structure scan step"));
        }
        StructureWorkSnapshot work = structureWorkSnapshot();
        if (!isCurrentStructureScan(taskKey, scan, work)) {
            if (Objects.equals(pendingStructureScanTask, taskKey)) pendingStructureScanTask = null;
            if (matchesStructureScanIdentity(work.scan(), scan.identity())) {
                clearStructureScan();
                publishStructureWork(state -> state.withPendingInvalidation(false));
            }
            runtime.requestStructureCheck();
            return MainThreadStep.Result.success();
        }
        pendingStructureScanTask = null;
        runtime.applyStructureScanResult(scan.identity(), scan.result());
        applyStructureScanResult(scan.result(), work);
        return MainThreadStep.Result.success();
    }

    private boolean isCurrentStructureScan(MachineAsyncCoordinator.TaskKey taskKey, MainThreadStep.StructureScan scan,
                                           StructureWorkSnapshot work) {
        boolean initialMatch = Objects.equals(pendingStructureScanTask, taskKey)
                && getBlockPos().equals(taskKey.controllerPos())
                && !work.pendingInvalidation()
                && matchesStructureScanIdentity(work.scan(), scan.identity());
        if (!initialMatch) return false;
        CandidatePattern candidate = work.scanCandidate() instanceof CandidatePattern value ? value : null;
        Direction facing = getBlockState().getValue(MachineControllerBlock.FACING);
        Direction rollFacing = BlockRotator.normalizedRoll(facing,
                getBlockState().getValue(MachineControllerBlock.ROLL_FACING));
        boolean current = candidate != null
                && candidate == scan.candidateIdentity()
                && candidate.pattern() == scan.identity().patternIdentity()
                && candidate.stageNumber() == scan.identity().stageNumber()
                && structureForCheck().version() == scan.identity().structureVersion()
                && runtime.structureChunkStateEpoch() == scan.identity().chunkStateEpoch()
                && facing == scan.identity().frontFacing()
                && rollFacing == scan.identity().rollFacing();
        return current;
    }

    private static boolean matchesStructureScanIdentity(@Nullable StructureWorkSnapshot.ScanView scan,
                                                        StructureMatcher.ScanIdentity identity) {
        return scan != null
                && scan.version() == identity.structureVersion()
                && scan.chunkStateEpoch() == identity.chunkStateEpoch()
                && scan.facing() == identity.frontFacing()
                && scan.rollFacing() == identity.rollFacing()
                && scan.stage() == identity.stageNumber()
                && scan.pattern() == identity.patternIdentity()
                && scan.cursor() == identity.cursor();
    }

    private void applyStructureScanResult(StructureMatcher.ScanResult scanResult, StructureWorkSnapshot work) {
        if (scanResult.inProgress()) {
            runtime.scheduleStructureScanContinuation(level.getGameTime() + 1L, work.checkReason());
            return;
        }
        CandidatePattern candidatePattern = work.scanCandidate() instanceof CandidatePattern candidate ? candidate : null;
        Machine candidate = work.scanMachine();
        if (scanResult.status() == StructureMatcher.ScanStatus.INVALIDATED || candidate == null || candidatePattern == null) {
            clearStructureScan();
            publishStructureWork(state -> state.withPendingInvalidation(false));
            runtime.requestStructureCheck();
            return;
        }
        if (scanResult.status() == StructureMatcher.ScanStatus.MISMATCH) {
            clearStructureScan();
            publishStructureWork(state -> state.withPreviousMismatch(scanResult.mismatch().orElse(null), candidatePattern.pattern()));
            var validationMachine = candidatePattern.compiled() == null ? candidate : candidatePattern.compiled().machine();
            var replacements = replacementsFor(validationMachine, candidatePattern.compiled(),
                    getBlockState().getValue(MachineControllerBlock.FACING), candidatePattern.pattern(), candidatePattern.rollFacing());
            if (scanResult.mismatch().isPresent()) {
                sendRequestedStructureDiagnostic(scanResult.mismatch().get());
            }
            recordStructureMismatch(candidate, getBlockState().getValue(MachineControllerBlock.FACING),
                    candidatePattern.pattern(), replacements, candidatePattern.compiled() != null && candidatePattern.compiled().stateSensitive(),
                    scanResult.mismatch().orElse(null));
            if (currentRuntimeSnapshot().structure().formed()
                    && candidatePattern.stageNumber() == currentRuntimeSnapshot().structure().matchedStage()) {
                resetMachine(true, true, false);
            }
            publishStructureWork(state -> state.withPendingInvalidation(false)
                    .withNextCheckTick(level.getGameTime() + structureCheckIntervalTicks()));
            return;
        }
        if (scanResult.status() == StructureMatcher.ScanStatus.VALID
                && invalidateActiveStructureScanIfIdentityChanged()) {
            clearStructureScan();
            publishStructureWork(state -> state.withPendingInvalidation(false));
            runtime.requestStructureCheck();
            return;
        }
        if (structureWorkSnapshot().pendingInvalidation()) {
            clearStructureScan();
            publishStructureWork(state -> state.withPendingInvalidation(false));
            runtime.requestStructureCheck();
            return;
        }
        publishStructureWork(state -> state.withPreviousMismatch(null, null).withPendingInvalidation(false));
        clearStructureScan();
        if (work.checkReason() == StructureRuntime.CheckReason.SAFETY_CHECK) {
            publishStructureWork(state -> state.withNextCheckTick(nextStructureSafetyCheckTick(level.getGameTime())));
            return;
        }
        Direction facing = getBlockState().getValue(MachineControllerBlock.FACING);
        CompiledMachinePattern compiled = candidatePattern.compiled();
        Machine validationMachine = compiled == null ? candidate : compiled.machine();
        var replacements = replacementsFor(validationMachine, compiled, facing, candidatePattern.pattern(), candidatePattern.rollFacing());
        validateAndFormMachine(candidate, facing, candidatePattern, validationMachine, candidatePattern.pattern(), compiled, replacements);
    }

    private ServerLevel serverLevel() {
        if (level instanceof ServerLevel serverLevel) return serverLevel;
        throw new IllegalStateException("Structure scan requires a server level");
    }

    private boolean validateAndFormMachine(Machine candidate, Direction facing, CandidatePattern candidatePattern,
                                           Machine validationMachine, BlockArray rotatedPattern,
                                           CompiledMachinePattern stageCompiled,
                                           Map<BlockPos, List<SingleBlockModifierReplacement>> replacements) {

        var levels = resolveLevels(validationMachine, facing, candidatePattern.rollFacing());
        if (levels.mismatch() != null) {
            recordLevelMismatch(levels.mismatch());
            return false;
        }

        boolean precompiled = hasCompiledFacing(stageCompiled, facing);
        List<BlockPos> fallback = precompiled ? List.of() : MachinePatternCompiler.fallbackCandidates(
                rotatedPattern, validationMachine, candidatePattern.stageNumber(), facing, candidatePattern.rollFacing());
        List<BlockPos> ports = precompiled ? stageCompiled.portPositions(facing) : fallback;
        List<BlockPos> components = precompiled ? stageCompiled.componentPositions(facing) : fallback;
        var failure = validationMachine.portRequirements().validate(countPorts(ports));
        if (failure.isPresent()) {
            recordFormationFailure(candidate, failure.get());
            sendRequestedStructureDiagnostic(null);
            return false;
        }

        failure = validatePortTiers(validationMachine, ports);
        if (failure.isPresent()) {
            recordFormationFailure(candidate, failure.get());
            sendRequestedStructureDiagnostic(null);
            return false;
        }

        failure = validateFactoryControllerCount(validationMachine, components);
        if (failure.isPresent()) {
            recordFormationFailure(candidate, failure.get());
            sendRequestedStructureDiagnostic(null);
            return false;
        }

        StructureSnapshot currentStructure = currentRuntimeSnapshot().structure();
        boolean stableFormation = currentStructure.formed()
                && runtime.formationIdentityMatches(candidate, rotatedPattern, stageCompiled, facing,
                candidatePattern.rollFacing(), candidatePattern.stageNumber())
                && !structureWorkSnapshot().componentRefreshRequired();
        if (level instanceof ServerLevel serverLevel && !stableFormation) {
            StructureClaimRegistry.ClaimResult result = StructureClaimRegistry.get(serverLevel)
                    .claim(getBlockPos(), componentClaims(components));
            if (!result.accepted()) {
                StructureClaimRegistry.Conflict conflict = result.conflict();
                publishStructureWork(state -> state.withFormationFailure(new PortRequirementSpec.Failure(
                        SHARED_COMPONENT_CONFLICT + " component=" + conflict.componentPos()
                                + " owner=" + conflict.ownerPos(),
                        0, 1, OptionalInt.empty(), PortRequirementSpec.FailureReason.MISSING)));
                sendRequestedStructureDiagnostic(null);
                return false;
            }
            if (ModuleConnectionCoordinator.blocksHostFormation(serverLevel, candidate, stageCompiled, facing, getBlockPos())) {
                StructureClaimRegistry.get(serverLevel).release(getBlockPos());
                return false;
            }
        }

        publishStructureWork(state -> state.withFormationFailure(null).withMismatchDiagnostic(null));
        onStructureFormed(candidate, rotatedPattern, stageCompiled, facing, candidatePattern.rollFacing(), replacements, levels.foundLevels());
        return true;
    }

    private void clearStructureScan() {
        cancelPendingStructureScan();
        ACTIVE_STRUCTURE_SCANS.remove(this);
        runtime.clearStructureScan();
    }

    private void sendRequestedStructureDiagnostic(@Nullable StructureMatcher.Mismatch mismatch) {
        StructureWorkSnapshot work = structureWorkSnapshot();
        if (!work.diagnosticRequested()) return;
        UUID playerId = work.diagnosticPlayerId();
        ResourceKey<Level> dimension = work.diagnosticDimension();
        PortRequirementSpec.Failure formationFailure = work.formationFailure();
        clearStructureDiagnosticRequest();
        if (mismatch != null) {
            if (structureDiagnosticCallbackForTesting != null) {
                structureDiagnosticCallbackForTesting.run();
            } else if (playerId != null && level instanceof ServerLevel serverLevel
                    && serverLevel.dimension().equals(dimension)) {
                ServerPlayer player = serverLevel.getServer().getPlayerList().getPlayer(playerId);
                if (player != null && player.level().dimension().equals(dimension)) {
                    sendStructureMismatchDiagnostic(player, mismatch);
                }
            }
        } else if (formationFailure != null) {
            if (playerId != null && level instanceof ServerLevel serverLevel
                    && serverLevel.dimension().equals(dimension)) {
                ServerPlayer player = serverLevel.getServer().getPlayerList().getPlayer(playerId);
                if (player != null && player.level().dimension().equals(dimension)) {
                    sendFormationFailureDiagnostic(player, formationFailure);
                }
            }
        }
    }

    private void clearStructureDiagnosticRequest() {
        publishStructureWork(state -> state.withDiagnostic(false, null, null));
    }

    private void invalidateStructureScan(StructureMatcher.InvalidationReason reason) {
        clearStructureDiagnosticRequest();
        cancelPendingStructureScan();
        runtime.invalidateStructureScan(reason);
    }

    private void cancelPendingStructureScan() {
        MachineAsyncCoordinator.TaskKey taskKey = pendingStructureScanTask;
        pendingStructureScanTask = null;
        if (taskKey != null && level instanceof ServerLevel serverLevel) {
            MachineAsyncCoordinator.get(serverLevel).cancel(taskKey);
        }
    }

    private boolean invalidateActiveStructureScanIfIdentityChanged() {
        return invalidateActiveStructureScanIfIdentityChanged(structureWorkSnapshot());
    }

    private boolean invalidateActiveStructureScanIfIdentityChanged(StructureWorkSnapshot work) {
        if (work.scan() == null) return false;
        if (isRemoved()) {
            runtime.invalidateStructureScan(StructureMatcher.InvalidationReason.REMOVED);
            return true;
        }
        Direction facing = getBlockState().getValue(MachineControllerBlock.FACING);
        Direction rollFacing = getBlockState().getValue(MachineControllerBlock.ROLL_FACING);
        Direction normalizedRoll = BlockRotator.normalizedRoll(facing, rollFacing);
        CandidatePattern candidatePattern = work.scanCandidate() instanceof CandidatePattern candidate ? candidate : null;
        long currentStructureVersion = currentRuntimeSnapshot().structure().version();
        boolean changed = work.scan().version() != currentStructureVersion
                || work.scan().facing() != facing
                || work.scan().rollFacing() != normalizedRoll
                || candidatePattern == null
                || work.scan().stage() != candidatePattern.stageNumber()
                || work.scan().pattern() != candidatePattern.pattern()
                || work.scan().chunkStateEpoch() != runtime.structureChunkStateEpoch();
        if (!changed) return false;
        StructureMatcher.InvalidationReason reason = work.scan().chunkStateEpoch() != runtime.structureChunkStateEpoch()
                ? StructureMatcher.InvalidationReason.UNLOADED
                : work.scan().version() != currentStructureVersion
                ? StructureMatcher.InvalidationReason.VERSION
                : work.scan().facing() != facing || work.scan().rollFacing() != normalizedRoll
                ? StructureMatcher.InvalidationReason.ORIENTATION
                : work.scan().stage() != candidatePattern.stageNumber()
                ? StructureMatcher.InvalidationReason.STAGE
                : StructureMatcher.InvalidationReason.PATTERN;
        invalidateStructureScan(reason);
        return true;
    }

    private int structureScanBatches() {
        if (structureScanBatchesOverrideForTesting != null) return structureScanBatchesOverrideForTesting;
        try { return ServerConfig.STRUCTURE_SCAN_BATCHES.get(); }
        catch (IllegalStateException ignored) { return ServerConfig.DEFAULT_STRUCTURE_SCAN_BATCHES; }
    }

    private int structureSafetyScanBatches() {
        if (structureScanBatchesOverrideForTesting != null) return structureScanBatchesOverrideForTesting;
        return ServerConfig.structureSafetyScanBatches();
    }

    private long structureScanTimeoutTicks(StructureWorkSnapshot work) {
        if (work.scan() == null) return (long) structureCheckIntervalTicks() * structureScanBatches();
        int batchSize = work.scan().batchSize();
        int sentinelBudget = Math.min(structureSentinelCount(), Math.max(0, batchSize - 1));
        int entriesPerTick = Math.max(1, batchSize - sentinelBudget);
        long scanTicks = (work.scan().entryCount() + entriesPerTick - 1L) / entriesPerTick;
        return (long) structureCheckIntervalTicks() * Math.max(structureScanBatches(), (int) scanTicks);
    }

    private static int structureSentinelCount() {
        try { return ServerConfig.STRUCTURE_SENTINEL_COUNT.get(); }
        catch (IllegalStateException ignored) { return ServerConfig.DEFAULT_STRUCTURE_SENTINEL_COUNT; }
    }

    private static boolean structureSentinelEnabled() {
        try { return ServerConfig.STRUCTURE_SENTINEL_ENABLED.get(); }
        catch (IllegalStateException ignored) { return true; }
    }

    private boolean isPatternAreaLoaded(BlockArray pattern) {
        if (level == null || pattern == null || pattern.isEmpty()) return true;
        BoundingBox box = boundingBox(pattern);
        int minChunkX = (getBlockPos().getX() + box.minX()) >> 4;
        int maxChunkX = (getBlockPos().getX() + box.maxX()) >> 4;
        int minChunkZ = (getBlockPos().getZ() + box.minZ()) >> 4;
        int maxChunkZ = (getBlockPos().getZ() + box.maxZ()) >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                if (!level.hasChunk(chunkX, chunkZ)) return false;
            }
        }
        return true;
    }

    private Map<BlockPos, List<SingleBlockModifierReplacement>> replacementsFor(
            Machine candidate, CompiledMachinePattern compiled, Direction facing, BlockArray rotatedPattern, Direction rollFacing) {
        if (compiled != null && compiled.stageNumber() == 1 && candidate instanceof DynamicMachine dynamic) {
            return dynamic.rotatedModifierReplacements(facing, rollFacing);
        }
        if (compiled != null) {
            return compiled.modifierReplacements(facing, rollFacing);
        }
        if (candidate instanceof DynamicMachine dynamic) {
            return dynamic.rotatedModifierReplacements(facing, rollFacing);
        }
        return Map.of();
    }

    private void recordStructureMismatch(Machine candidate, Direction facing, BlockArray rotatedPattern,
                                         Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                         boolean stateSensitive) {
        recordStructureMismatch(candidate, facing, rotatedPattern, replacements, stateSensitive, null);
    }

    private void recordStructureMismatch(Machine candidate, Direction facing, BlockArray rotatedPattern,
                                         Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                         boolean stateSensitive, @Nullable StructureMatcher.Mismatch mismatch) {
        if (candidate == null) return;
        String diagnostic = structureMismatchDiagnostic(candidate, facing, rotatedPattern, level, getBlockPos(), replacements,
                stateSensitive, mismatch);
        if (diagnostic.equals(structureWorkSnapshot().mismatchDiagnostic())) return;
        publishStructureWork(state -> state.withMismatchDiagnostic(diagnostic));
    }

    private @Nullable CompiledMachinePattern compiledFor(Machine candidate, BlockArray rotatedPattern, Direction facing) {
        if (facing.getAxis().isVertical()) return null;
        CompiledMachinePattern compiled = MachineRegistry.getCompiled(candidate.registryName());
        if (compiled == null || compiled.rotatedPattern(facing) != rotatedPattern) return null;
        return compiled;
    }

    static String structureMismatchDiagnostic(Machine candidate, Direction facing, BlockArray rotatedPattern, Level level, BlockPos ctrlPos) {
        return structureMismatchDiagnostic(candidate, facing, rotatedPattern, level, ctrlPos, Map.of());
    }

    static String structureMismatchDiagnostic(Machine candidate, Direction facing, BlockArray rotatedPattern, Level level, BlockPos ctrlPos,
                                               Map<BlockPos, List<SingleBlockModifierReplacement>> replacements) {
        return structureMismatchDiagnostic(candidate, facing, rotatedPattern, level, ctrlPos, replacements, true);
    }

    static String structureMismatchDiagnostic(Machine candidate, Direction facing, BlockArray rotatedPattern, Level level, BlockPos ctrlPos,
                                               Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                               boolean stateSensitive) {
        return structureMismatchDiagnostic(candidate, facing, rotatedPattern, level, ctrlPos, replacements, stateSensitive, null);
    }

    static String structureMismatchDiagnostic(Machine candidate, Direction facing, BlockArray rotatedPattern, Level level, BlockPos ctrlPos,
                                               Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
                                               boolean stateSensitive, @Nullable StructureMatcher.Mismatch mismatch) {
        if (rotatedPattern.isEmpty()) {
            return "machine=" + candidate.registryName()
                    + " facing=" + facing.name()
                    + " controllerPos=" + ctrlPos
                    + " reason=emptyPattern";
        }

        if (mismatch == null) {
            mismatch = StructureMatcher.firstMismatch(rotatedPattern, level, ctrlPos, replacements, stateSensitive).orElse(null);
        }
        if (mismatch != null) {
            StructureMatcher.Mismatch first = mismatch;
            BlockEntity actualBlockEntity = level.getBlockEntity(first.worldPos());
            return "machine=" + candidate.registryName()
                    + " facing=" + facing.name()
                    + " controllerPos=" + ctrlPos
                    + " reason=blockMismatch"
                    + " relativePos=" + first.relativePos()
                    + " worldPos=" + first.worldPos()
                    + " expected=" + first.expected()
                    + " actualState=" + first.actualState()
                    + " actualBlock=" + first.actualState().getBlock().builtInRegistryHolder().key().location()
                    + " actualBlockEntity=" + (actualBlockEntity == null ? "none" : actualBlockEntity.getClass().getSimpleName());
        }

        return "machine=" + candidate.registryName()
                + " facing=" + facing.name()
                + " controllerPos=" + ctrlPos
                + " reason=unknownMismatch";
    }

    static String formationFailureDiagnostic(Machine candidate, Direction facing, BlockPos ctrlPos,
                                             PortRequirementSpec.Failure failure) {
        if (failure.portId().startsWith(SHARED_COMPONENT_CONFLICT)) {
            return "machine=" + candidate.registryName()
                    + " facing=" + facing.name()
                    + " controllerPos=" + ctrlPos
                    + " reason=sharedComponentConflict"
                    + " details=" + failure.portId();
        }
        return "machine=" + candidate.registryName()
                + " facing=" + facing.name()
                + " controllerPos=" + ctrlPos
                + " reason=portRequirementMismatch"
                + " portId=" + failure.portId()
                + " actual=" + failure.actual()
                + " requiredMin=" + failure.requiredMin()
                + " requiredMax=" + (failure.requiredMax().isPresent() ? failure.requiredMax().getAsInt() : "unbounded")
                + " failureReason=" + failure.reason();
    }

    private void recordFormationFailure(Machine candidate, PortRequirementSpec.Failure failure) {
        if (failure.equals(structureWorkSnapshot().formationFailure())) return;
        String diagnostic = formationFailureDiagnostic(candidate,
                getBlockState().getValue(MachineControllerBlock.FACING), getBlockPos(), failure);
        publishStructureWork(state -> state.withFormationFailure(failure).withMismatchDiagnostic(diagnostic));
    }

    private StructureMatcher.LevelResolution resolveLevels(Machine candidate, Direction facing, Direction rollFacing) {
        MachineStructureDefinition definition = MachineStructureRegistry.effectiveSnapshot().get(candidate.registryName());
        if (definition == null || definition.levelSlots().isEmpty()) {
            return new StructureMatcher.LevelResolution(Map.of(), null);
        }
        Map<BlockPos, ResourceLocation> slots = new LinkedHashMap<>();
        Direction normalizedRoll = BlockRotator.normalizedRoll(facing, rollFacing);
        for (var entry : definition.levelSlots().entrySet()) {
            slots.put(BlockRotator.rotateSouthTo(entry.getKey(), facing, normalizedRoll), entry.getValue());
        }
        return StructureMatcher.resolveLevels(slots, level, getBlockPos());
    }

    private void recordLevelMismatch(LevelMismatch mismatch) {
        publishStructureWork(state -> state.withLastStructureError(mismatch)
                .withFormationFailure(null).withMismatchDiagnostic(null));
    }

    private void onStructureFormed(Machine matchedMachine, BlockArray rotatedPattern, CompiledMachinePattern compiledPattern,
                                   Direction facing, Direction rollFacing, Map<BlockPos, List<SingleBlockModifierReplacement>> replacements,
        Map<ResourceLocation, MachineLevel> levels) {
        boolean topologyPreviouslyReady = runtimeTopologyReady;
        runtimeTopologyReady = false;
        runtime.beginUpdateBatch();
        try {
            clearStructureDiagnosticRequest();
            ControllerRuntimeSnapshot previousSnapshot = currentRuntimeSnapshot();
            StructureSnapshot previousStructure = previousSnapshot.structure();
            Set<BlockPos> previousLinkedPortPositions = previousSnapshot.linkedPortPositions();
            Machine previousMachine = previousStructure.machine();
            StructureWorkSnapshot previousWork = structureWorkSnapshot();
            boolean preserveRestoredFactory = restoringFactoryRuntime
                    && previousStructure.configuredMachine() != null
                    && previousStructure.configuredMachine().registryName().equals(matchedMachine.registryName());
            boolean structureChanged = runtime.publishFormationState(matchedMachine, rotatedPattern, compiledPattern,
                    facing, rollFacing, compiledPattern == null ? 1 : compiledPattern.stageNumber());

            if (level instanceof ServerLevel serverLevel) {
                StatusBlockCoordinator.get(serverLevel).formed(worldPosition, rotatedPattern,
                        getBlockState().getValue(MachineControllerBlock.ACTIVE), structureChanged);
            }
            boolean refreshComponents = !previousStructure.formed() || structureChanged
                    || previousWork.componentRefreshRequired() || !topologyPreviouslyReady;
            if (!refreshComponents) {
                publishStructureWork(state -> state.withDirty(false).withComponentRefreshRequired(false)
                        .withCheckReason(StructureRuntime.CheckReason.SAFETY_CHECK)
                        .withNextCheckTick(nextStructureSafetyCheckTick(level.getGameTime()))
                        .withFormationFailure(null).withLastStructureError(null));
                registerFormedController();
                runtimeTopologyReady = true;
                ensureFactoryRuntimeLoaded();
                restoringFactoryRuntime = false;
                resumePausedRecipeAfterStructureCheck();
                setChanged();
                publishRuntimeState();
                return;
            }

            long previousCapabilityVersion = previousSnapshot.capabilityVersion();
            refreshModuleConnectionState();
            Set<ResourceLocation> allowedIds = allowedModifierIds(matchedMachine);
            runtime.setAllowedModifierIds(allowedIds);
            Map<String, List<MachineModifier>> foundModifiers = collectFoundModifiers(replacements, allowedIds);
            runtime.publishComponentState(runtime.components(), foundModifiers, levels, previousLinkedPortPositions);
            refreshCriticalStructureChunks(rotatedPattern, compiledPattern, facing);
            if (level instanceof ServerLevel serverLevel) ModuleConnectionCoordinator.enqueueCouplers(serverLevel, this);
            boolean componentsChanged = componentsNeedRefresh();
            boolean modifiersChanged = !previousSnapshot.foundModifiers().equals(foundModifiers);
            boolean capabilityTopologyChanged = previousCapabilityVersion != currentRuntimeSnapshot().capabilityVersion();
            // Initial component discovery must rebind, not discard, restored paid lanes.
            if (((previousMachine != null && previousMachine != matchedMachine) || structureChanged || componentsChanged)
                    && !preserveRestoredFactory) {
                stopFactoryController();
            }
            publishStructureWork(state -> state.withDirty(false).withComponentRefreshRequired(false)
                    .withCheckReason(StructureRuntime.CheckReason.SAFETY_CHECK)
                    .withNextCheckTick(nextStructureSafetyCheckTick(level.getGameTime())));
            if (!physicalFormed()) {
                updatePhysicalFormedState(true);
                notifyPreviewReceiversStructureFormed();
            }
            registerFormedController();
            if (structureChanged || componentsChanged || !topologyPreviouslyReady) {
                updateComponents(previousStructure, matchedMachine, rotatedPattern, compiledPattern, facing,
                        previousLinkedPortPositions, foundModifiers, levels);
                if (level instanceof ServerLevel serverLevel) {
                    NetworkInterfaceBindingCoordinator.reconcile(serverLevel.getServer(), this);
                }
            }
            if (preserveRestoredFactory) {
                runtime.craftingRuntime().rebindCurrentVersions();
                if (componentsChanged && !hasFactoryControllerCurrent()) stopFactoryController();
                else runtime.factoryRuntime().rebindCurrentVersions();
            }
            // All ports, modifiers and factory capacity are now discovered. Publications above
            // must not consume pending NBT against an intermediate topology.
            runtimeTopologyReady = true;
            ensureFactoryRuntimeLoaded();
            restoringFactoryRuntime = false;
            resumePausedRecipeAfterStructureCheck();
            if (structureChanged || componentsChanged || modifiersChanged || capabilityTopologyChanged) {
                clearCandidateCache();
            }
            publishStructureWork(state -> state.withFormationFailure(null).withLastStructureError(null));
            setChanged();
            syncLevelState();
            publishRuntimeState();
        } finally {
            runtime.endUpdateBatch();
        }
    }

    private List<StructureClaimRegistry.Claim> componentClaims(List<BlockPos> positions) {
        List<StructureClaimRegistry.Claim> claims = new ArrayList<>();
        if (level == null) return claims;
        for (BlockPos relativePos : positions) {
            BlockEntity entity = level.getBlockEntity(getBlockPos().offset(relativePos));
            if (entity instanceof SmartInterfaceBlockEntity) {
                claims.add(new StructureClaimRegistry.Claim(entity.getBlockPos(), ComponentClaimPolicy.SHARED_SERIALIZED));
            } else if (entity instanceof MachineComponentTile tile) {
                claims.add(new StructureClaimRegistry.Claim(entity.getBlockPos(), tile.claimPolicy()));
            } else if (entity instanceof ParallelControllerBlockEntity || entity instanceof FactorySchedulerBlockEntity) {
                ComponentClaimPolicy policy = entity instanceof FactorySchedulerBlockEntity
                        ? ComponentClaimPolicy.SHARED_CAPACITY
                        : ComponentClaimPolicy.EXCLUSIVE;
                claims.add(new StructureClaimRegistry.Claim(entity.getBlockPos(), policy));
            }
        }
        return claims;
    }

    private Map<String, List<MachineModifier>> collectFoundModifiers(
            Map<BlockPos, List<SingleBlockModifierReplacement>> replacements, Set<ResourceLocation> allowedIds) {
        if (allowedIds.isEmpty()) return Map.of();
        Map<String, List<MachineModifier>> nextModifiers = new LinkedHashMap<>();
        Map<ResourceLocation, Long> counts = new LinkedHashMap<>();
        if (level != null) {
            for (var entry : replacements.entrySet()) {
                Set<ResourceLocation> countedHere = null;
                BlockState actual = level.getBlockState(getBlockPos().offset(entry.getKey()));
                for (SingleBlockModifierReplacement replacement : entry.getValue()) {
                    if (!replacement.getReplacement().matches(actual)) continue;
                    ResourceLocation id = replacement.getModifierId();
                    if (!allowedIds.contains(id)) continue;
                    var definition = ModifierRegistry.get(id);
                    if (definition == null) continue;
                    ModifierStacking policy = ModifierRegistry.stacking(id);
                    nextModifiers.putIfAbsent(id.toString(), definition.modifiers());
                    if (policy.countsBlocks()) {
                        if (countedHere == null) countedHere = new HashSet<>();
                        if (countedHere.add(id)) counts.merge(id, 1L, Long::sum);
                    }
                }
            }
        }
        counts.forEach((id, count) -> nextModifiers.computeIfPresent(id.toString(),
                (ignored, effects) -> ModifierRegistry.stacking(id).blocks(effects, count)));
        return nextModifiers;
    }

    private static Set<ResourceLocation> allowedModifierIds(@Nullable Machine machine) {
        if (machine == null) return Set.of();
        MachineRegistration registration = MachineDefinitions.getRegistration(machine.registryName());
        return registration == null ? Set.of() : registration.allowedModifierIds();
    }

    private void clearFoundModifiers() {
        if (runtime.componentRuntime().foundModifiers().isEmpty()) return;
        runtime.publishComponentState(runtime.components(), Map.of(), runtime.componentRuntime().foundLevels(),
                runtime.componentRuntime().linkedPortPositions());
    }

    private void updateComponents(StructureSnapshot previousStructure, Machine matchedMachine,
                                  BlockArray matchedPattern, @Nullable CompiledMachinePattern compiledPattern,
                                  Direction facing, Set<BlockPos> previousLinkedPortPositions,
                                   Map<String, List<MachineModifier>> foundModifiers,
                                  Map<ResourceLocation, MachineLevel> foundLevels) {
        releaseStressContributions();
        List<FactorySchedulerBlockEntity> previousFactories = factoryComponents();
        for (FactorySchedulerBlockEntity factory : previousFactories) factory.bindOwner(null);
        unbindUpgradeBuses();
        List<DataStorageBlockEntity> previousDataStorages = dataStorageComponents(previousStructure);
        List<SmartInterfaceBlockEntity> previousSmartInterfaces = runtime.components().stream()
                .map(ProcessingComponent::getContainer)
                .filter(SmartInterfaceBlockEntity.class::isInstance)
                .map(SmartInterfaceBlockEntity.class::cast)
                .toList();
        Set<BlockPos> previousNetworkInterfacePositions = activeNetworkInterfacePositions;
        if (level == null || matchedMachine == null || matchedPattern == null) {
            unbindNetworkInterfaces(previousNetworkInterfacePositions);
            activeNetworkInterfacePositions = Set.of();
            new DataStorageBindingCoordinator().unbind(this, previousDataStorages);
            runtime.publishDataStorages(Map.of());
            runtime.publishUpgradeBusState(List.of());
            runtime.publishComponentState(List.of(), foundModifiers, foundLevels, Set.of());
            return;
        }

        unlinkLinkedPorts(previousStructure, previousLinkedPortPositions);
        List<DataStorageBlockEntity> dataStorages = dataStorageComponents(runtime.currentStructureSnapshot());
        DataStorageBindingCoordinator dataStorageCoordinator = new DataStorageBindingCoordinator();
        dataStorageCoordinator.unbindMissing(this, previousDataStorages, dataStorages);
        dataStorageCoordinator.reconcile(this, dataStorages);
        Map<BlockPos, DataStorage> boundDataStorages = new LinkedHashMap<>();
        for (DataStorageBlockEntity storage : dataStorages) {
            if (getBlockPos().equals(storage.controllerPosition().orElse(null))) {
                boundDataStorages.put(storage.getBlockPos().immutable(), storage.storage());
            }
        }
        runtime.publishDataStorages(boundDataStorages);
        List<UpgradeBusBlockEntity> upgradeBuses = upgradeBusComponents(runtime.currentStructureSnapshot());
        bindUpgradeBuses(upgradeBuses);
        runtime.publishUpgradeBusState(upgradeBusSnapshots(upgradeBuses));
        MachineAppearanceSpec.TextureSource formedTexture = matchedMachine.appearance().formedPortTextureSource();
        List<ProcessingComponent> nextComponents = new ArrayList<>();
        Set<BlockPos> nextLinkedPortPositions = new HashSet<>();
        nextLinkedPortPositions.addAll(boundDataStorages.keySet());

        List<SmartInterfaceBlockEntity> smartInterfaces = new ArrayList<>();
        for (BlockPos relativePos : componentPositions()) {
            if (level.getBlockEntity(getBlockPos().offset(relativePos)) instanceof SmartInterfaceBlockEntity smartInterface) {
                smartInterfaces.add(smartInterface);
            }
        }
        var registration = MachineDefinitions.effectiveSnapshot().get(matchedMachine.registryName());
        if (registration != null) {
            new SmartInterfaceBindingCoordinator(Map.of()).unbindAll(this, previousSmartInterfaces.stream()
                    .filter(smartInterface -> !smartInterfaces.contains(smartInterface))
                    .toList());
            new SmartInterfaceBindingCoordinator(registration.smartInterfaceTypes(), registration.shareSmartInterfaces())
                    .reconcile(this, smartInterfaces);
        }

        GlobalPos networkOwner = GlobalPos.of(level.dimension(), getBlockPos());
        CompiledMachinePattern networkInterfacePattern = compiledPattern == null
                ? MachinePatternCompiler.compile(matchedMachine)
                : compiledPattern;
        List<BlockPos> actualNetworkInterfacePositions = networkInterfacePattern.networkInterfacePositions(facing).stream()
                .map(relativePos -> getBlockPos().offset(relativePos))
                .filter(worldPos -> level.getBlockEntity(worldPos) instanceof NetworkInterfaceBlockEntity)
                .sorted(Comparator.<BlockPos>comparingInt(BlockPos::getX)
                        .thenComparingInt(BlockPos::getY)
                        .thenComparingInt(BlockPos::getZ))
                .toList();
        Set<BlockPos> nextNetworkInterfacePositions = new HashSet<>();
        for (BlockPos worldPos : actualNetworkInterfacePositions.stream()
                .limit(matchedMachine.networkInterface().maxCount()).toList()) {
            if (level.getBlockEntity(worldPos) instanceof NetworkInterfaceBlockEntity networkInterface
                    && networkInterface.claimOwner(networkOwner)) {
                networkInterface.linkControllerAppearanceSource(getBlockPos(), formedTexture);
                nextNetworkInterfacePositions.add(worldPos.immutable());
            }
        }
        unbindNetworkInterfaces(previousNetworkInterfacePositions.stream()
                .filter(position -> !nextNetworkInterfacePositions.contains(position))
                .collect(Collectors.toSet()));
        activeNetworkInterfacePositions = Set.copyOf(nextNetworkInterfacePositions);

        for (BlockPos relativePos : componentPositions()) {
            BlockPos worldPos = getBlockPos().offset(relativePos);
            if (level.getBlockEntity(worldPos) instanceof UpgradeBusBlockEntity bus) {
                bus.linkControllerAppearanceSource(getBlockPos(), formedTexture);
                nextLinkedPortPositions.add(worldPos.immutable());
                continue;
            }
            if (level.getBlockEntity(worldPos) instanceof SmartInterfaceBlockEntity smartInterface) {
                if (smartInterface.hasController(getBlockPos())) {
                    nextLinkedPortPositions.add(worldPos.immutable());
                }
                nextComponents.add(new ProcessingComponent(null, smartInterface, worldPos, relativePos, matchedPattern.tagsAt(relativePos), null));
                continue;
            }
            if (level.getBlockEntity(worldPos) instanceof ParallelControllerBlockEntity parallel) {
                parallel.linkControllerAppearanceSource(getBlockPos(), formedTexture);
                nextLinkedPortPositions.add(worldPos.immutable());
                nextComponents.add(new ProcessingComponent(null, parallel, worldPos, relativePos, matchedPattern.tagsAt(relativePos), null));
                continue;
            }
            if (level.getBlockEntity(worldPos) instanceof FactorySchedulerBlockEntity scheduler) {
                scheduler.bindOwner(this);
                scheduler.linkControllerAppearanceSource(getBlockPos(), formedTexture);
                nextLinkedPortPositions.add(worldPos.immutable());
                nextComponents.add(new ProcessingComponent(null, scheduler, worldPos, relativePos, matchedPattern.tagsAt(relativePos), null));
                continue;
            }
            if (!(level.getBlockEntity(worldPos) instanceof MachineComponentTile tile)) continue;

            if (tile instanceof IOPortBlockEntity port) {
                port.linkControllerAppearanceSource(getBlockPos(), formedTexture);
                nextLinkedPortPositions.add(worldPos.immutable());
            }
            if (tile instanceof MachinePort port) {
                port.onMachineFormed(getBlockPos());
                nextLinkedPortPositions.add(worldPos.immutable());
            }
            var component = tile.provideComponent();
            if (!(tile instanceof BlockEntity container)) continue;
            nextComponents.add(new ProcessingComponent(component, container, worldPos, relativePos, matchedPattern.tagsAt(relativePos)));
        }
        runtime.publishComponentState(nextComponents, foundModifiers, foundLevels, nextLinkedPortPositions);
        refreshSmartInterfaceModifiers();
        invalidateFactoryCapacity();
    }

    private void refreshSmartInterfaceModifiers() {
        StructureSnapshot structure = runtime.currentStructureSnapshot();
        Machine machine = structure.machine() == null ? structure.configuredMachine() : structure.machine();
        MachineRegistration registration = machine == null ? null
                : MachineDefinitions.getRegistration(machine.registryName());
        if (registration == null || registration.smartInterfaceModifiers().isEmpty()) {
            runtime.componentRuntime().replaceSmartInterfaceModifiers(List.of());
            return;
        }
        List<SmartInterfaceBlockEntity> interfaces = runtime.components().stream()
                .map(ProcessingComponent::getContainer)
                .filter(SmartInterfaceBlockEntity.class::isInstance)
                .map(SmartInterfaceBlockEntity.class::cast)
                .sorted(Comparator.comparing(SmartInterfaceBlockEntity::getBlockPos))
                .toList();
        List<MachineModifier> modifiers = new ArrayList<>();
        for (SmartInterfaceBlockEntity smartInterface : interfaces) {
            for (SmartInterfaceModifier mapping : registration.smartInterfaceModifiers()) {
                smartInterface.value(mapping.interfaceType()).ifPresent(value -> {
                    try {
                        modifiers.add(mapping.toModifier(value));
                    } catch (RuntimeException exception) {
                        MMCR.LOG.error("Failed smart interface modifier: machine={}, interface={}, pos={}, target={}, input={}",
                                machine.registryName(), mapping.interfaceType(), smartInterface.getBlockPos(),
                                mapping.target(), value, exception);
                    }
                });
            }
        }
        runtime.componentRuntime().replaceSmartInterfaceModifiers(modifiers);
    }

    private List<UpgradeBusBlockEntity> upgradeBusComponents(StructureSnapshot structure) {
        if (level == null || structure.pattern() == null) return List.of();
        List<UpgradeBusBlockEntity> buses = new ArrayList<>();
        for (BlockPos relativePos : fallbackCandidates(structure)) {
            if (level.getBlockEntity(getBlockPos().offset(relativePos)) instanceof UpgradeBusBlockEntity bus) {
                buses.add(bus);
            }
        }
        return List.copyOf(buses);
    }

    private List<ComponentRuntime.UpgradeBusSnapshot> upgradeBusSnapshots(
            List<UpgradeBusBlockEntity> buses) {
        List<ComponentRuntime.UpgradeBusSnapshot> snapshots = new ArrayList<>();
        for (UpgradeBusBlockEntity bus : buses) {
            snapshots.add(new ComponentRuntime.UpgradeBusSnapshot(
                    bus.getBlockPos().subtract(getBlockPos()), bus.itemSnapshot()));
        }
        return List.copyOf(snapshots);
    }

    private void bindUpgradeBuses(List<UpgradeBusBlockEntity> buses) {
        for (UpgradeBusBlockEntity bus : buses) bus.addControllerChangeListener(upgradeBusChangeListener);
        boundUpgradeBuses = List.copyOf(buses);
    }

    private void unbindUpgradeBuses() {
        for (UpgradeBusBlockEntity bus : boundUpgradeBuses) bus.removeControllerChangeListener(upgradeBusChangeListener);
        boundUpgradeBuses = List.of();
    }

    private void onUpgradeBusContentsChanged() {
        if (level == null || level.isClientSide() || boundUpgradeBuses.isEmpty()) return;
        runtime.refreshUpgradeBusState(upgradeBusSnapshots(boundUpgradeBuses));
        setChanged();
        syncRuntimeStateIfChanged();
    }

    private boolean componentsNeedRefresh() {
        if (level == null) return false;
        Set<BlockPos> nextDataStoragePositions = new HashSet<>();
        Set<BlockPos> nextUpgradeBusPositions = new HashSet<>();
        List<BlockEntity> nextContainers = new ArrayList<>();
        for (BlockPos relativePos : fallbackCandidates(runtime.currentStructureSnapshot())) {
            BlockEntity entity = level.getBlockEntity(getBlockPos().offset(relativePos));
            if (entity instanceof DataStorageBlockEntity) nextDataStoragePositions.add(entity.getBlockPos().immutable());
            if (entity instanceof UpgradeBusBlockEntity) nextUpgradeBusPositions.add(relativePos.immutable());
            if (entity instanceof SmartInterfaceBlockEntity
                    || entity instanceof ParallelControllerBlockEntity
                    || entity instanceof FactorySchedulerBlockEntity
                    || entity instanceof MachineComponentTile) {
                nextContainers.add(entity);
            }
        }
        List<BlockEntity> currentContainers = runtime.components().stream()
                .map(ProcessingComponent::getContainer)
                .toList();
        return !currentContainers.equals(nextContainers)
                || !runtime.dataStoragePositions().equals(nextDataStoragePositions)
                || !runtime.upgradeBusPositions().equals(nextUpgradeBusPositions);
    }

    private List<DataStorageBlockEntity> dataStorageComponents(StructureSnapshot structure) {
        if (level == null || structure.pattern() == null || structure.facing() == null) return List.of();
        List<DataStorageBlockEntity> storages = new ArrayList<>();
        List<BlockPos> positions = componentPositions(structure);
        for (BlockPos relativePos : positions) {
            if (level.getBlockEntity(getBlockPos().offset(relativePos)) instanceof DataStorageBlockEntity storage) {
                storages.add(storage);
            }
        }
        return storages;
    }

    private void unlinkLinkedPorts() {
        ControllerRuntimeSnapshot current = runtimeSnapshot();
        Set<BlockPos> linkedPortPositions = current.linkedPortPositions();
        if (level == null) {
            runtime.publishComponentState(runtime.components(), current.foundModifiers(), current.foundLevels(), Set.of());
            return;
        }
        if (runtimeSnapshot().structure().pattern() != null) {
            for (BlockPos relativePos : componentPositions()) {
                BlockEntity entity = level.getBlockEntity(getBlockPos().offset(relativePos));
                if (entity instanceof LinkedAppearanceBlockEntity linkedAppearance) {
                    linkedAppearance.unlinkControllerAppearance(getBlockPos());
                }
                if (entity instanceof MachinePort port) port.onMachineUnformed(getBlockPos());
            }
        }
        for (BlockPos portPos : linkedPortPositions) {
            BlockEntity entity = level.getBlockEntity(portPos);
            if (entity instanceof LinkedAppearanceBlockEntity linkedAppearance) {
                linkedAppearance.unlinkControllerAppearance(getBlockPos());
            }
            if (entity instanceof MachinePort port) port.onMachineUnformed(getBlockPos());
        }
        runtime.publishComponentState(runtime.components(), current.foundModifiers(), current.foundLevels(), Set.of());
    }

    private void unlinkLinkedPorts(StructureSnapshot previousStructure, Set<BlockPos> linkedPortPositions) {
        if (level == null) return;
        if (previousStructure.pattern() != null && previousStructure.facing() != null) {
            for (BlockPos relativePos : componentPositions(previousStructure)) {
                BlockEntity entity = level.getBlockEntity(getBlockPos().offset(relativePos));
                if (entity instanceof LinkedAppearanceBlockEntity linkedAppearance) {
                    linkedAppearance.unlinkControllerAppearance(getBlockPos());
                }
                if (entity instanceof MachinePort port) port.onMachineUnformed(getBlockPos());
            }
        }
        for (BlockPos portPos : linkedPortPositions) {
            BlockEntity entity = level.getBlockEntity(portPos);
            if (entity instanceof LinkedAppearanceBlockEntity linkedAppearance) {
                linkedAppearance.unlinkControllerAppearance(getBlockPos());
            }
            if (entity instanceof MachinePort port) port.onMachineUnformed(getBlockPos());
        }
    }

    private List<BlockPos> componentPositions() {
        return componentPositions(runtime.currentStructureSnapshot());
    }

    private static List<BlockPos> fallbackCandidates(StructureSnapshot structure) {
        return MachinePatternCompiler.fallbackCandidates(structure.pattern(), structure.machine(), structure.matchedStage(),
                structure.facing(), structure.rollFacing());
    }

    private static List<BlockPos> componentPositions(StructureSnapshot structure) {
        return hasCompiledFacing(structure.compiledPattern(), structure.facing())
                ? structure.compiledPattern().componentPositions(structure.facing()) : fallbackCandidates(structure);
    }

    private PortRequirementSpec.PortCounts countPorts(List<BlockPos> positions) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (level == null) return PortRequirementSpec.PortCounts.empty();
        for (BlockPos relativePos : positions) {
            BlockPos worldPos = getBlockPos().offset(relativePos);
            if (!(level.getBlockEntity(worldPos) instanceof MachinePort port)) continue;
            IOPortKind kind = port.kind();
            counts.merge(kind.id(), 1, Integer::sum);
            Set<String> countedAliases = new HashSet<>();
            for (PortFamilyDescriptor family : kind.families()) {
                for (CapabilityBinding binding : kind.bindings()) {
                    if (!family.matches(binding)) continue;
                    for (String alias : family.countAliases()) {
                        String key = family.ioType() + ":" + family.familyId();
                        if (countedAliases.add(key) && !alias.equals(kind.id())) counts.merge(alias, 1, Integer::sum);
                    }
                }
            }
        }
        return PortRequirementSpec.PortCounts.of(counts);
    }

    private List<IOPortKind> portKinds(List<BlockPos> positions) {
        if (level == null) return List.of();
        List<IOPortKind> kinds = new ArrayList<>();
        for (BlockPos relativePos : positions) {
            BlockPos worldPos = getBlockPos().offset(relativePos);
            if (level.getBlockEntity(worldPos) instanceof MachinePort port) {
                kinds.add(port.kind());
            }
        }
        return List.copyOf(kinds);
    }

    private Optional<PortRequirementSpec.Failure> validatePortTiers(Machine candidate, List<BlockPos> ports) {
        return candidate.portTierRequirements().validate(portKinds(ports))
                .map(failure -> new PortRequirementSpec.Failure(
                        failure.requirement().id(),
                        failure.actualPortIds().size(),
                        1,
                        OptionalInt.empty(),
                        PortRequirementSpec.FailureReason.MISSING));
    }

    private Optional<PortRequirementSpec.Failure> validateFactoryControllerCount(
            Machine candidate, List<BlockPos> components) {
        if (candidate.behavior() instanceof TickBehavior) return Optional.empty();
        int count = countFactoryControllers(components);
        if (count == 0 || candidate.hasFactory()) return Optional.empty();
        return Optional.of(new PortRequirementSpec.Failure(
                "factory_controller",
                count,
                0,
                OptionalInt.of(0),
                PortRequirementSpec.FailureReason.TOO_MANY));
    }

    private int countFactoryControllers(List<BlockPos> positions) {
        if (level == null) return 0;
        int count = 0;
        for (BlockPos relativePos : positions) {
            if (level.getBlockEntity(getBlockPos().offset(relativePos)) instanceof FactorySchedulerBlockEntity && ++count > 1) {
                return count;
            }
        }
        return count;
    }

    private boolean isInsideCompiledBounds(BlockPos worldPos) {
        StructureSnapshot structure = currentStructureSnapshot();
        if (structure.facing() == null) return false;
        Machine candidate = structure.machine() == null ? structure.configuredMachine() : structure.machine();
        BlockPos relative = worldPos.subtract(getBlockPos());
        if (candidate != null) {
            for (CandidatePattern pattern : candidatePatterns(candidate, structure.facing())) {
                if (contains(boundingBox(pattern.pattern()), relative)) return true;
            }
        }
        BoundingBox box = hasCompiledFacing(structure.compiledPattern(), structure.facing())
                ? structure.compiledPattern().boundingBox(structure.facing())
                : boundingBox(structure.pattern());
        return contains(box, relative);
    }

    private static boolean contains(BoundingBox box, BlockPos relative) {
        return relative.getX() >= box.minX()
                && relative.getX() <= box.maxX()
                && relative.getY() >= box.minY()
                && relative.getY() <= box.maxY()
                && relative.getZ() >= box.minZ()
                && relative.getZ() <= box.maxZ();
    }

    private void onStructureChunkStateChanged() {
        onStructureChunkStateChanged(null);
    }

    private void onStructureChunkStateChanged(@Nullable ChunkPos unloadedChunk) {
        runtime.markStructureChunkStateChanged();
        boolean scanActive = structureWorkSnapshot().scan() != null;
        StructureSnapshot structure = currentRuntimeSnapshot().structure();
        if (scanActive) invalidateStructureScan(StructureMatcher.InvalidationReason.UNLOADED);
        boolean wasLoaded = structure.structureAreaLoaded();
        ChunkPos controllerChunk = new ChunkPos(getBlockPos().getX() >> 4, getBlockPos().getZ() >> 4);
        boolean loaded = (!structure.formed() || unloadedChunk == null || controllerChunk.equals(unloadedChunk)) && isStructureAreaLoaded(structure);
        if (!structure.formed() || structure.pattern() == null || structure.facing() == null) {
            runtime.publishStructureState(loaded, structure.formed(), structure.configuredMachine(), structure.matchedStage());
            publishRuntimeState();
            return;
        }
        if (wasLoaded == loaded) {
            if (scanActive) runtime.requestStructureCheck(StructureRuntime.CheckReason.DIRTY_EVENT);
            publishRuntimeState();
            return;
        }
        runtime.publishStructureState(loaded, structure.formed(), structure.configuredMachine(), structure.matchedStage());
        runtime.requestStructureCheck(StructureRuntime.CheckReason.DIRTY_EVENT);
        if (level instanceof ServerLevel serverLevel) ModuleConnectionCoordinator.enqueueCouplers(serverLevel, this);
        if (!loaded) pauseActiveForUnloadedStructure();
        setChanged();
        syncLevelState();
        publishRuntimeState();
    }

    private void syncLevelState() {
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    void syncRuntimeStateIfChanged() {
        if (getBlockState() == null) return;
        if (!hasActiveOperation()) runtime.clearOperationText();
        runtime.publishSnapshot();
        boolean next = isRuntimeActive();
        if (next != syncedRuntimeActive) {
            syncedRuntimeActive = next;
            setChanged();
            if (level != null && !level.isClientSide()) {
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
            }
        }
        if (discreteRuntimeStateChanged(true)) publishRuntimeState();
    }

    private boolean discreteRuntimeStateChanged(boolean mayBeActive) {
        FactorySearchTrace.called(this, Method.discreteRuntimeStateChanged);
        if (broadcastRecipe != runtime.craftingRuntime().recipe() || !Objects.equals(broadcastFailure, lastFailure)
                || broadcastPaused != redstonePaused
                || broadcastActive != ((mayBeActive || getClass() != MachineControllerBlockEntity.class) && isRuntimeActive())) return true;
        FactoryRuntime factory = runtime.factoryRuntime();
        if (broadcastFactoryEpoch == factory.stateEpoch()) return false;
        FactorySearchTrace.called(this, Method.checkFactoryBroadcastState);
        if (!Objects.equals(broadcastFactoryFailure, factory.failure())
                || broadcastFactoryActiveCount != factory.activeLaneCount() || broadcastFactoryLaneCount != factory.laneCount()) return true;
        // Progress alone can advance the epoch without changing any broadcast field.
        broadcastFactoryEpoch = factory.stateEpoch();
        return false;
    }

    private void rememberDiscreteRuntimeState() {
        broadcastRecipe = runtime.craftingRuntime().recipe();
        broadcastFailure = lastFailure;
        broadcastFactoryFailure = runtime.factoryRuntime().failure();
        broadcastActive = isRuntimeActive();
        broadcastPaused = redstonePaused;
        broadcastFactoryActiveCount = runtime.factoryRuntime().activeLaneCount();
        broadcastFactoryLaneCount = runtime.factoryRuntime().laneCount();
        broadcastFactoryEpoch = runtime.factoryRuntime().stateEpoch();
    }

    void onDataStorageChanged(DataStorage storage) {
        if (level == null || level.isClientSide()) return;
        runtime.onDataStorageChanged(storage);
        if (runtime.updateBatchActive()) {
            runtimeStateBroadcastPending = true;
        } else {
            broadcastStateIfChanged();
        }
    }

    private void refreshCriticalStructureChunks(BlockArray pattern, @Nullable CompiledMachinePattern compiled,
                                                Direction facing) {
        Set<ChunkPos> criticalChunks = new HashSet<>();
        criticalChunks.add(new ChunkPos(getBlockPos().getX() >> 4, getBlockPos().getZ() >> 4));
        if (level == null || pattern == null || facing == null) {
            runtime.publishCriticalStructureChunks(criticalChunks);
            return;
        }
        BoundingBox box = boundingBox(pattern);
        int minChunkX = (getBlockPos().getX() + box.minX()) >> 4;
        int maxChunkX = (getBlockPos().getX() + box.maxX()) >> 4;
        int minChunkZ = (getBlockPos().getZ() + box.minZ()) >> 4;
        int maxChunkZ = (getBlockPos().getZ() + box.maxZ()) >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                criticalChunks.add(new ChunkPos(chunkX, chunkZ));
            }
        }
        runtime.publishCriticalStructureChunks(criticalChunks);
    }

    private boolean isStructureAreaLoaded(StructureSnapshot structure) {
        if (level == null) return true;
        ChunkPos controllerChunk = new ChunkPos(getBlockPos().getX() >> 4, getBlockPos().getZ() >> 4);
        for (ChunkPos chunkPos : structure.criticalChunks()) {
            if (chunkPos.equals(controllerChunk)) continue;
            if (!level.hasChunk(chunkPos.x, chunkPos.z)) return false;
        }
        return true;
    }

    private static boolean hasCompiledFacing(@Nullable CompiledMachinePattern compiled, @Nullable Direction facing) {
        return compiled != null && facing != null && compiled.rotatedPattern(facing) != null && compiled.boundingBox(facing) != null;
    }

    private static BoundingBox boundingBox(BlockArray pattern) {
        if (pattern == null || pattern.isEmpty()) return new BoundingBox(0, 0, 0, 0, 0, 0);
        return CompiledMachinePattern.ScanPlan.forPattern(pattern, 0).boundingBox();
    }

    private void pauseActiveForUnloadedStructure() {
        releaseStressContributions();
        if (level instanceof ServerLevel serverLevel) {
            StatusBlockCoordinator.get(serverLevel).remove(worldPosition);
            invalidateAsyncLifecycle(serverLevel);
        }
        stopFactoryController();
        if (!runtime.craftingRuntime().active()) {
            syncRuntimeStateIfChanged();
            return;
        }
        setActiveState(false);
        syncRuntimeStateIfChanged();
    }

    private void resumePausedRecipeAfterStructureCheck() {
        if (!runtime.craftingRuntime().active() || redstonePaused) return;
        setActiveState(true);
        normalRecipeThread.rememberStartedRecipe();
        syncRuntimeStateIfChanged();
    }

    private ComponentCounts componentCounts() {
        int itemInputs = 0;
        int itemOutputs = 0;
        int fluidInputs = 0;
        int fluidOutputs = 0;
        int energyInputs = 0;
        int energyOutputs = 0;
        for (ProcessingComponent processingComponent : runtime.components()) {
            var component = processingComponent.getComponent();
            if (component == null || component.kind() == null) continue;
            switch (component.kind().id()) {
                case "item_input_bus" -> itemInputs++;
                case "item_output_bus" -> itemOutputs++;
                case "fluid_input_hatch" -> fluidInputs++;
                case "fluid_output_hatch" -> fluidOutputs++;
                case "energy_input_hatch" -> energyInputs++;
                case "energy_output_hatch" -> energyOutputs++;
                default -> { }
            }
        }
        return new ComponentCounts(itemInputs, itemOutputs, fluidInputs, fluidOutputs, energyInputs, energyOutputs);
    }

    private record ComponentCounts(int itemInputs, int itemOutputs, int fluidInputs, int fluidOutputs, int energyInputs, int energyOutputs) { }

    /** Retains only the most recently used immutable candidate layout.
     * @author howxu <dev@howxu.cn>
     */
    private record CandidatePatternCache(Machine machine, BlockArray source, List<CompiledMachinePattern> stages,
                                         Direction facing, Direction roll, boolean symmetric, List<CandidatePattern> patterns) { }

    private record CandidatePattern(CompiledMachinePattern compiled, BlockArray pattern, Direction rollFacing) {
        int stageNumber() { return compiled == null ? 1 : compiled.stageNumber(); }
    }

    private void resetMachine() {
        resetMachine(true);
    }

    private void resetMachine(boolean clearFormationFailure) {
        resetMachine(clearFormationFailure, true, true);
    }

    private void resetMachine(boolean clearFormationFailure, boolean updateBlockState) {
        resetMachine(clearFormationFailure, updateBlockState, true);
    }

    private void resetMachine(boolean clearFormationFailure, boolean updateBlockState, boolean invalidateScheduledCheck) {
        runtimeTopologyReady = false;
        releaseStressContributions();
        if (level instanceof ServerLevel serverLevel) {
            StatusBlockCoordinator.get(serverLevel).remove(worldPosition);
            invalidateAsyncLifecycle(serverLevel);
        }
        StructureSnapshot structure = runtime.currentStructureSnapshot();
        StructureWorkSnapshot work = structureWorkSnapshot();
        invalidateStructureScan(StructureMatcher.InvalidationReason.VERSION);
        ACTIVE_STRUCTURE_SCANS.remove(this);
        unregisterFormedController();
        Machine configuredMachine = structure.configuredMachine();
        PortRequirementSpec.Failure previousFormationFailure = structure.lastFormationFailure();
        Object previousStructureError = structure.lastStructureError();
        boolean wasFormed = structure.formed() || physicalFormed();
        if (wasFormed && level instanceof ServerLevel serverLevel) {
            ModuleConnectionCoordinator.clearConnectionsFor(serverLevel, this);
            NetworkInterfaceBindingCoordinator.clearConnectionsFor(serverLevel.getServer(), this);
        }
        boolean hadActive = runtime.craftingRuntime().active();
        unbindNetworkInterfaces(activeNetworkInterfacePositions);
        activeNetworkInterfacePositions = Set.of();
        releaseStructureClaims();
        unbindSmartInterfaces();
        unbindDataStorages();
        unlinkLinkedPorts(structure, runtime.componentRuntime().linkedPortPositions());
        stopFactoryController();
        for (FactorySchedulerBlockEntity factory : factoryComponents()) factory.bindOwner(null);
        runtime.clearAllText();
        unbindUpgradeBuses();
        cachedMachineReference = null;
        cachedMachineReferenceStructureVersion = Long.MIN_VALUE;
        runtime.resetStructure(configuredMachine, wasFormed || hadActive);
        if (!clearFormationFailure) {
            publishStructureWork(state -> state.withFormationFailure(previousFormationFailure)
                    .withLastStructureError(previousStructureError));
        }
        if (!wasFormed || !invalidateScheduledCheck) {
            publishStructureWork(state -> state.withNextCheckTick(work.nextCheckTick()));
        }
        runtime.publishUpgradeBusState(List.of());
        runtime.publishComponentState(List.of(), Map.of(), Map.of(), Set.of());
        if (wasFormed && invalidateScheduledCheck) publishStructureWork(state -> state.withNextCheckTick(-1L));
        normalRecipeThread.invalidate();
        setActiveState(false);
        clearPendingSharedStart();
        clearSharedTickPending();
        clearPendingConflictStart();
        lastFailure = null;
        redstonePaused = false;
        clearCandidateCache();
        if (wasFormed && updateBlockState) updatePhysicalFormedState(false);
        setChanged();
        syncRuntimeStateIfChanged();
        publishRuntimeState();
        syncOpenControllerScreenText();
        clearRecipePoolMembershipCache();
    }

    private void unbindSmartInterfaces() {
        if (level == null || runtime.currentStructureSnapshot().pattern() == null) return;
        List<SmartInterfaceBlockEntity> smartInterfaces = new ArrayList<>();
        for (BlockPos relativePos : componentPositions()) {
            if (level.getBlockEntity(getBlockPos().offset(relativePos)) instanceof SmartInterfaceBlockEntity smartInterface) {
                smartInterfaces.add(smartInterface);
            }
        }
        new SmartInterfaceBindingCoordinator(Map.of()).unbindAll(this, smartInterfaces);
    }

    private void unbindNetworkInterfaces(Set<BlockPos> positions) {
        if (level == null || positions.isEmpty()) return;
        GlobalPos owner = GlobalPos.of(level.dimension(), getBlockPos());
        for (BlockPos position : positions) {
            if (level.getBlockEntity(position) instanceof NetworkInterfaceBlockEntity networkInterface) {
                networkInterface.releaseOwner(owner);
            }
        }
    }

    private void unbindDataStorages() {
        DataStorageBindingCoordinator coordinator = new DataStorageBindingCoordinator();
        coordinator.unbind(this, dataStorageComponents(runtime.currentStructureSnapshot()));
        runtime.publishDataStorages(Map.of());
    }

    public void releaseStructureClaims() {
        if (level instanceof ServerLevel serverLevel) {
            StructureClaimRegistry.get(serverLevel).release(getBlockPos());
        }
    }

    private void stopFactoryController() {
        runtime.factoryRuntime().clear();
    }

    private void releaseStressContributions() {
        runtime.craftingRuntime().releaseStressContributions();
        runtime.factoryRuntime().releaseStressContributions();
    }

    private void syncOpenFactoryControllerMenus() {
        if (!(level instanceof ServerLevel serverLevel)) return;
        pruneMenuObservers();
        if (menuObservers.values().stream().noneMatch(menu -> menu instanceof FactoryControllerMenu factory
                && factory.uiServerSession() == null)) return;
        if (runtime.updateBatchActive()) {
            factoryMenuSyncPending = true;
            return;
        }
        runtime.publishSnapshot();
        ControllerRuntimeSnapshot runtimeState = runtimeSnapshot();
        if (!SYNC_RUNTIME.factoryControllerPresent(runtimeState)) return;
        FactorySnapshot next = SYNC_RUNTIME.factoryState(runtimeState, currentRecipePoolId());
        for (ServerPlayer player : menuObservers.keySet()) {
            if (hasActiveUiMenu(player)) continue;
            if (player.containerMenu instanceof FactoryControllerMenu menu
                    && menu.controllerPos().equals(getBlockPos())) {
                menu.applySnapshot(next);
                menu.markSnapshotSent(next);
                player.connection.send(new ClientboundCustomPayloadPacket(
                        new PktFactoryControllerStatePayload(getBlockPos(), next)));
            }
        }
    }

    private void syncOpenControllerScreenText() {
        if (menuObservers.isEmpty() || !(level instanceof ServerLevel serverLevel)) return;
        pruneMenuObservers();
        if (menuObservers.isEmpty()) return;
        List<ServerPlayer> viewers = new ArrayList<>();
        for (ServerPlayer player : menuObservers.keySet()) {
            if (hasActiveUiMenu(player)) continue;
            boolean ordinaryMenu = player.containerMenu instanceof MachineControllerMenu menu
                    && menu.controllerPos().equals(getBlockPos());
            boolean factoryMenu = player.containerMenu instanceof FactoryControllerMenu factory
                    && factory.controllerPos().equals(getBlockPos());
            if (ordinaryMenu || factoryMenu) viewers.add(player);
        }
        if (viewers.isEmpty()) return;
        ControllerScreenTextSnapshot snapshot = runtime.screenText().snapshot();
        Map<String, ControllerScreenTextSnapshot> laneSnapshots = runtime.factoryRuntime().screenTextSnapshots();
        lastSentRecipeScreenTextRevisions.keySet().retainAll(laneSnapshots.keySet());
        boolean globalChanged = snapshot.revision() != lastSentControllerScreenTextRevision;
        Map<String, ControllerScreenTextSnapshot> changedLanes = new LinkedHashMap<>();
        for (Map.Entry<String, ControllerScreenTextSnapshot> entry : laneSnapshots.entrySet()) {
            removedRecipeScreenTextRevisions.remove(entry.getKey());
            if (!Objects.equals(lastSentRecipeScreenTextRevisions.get(entry.getKey()), entry.getValue().revision())) {
                changedLanes.put(entry.getKey(), entry.getValue());
            }
        }
        if (!globalChanged && changedLanes.isEmpty() && removedRecipeScreenTextRevisions.isEmpty()) return;
        PktControllerScreenTextPayload globalPacket = new PktControllerScreenTextPayload(
                getBlockPos(), snapshot.revision(), snapshot.lines());
        Map<String, PktControllerScreenTextPayload> lanePackets = new LinkedHashMap<>();
        for (Map.Entry<String, ControllerScreenTextSnapshot> entry : changedLanes.entrySet()) {
            ControllerScreenTextSnapshot laneSnapshot = entry.getValue();
            lanePackets.put(entry.getKey(), new PktControllerScreenTextPayload(
                    getBlockPos(), entry.getKey(), laneSnapshot.revision(), laneSnapshot.lines()));
        }
        boolean globalSent = false;
        Set<String> sentLanes = new HashSet<>();
        for (ServerPlayer player : viewers) {
            boolean factoryMenu = player.containerMenu instanceof FactoryControllerMenu factory
                    && factory.controllerPos().equals(getBlockPos());
            if (globalChanged) {
                player.connection.send(new ClientboundCustomPayloadPacket(globalPacket));
                globalSent = true;
            }
            if (factoryMenu) {
                for (Map.Entry<String, PktControllerScreenTextPayload> entry : lanePackets.entrySet()) {
                    player.connection.send(new ClientboundCustomPayloadPacket(entry.getValue()));
                    sentLanes.add(entry.getKey());
                }
                for (Map.Entry<String, Long> entry : removedRecipeScreenTextRevisions.entrySet()) {
                    player.connection.send(new ClientboundCustomPayloadPacket(new PktControllerScreenTextPayload(
                            getBlockPos(), entry.getKey(), entry.getValue(), List.of())));
                    sentLanes.add(entry.getKey());
                }
            }
        }
        if (globalSent) lastSentControllerScreenTextRevision = snapshot.revision();
        for (String laneId : sentLanes) {
            ControllerScreenTextSnapshot changed = changedLanes.get(laneId);
            if (changed != null) lastSentRecipeScreenTextRevisions.put(laneId, changed.revision());
            else lastSentRecipeScreenTextRevisions.put(laneId, removedRecipeScreenTextRevisions.get(laneId));
        }
        sentLanes.forEach(removedRecipeScreenTextRevisions::remove);
    }

    private boolean hasActiveUiMenu(ServerPlayer player) {
        return player.containerMenu instanceof ControllerUiMenu menu && menu.uiServerSession() != null
                && menu.uiServerSession().owner() == this && menu.uiServerSession().active();
    }

    private void broadcastStateIfChanged() {
        if (!(level instanceof ServerLevel sl) || isRemoved()) return;
        if (trackingObservers.isEmpty()) return;
        stateRecipients.clear();
        for (ServerPlayer player : trackingObservers) {
            if (player.level() == sl) stateRecipients.add(player);
        }
        if (!stateRecipients.isEmpty()) broadcastState(stateRecipients, machineStatePacket());
        stateRecipients.clear();
    }

    PktMachineStatePayload machineStatePacket() {
        ResourceLocation recipePoolId = currentRecipePoolId();
        ControllerRuntimeSnapshot snapshot = runtimeSnapshot();
        if (cachedStatePacket == null || cachedStatePacketSnapshot != snapshot
                || !Objects.equals(cachedStatePacketRecipePool, recipePoolId)) {
            cachedStatePacket = PktMachineStatePayload.from(getBlockPos(), snapshot, recipePoolId);
            cachedStatePacketSnapshot = snapshot;
            cachedStatePacketRecipePool = recipePoolId;
        }
        return cachedStatePacket;
    }

    void broadcastState(List<ServerPlayer> recipients, PktMachineStatePayload packet) {
        currentStateReceivers.clear();
        boolean newReceiver = false;
        for (int index = 0; index < recipients.size(); index++) {
            ServerPlayer player = recipients.get(index);
            currentStateReceivers.add(player);
            newReceiver |= !stateReceivers.containsKey(player);
        }
        if (newReceiver || currentStateReceivers.size() != stateReceivers.size()) {
            stateReceivers.keySet().removeIf(player -> !currentStateReceivers.contains(player));
        }
        for (int index = 0; index < recipients.size(); index++) {
            ServerPlayer player = recipients.get(index);
            PktMachineStatePayload previous = stateReceivers.get(player);
            if (previous == packet) continue;
            var update = PktMachineStatePayload.nextUpdate(packet, previous);
            if (update != null) player.connection.send(new ClientboundCustomPayloadPacket(update));
            stateReceivers.put(player, packet);
        }
        currentStateReceivers.clear();
    }

    public void sendClientStateBaseline(ServerPlayer player) {
        if (!(level instanceof ServerLevel) || isRemoved()) return;
        trackingObservers.add(player);
        ControllerSyncEvents.observeTracking(player, this);
        PktMachineStatePayload packet = machineStatePacket();
        player.connection.send(new ClientboundCustomPayloadPacket(packet));
        stateReceivers.put(player, packet);
    }

    public void forgetClientStateBaseline(ServerPlayer player) {
        trackingObservers.remove(player);
        ControllerSyncEvents.forgetTracking(player, this);
        stateReceivers.remove(player);
    }

    public void observeMenu(ServerPlayer player, AbstractContainerMenu menu) {
        if (isRemoved() || player.level() != level || player.containerMenu != menu) return;
        menuObservers.put(player, menu);
    }

    public void forgetMenu(ServerPlayer player, AbstractContainerMenu menu) {
        menuObservers.remove(player, menu);
    }

    private void pruneMenuObservers() {
        menuObservers.entrySet().removeIf(entry -> entry.getKey().level() != level
                || entry.getKey().containerMenu != entry.getValue()
                || entry.getValue() instanceof ControllerUiMenu menu && menu.uiServerSession() != null
                && !menu.uiServerSession().active());
    }

    private boolean tryStartNewRecipe() {
        StartResult restart = tryRestartNormalRecipe();
        if (restart.ownsStart()) return true;
        if (restart == StartResult.DEFERRED || restart == StartResult.CANCELLED
                || !normalRecipeThread.hasFullSearchPending() && !shouldSearchRecipe()) return false;
        long epoch = lifecycleEpoch();
        StartResult searched = searchNewRecipe();
        if (epoch == lifecycleEpoch()) normalRecipeThread.onFullSearchResult(searched);
        return searched.ownsStart();
    }

    /** Keeps legacy shared SYNC starts under the same arbiter as a full candidate search. */
    public StartResult tryRestartNormalRecipe() {
        if (runtime.craftingRuntime().active() || sharedStartPending || normalRecipeThread.isStartPending()) {
            return StartResult.PENDING;
        }
        if (!usesSharedIoCoordinator()) {
            return normalRecipeThread.tryRestartLastRecipe(recipesForMachine(), getMaxParallelism(),
                    currentRuntimeSnapshot().structure().version());
        }
        if (!normalRecipeThread.hasRestartPending() || normalRecipeThread.hasFullSearchPending()) {
            return StartResult.NO_MATCH;
        }
        MachineRecipe candidate = normalRecipeThread.peekRestartRecipe(recipesForMachine(), getMaxParallelism(),
                currentRuntimeSnapshot().structure().version());
        if (candidate == null) {
            normalRecipeThread.reportLastRecipeStartResult(StartResult.NO_MATCH);
            return StartResult.NO_MATCH;
        }
        return requestSharedStart(candidate, StartOrigin.LAST_RECIPE);
    }

    public boolean hasPendingNormalThreadSearchOrStart() {
        return normalRecipeThread.isStartPending() || normalRecipeThread.hasPendingAsyncSearch();
    }

    public boolean hasPendingNormalRecipeStart() {
        return sharedStartPending || normalRecipeThread.isStartPending();
    }

    private StartResult searchNewRecipe() {
        recipeSearchAttemptCounter++;
        ControllerRuntimeSnapshot current = currentRuntimeSnapshot();
        Machine matchedMachine = current.structure().machine();
        ResourceLocation machineId = matchedMachine == null ? null : matchedMachine.registryName();
        if (machineId == null) return StartResult.NO_MATCH;
        List<MachineRecipe> candidates = recipesForMachine();
        long maxParallelism = getMaxParallelism();
        RecipeSearchResult result;
        try {
            result = new RecipeSearchTask(current, machineId, currentRecipePoolId(), current.structure().version(),
                    maxParallelism, candidates, componentRuntime().capabilitySnapshot(),
                    MachineModifier.recipeModifiers(componentRuntime().modifierList())).compute(runtime.craftingRuntime());
        } catch (RuntimeException e) {
            LOG.warn("[Ctrl#{}] tryStartNewRecipe: recipe search failed at pos={}; retrying later", instanceId, getBlockPos(), e);
            clearPendingConflictStart();
            recipeSearchRetryCounter++;
            ResourceLocation source = MMCR.id("controller");
            lastFailure = ExecutionStatus.blocked(source, source,
                    FailureOccurrence.at(BuiltinFailureReasons.RECIPE_SEARCH_EXCEPTION, source,
                            FailurePhase.RECIPE_SEARCH, null, null, Map.of()));
            runtime.craftingRuntime().recordSearchFailure(lastFailure);
            return StartResult.FAILED;
        }
        if (componentRuntime().stateVersion() != current.stateVersion()) return StartResult.DEFERRED;
        if (result.success()) {
            return applySearchResult(result);
        }
        clearPendingConflictStart();
        recipeSearchRetryCounter++;
        runtime.craftingRuntime().recordSearchFailure(result.failure());
        lastFailure = runtime.craftingRuntime().failure();
        return StartResult.NO_MATCH;
    }

    private boolean shouldSearchRecipe() {
        long contentVersion = RuntimeContentVersion.current();
        ResourceLocation recipePoolId = currentRecipePoolId();
        if (!Objects.equals(lastRecipeSearchPoolId, recipePoolId)) {
            lastRecipeSearchPoolId = recipePoolId;
            lastRecipeSearchRegistryVersion = contentVersion;
            recipeSearchRetryCounter = 0;
            return true;
        }
        if (lastRecipeSearchRegistryVersion != contentVersion) {
            lastRecipeSearchRegistryVersion = contentVersion;
            recipeSearchRetryCounter = 0;
            return true;
        }
        if (recipeSearchRetryCounter <= 0) return true;
        return recipeSearchClock() % nextRecipeSearchDelay() == 0;
    }

    private int nextRecipeSearchDelay() {
        if (recipeSearchRetryCounter <= 0) return 1;
        return Math.min(100, 5 + recipeSearchRetryCounter * 5);
    }

    void onRecipeInputsChanged() {
        onRecipeInputsChanged(null);
    }

    void onRecipeInputsChanged(@Nullable BlockPos sourcePos) {
        recipeSearchRetryCounter = 0;
        runtime.componentRuntime().markCapabilityPresentationChanged(sourcePos);
    }

    private StartResult applySearchResult(RecipeSearchResult result) {
        if (!isSearchResultCurrent(result) || !recipeBelongsToCurrentMachine(result.recipe())) {
            return StartResult.CANCELLED;
        }
        MachineRecipe next = result.recipe();
        if (shouldDelayConflictProneStart(result)) {
            return StartResult.DEFERRED;
        }
        if (usesSharedIoCoordinator()) {
            return requestSharedStart(next, StartOrigin.SEARCH);
        }
        long epoch = lifecycleEpoch();
        ControllerRuntimeSnapshot captured = currentRuntimeSnapshot();
        long isolationChangeVersion = inputIsolationChangeVersion;
        long catalogVersion = currentCatalogVersion();
        StructureClaimRegistry.ResourceDomain domain = resourceDomain();
        if (!reserveNormalStartSlot()) return StartResult.DEFERRED;
        try {
            CraftingRuntime.StartPreparation preparation = runtime.craftingRuntime().prepareStartAttempt(next, getMaxParallelism());
            if (epoch != lifecycleEpoch()) return StartResult.CANCELLED;
            if (preparation.result() != CraftingRuntime.PreparationResult.READY) {
                StartResult resultState = normalPreparationResult(preparation);
                if (resultState == StartResult.FAILED) onNormalRecipeThreadSearchFailed();
                return resultState;
            }
            StartResult invalid = normalPreparedStartInvalidation(next, captured, isolationChangeVersion, catalogVersion, domain);
            if (epoch != lifecycleEpoch()) return StartResult.CANCELLED;
            if (invalid != null) return invalid;
            runtime.craftingRuntime().start(next, getMaxParallelism(), preparation.execution());
            if (epoch != lifecycleEpoch()) return StartResult.CANCELLED;
            if (!runtime.craftingRuntime().active()) {
                reportSharedStartResult(StartOrigin.SEARCH, StartResult.FAILED);
                syncCraftingFailure();
                return StartResult.FAILED;
            }
        } catch (RuntimeException exception) {
            if (epoch != lifecycleEpoch()) return StartResult.CANCELLED;
            if (!runtime.craftingRuntime().active()) {
                recordNormalStartException(next, exception);
                onNormalRecipeThreadSearchFailed();
                return StartResult.FAILED;
            }
            // A paid active execution keeps ownership even if its notification failed.
            if (runtime.craftingRuntime().recipe() != next) return StartResult.CANCELLED;
        } finally {
            if (epoch == lifecycleEpoch() && !runtime.craftingRuntime().active()) releaseNormalStartSlot();
        }
        setActiveState(true);
        normalRecipeThread.rememberStartedRecipe();
        syncRuntimeStateIfChanged();
        recipeSearchRetryCounter = 0;
        lastFailure = runtime.craftingRuntime().failure();
        setChanged();
        return StartResult.STARTED;
    }

    private boolean reserveNormalStartSlot() {
        if (!(level instanceof ServerLevel serverLevel)) return true;
        SharedIoCoordinator coordinator = SharedIoCoordinator.get(serverLevel);
        if (coordinator.executionRoundId() == 0L) return true;
        return !isRemoved() && !redstonePaused && serverLevel.getBlockEntity(getBlockPos()) == this
                && currentStructureSnapshot().formed() && currentStructureSnapshot().structureAreaLoaded()
                && coordinator.controllerPermit(getBlockPos()).eligible(coordinator.executionRoundId(),
                serverLevel.getGameTime(), serverLevel.tickRateManager().runsNormally())
                && coordinator.reserveExecution(runtime.craftingRuntime(), "base");
    }

    private void releaseNormalStartSlot() {
        if (level instanceof ServerLevel serverLevel) {
            SharedIoCoordinator.get(serverLevel).releaseExecutionReservation(runtime.craftingRuntime(), "base");
        }
    }

    private static StartResult normalPreparationResult(CraftingRuntime.StartPreparation preparation) {
        return switch (preparation.result()) {
            case DEFERRED -> StartResult.DEFERRED;
            case CANCELLED -> StartResult.CANCELLED;
            case FAILED -> StartResult.FAILED;
            case READY -> throw new IllegalArgumentException("READY is not a terminal preparation result");
        };
    }

    private @Nullable StartResult normalPreparedStartInvalidation(MachineRecipe recipe,
                                                                  ControllerRuntimeSnapshot captured,
                                                                  long isolationChangeVersion,
                                                                  long catalogVersion,
                                                                  @Nullable StructureClaimRegistry.ResourceDomain domain) {
        if (isRemoved() || level instanceof ServerLevel serverLevel && serverLevel.getBlockEntity(getBlockPos()) != this) {
            return StartResult.CANCELLED;
        }
        if (!recipeBelongsToCurrentMachine(recipe) || catalogVersion != currentCatalogVersion()) return StartResult.NO_MATCH;
        ControllerRuntimeSnapshot current = currentRuntimeSnapshot();
        if (!current.moduleConnectionStatus().canRunRecipe(recipe.requiredHostIds())
                || AsyncRequirementPlanner.capturedRequirementFailure(current, recipe) != null) return StartResult.NO_MATCH;
        if (redstonePaused || !current.structure().formed() || !current.structure().structureAreaLoaded()
                || current.structure().version() != captured.structure().version()
                || current.capabilityVersion() != captured.capabilityVersion()
                || current.modifierVersion() != captured.modifierVersion()
                // Each isolation notification advances component state exactly once. Any additional
                // state change still invalidates this attempt, even if isolation also changed.
                || current.stateVersion() - captured.stateVersion() != inputIsolationChangeVersion - isolationChangeVersion
                || current.upgradeContentRevision() != captured.upgradeContentRevision()
                || !Objects.equals(domain, resourceDomain())) return StartResult.DEFERRED;
        return null;
    }

    private void recordNormalStartException(MachineRecipe recipe, RuntimeException exception) {
        LOG.warn("[Ctrl#{}] recipe start failed: recipe={} pos={}", instanceId, recipe.id(), getBlockPos(), exception);
        ResourceLocation source = MMCR.id("controller");
        runtime.craftingRuntime().recordSearchFailure(ExecutionStatus.blocked(source, source,
                FailureOccurrence.at(BuiltinFailureReasons.RECIPE_START, source, FailurePhase.RECIPE_START,
                        null, null, Map.of())));
    }

    public boolean shouldDelayConflictProneStart(RecipeSearchResult result) {
        return recipeStartDelay().shouldDelay(result.recipe().id(), result.hasMoreSpecificPendingInputCandidate(), currentGameTime());
    }

    public void clearPendingConflictStart() {
        recipeStartDelay().clear();
    }

    private RecipeStartDelay recipeStartDelay() {
        if (recipeStartDelay == null) recipeStartDelay = new RecipeStartDelay();
        return recipeStartDelay;
    }

    private long currentGameTime() {
        return recipeSearchClock();
    }

    private long recipeSearchClock() {
        if (level == null) return recipeSearchAttemptCounter;
        try {
            long gameTime = level.getGameTime();
            return gameTime == 0L && recipeSearchAttemptCounter > 0 ? recipeSearchAttemptCounter : gameTime;
        } catch (NullPointerException ignored) {
            return recipeSearchAttemptCounter;
        }
    }

    private boolean isSearchResultCurrent(RecipeSearchResult result) {
        ControllerRuntimeSnapshot runtimeState = currentRuntimeSnapshot();
        Machine matchedMachine = runtimeState.structure().machine();
        return runtimeState.structure().formed()
                && matchedMachine != null
                && matchedMachine.registryName().equals(result.machineId())
                && runtimeState.structure().version() == result.structureVersion()
                && runtimeState.capabilityVersion() == result.capabilityVersion()
                && runtimeState.modifierVersion() == result.modifierVersion()
                && !runtime.craftingRuntime().active();
    }

    private void tickActiveRecipe() {
        if (!runtime.craftingRuntime().active()) return;
        // A real SYNC round installs/consumes through the same RecipeThread BE boundary as unshared lanes.
        // Keep an outstanding compatibility request as the sole owner until its Post completion.
        if (usesSharedIoCoordinator() && (sharedTickPending || activeWorkMode() != MachineWorkMode.SYNC
                || !(level instanceof ServerLevel serverLevel)
                || SharedIoCoordinator.get(serverLevel).executionRoundId() == 0L)) {
            tickSharedRecipe();
            return;
        }
        normalRecipeThread.tick();
    }

    private boolean usesSharedIoCoordinator() {
        StructureClaimRegistry.ResourceDomain domain = resourceDomain();
        return level instanceof ServerLevel && domain != null && domain.controllers().size() > 1;
    }

    private StartResult requestSharedStart(MachineRecipe next, StartOrigin origin) {
        if (!(level instanceof ServerLevel serverLevel)) return StartResult.DEFERRED;
        if (!recipeBelongsToCurrentMachine(next)) return StartResult.CANCELLED;
        StructureClaimRegistry.ResourceDomain domain = resourceDomain();
        if (domain == null) return StartResult.DEFERRED;
        ControllerRuntimeSnapshot snapshot = currentRuntimeSnapshot();
        long isolationChangeVersion = inputIsolationChangeVersion;
        sharedStartPending = true;
        pendingSharedStartOrigin = origin;
        pendingSharedStartLifecycleEpoch = lifecycleEpoch();
        pendingSharedStartRecipe = next;
        pendingSharedStartDomain = domain;
        pendingSharedStartStructureVersion = snapshot.structure().version();
        pendingSharedStartCapabilityVersion = snapshot.capabilityVersion();
        pendingSharedStartModifierVersion = snapshot.modifierVersion();
        pendingSharedStartComponentStateVersion = snapshot.stateVersion();
        pendingSharedStartCatalogVersion = currentCatalogVersion();
        pendingSharedStartRecipePoolId = currentRecipePoolId();
        long token = ++nextSharedStartToken;
        pendingSharedStartToken = token;
        long runtimeStructureVersion = snapshot.structure().version();
        long lifecycleEpoch = lifecycleEpoch();
        SharedIoCoordinator.get(serverLevel).enqueue(new SharedIoCoordinator.StartRequest(
                domain,
                new SharedIoCoordinator.LaneKey(getBlockPos(), "base"), runtimeStructureVersion,
                snapshot.stateVersion(),
                getMaxParallelism(),
                requested -> {
                    if (lifecycleEpoch != lifecycleEpoch() || !isPendingSharedStart(token, next, domain)
                            || runtime.craftingRuntime().active()) return 0L;
                    try {
                        if (!reserveNormalStartSlot()) {
                            finishPendingSharedStart(token, next, domain, lifecycleEpoch, StartResult.DEFERRED);
                            return 0L;
                        }
                        CraftingRuntime.StartPreparation preparation = runtime.craftingRuntime().prepareStartAttempt(next, requested);
                        if (!ownsPendingSharedStart(token, next, domain, lifecycleEpoch)) return 0L;
                        if (preparation.result() != CraftingRuntime.PreparationResult.READY) {
                            finishPendingSharedStart(token, next, domain, lifecycleEpoch, normalPreparationResult(preparation));
                            return 0L;
                        }
                        StartResult invalid = normalPreparedStartInvalidation(next, snapshot,
                                isolationChangeVersion, pendingSharedStartCatalogVersion, domain);
                        if (invalid != null) {
                            finishPendingSharedStart(token, next, domain, lifecycleEpoch, invalid);
                            return 0L;
                        }
                        pendingSharedStartComponentStateVersion = currentRuntimeSnapshot().stateVersion();
                        if (!isPendingSharedStart(token, next, domain)) return 0L;
                        runtime.craftingRuntime().start(next, requested, preparation.execution());
                        if (!ownsPendingSharedStart(token, next, domain, lifecycleEpoch)) return 0L;
                        if (!runtime.craftingRuntime().active()) {
                            finishPendingSharedStart(token, next, domain, lifecycleEpoch, StartResult.FAILED);
                            return 0L;
                        }
                    } catch (RuntimeException exception) {
                        if (!ownsPendingSharedStart(token, next, domain, lifecycleEpoch)) return 0L;
                        if (!runtime.craftingRuntime().active()) {
                            recordNormalStartException(next, exception);
                            finishPendingSharedStart(token, next, domain, lifecycleEpoch, StartResult.FAILED);
                            return 0L;
                        }
                        if (runtime.craftingRuntime().recipe() != next) return 0L;
                    }
                    return runtime.craftingRuntime().parallelism();
                },
                granted -> {
                    if (!ownsPendingSharedStart(token, next, domain, lifecycleEpoch)
                            || !runtime.craftingRuntime().active()) return;
                    clearPendingSharedStart();
                    setActiveState(true);
                    normalRecipeThread.rememberStartedRecipe();
                    reportSharedStartResult(origin, StartResult.STARTED);
                    syncRuntimeStateIfChanged();
                    recipeSearchRetryCounter = 0;
                    syncCraftingFailure();
                    setChanged();
                },
                  () -> lifecycleEpoch == lifecycleEpoch() && isPendingSharedStart(token, next, domain),
                  () -> runtimeSnapshot().structure().version(),
                  () -> runtimeSnapshot().stateVersion(),
                  pendingSharedStartCatalogVersion,
                  this::currentCatalogVersion
         ));
        if (origin == StartOrigin.LAST_RECIPE) normalRecipeThread.reportLastRecipeStartResult(StartResult.PENDING);
        return StartResult.PENDING;
    }

    private void finishPendingSharedStart(long token, MachineRecipe next, StructureClaimRegistry.ResourceDomain domain,
                                          long epoch, StartResult result) {
        if (!ownsPendingSharedStart(token, next, domain, epoch)) return;
        StartOrigin origin = pendingSharedStartOrigin;
        clearPendingSharedStart();
        reportSharedStartResult(origin, result);
        syncCraftingFailure();
        syncRuntimeStateIfChanged();
    }

    private void reportSharedStartResult(StartOrigin origin, StartResult result) {
        if (origin == StartOrigin.LAST_RECIPE) {
            normalRecipeThread.reportLastRecipeStartResult(result);
        } else if (result == StartResult.FAILED) {
            clearPendingConflictStart();
            recipeSearchRetryCounter++;
        }
    }

    private boolean isPendingSharedStart(long token, MachineRecipe next,
                                         StructureClaimRegistry.ResourceDomain domain) {
        if (!ownsPendingSharedStart(token, next, domain, lifecycleEpoch())) return false;
        if (redstonePaused) {
            invalidatePendingSharedStart();
            return false;
        }
        if (!isCurrentSharedDomain(domain)) {
            invalidatePendingSharedStart();
            return false;
        }
        ControllerRuntimeSnapshot snapshot = runtimeSnapshot();
        if (snapshot.structure().version() != pendingSharedStartStructureVersion
                || snapshot.capabilityVersion() != pendingSharedStartCapabilityVersion
                || snapshot.modifierVersion() != pendingSharedStartModifierVersion
                || snapshot.stateVersion() != pendingSharedStartComponentStateVersion) {
            invalidatePendingSharedStart();
            return false;
        }
        if (!recipeBelongsToCurrentMachine(next)) {
            invalidatePendingSharedStart(StartResult.NO_MATCH);
            recipeSearchRetryCounter = 0;
            return false;
        }
        if (!Objects.equals(pendingSharedStartRecipePoolId, currentRecipePoolId())) {
            invalidatePendingSharedStart(StartResult.NO_MATCH);
            recipeSearchRetryCounter = 0;
            return false;
        }
        if (currentCatalogVersion() != pendingSharedStartCatalogVersion) {
            invalidatePendingSharedStart(StartResult.NO_MATCH);
            recipeSearchRetryCounter = 0;
            return false;
        }
        return true;
    }

    private boolean ownsPendingSharedStart(long token, MachineRecipe next,
                                           StructureClaimRegistry.ResourceDomain domain, long epoch) {
        return epoch == lifecycleEpoch() && pendingSharedStartLifecycleEpoch == epoch
                && sharedStartPending && pendingSharedStartToken == token && pendingSharedStartRecipe == next
                && pendingSharedStartDomain != null && pendingSharedStartDomain.equals(domain);
    }

    private void invalidatePendingSharedStart() {
        invalidatePendingSharedStart(StartResult.DEFERRED);
    }

    private void invalidatePendingSharedStart(StartResult result) {
        StartOrigin origin = pendingSharedStartOrigin;
        long epoch = pendingSharedStartLifecycleEpoch;
        clearPendingSharedStart();
        runtime.craftingRuntime().invalidate();
        if (epoch == lifecycleEpoch()) reportSharedStartResult(origin, result);
        syncCraftingFailure();
        syncRuntimeStateIfChanged();
    }

    private void clearPendingSharedStart() {
        if (sharedStartPending && !runtime.craftingRuntime().active()) releaseNormalStartSlot();
        sharedStartPending = false;
        pendingSharedStartOrigin = StartOrigin.SEARCH;
        pendingSharedStartLifecycleEpoch = Long.MIN_VALUE;
        pendingSharedStartRecipe = null;
        pendingSharedStartDomain = null;
        pendingSharedStartStructureVersion = Long.MIN_VALUE;
        pendingSharedStartCapabilityVersion = Long.MIN_VALUE;
        pendingSharedStartModifierVersion = Long.MIN_VALUE;
        pendingSharedStartComponentStateVersion = Long.MIN_VALUE;
        pendingSharedStartCatalogVersion = Long.MIN_VALUE;
        pendingSharedStartRecipePoolId = null;
        pendingSharedStartToken = 0L;
    }

    private void tickSharedRecipe() {
        if (!(level instanceof ServerLevel serverLevel) || !runtime.craftingRuntime().active()) return;
        StructureClaimRegistry.ResourceDomain domain = resourceDomain();
        if (domain == null) return;
        if (sharedTickPending && !validateSharedRuntime(pendingSharedTickToken, pendingSharedTickDomain)) {
            clearSharedTickPending();
        }
        if (sharedTickPending) return;
        if (runtime.craftingRuntime().finishPending()) {
            if (!runtime.craftingRuntime().shouldRetryFinish()) return;
            sharedTickPending = true;
            pendingSharedTickDomain = domain;
            pendingSharedTickToken = ++nextSharedTickToken;
            requestSharedFinish(serverLevel, domain, pendingSharedTickToken);
            return;
        }
        sharedTickPending = true;
        pendingSharedTickDomain = domain;
        long token = ++nextSharedTickToken;
        pendingSharedTickToken = token;
        ControllerRuntimeSnapshot snapshot = runtimeSnapshot();
        long runtimeStructureVersion = snapshot.structure().version();
        long lifecycleEpoch = lifecycleEpoch();
        SharedIoCoordinator.get(serverLevel).enqueue(new SharedIoCoordinator.TickRequest(
                domain, new SharedIoCoordinator.LaneKey(getBlockPos(), "base"), runtimeStructureVersion,
                snapshot.stateVersion(),
                () -> {
                    boolean wasActive = runtime.craftingRuntime().active();
                    runtime.craftingRuntime().tick();
                    if (runtime.craftingRuntime().finishPending()) {
                        if (runtime.craftingRuntime().shouldRetryFinish()) {
                            requestSharedFinish(serverLevel, domain, token);
                        } else {
                            clearSharedTickPending();
                        }
                        return true;
                    }
                    completeSharedRuntime(wasActive);
                    return true;
                 },
                  () -> lifecycleEpoch == lifecycleEpoch() && validateSharedRuntime(token, domain),
                 () -> runtimeSnapshot().structure().version(),
                 () -> runtimeSnapshot().stateVersion()
         ));
    }

    private void requestSharedFinish(ServerLevel level, StructureClaimRegistry.ResourceDomain domain, long token) {
        ControllerRuntimeSnapshot snapshot = runtimeSnapshot();
        long runtimeStructureVersion = snapshot.structure().version();
        long lifecycleEpoch = lifecycleEpoch();
        SharedIoCoordinator.get(level).enqueue(new SharedIoCoordinator.FinishRequest(
                domain, new SharedIoCoordinator.LaneKey(getBlockPos(), "base"), runtimeStructureVersion,
                snapshot.stateVersion(),
                () -> {
                    if (!validateSharedRuntime(token, domain)) return false;
                    boolean wasActive = runtime.craftingRuntime().active();
                    MachineRecipe completedRecipe = runtime.craftingRuntime().recipe();
                    runtime.craftingRuntime().finish();
                    boolean completedSuccessfully = wasActive && !runtime.craftingRuntime().active()
                            && runtime.craftingRuntime().failure() == null
                            && runtime.craftingRuntime().ledger().state().outputPaid();
                    // SharedIoCoordinator resolves starts submitted while committing finishes in this tick.
                    if (completedSuccessfully) {
                        normalRecipeThread.markRecipeFinished();
                        try {
                            tryStartNewRecipe();
                        } catch (RuntimeException exception) {
                            if (lifecycleEpoch == lifecycleEpoch() && !runtime.craftingRuntime().active()) {
                                recordNormalStartException(completedRecipe, exception);
                                normalRecipeThread.reportLastRecipeStartResult(StartResult.FAILED);
                            }
                        } finally {
                            boolean restarting = runtime.craftingRuntime().active() || hasPendingNormalRecipeStart();
                            completeSharedRuntime(wasActive, restarting, true);
                        }
                    } else {
                        completeSharedRuntime(wasActive, false, false);
                    }
                    return true;
                  },
                  () -> lifecycleEpoch == lifecycleEpoch() && validateSharedRuntime(token, domain),
                 () -> runtimeSnapshot().structure().version(),
                 () -> runtimeSnapshot().stateVersion(),
                 () -> notifyResourceAvailability(ResourceAvailabilityNotifier.Reason.OUTPUT_CAPACITY, null)
         ));
    }

    private boolean isCurrentSharedRuntime(StructureClaimRegistry.ResourceDomain domain) {
        return !redstonePaused && runtime.craftingRuntime().active() && runtime.craftingRuntime().versionsCurrent()
                && isCurrentSharedDomain(domain);
    }

    private boolean validateSharedRuntime(long token, @Nullable StructureClaimRegistry.ResourceDomain domain) {
        if (!sharedTickPending || pendingSharedTickToken != token) return false;
        if (redstonePaused) {
            clearSharedTickPending();
            return false;
        }
        if (isCurrentSharedRuntime(domain)) return true;
        if (pendingSharedTickDomain == null || pendingSharedTickDomain.equals(domain)) {
            if (runtime.craftingRuntime().active()) {
                if (runtime.craftingRuntime().versionsCurrent()) {
                    runtime.craftingRuntime().invalidate();
                    syncCraftingFailure();
                } else {
                    runtime.craftingRuntime().tick();
                    syncCraftingFailure();
                }
            }
            clearSharedTickPending();
            setActiveState(false);
            syncRuntimeStateIfChanged();
        }
        return false;
    }

    private void clearSharedTickPending() {
        sharedTickPending = false;
        pendingSharedTickDomain = null;
        pendingSharedTickToken = 0L;
    }

    private void completeSharedRuntime(boolean wasActive) {
        completeSharedRuntime(wasActive, false, wasActive && !runtime.craftingRuntime().active()
                && runtime.craftingRuntime().failure() == null && runtime.craftingRuntime().ledger().state().outputPaid());
    }

    private void completeSharedRuntime(boolean wasActive, boolean restarting, boolean completedSuccessfully) {
        clearSharedTickPending();
        syncCraftingFailure();
        if (completedSuccessfully || wasActive && !runtime.craftingRuntime().active()) {
            onNormalRecipeThreadFinished(restarting, completedSuccessfully);
        } else {
            if (!restarting) syncRuntimeStateIfChanged();
            setChanged();
        }
    }

    void playFinishSound() {
        if (!(level instanceof ServerLevel serverLevel)) return;
        Machine matchedMachine = runtime.currentStructureSnapshot().machine();
        if (matchedMachine == null) return;
        MachineRegistration registration = MachineDefinitions.getRegistration(matchedMachine.registryName());
        SoundEvent sound = registration == null ? null : MachineSoundRegistry.get(registration.finishSoundId());
        if (sound != null) {
            serverLevel.playSound(null, worldPosition, sound, SoundSource.BLOCKS, 1.0F, 1.0F);
        }
    }

    private boolean isCurrentSharedDomain(@Nullable StructureClaimRegistry.ResourceDomain domain) {
        return domain != null && domain.equals(resourceDomain());
    }

    private long currentCatalogVersion() {
        return RecipeRegistry.catalogForPool(currentRecipePoolId()).version();
    }

    public List<ResourceLocation> supportedRecipePoolIds() {
        Machine machine = runtime.recipeMachine();
        // Cache only the registry lookup; currentRecipePoolId still dispatches to mutable overrides.
        ResourceLocation machineId = machine == null ? null : machine.registryName();
        long version = MachineRegistry.recipePoolMappingVersion();
        if (immutableRecipePoolIds != null && poolMappingVersion == version && Objects.equals(poolMappingMachineId, machineId))
            return immutableRecipePoolIds;
        FactorySearchTrace.called(this, Method.resolveRecipePools);
        List<ResourceLocation> pools = MachineRegistry.recipePoolsForMachine(machineId);
        poolMappingMachineId = machineId;
        poolMappingVersion = version;
        if (immutableRecipePoolIds != pools) {
            immutableRecipePoolIds = pools;
            validatedRecipePoolId = null;
        }
        return pools;
    }

    public @Nullable ResourceLocation currentRecipePoolId() {
        FactorySearchTrace.called(this, Method.currentRecipePoolId);
        List<ResourceLocation> pools = supportedRecipePoolIds();
        if (pools.isEmpty()) {
            clearRecipePoolMembershipCache();
            return null;
        }
        if (pools == immutableRecipePoolIds && selectedRecipePoolId != null
                && selectedRecipePoolId.equals(validatedRecipePoolId)) return selectedRecipePoolId;
        if (selectedRecipePoolId == null || !pools.contains(selectedRecipePoolId)) {
            boolean poolChanged = selectedRecipePoolId != null;
            selectedRecipePoolId = pools.getFirst();
            if (poolChanged) discardWorkForRecipePoolChange();
            if (level != null && !level.isClientSide()) setChanged();
        }
        validatedRecipePoolId = pools == immutableRecipePoolIds ? selectedRecipePoolId : null;
        return selectedRecipePoolId;
    }

    private void clearRecipePoolMembershipCache() {
        immutableRecipePoolIds = null;
        validatedRecipePoolId = null;
    }

    public boolean selectRecipePool(ResourceLocation recipePoolId) {
        if (level == null || level.isClientSide() || !supportedRecipePoolIds().contains(recipePoolId)) return false;
        if (recipePoolId.equals(currentRecipePoolId())) return false;
        selectedRecipePoolId = recipePoolId;
        clearRecipePoolMembershipCache();
        discardWorkForRecipePoolChange();
        setChanged();
        broadcastStateIfChanged();
        return true;
    }

    private void discardWorkForRecipePoolChange() {
        if (level instanceof ServerLevel serverLevel) invalidateAsyncLifecycle(serverLevel);
        normalRecipeThread.discardForRecipePoolChange();
        runtime.factoryRuntime().discardForRecipePoolChange();
        clearPendingSharedStart();
        clearSharedTickPending();
        clearCandidateCache();
    }

    private boolean recipeBelongsToCurrentMachine(MachineRecipe recipe) {
        ResourceLocation recipePoolId = currentRecipePoolId();
        return recipePoolId != null && recipePoolId.equals(recipe.recipePoolId());
    }

    private void setActiveState(boolean activeState) {
        if (level == null || level.isClientSide() || isRemoved()) return;
        if (getBlockState().getValue(MachineControllerBlock.ACTIVE) != activeState) {
            level.setBlock(getBlockPos(), getBlockState().setValue(MachineControllerBlock.ACTIVE, activeState), 3);
            if (level instanceof ServerLevel serverLevel) StatusBlockCoordinator.get(serverLevel).target(worldPosition, activeState);
        }
    }

    public static void setClientLifecycleListeners(Consumer<MachineControllerBlockEntity> loaded,
                                                    Consumer<MachineControllerBlockEntity> removed) {
        clientLoadedListener = loaded;
        clientRemovedListener = removed;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        directSignalPosition.forgetChunk();
        chunkUnloaded = false;
        ControllerSyncEvents.onControllerLoaded(this);
        if (level != null && level.isClientSide()) clientLoadedListener.accept(this);
    }

    @Override
    public void setLevel(Level level) {
        boolean changedLevel = this.level != level;
        if (this.level != null && this.level != level) {
            runtime.clearHookInstances();
            if (this.level instanceof ServerLevel serverLevel) invalidateAsyncLifecycle(serverLevel);
            ControllerSyncEvents.forgetController(this);
            trackingObservers.clear();
            menuObservers.clear();
            stateReceivers.clear();
            clientStateBaseline = false;
        }
        super.setLevel(level);
        if (changedLevel) {
            directSignalPosition.forgetChunk();
            orientationCheckedState = null;
            cachedStructureClaimRegistry = null;
            clearRecipePoolMembershipCache();
        }
    }

    @Override
    public void setRemoved() {
        directSignalPosition.forgetChunk();
        runtime.clearHookInstances();
        if (level != null && !level.isClientSide()) releaseStressContributions();
        if (level instanceof ServerLevel serverLevel) invalidateAsyncLifecycle(serverLevel);
        ControllerSyncEvents.forgetController(this);
        trackingObservers.clear();
        menuObservers.clear();
        stateReceivers.clear();
        clientStateBaseline = false;
        invalidateStructureScan(StructureMatcher.InvalidationReason.REMOVED);
        ACTIVE_STRUCTURE_SCANS.remove(this);
        unregisterFormedController();
        if (level != null && !level.isClientSide()) cancelBuildTask();
        structureCheckIntervalOverrideForTesting = null;
        structureScanBatchesOverrideForTesting = null;
        buildBlocksPerTickOverrideForTesting = null;
        super.setRemoved();
        if (level != null && level.isClientSide()) clientRemovedListener.accept(this);
        if (level != null && !level.isClientSide() && !chunkUnloaded) resetMachine(true, false);
        cachedStructureClaimRegistry = null;
        clearRecipePoolMembershipCache();
    }

    @Override
    public void onChunkUnloaded() {
        directSignalPosition.forgetChunk();
        runtime.clearHookInstances();
        if (level != null && !level.isClientSide()) releaseStressContributions();
        if (level instanceof ServerLevel serverLevel) {
            StatusBlockCoordinator.get(serverLevel).remove(worldPosition);
            invalidateAsyncLifecycle(serverLevel);
        }
        ControllerSyncEvents.forgetController(this);
        trackingObservers.clear();
        menuObservers.clear();
        stateReceivers.clear();
        clientStateBaseline = false;
        if (level != null && level.isClientSide()) clientRemovedListener.accept(this);
        chunkUnloaded = true;
        if (structureWorkSnapshot().scan() != null) {
            invalidateStructureScan(StructureMatcher.InvalidationReason.UNLOADED);
            clearStructureScan();
        }
        cachedStructureClaimRegistry = null;
        clearRecipePoolMembershipCache();
    }

    void bindDefaultMachine() {
        bindDefaultMachine(machineIdFromState(getBlockState()));
    }

    void bindDefaultMachine(ResourceLocation machineId) {
        Machine resolved = MachineRegistry.effectiveSnapshot().get(machineId);
        if (resolved == null) {
            for (Machine candidate : MachineRegistry.effectiveSnapshot().values()) {
                if (candidate.controller().id().equals(machineId)) {
                    resolved = candidate;
                    break;
                }
            }
        }
        setMachine(resolved);
    }

    public List<MachineRecipe> recipesForMachine() {
        FactorySearchTrace.called(this, Method.recipesForMachine);
        Machine machine = runtime.recipeMachine();
        ResourceLocation machineId = machine == null ? null : machine.registryName();
        ResourceLocation recipePoolId = currentRecipePoolId();
        if (machineId == null || recipePoolId == null) return List.of();
        MachineRecipeCatalog catalog = RecipeRegistry.catalogForPool(recipePoolId);
        if (machineId.equals(cachedCandidatesMachineId)
                && recipePoolId.equals(cachedCandidatesRecipePoolId)
                && cachedCandidatesCatalogVersion == catalog.version()) {
            return cachedCandidates;
        }
        cachedCandidatesMachineId = machineId;
        cachedCandidatesRecipePoolId = recipePoolId;
        cachedCandidatesCatalogVersion = catalog.version();
        cachedCandidates = catalog.recipes();
        return cachedCandidates;
    }

    public boolean patternOutputsMatch(MachineRecipe recipe, ControllerRuntimeSnapshot snapshot,
                                        List<MachineOutput> patternOutputs) {
        return patternOutputsMatch(runtime.craftingRuntime().runtimeMachineOutputs(recipe, snapshot), patternOutputs);
    }

    public static boolean patternOutputsMatch(List<MachineOutput> actual, List<MachineOutput> hints) {
        if (hints.isEmpty()) return actual.isEmpty();
        return hints.stream().allMatch(hint -> actual.stream().anyMatch(hint::matchesPatternResource));
    }

    private void clearCandidateCache() {
        cachedCandidatesMachineId = null;
        cachedCandidatesRecipePoolId = null;
        cachedCandidatesCatalogVersion = Long.MIN_VALUE;
        cachedCandidates = List.of();
    }

    @Override
    protected void saveAdditional(CompoundTag output, HolderLookup.Provider registries) {
        ensureFactoryRuntimeLoaded();
        super.saveAdditional(output, registries);
        output.putBoolean("full_input_isolation", fullyInputIsolated);
        output.putInt("matched_structure_stage", runtimeSnapshot().structure().matchedStage());
        output.putLong("structure_runtime_version", runtimeSnapshot().structure().version());
        ListTag levels = new ListTag();
        for (MachineLevel foundLevel : runtimeSnapshot().foundLevels().values()) {
            levels.add(StringTag.valueOf(foundLevel.id().toString()));
        }
        output.put("found_levels", levels);
        CompoundTag craftingRuntimeOutput = new CompoundTag();
        if (pendingCraftingRuntimeInput != null) craftingRuntimeOutput = pendingCraftingRuntimeInput.copy();
        else runtime.craftingRuntime().save(craftingRuntimeOutput, registries);
        output.put("crafting_runtime", craftingRuntimeOutput);
        CompoundTag patternMemory = new CompoundTag();
        if (pendingNormalPatternMemory != null) patternMemory = pendingNormalPatternMemory.copy();
        else normalRecipeThread.savePatternMemory(patternMemory, registries);
        output.put("normal_pattern_memory", patternMemory);
        if (selectedRecipePoolId != null) output.putString("selected_recipe_pool", selectedRecipePoolId.toString());
        if (pendingFactoryRuntimeInput != null || hasFactoryController() || runtime.factoryRuntime().laneCount() > 0) {
            CompoundTag factoryRuntimeOutput = new CompoundTag();
            if (pendingFactoryRuntimeInput != null) factoryRuntimeOutput = pendingFactoryRuntimeInput.copy();
            else runtime.factoryRuntime().save(factoryRuntimeOutput, registries);
            output.put("factory_runtime", factoryRuntimeOutput);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag input, HolderLookup.Provider registries) {
        clearRecipePoolMembershipCache();
        super.loadAdditional(input, registries);
        runtimeTopologyReady = false;
        loadingRuntime = true;
        fullyInputIsolated = input.getBoolean("full_input_isolation");
        componentRuntime().refreshInputRouting(fullyInputIsolated);
        try {
            CompoundTag factoryRuntimeInput = input.getCompound("factory_runtime");
            StructureSnapshot currentStructure = runtimeSnapshot().structure();
            runtime.publishStructureState(currentStructure.structureAreaLoaded(), currentStructure.formed(),
                    currentStructure.configuredMachine(), Math.max(0, input.getInt("matched_structure_stage")));
            runtime.requestStructureCheck();
            redstonePaused = false;
            selectedRecipePoolId = ResourceLocation.tryParse(input.getString("selected_recipe_pool"));
            normalRecipeThread.loadPatternMemory(new CompoundTag(), registries);
            pendingNormalPatternMemory = input.getCompound("normal_pattern_memory").copy();
            runtime.craftingRuntime().invalidate();
            Map<ResourceLocation, MachineLevel> restoredLevels = new LinkedHashMap<>();
            ListTag foundLevelInputs = input.getList("found_levels", Tag.TAG_STRING);
            for (int index = 0; index < foundLevelInputs.size(); index++) {
                MachineLevel foundLevel = MachineLevelRegistry.getLevel(ResourceLocation.parse(foundLevelInputs.getString(index)));
                if (foundLevel != null) restoredLevels.put(foundLevel.typeId(), foundLevel);
            }
            ControllerRuntimeSnapshot current = runtimeSnapshot();
            runtime.publishComponentState(runtime.components(), current.foundModifiers(), restoredLevels,
                    current.linkedPortPositions());
            lastFailure = null;
            pendingFactoryRuntimeInput = null;
            if ((factoryRuntimeInput.contains("lane_count") ? factoryRuntimeInput.getInt("lane_count") : -1) >= 0) {
                pendingFactoryRuntimeInput = factoryRuntimeInput;
            }
            pendingCraftingRuntimeInput = input.getCompound("crafting_runtime");
            pendingRuntimeRequiresTopology = CraftingRuntime.requiresTopologyForLoad(pendingCraftingRuntimeInput);
            if (pendingFactoryRuntimeInput != null && !pendingRuntimeRequiresTopology) {
                for (String key : pendingFactoryRuntimeInput.getAllKeys()) {
                    if (key.startsWith("lane_") && CraftingRuntime.requiresTopologyForLoad(
                            pendingFactoryRuntimeInput.getCompound(key).getCompound("runtime"))) {
                        pendingRuntimeRequiresTopology = true;
                        break;
                    }
                }
            }
            pendingRuntimeRegistries = registries;
            ensureFactoryRuntimeLoaded();
            runtime.requestStructureCheck();
            runtime.restoreStructureVersion(input.getLong("structure_runtime_version"));
        } finally {
            loadingRuntime = false;
            publishRuntimeState();
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
