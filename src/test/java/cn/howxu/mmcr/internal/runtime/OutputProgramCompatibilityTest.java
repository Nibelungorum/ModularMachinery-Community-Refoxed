package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.definition.RecipeStartContext;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.OutputType;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.craftingRuntime;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** Registered addon outputs at admission, the final paid tick and whole-batch delivery.
 * @author howxu <dev@howxu.cn>
 */
class OutputProgramCompatibilityTest {
    private ServerThreadTestScope thread;
    private OutputRegistry.TestScope outputs;
    private Map<Identifier, MachineRecipe> previous;
    private RecipeTestMachine cell;
    private CraftingRuntime lane;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }
    @BeforeEach void prepare() throws Exception {
        thread = ServerThreadTestScope.open();
        previous = RecipeRegistry.dynamicSnapshot();
        outputs = OutputRegistry.openTestScope();
        OutputRegistry.register(CodecOutput.TYPE);
        OutputRegistry.register(AdaptedOutput.TYPE);
    }
    @AfterEach void cleanup() throws Exception {
        try {
            if (cell != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(cell.level()));
            RecipeRegistry.replaceDynamic(previous);
            outputs.close();
        } finally { thread.close(); }
    }

    private void start(RecipeBehavior behavior, MachineOutput output) {
        cell = RecipeTestMachine.form("addon_finish", 0, behavior);
        cell.stock(Items.COPPER_INGOT, 1);
        cell.energy().energyStorage().setAmount(100);
        var pool = cell.owner().currentRecipePoolId();
        var base = MachineRecipe.fromCanonical(pool.withSuffix("_recipe"), pool, 1,
                List.of(item(Items.COPPER_INGOT), new EnergyRequirement(7)), List.of(), List.of(), 0, 1, false, false, false, Set.of());
        var recipe = MachineRecipe.withAdditionalOutputs(base, List.of(output));
        RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
        assertThat(RecipeRegistry.getRecipe(recipe.id())).as("catalog admission").isSameAs(recipe);
        lane = craftingRuntime(cell.owner());
        var receipts = new ArrayList<Boolean>();
        cell.owner().submitRecipeCandidate(materialMatch(cell.owner(), recipe), receipts::add);
        assertThat(receipts).as("addon output %s; input remaining %s", output, cell.input().itemStorage().amount(0)).containsExactly(true);
        assertThat(cell.input().itemStorage().amount(0)).isZero();
        assertThat(energy()).isEqualTo(100);
        assertThat(cell.output().itemStorage().amount(0)).isZero();
    }

    /** Isolates the restored-definition boundary from any rejection of a fresh, opaque recipe at admission. */
    private void restoreOutput(RecipeBehavior behavior, MachineOutput effective) {
        start(behavior, new MachineOutput.ItemOutput(new ItemStack(Items.IRON_NUGGET), 1F));
        var owned = lane.activeRecipe();
        owned.setEffectiveExecutionSnapshot(new RecipeStartContext.ExecutionSnapshot(1, owned.effectiveRequirements(), List.of(effective)));
        if (effective instanceof CodecOutput) {
            var paid = lane.ledger().state();
            var checkpoint = new CompoundTag();
            RuntimeTestFixtures.save(lane, checkpoint, cell.level().registryAccess());
            lane.invalidate();
            lane.load(RuntimeTestFixtures.input(checkpoint, cell.level().registryAccess()), cell.owner().resourceDomain());
            assertThat(lane.ledger().state()).isEqualTo(paid);
        } else {
            // Malformed adapter values need not be accepted by the NBT decoder; exercise runtime restore itself.
            lane.invalidate();
            var current = cell.owner().executionRuntimeSnapshot();
            lane.restore(owned, cell.owner().resourceDomain(), current.structure().version(), current.capabilityVersion(), current.modifierVersion(), current.stateVersion());
        }
        lane.rebindCurrentVersions();
        assertThat(lane.activeOutputs()).containsExactly(effective);
        assertThat(cell.input().itemStorage().amount(0)).isZero();
    }
    private long energy() { return cell.energy().energyStorage().getAmountAsLong(); }
    private void tick() { runLevelTick(cell.level()); endLevelTick(cell.level()); }
    private void finalPayment() {
        tick();
        assertThat(energy()).isEqualTo(93);
        assertThat(lane.finishPending()).isTrue();
        assertThat(lane.ledger().state().finalTickPaid()).isTrue();
        assertThat(cell.output().itemStorage().amount(0)).isZero();
    }
    private void assertBlocked(FailureReason reason) {
        assertThat(lane.active()).isTrue();
        assertThat(lane.finishPending()).isTrue();
        assertThat(lane.ledger().state().finalTickPaid()).isTrue();
        assertThat(lane.ledger().state().outputPaid()).isFalse();
        assertThat(lane.failure().reason()).isEqualTo(reason);
        assertThat(lane.failure().failure().trace().frames().getFirst().phase()).isEqualTo(FailurePhase.FINISH);
        assertThat(energy()).isEqualTo(93);
        assertThat(cell.output().itemStorage().amount(0)).isZero();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void a_codec_only_output_is_not_free_completion(boolean restored) {
        if (restored) restoreOutput(RecipeBehavior.defaults(), new CodecOutput(37));
        else start(RecipeBehavior.defaults(), new CodecOutput(37));
        finalPayment(); tick();
        assertBlocked(BuiltinFailureReasons.FINISH);
        var paid = lane.ledger().state();
        cell.owner().notifyResourceAvailability(Reason.OUTPUT_CAPACITY, null);
        tick();
        assertBlocked(BuiltinFailureReasons.FINISH);
        assertThat(lane.ledger().state()).isEqualTo(paid);
        assertThat(lane.activeOutputs()).containsExactly(new CodecOutput(37));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void before_finish_can_replace_a_serializable_output_without_a_native_adapter(boolean restored) {
        var callbacks = new AtomicInteger();
        var behavior = RecipeBehavior.builder().beforeFinish(context -> {
            callbacks.incrementAndGet();
            assertThat(context.outputs()).containsExactly(new CodecOutput(37));
            assertThat(energy()).isEqualTo(93);
            assertThat(cell.output().itemStorage().amount(0)).isZero();
            context.setOutputs(List.of(new AdaptedOutput(2)));
        }).build();
        if (restored) restoreOutput(behavior, new CodecOutput(37));
        else start(behavior, new CodecOutput(37));
        finalPayment();
        assertThat(callbacks).hasValue(0);
        tick(); tick();
        assertThat(callbacks).hasValue(1);
        assertThat(energy()).isEqualTo(93);
        assertThat(lane.ledger().state().outputPaid()).isTrue();
        assertThat(lane.active()).isFalse();
        assertThat(RuntimeTestFixtures.stack(cell.output().itemStorage(), 0).getItem()).isEqualTo(Items.GOLD_NUGGET);
        assertThat(cell.output().itemStorage().amount(0)).isEqualTo(2);
    }

    @ParameterizedTest @ValueSource(longs = {0, -1, -2, -3})
    void invalid_restored_adapter_output_never_becomes_an_empty_or_input_finish(long amount) {
        restoreOutput(RecipeBehavior.defaults(), new AdaptedOutput(amount));
        finalPayment(); tick();
        assertBlocked(BuiltinFailureReasons.INVALID_OUTPUTS);
    }

    @Test void retrying_an_undeliverable_batch_does_not_call_a_returned_finish_hook_again() {
        var callbacks = new AtomicInteger();
        restoreOutput(RecipeBehavior.builder().beforeFinish(ctx -> {
            if (callbacks.incrementAndGet() > 1) ctx.setOutputs(List.of(new AdaptedOutput(2)));
        }).build(), new CodecOutput(37));
        finalPayment(); tick();
        assertBlocked(BuiltinFailureReasons.FINISH);
        var paid = lane.ledger().state();
        cell.owner().notifyResourceAvailability(Reason.OUTPUT_CAPACITY, null);
        tick();
        assertThat(callbacks).hasValue(1);
        assertThat(lane.ledger().state()).isEqualTo(paid);
        assertBlocked(BuiltinFailureReasons.FINISH);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void losing_an_output_registration_before_or_after_the_final_debit_does_not_escape_or_deliver(boolean afterDebit) {
        var adapted = new AdaptedOutput(2);
        start(RecipeBehavior.builder().beforeStart(ctx -> ctx.setOutputs(List.of(adapted))).build(),
                new MachineOutput.ItemOutput(new ItemStack(Items.IRON_NUGGET), 1F));
        assertThat(lane.activeOutputs()).containsExactly(adapted);
        if (afterDebit) finalPayment();
        outputs.close();
        if (!afterDebit) assertThatCode(this::finalPayment).doesNotThrowAnyException();
        assertThatCode(this::tick).doesNotThrowAnyException();
        assertBlocked(BuiltinFailureReasons.INVALID_OUTPUTS);
    }

    @Test void observing_a_normal_output_keeps_the_paid_definition_and_does_not_deliver_it() {
        start(RecipeBehavior.defaults(), new MachineOutput.ItemOutput(new ItemStack(Items.IRON_NUGGET), 1F));
        var paid = lane.ledger().state();
        var shown = cell.owner().recipeOutputs();
        ((MachineOutput.ItemOutput) shown.getFirst().output()).stack().setCount(64);
        assertThat(lane.ledger().state()).isEqualTo(paid);
        finalPayment(); tick(); tick();
        assertThat(lane.ledger().state().outputPaid()).isTrue();
        assertThat(lane.active()).isFalse();
        assertThat(RuntimeTestFixtures.stack(cell.output().itemStorage(), 0).getItem()).isEqualTo(Items.IRON_NUGGET);
        assertThat(cell.output().itemStorage().amount(0)).isOne();
    }

    /** A registered, serializable extension without an execution adapter. @author howxu <dev@howxu.cn> */
    private record CodecOutput(long amount) implements MachineOutput {
        private static final OutputType<CodecOutput> TYPE = new OutputType.Definition<>(
                MMCR.id("test_codec_only_output"), RecordCodecBuilder.mapCodec(i -> i.group(
                        Codec.STRING.fieldOf("type").forGetter(CodecOutput::type),
                        Codec.LONG.fieldOf("amount").forGetter(CodecOutput::amount)
                ).apply(i, (id, amount) -> new CodecOutput(amount))),
                (output, chance) -> output, (output, modifiers) -> output, output -> output);
        public OutputType<CodecOutput> outputType() { return TYPE; }
        public float chance() { return 1F; }
    }

    /** Null, wrong-direction, non-finite and empty output exercise malformed restored adapters.
     * @author howxu <dev@howxu.cn>
     */
    private record AdaptedOutput(long amount) implements MachineOutput {
        private static final OutputType<AdaptedOutput> TYPE = new OutputType.Definition<>(
                MMCR.id("test_adapted_output"), RecordCodecBuilder.mapCodec(i -> i.group(
                        Codec.STRING.fieldOf("type").forGetter(AdaptedOutput::type),
                        Codec.LONG.fieldOf("amount").forGetter(AdaptedOutput::amount)
                ).apply(i, (id, amount) -> new AdaptedOutput(amount))),
                (output, chance) -> output, (output, modifiers) -> output, output -> output,
                OutputType.Presentation.defaults(MMCR.id("test_adapted_output")), "test_adapted_output",
                (output, tags) -> output.amount() == 0L ? null : output.amount() == -3L
                        ? new ItemRequirement(IOType.OUTPUT, null, 0, ItemStack.EMPTY)
                        : output.amount() < 0L ? new EnergyRequirement(11L)
                        : new ItemRequirement(IOType.OUTPUT, null, 0, new ItemStack(Items.GOLD_NUGGET, (int) output.amount()), 1F, tags),
                requirement -> false);
        public OutputType<AdaptedOutput> outputType() { return TYPE; }
        public float chance() { return amount == -2L ? Float.NaN : 1F; }
    }
}
