package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilityHost;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.CapabilityRequest;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.api.capability.facet.TickFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.storage.LongValueStorage;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickContext;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickPhase;
import cn.howxu.mmcr.api.capability.tick.CapabilityTickResult;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.capability.EnergyHatchCapability;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.fml.config.IConfigSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Controlled root notifications and phase cancellation, without natural ticks or sleeps.
 * @author howxu <dev@howxu.cn>
 */
class RuntimeAttemptReentrancyTest {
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
    }

    @AfterEach
    void cleanup() throws Exception {
        try {
            ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
            RecipeRegistry.clearForTesting();
        } finally {
            if (serverThreadScope != null) serverThreadScope.close();
        }
    }

    @ParameterizedTest
    @EnumSource(MachineWorkMode.class)
    void phase_plan_or_operation_cancellation_stops_old_work_and_rolls_back_phase(MachineWorkMode mode) {
        ConfigTestSupport.setMachineWorkMode(mode);
        for (CapabilityTickPhase phase : List.of(CapabilityTickPhase.BEFORE_RECIPE, CapabilityTickPhase.AFTER_INPUTS,
                CapabilityTickPhase.AFTER_RECIPE)) {
            for (boolean inOperation : List.of(false, true)) {
                for (Cancellation cancellation : Cancellation.values()) {
                    AtomicReference<CraftingRuntime> owner = new AtomicReference<>();
                    LongValueStorage energy = storage(null);
                    LongValueStorage phaseResource = storage(null);
                    List<String> trace = new ArrayList<>();
                    TickCapability first = new TickCapability(context -> {
                        trace.add("first:" + context.phase());
                        if (context.phase() != phase) return CapabilityTickResult.empty();
                        if (!inOperation) cancellation.apply(owner.get());
                        return new CapabilityTickResult(List.of(transaction -> {
                            trace.add("firstOperation");
                            phaseResource.extract(3L, transaction);
                            if (inOperation) cancellation.apply(owner.get());
                            return CapabilityResult.successful();
                        }), null, false);
                    });
                    TickCapability second = new TickCapability(context -> {
                        trace.add("second:" + context.phase());
                        if (context.phase() != phase) return CapabilityTickResult.empty();
                        return new CapabilityTickResult(List.of(transaction -> {
                            trace.add("secondOperation");
                            phaseResource.extract(4L, transaction);
                            return CapabilityResult.successful();
                        }), null, false);
                    });
                    CraftingRuntime runtime = runtime(energy, List.of(first, second));
                    owner.set(runtime);
                    MachineRecipe recipe = recipe("attempt_cancel_" + phase.ordinal() + "_" + inOperation + "_"
                            + cancellation.ordinal(), 5);
                    RecipeRegistry.registerStatic(recipe);
                    RuntimeTestFixtures.submit(runtime, recipe, 1L);
                    RecipeCommitLedger payment = runtime.ledger();
                    long before = energy.amount();
                    long paid = payment.state().paidAttempts();
                    LevelStub.setGameTime(runtime.controller().getLevel(), 1L);
                    runtime.processTick(() -> {});

                    assertThat(trace).doesNotContain("secondOperation");
                    if (inOperation) assertThat(trace).contains("second:" + phase, "firstOperation");
                    else assertThat(trace).doesNotContain("second:" + phase, "firstOperation");
                    if (phase != CapabilityTickPhase.AFTER_RECIPE) {
                        assertThat(trace).doesNotContain("first:" + CapabilityTickPhase.AFTER_RECIPE);
                    }
                    assertThat(phaseResource.amount()).isEqualTo(100L);
                    boolean ordinaryPaid = phase != CapabilityTickPhase.BEFORE_RECIPE;
                    assertThat(energy.amount()).isEqualTo(before - (ordinaryPaid ? 7L : 0L));
                    assertThat(payment.state().paidAttempts()).isEqualTo(paid + (ordinaryPaid ? 1L : 0L));
                    if (cancellation != Cancellation.INVALIDATE) {
                        // AFTER_RECIPE follows the ordinary nonfinal grant; cancelling it cannot undo that grant.
                        assertThat(runtime.tickCount()).isEqualTo(phase == CapabilityTickPhase.AFTER_RECIPE ? 1 : 0);
                        if (ordinaryPaid && phase == CapabilityTickPhase.AFTER_INPUTS) {
                            assertThat(payment.state().phase()).isEqualTo(RecipeCommitLedger.Phase.RESOURCE_PAID);
                            CompoundTag saved = save(runtime);
                            var restored = new CraftingRuntime(runtime.controller(), runtime.controller().componentRuntime());
                            restored.load(TagValueInput.create(ProblemReporter.DISCARDING, LOOKUP, saved), null);
                            assertThat(restored.ledger().state().phase()).isEqualTo(RecipeCommitLedger.Phase.ERROR_PAUSED);
                            restored.resume();
                            restored.processTick(() -> {});
                            assertThat(energy.amount()).isEqualTo(before - 7L);
                            assertThat(restored.tickCount()).isZero();
                        }
                    }
                    if (cancellation == Cancellation.PAUSE) assertThat(runtime.snapshot().status().isPaused()).isTrue();
                    runtime.processTick(() -> {});
                    assertThat(energy.amount()).isEqualTo(before - (ordinaryPaid ? 7L : 0L));
                }
            }
        }
    }

    private static CraftingRuntime runtime(LongValueStorage energy, List<MachineCapability> facets) {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MACHINE);
        List<MachineCapability> capabilities = new ArrayList<>();
        capabilities.add(new EnergyHatchCapability(energy, IOType.INPUT));
        capabilities.addAll(facets);
        var block = RuntimeTestFixtures.energyInput(BlockPos.ZERO);
        TestCapabilityHost host = new TestCapabilityHost(block, capabilities);
        controller.componentRuntime().replaceComponents(List.of(new ProcessingComponent(null, host,
                BlockPos.ZERO, BlockPos.ZERO, (String) null)));
        controller.setFormed(true);
        return new CraftingRuntime(controller, controller.componentRuntime());
    }

    private static LongValueStorage storage(Runnable notification) {
        var storage = new LongValueStorage(100L, 100L, notification);
        storage.setAmount(100L);
        return storage;
    }

    private static MachineRecipe recipe(String name, int duration) {
        return RecipeTestSupport.create(MMCR.id(name), MACHINE, duration, List.of(new EnergyRequirement(7L)), List.of());
    }

    private static CompoundTag save(CraftingRuntime runtime) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, LOOKUP);
        runtime.save(output);
        return output.buildResult();
    }

    /** @author howxu <dev@howxu.cn> */
    private enum Cancellation {
        INVALIDATE, PAUSE;

        void apply(CraftingRuntime runtime) {
            switch (this) {
                case INVALIDATE -> runtime.invalidate();
                case PAUSE -> runtime.pause();

            }
        }
    }

    /** @author howxu <dev@howxu.cn> */
    private record TickCapability(Function<CapabilityTickContext, CapabilityTickResult> planner)
            implements MachineCapability, TickFacet {
        public CapabilityType type() { return new CapabilityType(MMCR.id("attempt_tick")); }
        public CapabilityDirections directions() { return CapabilityDirections.input(); }
        public CapabilityView view() {
            return new CapabilityView() {
                public CapabilityType type() { return TickCapability.this.type(); }
                public CapabilityDirections directions() { return TickCapability.this.directions(); }
                public Set<Class<? extends CapabilityFacet>> facets() { return Set.of(TickFacet.class); }
            };
        }
        public CapabilityOperation prepare(CapabilityRequest request) { return transaction -> CapabilityResult.successful(); }
        public CapabilityTickResult plan(CapabilityTickContext context) { return planner.apply(context); }
    }

    /** @author howxu <dev@howxu.cn> */
    private static final class TestCapabilityHost extends BlockEntity implements CapabilityHost {
        private final CapabilitySnapshot snapshot;

        private TestCapabilityHost(BlockEntity block, List<MachineCapability> capabilities) {
            super(block.getType(), block.getBlockPos(), block.getBlockState());
            snapshot = new CapabilitySnapshot(capabilities);
        }

        public CapabilitySnapshot capabilitySnapshot() { return snapshot; }
    }
}
