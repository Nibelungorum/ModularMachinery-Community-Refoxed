package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilityHost;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.CapabilityRequest;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.storage.LongValueStorage;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.compat.appliedflux.loaded.capability.FluxEnergyInputCapability;
import cn.howxu.mmcr.compat.appliedflux.loaded.storage.FluxEnergyBuffer;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.capability.EnergyHatchCapability;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import com.electronwill.nightconfig.core.CommentedConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Real Flux transaction boundaries exercised through runtime payment, persistence and installed grants.
 * @author howxu <dev@howxu.cn>
 */
class FluxRuntimeBoundaryTest {
    private static final Identifier MACHINE = MMCR.id("test_cube");
    private static final HolderLookup.Provider LOOKUP = HolderLookup.Provider.create(Stream.empty());
    private ServerThreadTestScope serverThreadScope;

    @BeforeAll
    static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
        CommentedConfig config = CommentedConfig.inMemory();
        ServerConfig.SPEC.correct(config);
        var constructor = Class.forName("net.neoforged.fml.config.LoadedConfig").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        ServerConfig.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) constructor.newInstance(config, null, null));
    }

    @BeforeEach
    void installServerThread() throws Exception {
        serverThreadScope = ServerThreadTestScope.open();
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
    }

    @AfterEach
    void cleanup() throws Exception {
        try {
            RecipeRegistry.clearForTesting();
            ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
        } finally {
            if (serverThreadScope != null) serverThreadScope.close();
        }
    }

    @ParameterizedTest
    @CsvSource({"false,SYNC", "true,SYNC", "false,SEMI_SYNC", "true,SEMI_SYNC", "false,ASYNC", "true,ASYNC"})
    void single_prefetch_rejected_or_partial_debit_rolls_back_and_cannot_replay(boolean partial, MachineWorkMode mode) {
        ConfigTestSupport.setMachineWorkMode(mode);
        Fixture fixture = new Fixture(3);
        ObservedFlux energy = new ObservedFlux("single", 15L);
        startSinglePrefetch(fixture, energy, 3);
        if (partial) energy.consumeLimit = 2L;
        else energy.rejectConsumption = true;

        assertThat(fixture.attempt()).isFalse();

        assertThat(fixture.runtime.tickCount()).isZero();
        assertThat(fixture.runtime.failure().reason()).isEqualTo(BuiltinFailureReasons.MISSING_ENERGY);
        assertThat(allocations(save(fixture.runtime))).containsEntry("single", 15L);
        assertThat(energy.buffer.amount()).isEqualTo(15L);
        assertThat(fixture.runtime.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
        CraftingRuntime restored = new CraftingRuntime(fixture.controller, fixture.controller.componentRuntime());
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, LOOKUP, save(fixture.runtime)), null);
        restored.processTick(() -> {});
        restored.finish();
        assertThat(restored.tickCount()).isZero();
        assertThat(energy.consumeCalls).isEqualTo(1);
        assertThat(energy.buffer.amount()).isEqualTo(15L);
        restored.invalidate();
        assertThat(energy.buffer.reserved()).isZero();
        assertThat(energy.buffer.idleExcess()).isEqualTo(15L);
    }

    private static void startSinglePrefetch(Fixture fixture, ObservedFlux energy, int duration) {
        List<ProcessingComponent> components = new ArrayList<>(fixture.controller.componentRuntime().components());
        components.removeIf(component -> component.getContainer() instanceof TestCapabilityHost);
        components.add(new ProcessingComponent(null, new TestCapabilityHost(List.of(energy)),
                BlockPos.ZERO, BlockPos.ZERO, (String) null));
        fixture.controller.componentRuntime().replaceComponents(components);
        RuntimeTestFixtures.republish(fixture.controller);
        MachineRecipe recipe = RecipeTestSupport.create(MMCR.id("single_prefetch_boundary"), MACHINE, duration,
                List.of(new EnergyRequirement(5L)), List.of(new ItemStack(Items.IRON_NUGGET)));
        RecipeRegistry.registerStatic(recipe);
        RuntimeTestFixtures.submit(fixture.runtime, recipe, 1L);
        assertThat(fixture.runtime.active()).isTrue();
        assertThat(allocations(save(fixture.runtime))).containsExactly(Map.entry("single", 5L * duration));
    }

    @ParameterizedTest
    @CsvSource({"1,SYNC", "2,SYNC", "1,SEMI_SYNC", "2,SEMI_SYNC", "1,ASYNC", "2,ASYNC"})
    void ordinary_notification_save_throw_keeps_reservation_unconsumed_and_blocks_grant_and_finish(
            int duration, MachineWorkMode mode) {
        ConfigTestSupport.setMachineWorkMode(mode);
        Fixture fixture = new Fixture(duration);
        assertThat(fixture.start(false)).isTrue();
        AtomicReference<CompoundTag> saved = new AtomicReference<>();
        fixture.ordinaryNotification.set(() -> {
            saved.set(fixture.saveAll());
            throw new IllegalStateException("ordinary notification");
        });


        assertThat(fixture.attempt()).isFalse();
        fixture.assertPaidWithoutGrant(duration == 1);
        assertThat(fixture.ordinary.amount()).isEqualTo(7L);
        fixture.assertReservations(2L * duration, 3L * duration);
        assertThat(fixture.first.consumeCalls).isZero();
        assertThat(fixture.second.consumeCalls).isZero();
        assertThat(saved.get().getCompoundOrEmpty("runtime").getCompoundOrEmpty("execution_commit")
                .getStringOr("phase", "")).isEqualTo("RESOURCE_PAID");
        fixture.assertNoReplay(fixture.runtime);
        CraftingRuntime restored = fixture.restore(saved.get());
        fixture.assertNoReplay(restored);
        assertThat(fixture.attempt()).isFalse();
        restored.invalidate();
        fixture.assertReleased(2L * duration, 3L * duration);
    }

    @ParameterizedTest
    @CsvSource({"1,SYNC", "2,SYNC", "1,SEMI_SYNC", "2,SEMI_SYNC", "1,ASYNC", "2,ASYNC"})
    void reservation_rejection_rolls_back_all_keys_but_retains_ordinary_payment(int duration, MachineWorkMode mode) {
        ConfigTestSupport.setMachineWorkMode(mode);
        Fixture fixture = new Fixture(duration);
        assertThat(fixture.start(false)).isTrue();
        fixture.second.rejectConsumption = true;


        assertThat(fixture.attempt()).isFalse();
        fixture.assertPaidWithoutGrant(duration == 1);
        assertThat(fixture.ordinary.amount()).isEqualTo(7L);
        fixture.assertReservations(2L * duration, 3L * duration);
        assertThat(fixture.first.consumeCalls).isEqualTo(1);
        assertThat(fixture.second.consumeCalls).isEqualTo(1);
        fixture.second.rejectConsumption = false;
        fixture.assertNoReplay(fixture.runtime);
        CraftingRuntime restored = fixture.restore(fixture.saveAll());
        fixture.assertNoReplay(restored);
        assertThat(fixture.attempt()).isFalse();
        restored.invalidate();
        fixture.assertReleased(2L * duration, 3L * duration);
    }

    @ParameterizedTest
    @CsvSource({"1,SYNC", "2,SYNC", "1,SEMI_SYNC", "2,SEMI_SYNC", "1,ASYNC", "2,ASYNC"})
    void reservation_notification_save_throw_persists_consumed_keys_without_grant_or_replay(
            int duration, MachineWorkMode mode) {
        ConfigTestSupport.setMachineWorkMode(mode);
        Fixture fixture = new Fixture(duration);
        assertThat(fixture.start(false)).isTrue();
        AtomicReference<CompoundTag> saved = new AtomicReference<>();
        fixture.second.notification.set(() -> {
            saved.set(fixture.saveAll());
            throw new IllegalStateException("reservation notification");
        });




        assertThat(fixture.attempt()).isFalse();
        fixture.assertPaidWithoutGrant(duration == 1);
        long secondRemaining = 5L * (duration - 1L);
        assertThat(fixture.ordinary.amount()).isEqualTo(7L);
        fixture.assertReservations(0L, secondRemaining);
        assertThat(fixture.first.consumeCalls).isEqualTo(1);
        assertThat(fixture.second.consumeCalls).isEqualTo(1);
        CompoundTag runtimeSave = saved.get().getCompoundOrEmpty("runtime");
        assertThat(allocations(runtimeSave)).isEqualTo(Map.of("first", 0L, "second", secondRemaining));
        assertThat(runtimeSave.getCompoundOrEmpty("execution_commit").getStringOr("phase", ""))
                .isEqualTo("RESOURCE_PAID");
        fixture.assertNoReplay(fixture.runtime);
        CraftingRuntime restored = fixture.restore(saved.get());
        fixture.assertNoReplay(restored);
        assertThat(fixture.attempt()).isFalse();

        restored.invalidate();
        fixture.assertReleased(0L, secondRemaining);
        assertThat(fixture.first.releaseCalls).isZero();
        assertThat(fixture.second.releaseCalls).isEqualTo(duration == 1 ? 0 : 1);
    }

    private static CompoundTag save(CraftingRuntime runtime) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, LOOKUP);
        runtime.save(output);
        return output.buildResult();
    }

    private static Map<String, Long> allocations(CompoundTag saved) {
        Map<String, Long> result = new LinkedHashMap<>();
        var entries = saved.getCompoundOrEmpty("recipe").getCompoundOrEmpty("data")
                .getListOrEmpty("prefetched_energy_allocations");
        for (int index = 0; index < entries.size(); index++) {
            CompoundTag allocation = entries.getCompoundOrEmpty(index);
            result.put(allocation.getStringOr("key", ""), allocation.getLongOr("amount", -1L));
        }
        return result;
    }

    /** Typed hosts keep real capability facets and storage identities at the runtime boundary.
     * @author howxu <dev@howxu.cn>
     */
    private static final class Fixture {
        private final AtomicReference<Runnable> ordinaryNotification = new AtomicReference<>();
        private final LongValueStorage ordinary = new LongValueStorage(100L, 100L,
                () -> notifyOnce(ordinaryNotification));
        private final ObservedFlux first;
        private final ObservedFlux second;
        private final ItemOutputBusBlockEntity output = RuntimeTestFixtures.itemOutput(new BlockPos(3, 0, 0));
        private final MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MACHINE, output);
        private final CraftingRuntime runtime;
        private final MachineRecipe recipe;

        private Fixture(int duration) {
            first = new ObservedFlux("first", 2L * duration);
            second = new ObservedFlux("second", 3L * duration);
            var components = new ArrayList<>(controller.componentRuntime().components());
            components.add(new ProcessingComponent(null, new TestCapabilityHost(List.of(first, second,
                    new EnergyHatchCapability(ordinary, IOType.OUTPUT))), BlockPos.ZERO, BlockPos.ZERO, (String) null));
            controller.componentRuntime().replaceComponents(components);
            controller.setFormed(true);
            runtime = RuntimeTestFixtures.craftingRuntime(controller);
            recipe = RecipeTestSupport.create(MMCR.id("flux_boundary_" + duration), MACHINE, duration,
                    List.of(new EnergyRequirement(2L), new EnergyRequirement(3L),
                            new EnergyRequirement(RecipeModifier.IOType.OUTPUT, 7L)),
                    List.of(new ItemStack(Items.IRON_NUGGET)));
            RecipeRegistry.registerStatic(recipe);
        }

        private boolean start(boolean pattern) {
            if (!pattern) {
                RuntimeTestFixtures.submit(runtime, recipe, 1L);
                return runtime.active();
            }
            var prepared = runtime.preparePatternStart(recipe, 1L, List.of());
            assertThat(prepared).isNotNull();
            assertThat(runtime.reservePatternStart()).isTrue();
            return runtime.commitPatternStart(prepared);
        }

        private boolean attempt() {
            int before = runtime.tickCount();
            runtime.processTick(() -> {});
            return runtime.tickCount() != before;
        }

        private void assertPaidWithoutGrant(boolean finalTick) {
            assertThat(runtime.tickCount()).isZero();
            assertThat(runtime.finishPending()).isFalse();
            assertThat(runtime.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
            assertThat(runtime.ledger().state().paidAttempts()).isEqualTo(2L);
            assertThat(runtime.ledger().state().finalTickPaid()).isEqualTo(finalTick);
            assertThat(runtime.ledger().state().outputPaid()).isFalse();
        }

        private void assertReservations(long firstAmount, long secondAmount) {
            assertThat(first.buffer.amount()).isEqualTo(firstAmount);
            assertThat(first.buffer.reserved()).isEqualTo(firstAmount);
            assertThat(second.buffer.amount()).isEqualTo(secondAmount);
            assertThat(second.buffer.reserved()).isEqualTo(secondAmount);
            assertThat(allocations(save(runtime))).isEqualTo(Map.of("first", firstAmount, "second", secondAmount));
        }

        private void assertReleased(long firstAmount, long secondAmount) {
            assertThat(first.buffer.reserved()).isZero();
            assertThat(second.buffer.reserved()).isZero();
            assertThat(first.buffer.amount()).isEqualTo(firstAmount);
            assertThat(first.buffer.idleExcess()).isEqualTo(firstAmount);
            assertThat(second.buffer.amount()).isEqualTo(secondAmount);
            assertThat(second.buffer.idleExcess()).isEqualTo(secondAmount);
            assertThat(first.released).isEqualTo(firstAmount);
            assertThat(second.released).isEqualTo(secondAmount);
        }

        private void assertNoReplay(CraftingRuntime owner) {
            var paid = owner.ledger().state();
            long ordinaryAmount = ordinary.amount();
            long firstAmount = first.buffer.amount();
            long secondAmount = second.buffer.amount();
            int firstCalls = first.consumeCalls;
            int secondCalls = second.consumeCalls;
            assertThat(owner.active()).isTrue();
            assertThat(paid.phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
            owner.resume();
            LevelStub.setGameTime(controller.getLevel(), 2L);
            owner.processTick(() -> {});
            owner.finish();
            assertThat(owner.tickCount()).isZero();
            assertThat(owner.finishPending()).isFalse();
            assertThat(owner.ledger().state()).isEqualTo(paid);
            assertThat(ordinary.amount()).isEqualTo(ordinaryAmount);
            assertThat(first.buffer.amount()).isEqualTo(firstAmount);
            assertThat(second.buffer.amount()).isEqualTo(secondAmount);
            assertThat(first.consumeCalls).isEqualTo(firstCalls);
            assertThat(second.consumeCalls).isEqualTo(secondCalls);
            assertThat(output.itemStorage().amount(0)).isZero();
            assertThat(first.networkCommits).isEqualTo(1);
            assertThat(second.networkCommits).isEqualTo(1);
        }

        private CompoundTag saveAll() {
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, LOOKUP);
            runtime.save(output.child("runtime"));
            first.delegate.save(output.child("first"));
            second.delegate.save(output.child("second"));
            output.putLong("ordinary", ordinary.amount());
            return output.buildResult();
        }

        private CraftingRuntime restore(CompoundTag saved) {
            var input = TagValueInput.create(ProblemReporter.DISCARDING, LOOKUP, saved);
            first.delegate.load(input.childOrEmpty("first"));
            second.delegate.load(input.childOrEmpty("second"));
            ordinary.setAmount(input.getLongOr("ordinary", -1L));
            var restored = new CraftingRuntime(controller, controller.componentRuntime());
            restored.load(input.childOrEmpty("runtime"), null);
            assertThat(restored.active()).isTrue();
            assertThat(allocations(save(restored))).isEqualTo(allocations(saved.getCompoundOrEmpty("runtime")));
            return restored;
        }
    }

    private static void notifyOnce(AtomicReference<Runnable> notification) {
        Runnable action = notification.getAndSet(null);
        if (action != null) action.run();
    }

    /** Observes calls, constrains exact network planning, and injects rejection after a real local extraction.
     * @author howxu <dev@howxu.cn>
     */
    private static final class ObservedFlux implements MachineCapability, RecipeEnergyPrefetchFacet {
        private final AtomicReference<Runnable> notification = new AtomicReference<>();
        private final FluxEnergyBuffer buffer = new FluxEnergyBuffer(() -> notifyOnce(notification));
        private final LongValueStorage network = new LongValueStorage(100L, 100L, null);
        private final FluxEnergyInputCapability delegate;
        private final FluxEnergyInputCapability missing = new FluxEnergyInputCapability(new FluxEnergyBuffer(), "missing");
        private int networkCommits;
        private int planCalls;
        private int consumeCalls;
        private int releaseCalls;
        private long released;
        private boolean rejectConsumption;
        private boolean missingPrefetchResult;
        private boolean missingConsumptionResult;
        private long consumeLimit = Long.MAX_VALUE;

        private ObservedFlux(String key, long exactAmount) {
            network.setAmount(100L);
            delegate = new FluxEnergyInputCapability(buffer, key, requested -> {
                if (requested != exactAmount) return Optional.empty();
                return Optional.of(transaction -> {
                    networkCommits++;
                    assertThat(network.extract(requested, transaction)).isEqualTo(requested);
                    return CapabilityResult.successful();
                });
            });
        }

        @Override public CapabilityType type() { return delegate.type(); }
        @Override public CapabilityDirections directions() { return delegate.directions(); }
        @Override public CapabilityView view() { return delegate.view(); }
        @Override public CapabilityOperation prepare(CapabilityRequest request) { return delegate.prepare(request); }
        @Override public <F extends CapabilityFacet> Optional<F> facet(Class<F> type) {
            return type == RecipeEnergyPrefetchFacet.class ? Optional.of(type.cast(this)) : delegate.facet(type);
        }
        @Override public String reservationKey() { return delegate.reservationKey(); }
        @Override public Optional<PrefetchPlan> planPrefetch(long amount) {
            planCalls++;
            return missingPrefetchResult ? Optional.of(new PrefetchPlan(amount, transaction -> null))
                    : delegate.planPrefetch(amount);
        }
        @Override public void restoreReservation(long amount) { delegate.restoreReservation(amount); }
        @Override public long releaseReservation(long amount) {
            releaseCalls++;
            long result = delegate.releaseReservation(amount);
            released += result;
            return result;
        }
        @Override public CapabilityResult consumeReservation(long amount, TransactionContext transaction) {
            consumeCalls++;
            if (missingConsumptionResult) return null;
            long debited = Math.min(amount, consumeLimit);
            CapabilityResult result = delegate.consumeReservation(debited, transaction);
            return result.success() && (rejectConsumption || debited < amount)
                    ? missing.consumeReservation(1L, transaction) : result;
        }
    }

    /** Concrete BE host accepted by the same ProcessingComponent path as ports.
     * @author howxu <dev@howxu.cn>
     */
    private static final class TestCapabilityHost extends BlockEntity implements CapabilityHost {
        private final CapabilitySnapshot capabilities;

        private TestCapabilityHost(List<MachineCapability> capabilities) {
            this(RuntimeTestFixtures.energyInput(BlockPos.ZERO), capabilities);
        }

        private TestCapabilityHost(BlockEntity entity, List<MachineCapability> capabilities) {
            super(entity.getType(), entity.getBlockPos(), entity.getBlockState());
            this.capabilities = new CapabilitySnapshot(capabilities);
        }

        @Override public CapabilitySnapshot capabilitySnapshot() { return capabilities; }
    }
}
